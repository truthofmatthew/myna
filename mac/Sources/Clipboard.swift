import AppKit

/// Shares the clipboard with the phone: text and pictures copied on the Mac go to it, and what the phone sends lands here.
final class Clipboard {
    static let shared = Clipboard()
    static let syncKey = "clipboardSync"
    // A text clip has to fit in one Binder parcel on the phone.
    private static let maxChars = 200_000
    // An image goes as base64 in JSON, which has to fit a link frame (PhoneLink.maxFrame).
    private static let maxImage = 16 << 20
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
        timer?.tolerance = 0.5  // lets macOS wake the Mac once for several timers
    }

    private func check() {
        guard pasteboard.changeCount != count else { return }
        count = pasteboard.changeCount
        guard UserDefaults.standard.bool(forKey: Self.syncKey), Hub.shared.phoneName != nil,
              // Password managers mark what they copy as concealed.
              !(pasteboard.types ?? []).contains(.init("org.nspasteboard.ConcealedType")) else { return }
        if #available(macOS 15.4, *), pasteboard.accessBehavior == .alwaysDeny { return }
        if let text = pasteboard.string(forType: .string) {
            guard !text.isEmpty, text.count <= Self.maxChars else { return }
            _ = Hub.shared.sendToPhone(["t": "clip", "text": text])
        } else if !(pasteboard.types ?? []).contains(.fileURL), let png = imagePNG(), png.count <= Self.maxImage {
            // A copied file in Finder also carries its icon as an image: that one stays here.
            _ = Hub.shared.sendToPhone(["t": "clip", "image": png.base64EncodedString(), "mime": "image/png"])
        }
    }

    private func imagePNG() -> Data? {
        if let png = pasteboard.data(forType: .png) { return png }
        guard let tiff = pasteboard.data(forType: .tiff) else { return nil }
        return NSBitmapImageRep(data: tiff)?.representation(using: .png, properties: [:])
    }

    /// False if sync is off or the clip can't be read, so the phone can say so.
    func receive(_ m: [String: Any]) -> Bool {
        guard UserDefaults.standard.bool(forKey: Self.syncKey) else { return false }
        if let text = m["text"] as? String {
            pasteboard.clearContents()
            pasteboard.setString(text, forType: .string)
        } else if let base64 = m["image"] as? String, let data = Data(base64Encoded: base64), let image = NSImage(data: data) {
            pasteboard.clearContents()
            pasteboard.writeObjects([image])
        } else { return false }
        count = pasteboard.changeCount  // ours, so check() doesn't send it back
        return true
    }
}
