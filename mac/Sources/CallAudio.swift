import AVFoundation
import Foundation

/// A call's far side out of the Mac's speakers or headphones, and the Mac's mic into the call, as Opus packets
/// (16 kHz mono, 20 ms, 8 to 16 kbit/s as picked in Settings, small enough for Bluetooth) through the phone's call audio helper
/// (docs/PROTOCOL.md, "Call audio"). Voice processing keeps the speakers' sound out of the mic, so the other
/// person doesn't hear themselves.
final class CallAudio {
    static let shared = CallAudio()

    private let engine = AVAudioEngine()
    private let player = AVAudioPlayerNode()
    private let format = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: 16000, channels: 1, interleaved: false)!
    private let queue = DispatchQueue(label: "myna.callaudio")
    private var running = false
    private var queued = 0         // frames waiting to play, on `queue`
    private var pending: [Float] = [] // mic samples not sent yet, on the tap's thread
    private var encoder: AVAudioConverter? // on the tap's thread
    // Settings a call can change while it runs (Settings or the dial pad's menu).
    private var bitrate = 16_000          // read on the tap's thread before each packet
    private var prefill = 4               // packets held after a gap before playing, on `queue`
    private var holding: [AVAudioPCMBuffer] = [] // those held packets, on `queue`
    private var echoCancelling = true     // on `queue`
    private let recorderLock = NSLock()
    private var recorder: CallRecorder?   // guarded by recorderLock
    private var decoder: AVAudioConverter? // on `queue`
    // An AI agent holding the call (Calls.handToAI): it hears the far side, and its speech goes out instead of the mic.
    private let agentLock = NSLock()
    private var agent: VoiceAgent?        // guarded by agentLock, like the two below
    private var agentSpeech: [Float] = [] // the agent's speech not sent yet; the mic's pace sends it
    private var agentHeard = true         // you hear both sides here while the agent talks
    private let agentPlayer = AVAudioPlayerNode()
    // For the log line at the end of each call (~/Library/Logs/Myna/call-audio.log).
    private var received = 0, receivedBytes = 0, dropped = 0, receivedPeak: Float = 0, sent = 0, sentBytes = 0

    static let frame = 320 // 20 ms at 16 kHz
    private let opus: AVAudioFormat = {
        var description = AudioStreamBasicDescription(mSampleRate: 16000, mFormatID: kAudioFormatOpus, mFormatFlags: 0,
            mBytesPerPacket: 0, mFramesPerPacket: AVAudioFrameCount(frame), mBytesPerFrame: 0, mChannelsPerFrame: 1,
            mBitsPerChannel: 0, mReserved: 0)
        return AVAudioFormat(streamDescription: &description)!
    }()

    /// Starts playing and capturing; calls `failed` on the main thread if the Mac can't.
    func start(bitrate: Int, bufferMs: Int, echoCancelling: Bool, failed: @escaping (String) -> Void) {
        self.bitrate = bitrate
        queue.async { self.prefill = max(1, bufferMs / 20); self.echoCancelling = echoCancelling }
        AVCaptureDevice.requestAccess(for: .audio) { allowed in
            guard allowed else {
                return DispatchQueue.main.async { failed("Myna can't use the microphone. Allow it in System Settings › Privacy & Security › Microphone.") }
            }
            self.queue.async {
                do { try self.startEngine() } catch {
                    self.stopEngine()
                    DispatchQueue.main.async { failed("The Mac couldn't start call audio: \(error.localizedDescription)") }
                }
            }
        }
    }

    func stop() { queue.async { self.stopEngine() } }

    /// Changes quality and delay during a call; the phone gets the same through call.audio.tune.
    func tune(bitrate: Int, bufferMs: Int) {
        self.bitrate = bitrate
        queue.async { self.prefill = max(1, bufferMs / 20) }
    }

    /// Turns echo cancelling on or off; during a call the engine restarts for it (a short gap).
    func setEchoCancelling(_ on: Bool) {
        queue.async { [self] in
            guard echoCancelling != on else { return }
            echoCancelling = on
            guard running else { return }
            stopEngine(endOfCall: false)
            try? startEngine()
        }
    }

    /// Hands the call to `agent`, or takes it back with nil. `heard` plays both sides here meanwhile.
    func setAgent(_ agent: VoiceAgent?, heard: Bool) {
        agent?.onSpeech = { [weak self] samples in self?.agentLock.withLock { self?.agentSpeech += samples } }
        agent?.onInterrupt = { [weak self] in self?.agentLock.withLock { self?.agentSpeech.removeAll() } }
        agentLock.withLock { self.agent = agent; agentSpeech.removeAll(); agentHeard = heard }
    }

    func setAgentHeard(_ heard: Bool) { agentLock.withLock { agentHeard = heard } }

    private func startEngine() throws {
        guard !running else { return }
        // Voice processing fails to initialize the output (-10875) unless the mixer and output exist first.
        _ = engine.mainMixerNode
        _ = engine.outputNode
        let input = engine.inputNode
        // Off sounds more natural with headphones, where the speakers can't echo into the mic.
        try input.setVoiceProcessingEnabled(echoCancelling)
        engine.attach(player)
        engine.connect(player, to: engine.mainMixerNode, format: format)
        engine.attach(agentPlayer)
        engine.connect(agentPlayer, to: engine.mainMixerNode, format: format)
        let inFormat = input.outputFormat(forBus: 0)
        // Voice processing hands over several copies of the voice (7 on a MacBook Air), and the converter's
        // downmix turns them into silence: take the first channel and only resample it.
        guard let mono = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: inFormat.sampleRate, channels: 1, interleaved: false),
              let converter = AVAudioConverter(from: mono, to: format) else { throw CocoaError(.featureUnsupported) }
        guard let encoder = AVAudioConverter(from: format, to: opus), let decoder = AVAudioConverter(from: opus, to: format)
        else { throw CocoaError(.featureUnsupported) }
        encoder.bitRate = Calls.shared.callBitrate // the phone encodes at the same rate, sent with call.dial/answer
        self.encoder = encoder
        self.decoder = decoder
        pending.removeAll()
        input.installTap(onBus: 0, bufferSize: 1024, format: inFormat) { [weak self] buffer, _ in
            guard let first = AVAudioPCMBuffer(pcmFormat: mono, frameCapacity: buffer.frameLength),
                  let samples = buffer.floatChannelData else { return }
            first.frameLength = buffer.frameLength
            first.floatChannelData![0].update(from: samples[0], count: Int(buffer.frameLength))
            self?.capture(first, converter)
        }
        try engine.start()
        player.play()
        agentPlayer.play()
        running = true
    }

    private func stopEngine(endOfCall: Bool = true) {
        guard running || engine.attachedNodes.contains(player) else { return }
        running = false
        holding.removeAll()
        engine.inputNode.removeTap(onBus: 0)
        player.stop()
        agentPlayer.stop()
        engine.stop()
        engine.detach(player)
        engine.detach(agentPlayer)
        try? engine.inputNode.setVoiceProcessingEnabled(false)
        queued = 0
        guard endOfCall else { return }
        _ = stopRecording()
        let perPacket = { (bytes: Int, packets: Int) in packets == 0 ? 0 : bytes / packets }
        log("call over. From the phone: \(received) packets (\(perPacket(receivedBytes, received)) bytes each), " +
            "loudest \(String(format: "%.2f", receivedPeak)), \(dropped) dropped. To the phone: \(sent) packets (\(perPacket(sentBytes, sent)) bytes each)")
        received = 0; receivedBytes = 0; dropped = 0; receivedPeak = 0; sent = 0; sentBytes = 0
    }

    /// Mic audio, converted to 16 kHz mono and sent as one Opus packet per 20 ms. While an agent holds the call,
    /// each 20 ms of mic sends 20 ms of the agent's speech instead (silence when it has none).
    private func capture(_ buffer: AVAudioPCMBuffer, _ converter: AVAudioConverter) {
        let capacity = AVAudioFrameCount(Double(buffer.frameLength) * format.sampleRate / buffer.format.sampleRate) + 32
        guard let out = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: capacity) else { return }
        var given = false
        converter.convert(to: out, error: nil) { _, status in
            if given { status.pointee = .noDataNow; return nil }
            given = true
            status.pointee = .haveData
            return buffer
        }
        guard let samples = out.floatChannelData?[0] else { return }
        pending.append(contentsOf: UnsafeBufferPointer(start: samples, count: Int(out.frameLength)))
        while pending.count >= Self.frame {
            let (speech, heard) = agentLock.withLock { () -> ([Float]?, Bool) in
                guard agent != nil else { return (nil, false) }
                let n = min(agentSpeech.count, Self.frame)
                defer { agentSpeech.removeFirst(n) }
                return (Array(agentSpeech.prefix(n)) + Array(repeating: 0, count: Self.frame - n), agentHeard)
            }
            if let speech, heard { queue.async { self.hear(speech) } }
            let frame = speech ?? Array(pending.prefix(Self.frame))
            recorderLock.lock(); recorder?.addMine(frame); recorderLock.unlock()
            if let packet = encode(frame) {
                Hub.shared.sendCallAudio(packet)
                queue.async { self.sent += 1; self.sentBytes += packet.count }
            }
            pending.removeFirst(Self.frame)
        }
    }

    /// The agent's speech out of the Mac too, as it goes into the call. On `queue`.
    private func hear(_ samples: [Float]) {
        guard running, let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(samples.count)) else { return }
        buffer.frameLength = AVAudioFrameCount(samples.count)
        buffer.floatChannelData![0].update(from: samples, count: samples.count)
        agentPlayer.scheduleBuffer(buffer)
    }

    private func encode(_ samples: [Float]) -> Data? {
        guard let encoder else { return nil }
        if encoder.bitRate != bitrate { encoder.bitRate = bitrate }
        guard let pcm = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(samples.count)) else { return nil }
        pcm.frameLength = AVAudioFrameCount(samples.count)
        pcm.floatChannelData![0].update(from: samples, count: samples.count)
        let packet = AVAudioCompressedBuffer(format: opus, packetCapacity: 1, maximumPacketSize: max(encoder.maximumOutputPacketSize, 1))
        var given = false
        encoder.convert(to: packet, error: nil) { _, status in
            if given { status.pointee = .noDataNow; return nil }
            given = true
            status.pointee = .haveData
            return pcm
        }
        return packet.packetCount == 0 ? nil : Data(bytes: packet.data, count: Int(packet.byteLength))
    }

    /// One Opus packet of the far side, from the phone.
    func play(_ packet: Data) {
        queue.async { [self] in
            guard running, let decoder else { return }
            received += 1
            receivedBytes += packet.count
            // Far more behind than the delay buffer allows (a slow link): drop packets to catch up rather than lag.
            guard queued < prefill + 6 else { dropped += 1; return }
            let compressed = AVAudioCompressedBuffer(format: opus, packetCapacity: 1, maximumPacketSize: packet.count)
            packet.copyBytes(to: compressed.data.assumingMemoryBound(to: UInt8.self), count: packet.count)
            compressed.byteLength = UInt32(packet.count)
            compressed.packetCount = 1
            compressed.packetDescriptions?[0] = AudioStreamPacketDescription(mStartOffset: 0, mVariableFramesInPacket: 0, mDataByteSize: UInt32(packet.count))
            guard let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 960) else { return }
            var given = false
            decoder.convert(to: buffer, error: nil) { _, status in
                if given { status.pointee = .noDataNow; return nil }
                given = true
                status.pointee = .haveData
                return compressed
            }
            guard buffer.frameLength > 0 else { return }
            let samples = buffer.floatChannelData![0]
            for i in 0..<Int(buffer.frameLength) { receivedPeak = max(receivedPeak, abs(samples[i])) }
            let voice = UnsafeBufferPointer(start: samples, count: Int(buffer.frameLength))
            recorderLock.lock(); recorder?.addTheirs(voice); recorderLock.unlock()
            let (agent, heard) = agentLock.withLock { (self.agent, agentHeard) }
            agent?.send(voice)
            if agent != nil && !heard { return }
            // After a gap, hold a few packets so the next late one doesn't cut in again (the delay buffer).
            if queued == 0 && holding.count + 1 < prefill { holding.append(buffer); return }
            for b in holding + [buffer] {
                queued += 1
                player.scheduleBuffer(b) { [weak self] in self?.queue.async { self?.queued -= 1 } }
            }
            holding.removeAll()
        }
    }

    // MARK: Recording

    /// Starts recording both voices to ~/Music/Myna Recordings; throws if the file can't be made.
    func startRecording(name: String) throws -> URL {
        let recorder = try CallRecorder(name: name)
        recorderLock.lock(); self.recorder = recorder; recorderLock.unlock()
        return recorder.url
    }

    /// Stops recording; returns the file, or nil if nothing was recording.
    func stopRecording() -> URL? {
        recorderLock.lock(); defer { recorderLock.unlock() }
        let url = recorder?.url
        recorder = nil // closing the file finishes it
        return url
    }

    private func log(_ line: String) {
        let dir = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Library/Logs/Myna")
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let url = dir.appendingPathComponent("call-audio.log")
        let entry = Data("\(Date().formatted(.iso8601)) \(line)\n".utf8)
        if let handle = try? FileHandle(forWritingTo: url) { handle.seekToEndOfFile(); handle.write(entry); try? handle.close() }
        else { try? entry.write(to: url) }
    }

    // MARK: Setting up the phone's helper

    /// Starts the call audio helper on the phone over adb (USB or wireless debugging). Returns what happened.
    static func setUpPhone() -> String {
        let candidates = ["/opt/homebrew/bin/adb", "/usr/local/bin/adb",
                          NSHomeDirectory() + "/Library/Android/sdk/platform-tools/adb"]
        guard let adb = candidates.first(where: FileManager.default.isExecutableFile) else {
            return "Myna needs adb to set up call audio. Install it with Homebrew (brew install android-platform-tools), connect the phone by USB, and try again."
        }
        let devices = run(adb, ["devices"]).split(separator: "\n").dropFirst().filter { $0.hasSuffix("\tdevice") }
        guard !devices.isEmpty else {
            return "No phone found. Connect your phone by USB (or turn on Wireless debugging and pair it with adb), allow USB debugging on the phone, and try again."
        }
        _ = run(adb, ["shell", launch])
        Thread.sleep(forTimeInterval: 1.5)
        let running = !run(adb, ["shell", "pgrep -f com.truthofmatthew.myna.CallAudioHelper"]).isEmpty
        return running
            ? "Call audio is set up. Calls you place or answer on the Mac now use its speakers and microphone, or your headphones. Do this again after the phone restarts."
            : "The helper didn't start on the phone. Make sure Myna is installed there, then try again."
    }

    /// Kills an old helper (not this shell, whose own command line matches), then starts one that outlives adb.
    private static let launch = #"for p in $(pgrep -f CallAudioHelper); do [ "$p" != "$$" ] && kill $p; done; CLASSPATH=$(pm path com.truthofmatthew.myna | head -1 | cut -d: -f2) setsid app_process / com.truthofmatthew.myna.CallAudioHelper </dev/null >/data/local/tmp/myna-call-audio.log 2>&1 &"#

    private static func run(_ tool: String, _ args: [String]) -> String {
        let process = Process()
        process.executableURL = URL(fileURLWithPath: tool)
        process.arguments = args
        let pipe = Pipe()
        process.standardOutput = pipe
        process.standardError = Pipe()
        guard (try? process.run()) != nil else { return "" }
        let data = pipe.fileHandleForReading.readDataToEndOfFile()
        process.waitUntilExit()
        return String(decoding: data, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

/// A call written to an .m4a (AAC, 16 kHz mono, about half a megabyte a minute) with both voices mixed. The Mac's
/// mic is the clock: each 20 ms of it takes whatever of the other side has arrived, so the two stay in step.
final class CallRecorder {
    let url: URL
    private let file: AVAudioFile
    private var theirs: [Float] = []

    init(name: String) throws {
        let folder = FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Music/Myna Recordings")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let format = DateFormatter()
        format.dateFormat = "yyyy-MM-dd HH.mm.ss"
        let stamp = format.string(from: Date())
        let safe = name.components(separatedBy: CharacterSet(charactersIn: "/:\\")).joined(separator: "-")
        url = folder.appendingPathComponent("\(stamp) \(safe).m4a")
        file = try AVAudioFile(forWriting: url, settings: [AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 16000,
                                                          AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 32000],
                               commonFormat: .pcmFormatFloat32, interleaved: false)
    }

    func addTheirs(_ samples: UnsafeBufferPointer<Float>) {
        theirs.append(contentsOf: samples)
        if theirs.count > 16000 { theirs.removeFirst(theirs.count - 16000) } // never more than a second behind
    }

    func addMine(_ samples: [Float]) {
        guard let buffer = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: AVAudioFrameCount(samples.count)) else { return }
        buffer.frameLength = AVAudioFrameCount(samples.count)
        let out = buffer.floatChannelData![0]
        let n = min(theirs.count, samples.count)
        for i in 0..<samples.count { out[i] = max(-1, min(1, samples[i] + (i < n ? theirs[i] : 0))) }
        theirs.removeFirst(n)
        try? file.write(from: buffer)
    }
}
