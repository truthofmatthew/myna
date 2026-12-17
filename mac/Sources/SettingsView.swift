import ServiceManagement
import SwiftUI

/// Myna's settings: how many texts to load, the Find Ads provider and key, call audio, and the menu's toggles.
struct SettingsView: View {
    @AppStorage(Texts.limitKey) private var limit = 0
    @ObservedObject private var calls = Calls.shared
    @State private var aiError: String?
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

            Section("Find Ads") {
                AIFields(error: $aiError)
                if let aiError {
                    Label(aiError, systemImage: "exclamationmark.triangle").foregroundStyle(.orange)
                }
            }

            Section {
                Toggle("Hear and speak calls on the Mac", isOn: $calls.macAudio)
                CallTuning(calls: calls).disabled(!calls.macAudio)
            } header: {
                Text("Calls")
            } footer: {
                Text("These change a call in progress too, so you can compare them while you talk; the dial pad has them during a call. Lower quality sends less over Bluetooth but sounds flatter. A shorter buffer answers quicker but breaks up more on a weak link.")
                    .foregroundStyle(.secondary)
            }

            Section("General") {
                Toggle("Speakerphone for calls from the Mac", isOn: $calls.speakerphone)
                Toggle("Open at login", isOn: $openAtLogin)
                    .onChange(of: openAtLogin) {
                        try? openAtLogin ? SMAppService.mainApp.register() : SMAppService.mainApp.unregister()
                        openAtLogin = SMAppService.mainApp.status == .enabled
                    }
            }
        }
        .formStyle(.grouped)
        .frame(width: 480)
        .fixedSize(horizontal: false, vertical: true)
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
