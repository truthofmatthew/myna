import ServiceManagement
import SwiftUI

/// Myna's settings in four tabs: General (texts and the menu's toggles), Calls, Find Ads, and AI Talk.
/// Only the open tab is in the window, so the window fits it (a TabView takes the tallest tab's height for all of them).
struct SettingsView: View {
    private enum Tab: String, CaseIterable { case general = "General", calls = "Calls", findAds = "Find Ads", aiTalk = "AI Talk" }
    @AppStorage("settingsTab") private var tab = Tab.general

    var body: some View {
        VStack(spacing: 0) {
            Picker("Settings", selection: $tab) {
                ForEach(Tab.allCases, id: \.self) { Text($0.rawValue).tag($0) }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            .fixedSize()
            .padding(.top, 12)
            switch tab {
            case .general: GeneralSettings()
            case .calls: CallSettings()
            case .findAds: FindAdsSettings()
            case .aiTalk: AITalkSettings()
            }
        }
        .frame(width: 500)
    }
}

private struct GeneralSettings: View {
    @AppStorage(Texts.limitKey) private var limit = 0
    @AppStorage(Clipboard.syncKey) private var clipboardSync = true
    @ObservedObject private var calls = Calls.shared
    @State private var openAtLogin = SMAppService.mainApp.status == .enabled

