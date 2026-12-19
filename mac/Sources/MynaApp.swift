import ServiceManagement
import SwiftUI

@main
struct MynaApp: App {
    @NSApplicationDelegateAdaptor private var delegate: AppDelegate
    @StateObject private var hub = Hub.shared

    init() {
        if Demo.on {
            Texts.shared.receive(["t": "sms.list", "messages": Demo.texts()])
            if Demo.scene == "loading" { Texts.shared.demoLoading() }
            return
        }
        Texts.shared.setUp()
        Hub.shared.start()
        Clipboard.shared.start()
        Bluetooth.shared.start()
    }

    var body: some Scene {
        MenuBarExtra {
            MenuContent(hub: hub)
        } label: {
            MenuIcon(connected: hub.phoneName != nil || Demo.on)
        }
        Window("Messages", id: "messages") {
            MessagesView(texts: .shared)
        }
        .defaultSize(width: 860, height: 600)
        Window("About Myna", id: "about") {
            AboutView()
        }
        .windowResizability(.contentSize)
        .windowStyle(.hiddenTitleBar)
        Window("Myna Settings", id: "settings") {
            SettingsView()
        }
        .windowResizability(.contentSize)
        Window("Dial Pad", id: "dialpad") {
            DialPadView()
        }
        .windowResizability(.contentSize)
        Window("Pair Phone", id: "pair") {
            PairView()
        }
        .windowResizability(.contentSize)
    }
}

final class AppDelegate: NSObject, NSApplicationDelegate {
    /// The menu bar can hide Myna's icon (behind the notch, or when it's full), so opening
    /// Myna again from Spotlight or Finder brings up Messages instead of doing nothing.
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows: Bool) -> Bool {
        if !hasVisibleWindows { MessagesWindow.show() }
        return true
    }
}

private struct MenuIcon: View {
    let connected: Bool
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        Image(systemName: connected ? "bird.fill" : "bird")
            .accessibilityLabel("Myna")
            .onAppear {
                MessagesWindow.open = { openWindow(id: "messages") }
                DialPadWindow.open = { openWindow(id: "dialpad") }
                if Demo.on {
                    Texts.shared.selection = [Demo.scene == "codes" ? 4 : 1]
                    openWindow(id: ["about": "about", "pair": "pair", "settings": "settings"][Demo.scene] ?? "messages")
                    NSApp.activate()
                }
            }
    }
}

private struct MenuContent: View {
    @ObservedObject var hub: Hub
    @ObservedObject var calls = Calls.shared
    @ObservedObject var texts = Texts.shared
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        if let name = hub.phoneName {
            Text("Connected to \(name)")
            if texts.isLoading { Text("Loading texts: \(texts.loaded * 100 / max(texts.toLoad, 1))%") }
            if hub.cameraInUse { Text("Camera in use") }
            if hub.micInUse { Text("Mic in use") }
        } else {
            Text("Phone not connected")
        }
        if let problem = hub.problem { Text(problem) }
        switch calls.state {
        case .ringing:
            Divider()
            Text("Incoming call: \(calls.who)")
            Button("Answer") { calls.answer() }
            Button("Decline") { calls.end() }
        case .dialing, .active:
            Divider()
            Text(calls.state == .dialing ? "Calling \(calls.who)…" : "On a call with \(calls.who)")
            Button("Hang Up") { calls.end() }
        case .idle: EmptyView()
        }
        if let problem = calls.problem { Text(problem) }
        if calls.audioReady {
            Toggle("Call Audio on Mac", isOn: Binding(get: { calls.macAudio }, set: { calls.macAudio = $0 }))
        } else {
            Button("Set Up Call Audio…") { setUpCallAudio() }
        }
        Toggle("Speakerphone for Calls from Mac", isOn: Binding(get: { calls.speakerphone }, set: { calls.speakerphone = $0 }))
        Toggle("Away: AI Answers Calls", isOn: Binding(get: { calls.away }, set: { calls.away = $0 }))
        Divider()
        Button("Messages…") { MessagesWindow.show() }
            .keyboardShortcut("m")
        Button("Dial Pad…") { DialPadWindow.show() }
        .keyboardShortcut("d")
        Button("Pair Phone…") {
            openWindow(id: "pair")
            NSApp.activate()
        }
        Toggle("Open at Login", isOn: Binding(
            get: { SMAppService.mainApp.status == .enabled },
            set: { on in try? on ? SMAppService.mainApp.register() : SMAppService.mainApp.unregister() }))
        Button("Settings…") {
            openWindow(id: "settings")
            NSApp.activate()
        }
        .keyboardShortcut(",")
        Divider()
        Button("About Myna") {
            openWindow(id: "about")
            NSApp.activate()
        }
        Button("Quit Myna") { NSApp.terminate(nil) }.keyboardShortcut("q")
    }
}

/// Runs adb in the background and shows what happened.
private func setUpCallAudio() {
    DispatchQueue.global(qos: .userInitiated).async {
        let result = CallAudio.setUpPhone()
        DispatchQueue.main.async {
            let alert = NSAlert()
            alert.messageText = "Call Audio"
            alert.informativeText = result
            NSApp.activate()
            alert.runModal()
        }
    }
}

private struct PairView: View {
    @State private var link = Pairing.link(key: Demo.on ? Demo.pairingKey : Pairing.key() ?? Pairing.newKey())
    @ObservedObject private var hub = Hub.shared
    /// The phone that connected while this window showed the code: pairing worked.
    @State private var paired: String?
    @Environment(\.dismissWindow) private var dismissWindow

    var body: some View {
        VStack(spacing: 16) {
            if let paired {
                Image(systemName: "checkmark.circle.fill")
                    .font(.system(size: 64))
                    .foregroundStyle(.green)
                    .accessibilityHidden(true)
                Text("Paired with \(paired)")
                    .font(.title2.weight(.semibold))
                Text("Your phone's texts, calls and camera now reach this Mac. It reconnects by itself whenever both are on the same Wi-Fi.")
                    .multilineTextAlignment(.center)
                    .foregroundStyle(.secondary)
                    .frame(width: 300)
                    .fixedSize(horizontal: false, vertical: true)
                Button("Done") { dismissWindow(id: "pair") }
                    .buttonStyle(.borderedProminent)
                    .keyboardShortcut(.defaultAction)
            } else {
                Text("Scan with your phone's camera")
                    .font(.title2.weight(.semibold))
                if let image = Pairing.qrImage(link) {
                    Image(nsImage: image)
                        .interpolation(.none)
                        .resizable()
                        .frame(width: 240, height: 240)
                        .accessibilityLabel("Pairing code")
                }
                Text("Install Myna on your Android phone first. The camera opens Myna, and the phone connects over your Wi-Fi.")
                    .multilineTextAlignment(.center)
                    .foregroundStyle(.secondary)
                    .frame(width: 300)
                    .fixedSize(horizontal: false, vertical: true)
                Button("Make a new code") { if !Demo.on { link = Pairing.link(key: Pairing.newKey()) } }
                    .help("The phone paired with the old code stops connecting.")
            }
        }
        .padding(28)
        .animation(.default, value: paired)
        // A phone connecting while the code is on screen is the one that just scanned it.
        .onChange(of: hub.phoneName) { old, new in if old == nil, let new { paired = new } }
        .onAppear { paired = nil }
    }
}
