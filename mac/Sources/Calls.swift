import Foundation
import UserNotifications

/// The phone's call state and the buttons that control it. With call audio set up, calls placed or answered here
/// are heard and spoken on the Mac (CallAudio); without it you talk on the phone, or its loudspeaker.
final class Calls: ObservableObject {
    static let shared = Calls()

    enum State: String { case idle, ringing, dialing, active }

    /// The phone's SIMs; with two, a call asks which one to use.
    struct Sim: Identifiable, Equatable { let id: Int; let name: String }
    /// A code like *10*327# running on the phone, and what the network answered.
    struct Code: Equatable {
        enum Step: String { case running, menu, done, failed } // menu: the network waits for an answer
        let number: String
        var step = Step.running
        var text = ""
    }

    @Published private(set) var state = State.idle
    @Published private(set) var sims: [Sim] = []
    /// A number waiting for you to pick its SIM.
    @Published private(set) var choosingSim: String?
    @Published private(set) var code: Code?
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
    private var recordingURL: URL?
    private var transcript: URL?     // the AI call's text, next to its recording
    private var awayAnswered = false // this call was answered by away mode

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
                recordingURL = try CallAudio.shared.startRecording(name: who)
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

    private static func setting(_ key: String) -> String {
        (UserDefaults.standard.string(forKey: key) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var agentProvider: AgentProvider { AgentProvider(rawValue: Self.setting("agentProvider")) ?? .elevenLabs }
    private var agentReady: Bool { !Self.setting("agentID").isEmpty && !agentProvider.key.isEmpty }

    /// Hands this call to the agent in Settings › AI Talk. Only while the call's sound is on the Mac. The call is
    /// recorded from here on, with what both sides say written next to the recording as a .txt.
    func handToAI() {
        guard audioOn, !aiTalking else { return }
        guard agentReady else { problem = "Add your \(agentProvider.rawValue) API key and agent ID in Settings › AI Talk first."; return }
        if !recording { toggleRecording() }
        transcript = recordingURL?.deletingPathExtension().appendingPathExtension("txt")
        let caller = number.map { name == nil ? $0 : "\(name!) (\($0))" } ?? who
        note("The AI took over the call with \(caller).")
        let agent = VoiceAgent()
        agent.onEnd = { [weak self] why in
            DispatchQueue.main.async {
                guard let self, self.agent === agent else { return }
                self.takeBack()
                self.note(why)
                // Away, nobody is at the Mac to take the call back: hang up rather than open the mic to an empty room.
                if self.awayAnswered { self.end() } else { self.problem = "\(why) Your mic is back on the call." }
            }
        }
        agent.onTranscript = { [weak self] fromAgent, text in
            DispatchQueue.main.async { self?.note("\(fromAgent ? "AI" : caller): \(text)") }
        }
        agent.onTool = { [weak self] name, parameters, reply in
            DispatchQueue.main.async {
                AgentActions.run(name, parameters, caller: caller, note: { line in DispatchQueue.main.async { self?.note(line) } }, reply: reply)
            }
        }
        let knowledge = Self.setting("agentKnowledge")
        let clock = ISO8601DateFormatter()
        clock.timeZone = .current // the default is UTC, and the agent should speak in local time
        let now = clock.string(from: Date())
        agent.context = "The caller is \(caller). It is now \(now) (\(TimeZone.current.identifier)); give calendar times with this UTC offset." + (knowledge.isEmpty ? "" : "\nWhat you know about Matthew:\n\(knowledge)")
        self.agent = agent
        CallAudio.shared.setAgent(agent, heard: aiListening)
        agent.start(agentID: Self.setting("agentID"), key: agentProvider.key,
                    firstMessage: Self.setting("agentFirstMessage"), prompt: Self.setting("agentPrompt"))
        aiTalking = true
        problem = nil
    }

    /// One line of the AI call's transcript, with the time.
    private func note(_ line: String) {
        guard let transcript else { return }
        let entry = Data("\(Date().formatted(date: .omitted, time: .standard))  \(line)\n".utf8)
        if let handle = try? FileHandle(forWritingTo: transcript) { handle.seekToEndOfFile(); handle.write(entry); try? handle.close() }
        else { try? entry.write(to: transcript) }
    }

    /// How long a call rings before away mode answers it, so you can still pick up yourself.
    var awaySeconds: Int {
        get { UserDefaults.standard.object(forKey: "awaySeconds") as? Int ?? 10 }
        set { UserDefaults.standard.set(newValue, forKey: "awaySeconds"); objectWillChange.send() }
    }

    /// Away mode, from the menu or Settings: incoming calls are answered here and handed to the AI.
    var away: Bool {
        get { UserDefaults.standard.bool(forKey: "away") }
        set { UserDefaults.standard.set(newValue, forKey: "away"); objectWillChange.send() }
    }

    /// Answers a call still ringing after the away delay, if the AI can take it; the AI starts once its sound is on.
    private func answerIfAway() {
        let delay = max(awaySeconds, 1)
        DispatchQueue.main.asyncAfter(deadline: .now() + .seconds(delay)) { [self] in
            guard away, state == .ringing, audioReady, macAudio, agentReady else { return }
            awayAnswered = true
            answer()
        }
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
            if new == .ringing && state != .ringing { notifyRinging(); if away { answerIfAway() } }
            if new == .idle { awayAnswered = false }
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
                if awayAnswered { handToAI() }
            } else {
                endAudio()
            }
        case "call.sims":
            sims = (m["sims"] as? [[String: Any]] ?? []).compactMap { s in (s["id"] as? Int).map { Sim(id: $0, name: s["name"] as? String ?? "SIM") } }
            if sims.isEmpty { choosingSim = nil; if code != nil { code = nil; problem = "The phone went away before the code finished." } }
        case "call.code":
            code?.step = Code.Step(rawValue: m["state"] as? String ?? "") ?? .failed
            code?.text = m["text"] as? String ?? ""
        case "call.error":
            problem = m["error"] as? String
        default: break
        }
    }

