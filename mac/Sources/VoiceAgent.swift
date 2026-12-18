import Foundation

/// Where the AI voice agent runs when you hand it a call. ElevenLabs first.
enum AgentProvider: String, CaseIterable, Identifiable {
    case elevenLabs = "ElevenLabs"
    var id: String { rawValue }

    var keysPage: URL { URL(string: "https://elevenlabs.io/app/settings/api-keys")! }

    var key: String {
        get { Keychain.key(rawValue) }
        nonmutating set { Keychain.setKey(rawValue, newValue) }
    }
}

/// One conversation with an ElevenLabs agent over its WebSocket (docs/PROTOCOL.md, "AI agent on a call"). The call's
/// far side goes up and the agent's speech comes back as 16 kHz 16-bit PCM, the call's own rate, so nothing is resampled.
/// The callbacks run on URLSession's queue; `onEnd` runs once, unless `stop()` came first.
final class VoiceAgent {
    var onSpeech: ([Float]) -> Void = { _ in }
    var onInterrupt: () -> Void = {}
    var onEnd: (String) -> Void = { _ in }
    /// What was said, as text: `fromAgent` false is the other person.
    var onTranscript: (_ fromAgent: Bool, _ text: String) -> Void = { _, _ in }
    /// A client tool the agent called (Settings › AI Talk's actions); `reply` sends the result back to it.
    var onTool: (_ name: String, _ parameters: [String: Any], _ reply: @escaping (String, Bool) -> Void) -> Void = { _, _, reply in reply("Unknown tool", true) }
    /// Sent right after hello as a contextual update: who's calling, and what the agent should know.
    var context = ""

    private let lock = NSLock()
    private var socket: URLSessionWebSocketTask? // guarded by lock, like the two below
    private var ready = false                     // the agent said hello and its audio formats suit the call
    private var ended = false

    /// Gets a signed URL with the API key (so private agents work too), then opens the conversation. A non-empty
    /// `firstMessage` or `prompt` replaces the agent's own for this conversation, if the agent allows overriding them.
    func start(agentID: String, key: String, firstMessage: String, prompt: String) {
        Task {
            var url = URLComponents(string: "https://api.elevenlabs.io/v1/convai/conversation/get-signed-url")!
            url.queryItems = [URLQueryItem(name: "agent_id", value: agentID)]
            var request = URLRequest(url: url.url!, timeoutInterval: 10)
            request.setValue(key, forHTTPHeaderField: "xi-api-key")
            let data: Data, response: URLResponse
            do { (data, response) = try await URLSession.shared.data(for: request) } catch {
                return end("Couldn't reach ElevenLabs: \(error.localizedDescription).")
            }
            let code = (response as? HTTPURLResponse)?.statusCode ?? 0
            let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
            guard code == 200, let signed = (json?["signed_url"] as? String).flatMap(URL.init(string:)) else {
                let detail = (json?["detail"] as? [String: Any])?["message"] as? String ?? json?["detail"] as? String ?? ""
                return end(code == 401 ? "ElevenLabs refused the API key." : "ElevenLabs didn't start the agent (HTTP \(code))\(detail.isEmpty ? "" : ": \(detail)").")
            }
            let socket = URLSession.shared.webSocketTask(with: signed)
            let opened = lock.withLock { () -> Bool in
                if ended { return false }
                self.socket = socket
                return true
            }
            guard opened else { return }
            socket.resume()
            // The agent stays silent, first message and all, until the client says hello.
            var agent: [String: Any] = [:]
            if !firstMessage.isEmpty { agent["first_message"] = firstMessage }
            if !prompt.isEmpty { agent["prompt"] = ["prompt": prompt] }
            var hello: [String: Any] = ["type": "conversation_initiation_client_data"]
            if !agent.isEmpty { hello["conversation_config_override"] = ["agent": agent] }
            send(hello, on: socket)
            if !context.isEmpty { send(["type": "contextual_update", "text": context], on: socket) }
            receive(socket)
        }
    }

