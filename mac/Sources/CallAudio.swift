import AVFoundation
import Foundation

/// A call's far side out of the Mac's speakers or headphones, and the Mac's mic into the call, as Opus packets
/// (16 kHz mono, 20 ms, 16 kbit/s, small enough for Bluetooth) through the phone's call audio helper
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
    private var decoder: AVAudioConverter? // on `queue`
    // For the log line at the end of each call (~/Library/Logs/Myna/call-audio.log).
    private var received = 0, receivedBytes = 0, dropped = 0, receivedPeak: Float = 0, sent = 0, sentBytes = 0

    static let frame = 320 // 20 ms at 16 kHz
    static let bitrate = 16_000 // same as CALL_BITRATE on the phone
    private let opus: AVAudioFormat = {
        var description = AudioStreamBasicDescription(mSampleRate: 16000, mFormatID: kAudioFormatOpus, mFormatFlags: 0,
            mBytesPerPacket: 0, mFramesPerPacket: AVAudioFrameCount(frame), mBytesPerFrame: 0, mChannelsPerFrame: 1,
            mBitsPerChannel: 0, mReserved: 0)
        return AVAudioFormat(streamDescription: &description)!
    }()

    /// Starts playing and capturing; calls `failed` on the main thread if the Mac can't.
    func start(failed: @escaping (String) -> Void) {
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

    private func startEngine() throws {
        guard !running else { return }
        // Voice processing fails to initialize the output (-10875) unless the mixer and output exist first.
        _ = engine.mainMixerNode
        _ = engine.outputNode
        let input = engine.inputNode
        try input.setVoiceProcessingEnabled(true)
        engine.attach(player)
        engine.connect(player, to: engine.mainMixerNode, format: format)
        let inFormat = input.outputFormat(forBus: 0)
        // Voice processing hands over several copies of the voice (7 on a MacBook Air), and the converter's
        // downmix turns them into silence: take the first channel and only resample it.
        guard let mono = AVAudioFormat(commonFormat: .pcmFormatFloat32, sampleRate: inFormat.sampleRate, channels: 1, interleaved: false),
              let converter = AVAudioConverter(from: mono, to: format) else { throw CocoaError(.featureUnsupported) }
        guard let encoder = AVAudioConverter(from: format, to: opus), let decoder = AVAudioConverter(from: opus, to: format)
        else { throw CocoaError(.featureUnsupported) }
        encoder.bitRate = Self.bitrate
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
        running = true
    }

    private func stopEngine() {
        guard running || engine.attachedNodes.contains(player) else { return }
        running = false
        engine.inputNode.removeTap(onBus: 0)
        player.stop()
        engine.stop()
        engine.detach(player)
        try? engine.inputNode.setVoiceProcessingEnabled(false)
        queued = 0
        let perPacket = { (bytes: Int, packets: Int) in packets == 0 ? 0 : bytes / packets }
        log("call over. From the phone: \(received) packets (\(perPacket(receivedBytes, received)) bytes each), " +
            "loudest \(String(format: "%.2f", receivedPeak)), \(dropped) dropped. To the phone: \(sent) packets (\(perPacket(sentBytes, sent)) bytes each)")
        received = 0; receivedBytes = 0; dropped = 0; receivedPeak = 0; sent = 0; sentBytes = 0
    }

    /// Mic audio, converted to 16 kHz mono and sent as one Opus packet per 20 ms.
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
            if let packet = encode(Array(pending.prefix(Self.frame))) {
                Hub.shared.sendCallAudio(packet)
                queue.async { self.sent += 1; self.sentBytes += packet.count }
            }
            pending.removeFirst(Self.frame)
        }
    }

    private func encode(_ samples: [Float]) -> Data? {
        guard let encoder, let pcm = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(samples.count)) else { return nil }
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
            // More than 200 ms behind (a slow link): drop packets to catch up rather than lag.
            guard queued < 10 else { dropped += 1; return }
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
            queued += 1
            player.scheduleBuffer(buffer) { [weak self] in self?.queue.async { self?.queued -= 1 } }
        }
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