    var body: some View {
        Form {
            Section {
                Picker("Texts to load", selection: $limit) {
                    Text("Newest 1,000").tag(1000)
                    Text("Newest 5,000").tag(5000)
                    Text("Newest 20,000").tag(20000)
                    Text("All texts").tag(0)
                }
                .onChange(of: limit) { Texts.shared.syncWithPhone(full: true) }
            } header: {
                Text("Texts")
            } footer: {
                Text("Load all of them to find ad senders who haven't texted you in a while. A long history takes a minute or two when Myna starts; after that, a reconnect only fetches what changed.")
                    .foregroundStyle(.secondary)
            }

            Section {
                Toggle("Share the clipboard with the phone", isOn: $clipboardSync)
            } header: {
                Text("Clipboard")
            } footer: {
                Text(Clipboard.mayAsk
                     ? "Text and pictures you copy here go to the phone. macOS asks before Myna reads the clipboard: to stop asking, allow Myna under Paste in System Settings › Privacy & Security. From the phone, use Send to Mac in the text-selection menu or the share sheet, or the Clipboard to Mac tile in Quick Settings."
                     : "Text and pictures you copy here go to the phone. From the phone, use Send to Mac in the text-selection menu or the share sheet, or the Clipboard to Mac tile in Quick Settings.")
                    .foregroundStyle(.secondary)
            }

            Section("Myna") {
                Toggle("Speakerphone for calls from the Mac", isOn: $calls.speakerphone)
                Toggle("Open at login", isOn: $openAtLogin)
                    .onChange(of: openAtLogin) {
                        try? openAtLogin ? SMAppService.mainApp.register() : SMAppService.mainApp.unregister()
                        openAtLogin = SMAppService.mainApp.status == .enabled
                    }
            }
        }
        .formStyle(.grouped)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct CallSettings: View {
    @ObservedObject private var calls = Calls.shared

    var body: some View {
        Form {
            Section {
                Toggle("Hear and speak calls on the Mac", isOn: $calls.macAudio)
                CallTuning(calls: calls).disabled(!calls.macAudio)
            } footer: {
                Text("These change a call in progress too, so you can compare them while you talk; the dial pad has them during a call. Lower quality sends less over Bluetooth but sounds flatter. A shorter buffer answers quicker but breaks up more on a weak link.")
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct FindAdsSettings: View {
    @State private var aiError: String?

    var body: some View {
        Form {
            Section {
                AIFields(error: $aiError)
                if let aiError {
                    Label(aiError, systemImage: "exclamationmark.triangle").foregroundStyle(.orange)
                }
            } footer: {
                Text("The model that sorts senders into ads and not ads. Ollama and LM Studio run on this Mac, so no texts leave it.")
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// The agent that can take over a call, and what it says: its first words and its instructions.
private struct AITalkSettings: View {
    @ObservedObject private var calls = Calls.shared
    @AppStorage("agentFirstMessage") private var firstMessage = ""
    @AppStorage("agentPrompt") private var prompt = ""
    @AppStorage("agentKnowledge") private var knowledge = ""

    var body: some View {
        Form {
            Section {
                AgentFields()
                Toggle("Listen in while the AI talks", isOn: $calls.aiListening)
            } header: {
                Text("Agent")
            } footer: {
                Text("During a call on the Mac, the dial pad's Let the AI Talk hands the call to this agent: it hears the other person and answers in its own voice until you take the call back. The call is recorded from then on, with a transcript next to it in ~/Music/Myna Recordings. Make the agent in ElevenLabs with PCM 16000 Hz audio in and out. While it talks, the other person's voice goes to ElevenLabs.")
                    .foregroundStyle(.secondary)
            }

            Section {
                Toggle("Away: the AI answers calls", isOn: $calls.away)
                Picker("Answer after", selection: $calls.awaySeconds) {
                    Text("5 seconds").tag(5)
                    Text("10 seconds").tag(10)
                    Text("20 seconds").tag(20)
                    Text("30 seconds").tag(30)
                }
                .disabled(!calls.away)
            } header: {
                Text("Away")
            } footer: {
                Text("A call still ringing after this long is answered on the Mac and handed to the AI, so you can still pick up first. If the AI stops, Myna hangs up instead of opening your mic. Needs call audio set up and the Mac awake.")
                    .foregroundStyle(.secondary)
            }

            Section("First thing it says") {
                TextField("First message", text: $firstMessage, prompt: Text("The agent's own first message"), axis: .vertical)
                    .labelsHidden()
                    .lineLimit(2...4)
            }

            Section {
                TextField("Instructions", text: $prompt, prompt: Text("The agent's own instructions"), axis: .vertical)
                    .labelsHidden()
                    .lineLimit(5...12)
            } header: {
                Text("How it behaves")
            } footer: {
                Text("Used for each call in place of what's set in ElevenLabs; leave one empty to keep the agent's own. The agent has to allow overriding its first message and system prompt (its Security tab in ElevenLabs).")
                    .foregroundStyle(.secondary)
            }

            Section {
                TextField("Knowledge", text: $knowledge, prompt: Text("Your hours, address, who may call, what to say about your work…"), axis: .vertical)
                    .labelsHidden()
                    .lineLimit(4...12)
            } header: {
                Text("What it knows")
            } footer: {
                Text("Given to the AI at the start of each call, along with who's calling. It can also take a message (you get a notification), add a reminder to your calendar, and hang up when the call is done.")
                    .foregroundStyle(.secondary)
            }
        }
        .onAppear { AgentActions.askForCalendar() }
        .formStyle(.grouped)
        .frame(height: 640) // too long to show whole on a laptop screen, so it scrolls
    }
}

/// Provider, API key and agent ID for the AI that can take over a call. The key is saved to the Keychain once typing stops.
struct AgentFields: View {
    @AppStorage("agentProvider") private var providerName = AgentProvider.elevenLabs.rawValue
    @AppStorage("agentID") private var agentID = ""
    @State private var key = ""

    private var provider: AgentProvider { AgentProvider(rawValue: providerName) ?? .elevenLabs }

    var body: some View {
        Picker("Provider", selection: $providerName) {
            ForEach(AgentProvider.allCases) { Text($0.rawValue).tag($0.rawValue) }
        }
        .task(id: providerName) { key = provider.key }
        HStack {
            SecureField("API key", text: $key)
            Link("Get a key", destination: provider.keysPage)
        }
        .task(id: key) {
            guard key != provider.key else { return }
            try? await Task.sleep(for: .milliseconds(600))
            guard !Task.isCancelled else { return }
            provider.key = key
        }
        TextField("Agent ID", text: $agentID, prompt: Text("agent_…"))
    }
}

/// Call audio quality, delay buffer and echo cancelling, in Settings and in the dial pad's menu during a call.
struct CallTuning: View {
    @ObservedObject var calls: Calls

    var body: some View {
        Picker("Quality", selection: $calls.callBitrate) {
            Text("High · 16 kbit/s (default)").tag(16_000)
            Text("Medium · 12 kbit/s").tag(12_000)
            Text("Low · 8 kbit/s").tag(8_000)
        }
        Picker("Delay buffer", selection: $calls.callBuffer) {
            Text("Short · 40 ms").tag(40)
            Text("Normal · 80 ms (default)").tag(80)
            Text("Long · 160 ms").tag(160)
        }
        Toggle("Echo cancelling (default on; off suits headphones)", isOn: $calls.echoCancelling)
    }
}
