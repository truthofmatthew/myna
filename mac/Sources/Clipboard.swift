import AppKit

/// Shares the clipboard with the phone: text copied on the Mac goes to it, and text the phone sends lands here.
final class Clipboard {
    static let shared = Clipboard()
    static let syncKey = "clipboardSync"
    // The phone's clipboard has to fit in one Binder parcel.
    private static let maxChars = 200_000
    private let pasteboard = NSPasteboard.general
    private var count = 0
    private var timer: Timer?

    /// When macOS asks before Myna reads the clipboard, Settings says how to allow it.
    static var mayAsk: Bool {
        guard #available(macOS 15.4, *) else { return false }
        return [.ask, .alwaysDeny].contains(NSPasteboard.general.accessBehavior)
    }

    func start() {
        UserDefaults.standard.register(defaults: [Self.syncKey: true])
        count = pasteboard.changeCount
        // macOS has no "clipboard changed" event; changeCount is free to read and never prompts.
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in self?.check() }
    }

    private func check() {
        guard pasteboard.changeCount != count else { return }
        count = pasteboard.changeCount
        guard UserDefaults.standard.bool(forKey: Self.syncKey), Hub.shared.phoneName != nil,
              // Password managers mark what they copy as concealed.
              !(pasteboard.types ?? []).contains(.init("org.nspasteboard.ConcealedType")) else { return }
        if #available(macOS 15.4, *), pasteboard.accessBehavior == .alwaysDeny { return }
        guard let text = pasteboard.string(forType: .string), !text.isEmpty, text.count <= Self.maxChars else { return }
        _ = Hub.shared.sendToPhone(["t": "clip", "text": text])
    }

    func receive(_ m: [String: Any]) {
        guard UserDefaults.standard.bool(forKey: Self.syncKey), let text = m["text"] as? String else { return }
        pasteboard.clearContents()
        pasteboard.setString(text, forType: .string)
        count = pasteboard.changeCount  // ours, so check() doesn't send it back
    }
}
