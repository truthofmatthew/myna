import Foundation
import UserNotifications

/// The phone's call state and the buttons that control it. With call audio set up, calls placed or answered here
/// are heard and spoken on the Mac (CallAudio); without it you talk on the phone, or its loudspeaker.
final class Calls: ObservableObject {
    static let shared = Calls()

    enum State: String { case idle, ringing, dialing, active }

    @Published private(set) var state = State.idle
    @Published private(set) var number: String?
    @Published private(set) var name: String?
    @Published private(set) var problem: String?
    /// The phone's call audio helper is running, so this Mac can carry calls' sound.
    @Published private(set) var audioReady = false
    /// This call's sound is on the Mac right now.
    @Published private(set) var audioOn = false
    /// Recording this call; `lastRecording` is the file of the one that just ended.
    @Published private(set) var recording = false
    @Published private(set) var lastRecording: URL?
    /// The AI agent from Settings is talking on this call for you; your mic is out of the call meanwhile.
    @Published private(set) var aiTalking = false
    private var agent: VoiceAgent?

    var who: String { name ?? number ?? "Unknown caller" }

    /// Hear and speak calls placed or answered here on the Mac, when the phone's helper is running.
    var macAudio: Bool {
        get { UserDefaults.standard.object(forKey: "callAudio") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "callAudio"); objectWillChange.send() }
    }

    /// Opus bitrate for call audio both ways, picked in Settings: 16, 12 or 8 kbit/s.
    var callBitrate: Int {
        get { UserDefaults.standard.object(forKey: "callBitrate") as? Int ?? 16_000 }
        set { UserDefaults.standard.set(newValue, forKey: "callBitrate"); objectWillChange.send(); retune() }
    }

    /// How much call audio each side holds after a gap before playing: 40, 80 or 160 ms. Less is quicker, more is smoother.
    var callBuffer: Int {
        get { UserDefaults.standard.object(forKey: "callBuffer") as? Int ?? 80 }
        set { UserDefaults.standard.set(newValue, forKey: "callBuffer"); objectWillChange.send(); retune() }
    }

    /// The Mac's echo cancelling for call audio. Off sounds more natural with headphones.
    var echoCancelling: Bool {
        get { UserDefaults.standard.object(forKey: "callEchoCancelling") as? Bool ?? true }
        set {
            UserDefaults.standard.set(newValue, forKey: "callEchoCancelling"); objectWillChange.send()
            CallAudio.shared.setEchoCancelling(newValue)
        }
    }

    /// Quality and delay changes reach a call in progress, so they can be compared live.
    private func retune() {
        guard audioOn else { return }
        CallAudio.shared.tune(bitrate: callBitrate, bufferMs: callBuffer)
        send(["t": "call.audio.tune", "bitrate": callBitrate, "buffer": callBuffer])
    }

    /// Starts or stops recording this call to ~/Music/Myna Recordings. Only while its sound is on the Mac.
    func toggleRecording() {
        if recording {
            lastRecording = CallAudio.shared.stopRecording()
            recording = false
        } else {
            do {
                _ = try CallAudio.shared.startRecording(name: who)
                recording = true
                lastRecording = nil
            } catch {
                problem = "Myna couldn't start recording: \(error.localizedDescription)"
            }
        }
    }

    /// Hear both sides on the Mac while the AI talks. Off leaves the Mac quiet until you take the call back.
    var aiListening: Bool {
        get { UserDefaults.standard.object(forKey: "aiListening") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "aiListening"); objectWillChange.send(); CallAudio.shared.setAgentHeard(newValue) }
    }

    /// Hands this call to the agent in Settings › AI Talk. Only while the call's sound is on the Mac.
    func handToAI() {
        let provider = AgentProvider(rawValue: UserDefaults.standard.string(forKey: "agentProvider") ?? "") ?? .elevenLabs
        let id = (UserDefaults.standard.string(forKey: "agentID") ?? "").trimmingCharacters(in: .whitespaces)
        let key = provider.key
        guard audioOn, !aiTalking else { return }
        guard !id.isEmpty, !key.isEmpty else { problem = "Add your \(provider.rawValue) API key and agent ID in Settings › AI Talk first."; return }
        let agent = VoiceAgent()
        agent.onEnd = { [weak self] why in
            DispatchQueue.main.async {
                guard let self, self.agent === agent else { return }
                self.takeBack()
                self.problem = "\(why) Your mic is back on the call."
            }
        }
        self.agent = agent
        CallAudio.shared.setAgent(agent, heard: aiListening)
        let text = { (k: String) in (UserDefaults.standard.string(forKey: k) ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        agent.start(agentID: id, key: key, firstMessage: text("agentFirstMessage"), prompt: text("agentPrompt"))
        aiTalking = true
        problem = nil
    }

    /// Ends the agent's conversation and puts your mic back on the call.
    func takeBack() {
        agent?.stop()
        agent = nil
        CallAudio.shared.setAgent(nil, heard: true)
        aiTalking = false
    }

    /// You answered or dialed on the Mac, so you're probably not holding the phone: use its loudspeaker.
    var speakerphone: Bool {
        get { UserDefaults.standard.object(forKey: "callSpeaker") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "callSpeaker"); objectWillChange.send() }
    }

    /// Phone → Mac messages whose type starts with "call.". Main thread.
    func receive(_ m: [String: Any]) {
        switch m["t"] as? String {
        case "call.state":
            let new = State(rawValue: m["state"] as? String ?? "") ?? .idle
            number = m["number"] as? String
            name = m["name"] as? String
            if new == .ringing && state != .ringing { notifyRinging() }
            if new != .ringing { UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: ["call"]) }
            state = new
            if new != .idle { problem = nil } else { endAudio() }
        case "call.speaker":
            if m["on"] as? Bool == false { problem = "The phone didn't switch to speaker. Tap Speaker on the phone." }
        case "call.audio.ready":
            audioReady = m["on"] as? Bool ?? false
        case "call.audio":
            if m["on"] as? Bool == true {
                audioOn = true
                CallAudio.shared.start(bitrate: callBitrate, bufferMs: callBuffer, echoCancelling: echoCancelling) { [weak self] why in
                    self?.problem = why
                    self?.audioOn = false
                }
            } else {
                endAudio()
            }
        case "call.error":
            problem = m["error"] as? String
        default: break
        }
    }

    /// Answers, and opens the dial pad as the call window (from the menu, a notification or anywhere).
    private func endAudio() {
        if recording { lastRecording = CallAudio.shared.stopRecording(); recording = false }
        if aiTalking { takeBack() }
        audioOn = false
        CallAudio.shared.stop()
    }

    func answer() {
        send(["t": "call.answer", "speaker": speakerphone, "audio": macAudio && audioReady, "bitrate": callBitrate, "buffer": callBuffer])
        DialPadWindow.show()
    }

    /// A keypad tone on the call, for menus like "press 1".
    func tone(_ digit: Character) {
        guard "0123456789*#".contains(digit) else { return }
        send(["t": "call.dtmf", "digit": String(digit)])
    }
    func end() { send(["t": "call.end"]) }

    func dial(_ number: String) {
        let n = number.trimmingCharacters(in: .whitespaces)
        guard !n.isEmpty else { return }
        send(["t": "call.dial", "number": n, "speaker": speakerphone, "audio": macAudio && audioReady, "bitrate": callBitrate, "buffer": callBuffer])
        DialPadWindow.show()
    }

    private func send(_ m: [String: Any]) {
        if !Hub.shared.sendToPhone(m) { problem = "Your phone isn't connected." }
    }

    private func notifyRinging() {
        let content = UNMutableNotificationContent()
        content.title = "Incoming call"
        content.subtitle = who
        if name != nil, let number { content.body = number }
        content.sound = .default // the ringtone sound is iOS-only
        content.categoryIdentifier = "call"
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "call", content: content, trigger: nil))
    }

    static let category = UNNotificationCategory(identifier: "call", actions: [
        UNNotificationAction(identifier: "answer", title: "Answer"),
        UNNotificationAction(identifier: "decline", title: "Decline", options: [.destructive]),
    ], intentIdentifiers: [])
}