    /// The other person's voice, 16 kHz mono, as it arrives. Dropped until the agent is ready.
    func send(_ samples: UnsafeBufferPointer<Float>) {
        guard let socket = lock.withLock({ ready && !ended ? socket : nil }) else { return }
        var pcm = Data(capacity: samples.count * 2)
        for s in samples { withUnsafeBytes(of: Int16(max(-1, min(1, s)) * 32767).littleEndian) { pcm.append(contentsOf: $0) } }
        send(["user_audio_chunk": pcm.base64EncodedString()], on: socket)
    }

    /// Ends the conversation without calling `onEnd`.
    func stop() {
        lock.withLock { ended = true; return socket }?.cancel(with: .normalClosure, reason: nil)
    }

    private func end(_ why: String) {
        let (first, socket) = lock.withLock { () -> (Bool, URLSessionWebSocketTask?) in
            defer { ended = true }
            return (!ended, socket)
        }
        guard first else { return }
        socket?.cancel(with: .normalClosure, reason: nil)
        onEnd(why)
    }

    private func receive(_ socket: URLSessionWebSocketTask) {
        socket.receive { [weak self] result in
            guard let self else { return }
            switch result {
            case .success(.string(let text)):
                handle(text, socket)
                receive(socket)
            case .success:
                receive(socket)
            case .failure(let error):
                // The agent hanging up (its end-call tool) closes normally; a refused setting closes with a reason.
                let reason = socket.closeReason.map { String(decoding: $0, as: UTF8.self) } ?? ""
                end(socket.closeCode == .normalClosure ? "The AI agent ended its conversation."
                    : "The AI agent's connection dropped: \(reason.isEmpty ? error.localizedDescription : reason).")
            }
        }
    }

    private func handle(_ text: String, _ socket: URLSessionWebSocketTask) {
        guard let m = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] else { return }
        switch m["type"] as? String {
        case "conversation_initiation_metadata":
            let e = m["conversation_initiation_metadata_event"] as? [String: Any]
            let formats = ["user_input_audio_format", "agent_output_audio_format"].map { e?[$0] as? String ?? "pcm_16000" }
            guard formats == ["pcm_16000", "pcm_16000"] else {
                return end("The agent uses \(formats.joined(separator: " and ")) audio. In ElevenLabs, set its input and output audio to PCM 16000 Hz.")
            }
            lock.withLock { ready = true }
        case "audio":
            guard let b64 = (m["audio_event"] as? [String: Any])?["audio_base_64"] as? String,
                  let pcm = Data(base64Encoded: b64) else { return }
            onSpeech(pcm.withUnsafeBytes { raw in
                stride(from: 0, to: raw.count - 1, by: 2).map { Float(Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0, as: Int16.self))) / 32768 }
            })
        case "interruption":
            onInterrupt()
        case "user_transcript":
            if let t = (m["user_transcription_event"] as? [String: Any])?["user_transcript"] as? String, !t.isEmpty { onTranscript(false, t) }
        case "agent_response":
            if let t = (m["agent_response_event"] as? [String: Any])?["agent_response"] as? String, !t.isEmpty { onTranscript(true, t) }
        case "client_tool_call":
            guard let call = m["client_tool_call"] as? [String: Any], let id = call["tool_call_id"] as? String,
                  let name = call["tool_name"] as? String else { return }
            onTool(name, call["parameters"] as? [String: Any] ?? [:]) { [weak self] result, isError in
                guard call["expects_response"] as? Bool != false else { return }
                self?.send(["type": "client_tool_result", "tool_call_id": id, "result": result, "is_error": isError], on: socket)
            }
        case "ping":
            send(["type": "pong", "event_id": (m["ping_event"] as? [String: Any])?["event_id"] ?? 0], on: socket)
        default: break
        }
    }

    private func send(_ message: [String: Any], on socket: URLSessionWebSocketTask) {
        guard let data = try? JSONSerialization.data(withJSONObject: message) else { return }
        socket.send(.string(String(decoding: data, as: UTF8.self))) { _ in }
    }
}
