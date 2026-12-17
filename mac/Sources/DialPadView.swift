import SwiftUI

/// Type or tap a number and call it from the phone. During a call, the keys send tones, for menus like "press 1".
struct DialPadView: View {
    @ObservedObject private var calls = Calls.shared
    @ObservedObject private var hub = Hub.shared
    @State private var number = ""
    @State private var tones = ""
    @FocusState private var focused: Bool

    private static let keys: [(String, String)] = [
        ("1", ""), ("2", "ABC"), ("3", "DEF"),
        ("4", "GHI"), ("5", "JKL"), ("6", "MNO"),
        ("7", "PQRS"), ("8", "TUV"), ("9", "WXYZ"),
        ("*", ""), ("0", "+"), ("#", ""),
    ]

    private var inCall: Bool { calls.state == .dialing || calls.state == .active }
    /// Tones only reach the other side once the call has connected.
    private var connected: Bool { calls.state == .active }

    var body: some View {
        VStack(spacing: 14) {
            Text(status)
                .font(.callout)
                .foregroundStyle(.secondary)
                .lineLimit(1)

            TextField(connected ? "Tones" : "Phone number", text: connected ? $tones : $number)
                .textFieldStyle(.plain)
                .font(.system(size: 26, weight: .medium).monospacedDigit())
                .multilineTextAlignment(.center)
                .focused($focused)
                .disabled(inCall && !connected)
                .onSubmit { if !inCall { call() } }
                .onChange(of: tones) { old, new in
                    // Keys typed during a call go to the phone as tones.
                    if new.count > old.count, new.hasPrefix(old) { new.dropFirst(old.count).forEach(calls.tone) }
                }

            LazyVGrid(columns: Array(repeating: GridItem(.fixed(64), spacing: 18), count: 3), spacing: 14) {
                ForEach(Self.keys, id: \.0) { digit, letters in
                    Button { press(digit) } label: {
                        VStack(spacing: 0) {
                            Text(digit).font(.system(size: 24, weight: .regular))
                            Text(letters.isEmpty ? " " : letters).font(.system(size: 9, weight: .semibold)).foregroundStyle(.secondary)
                        }
                        .frame(width: 64, height: 64)
                        .background(Color.secondary.opacity(0.15), in: Circle())
                        .contentShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(digit)
                }
            }

            HStack(spacing: 18) {
                if inCall {
                    Button { calls.toggleRecording() } label: {
                        Image(systemName: calls.recording ? "stop.circle.fill" : "record.circle")
                            .font(.system(size: 22))
                            .foregroundStyle(calls.recording ? Color.red : Color.primary)
                            .frame(width: 64, height: 64)
                            .background(Color.secondary.opacity(0.15), in: Circle())
                            .contentShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .disabled(!calls.audioOn)
                    .help(calls.audioOn ? (calls.recording ? "Stop recording" : "Record this call") : "Recording needs the call's sound on the Mac")
                    .accessibilityLabel(calls.recording ? "Stop recording" : "Record")
                } else {
                    Color.clear.frame(width: 64, height: 1)
                }
                if inCall {
                    roundButton("phone.down.fill", color: .red, label: "Hang up") { calls.end() }
                } else {
                    roundButton("phone.fill", color: .green, label: "Call") { call() }
                        .disabled(number.isEmpty || hub.phoneName == nil)
                }
                if inCall {
                    Menu {
                        CallTuning(calls: calls)
                    } label: {
                        Image(systemName: "slider.horizontal.3").font(.system(size: 20))
                    }
                    .menuStyle(.borderlessButton)
                    .menuIndicator(.hidden)
                    .frame(width: 64, height: 64)
                    .disabled(!calls.audioOn)
                    .help("Quality, delay buffer and echo cancelling, changed live")
                    .accessibilityLabel("Call audio settings")
                } else {
                    Button { if !number.isEmpty { number.removeLast() } } label: {
                        Image(systemName: "delete.left").font(.system(size: 20)).frame(width: 64, height: 64)
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(.secondary)
                    .opacity(number.isEmpty ? 0 : 1)
                    .disabled(number.isEmpty)
                    .accessibilityLabel("Delete")
                }
            }

            if inCall {
                HStack(spacing: 12) {
                    Button(calls.aiTalking ? "Take the Call Back" : "Let the AI Talk") {
                        calls.aiTalking ? calls.takeBack() : calls.handToAI()
                    }
                    // Not `connected`: a call you place stays "dialing" here (the phone only reports off-hook).
                    .disabled(!calls.audioOn)
                    .help(calls.audioOn ? "The agent set up in Settings › AI Talk speaks to the other person; your mic is out of the call meanwhile"
                                        : "The AI needs the call's sound on the Mac")
                    if calls.aiTalking {
                        Toggle("Listen in", isOn: $calls.aiListening)
                            .toggleStyle(.checkbox)
                            .help("Hear both sides here while the AI talks")
                    }
                }
            }

            if calls.recording {
                Label("Recording", systemImage: "circle.fill").font(.callout).foregroundStyle(.red)
            } else if let file = calls.lastRecording {
                Button("Show Recording in Finder") { NSWorkspace.shared.activateFileViewerSelecting([file]) }
                    .buttonStyle(.link)
            }

            if let problem = calls.problem {
                Text(problem)
                    .font(.callout)
                    .foregroundStyle(.red)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(24)
        .frame(width: 290)
        .onAppear { focused = true }
        .onChange(of: inCall) { _, now in if !now { tones = "" } }
    }

    private var status: String {
        if hub.phoneName == nil { return "Phone not connected" }
        switch calls.state {
        case .dialing: return "Calling \(calls.who)…"
        case .active: return calls.aiTalking ? "The AI is talking with \(calls.who)" : "On a call with \(calls.who)"
        case .ringing: return "Incoming call: \(calls.who)"
        case .idle: return "Calls go out from your phone"
        }
    }

    private func press(_ digit: String) {
        if connected { tones += digit } else if !inCall { number += digit }
    }

    private func call() {
        guard !number.isEmpty else { return }
        calls.dial(number)
    }

    private func roundButton(_ symbol: String, color: Color, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.system(size: 24))
                .foregroundStyle(.white)
                .frame(width: 64, height: 64)
                .background(color, in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .keyboardShortcut(.defaultAction)
    }
}