    /// Answers, and opens the dial pad as the call window (from the menu, a notification or anywhere).
    private func endAudio() {
        if recording { lastRecording = CallAudio.shared.stopRecording(); recording = false }
        if aiTalking { takeBack() }
        transcript = nil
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

    /// Calls a number or runs a code like *10*327#. On a phone with two SIMs the dial pad asks which one first.
    func dial(_ number: String, sim: Sim? = nil) {
        let n = number.trimmingCharacters(in: .whitespaces)
        guard !n.isEmpty else { return }
        problem = nil
        DialPadWindow.show()
        if sim == nil && sims.count > 1 { return choosingSim = n }
        choosingSim = nil
        var m: [String: Any] = ["t": "call.dial", "number": n, "speaker": speakerphone, "audio": macAudio && audioReady, "bitrate": callBitrate, "buffer": callBuffer]
        if let sim { m["sim"] = sim.id; UserDefaults.standard.set(sim.id, forKey: "lastSim") }
        guard send(m) else { return }
        if n.count > 1, "*#".contains(n.first!), n.last == "#" { code = Code(number: n) }
    }

    /// The SIM the last call went out on: Return picks it.
    var lastSim: Int? { let id = UserDefaults.standard.integer(forKey: "lastSim"); return sims.contains { $0.id == id } ? id : sims.first?.id }
    func cancelSim() { choosingSim = nil }

    func answerCode(_ text: String) {
        guard code?.step == .menu, !text.isEmpty, send(["t": "call.code.answer", "text": text]) else { return }
        code?.step = .running
    }
    /// Cancels a menu, or closes the last message, on the phone too.
    func endCode() {
        code = nil
        send(["t": "call.code.end"])
    }

    @discardableResult
    private func send(_ m: [String: Any]) -> Bool {
        let sent = Hub.shared.sendToPhone(m)
        if !sent { problem = "Your phone isn't connected." }
        return sent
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
