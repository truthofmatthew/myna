import AppKit
import Observation
import SwiftUI
import UniformTypeIdentifiers
import UserNotifications

/// Changes only the phone's SMS app may make; applied together in one approval on the phone.
struct PhoneBatch: Codable, Equatable {
    var delete: Set<Int64> = []
    var read: Set<Int64> = []
    var block: Set<String> = []
    var unblock: Set<String> = []
    var isEmpty: Bool { delete.isEmpty && read.isEmpty && block.isEmpty && unblock.isEmpty }

    var summary: String {
        func n(_ count: Int, _ one: String, _ many: String) -> String? { count == 0 ? nil : "\(count) \(count == 1 ? one : many)" }
        return [n(delete.count, "text to delete", "texts to delete"), n(read.count, "text to mark read", "texts to mark read"),
                n(block.count, "number to block", "numbers to block"), n(unblock.count, "number to unblock", "numbers to unblock")]
            .compactMap { $0 }.joined(separator: ", ")
    }
}

/// The conversation on screen: its newest texts, and more as you scroll up.
struct OpenConversation {
    static let page = 100
    let id: Int64
    var messages: [TextMessage] = [] // oldest first
    var limit = page
    /// The oldest unread text when it was opened; the "New messages" line goes above it.
    var firstUnread: Int64?
}

/// The phone's texts on the Mac. The texts live in a TextStore; here are only the list rows and the open conversation, and
/// a change reads again just the conversations it touched. The phone is the source of truth and re-syncs on every connect;
/// the block list and pending changes are saved, since the phone only reports its block list after a batch.
@Observable
final class Texts: NSObject, UNUserNotificationCenterDelegate {
    static let shared = Texts()

    private(set) var conversations: [Conversation] = []
    private(set) var open: OpenConversation?
    private(set) var blocked: [String] = []
    private(set) var pending = PhoneBatch()
    private(set) var waitingForPhone = false
    private(set) var problem: String?
    /// Texts the phone has sent so far in this sync, and how many it will send. Equal once loading is done.
    private(set) var loaded = 0
    private(set) var toLoad = 0
    var isLoading: Bool { loaded < toLoad }
    /// Conversation ids selected in the list (⌘-click, ⇧-click or ⌘A for several).
    var selection: Set<Int64> = [] { didSet { if selection != oldValue { openSelected() } } }
    /// Unsent text per conversation (MessagesView.newMessage for a new one), kept while Myna runs.
    @ObservationIgnored var drafts: [Int64: String] = [:]
    @ObservationIgnored private var rows: [Int64: Conversation] = [:] // every conversation, blocked ones too
    @ObservationIgnored private var keys: [String: String] = [:]      // key(address), worked out once per address
    @ObservationIgnored private var synced = false
    @ObservationIgnored private let defaults = Demo.on ? Demo.store : UserDefaults.standard
    /// The store is only touched on this queue, which also keeps the phone's messages in order.
    @ObservationIgnored private let queue = DispatchQueue(label: "myna.texts", qos: .userInitiated)
    @ObservationIgnored private var store = TextStore(path: nil, pairingKey: Data())

    override init() {
        super.init()
        blocked = defaults.stringArray(forKey: "blocked") ?? []
        if let d = defaults.data(forKey: "pendingBatch"), let b = try? JSONDecoder().decode(PhoneBatch.self, from: d) { pending = b }
        if !Demo.on { openStore() }
    }

    /// Opens the saved texts; again after a new pairing key, which starts them empty.
    func openStore() {
        guard let key = Pairing.key() else { return }
        edit { _ in
            var folder = URL.applicationSupportDirectory.appending(path: "Myna", directoryHint: .isDirectory)
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
            var noBackup = URLResourceValues()
            noBackup.isExcludedFromBackup = true // the phone has it all, and a deleted text shouldn't live on in a backup
            try? folder.setResourceValues(noBackup)
            self.store = TextStore(path: folder.appending(path: "texts.db"), pairingKey: key)
            return (nil, ())
        }
    }

    /// Changes the store in the background, then shows the result: only the threads `change` returns are read again
    /// (nil for all of them).
    private func edit<T>(_ change: @escaping (TextStore) -> (Set<Int64>?, T), then: @escaping (T) -> Void = { _ in }) {
        queue.async { [self] in
            let (touched, result) = change(store)
            let fresh = store.conversations(touched)
            DispatchQueue.main.async { [self] in
                if let touched { touched.forEach { rows[$0] = nil } } else { rows = [:] }
                for c in fresh { rows[c.id] = c }
                show()
                if let id = open?.id { if touched?.contains(id) ?? true { reloadOpen() } }
                else if selection.count == 1 { openSelected() }  // picked from a notification before it was loaded
                then(result)
            }
        }
    }

    /// The list, newest first. Blocked senders stay out of it; they're in Blocked Numbers.
    private func show() {
        let hidden = Set(blocked.map(key))
        conversations = rows.values.filter { !hidden.contains(cachedKey($0.address)) }.sorted { ($0.last.date, $0.last.id) > ($1.last.date, $1.last.id) }
    }

    private func cachedKey(_ address: String) -> String {
        if let k = keys[address] { return k }
        let k = key(address)
        keys[address] = k
        return k
    }

    // MARK: The open conversation

    /// Opening one conversation reads it; selecting several for bulk actions doesn't.
    private func openSelected() {
        guard selection.count == 1, let id = selection.first, let c = rows[id] else { return open = nil }
        let unread = queue.sync { store.firstUnread(id) }
        open = OpenConversation(id: id, limit: max(OpenConversation.page, (unread?.newer ?? 0) + 20), firstUnread: unread?.id)
        reloadOpen()
        markRead(c)
    }

    private func reloadOpen() {
        guard let o = open else { return }
        if rows[o.id] == nil { return open = nil }
        open?.messages = queue.sync { store.messages(o.id, limit: o.limit) }
    }

    func loadOlder() {
        open?.limit += OpenConversation.page
        reloadOpen()
    }

    func setUp() {
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        let reply = UNTextInputNotificationAction(identifier: "reply", title: "Reply", options: [],
                                                  textInputButtonTitle: "Send", textInputPlaceholder: "Text message")
        let read = UNNotificationAction(identifier: "read", title: "Mark as Read")
        let delete = UNNotificationAction(identifier: "delete", title: "Delete", options: [.destructive])
        // Texts with a verification code get their own category: notification buttons are fixed per category.
        let copy = UNNotificationAction(identifier: "copy", title: "Copy Code")
        center.setNotificationCategories([UNNotificationCategory(identifier: "text", actions: [reply, read, delete], intentIdentifiers: []),
                                          UNNotificationCategory(identifier: "text-code", actions: [copy, reply, read], intentIdentifiers: []), Calls.category])
        center.requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }

    // MARK: From the phone

    /// Phone → Mac messages whose type starts with "sms.". Main thread.
    func receive(_ m: [String: Any]) {
        switch m["t"] as? String {
        case "sms.list", "sms.more":
            // Pages of a sync, newest first: no notifications. The list shows after the first page and after the last;
            // redrawing it for each of 40 pages made the window stutter.
            let first = m["t"] as? String == "sms.list"
            let done = m["done"] as? Bool ?? true
            let pending = pending
            edit({ store in
                if first { store.removeAll() }
                let fresh = Self.parse(m["messages"], pending)
                store.add(fresh)
                if done { store.complete = true }
                return (first || done ? nil : [], fresh.count)
            }, then: { [self] count in
                loaded = (first ? 0 : loaded) + count
                toLoad = done ? loaded : max(m["total"] as? Int ?? 0, loaded)
                synced = true
                if first { problem = nil }
            })
        case "sms.state":
            // A reconnect: drop texts deleted on the phone (or now past the limit) and take its read marks and contact
            // names. The newer texts follow as sms.more pages.
            let pending = pending
            edit({ store in
                if m["new"] as? Int ?? 0 > 0 { store.complete = false }  // until they're in; a load cut short starts over
                store.reconcile(onPhone: Set(Self.ids(m["ids"])), unread: Set(Self.ids(m["unread"])).subtracting(pending.read),
                                names: m["names"] as? [String: String])
                return (nil, ())
            }, then: { [self] in
                loaded = 0
                toLoad = m["new"] as? Int ?? 0
                problem = nil
            })
        case "sms.new":
            let pending = pending
            edit({ store in
                let fresh = Self.parse(m["messages"], pending)
                return (store.add(fresh), fresh)
            }, then: { [self] fresh in
                if synced { fresh.filter { !$0.mine && !isBlocked($0.address) }.forEach(notify) }
            })
        case "sms.sent":
            if m["ok"] as? Bool == false { problem = "A text didn't send. Check the phone's signal and try again." }
        case "sms.read.done":
            // No Samsung notification to press (it was already gone): mark read with the next batch instead.
            if m["ok"] as? Bool == false { update { $0.read.formUnion(Self.ids(m["ids"])) } }
        case "sms.batch.done":
            blocked = (m["blocked"] as? [String] ?? []).sorted()
            defaults.set(blocked, forKey: "blocked")
            update { $0 = PhoneBatch() }
            waitingForPhone = false
            edit { store in (store.remove(Self.ids(m["deleted"])), ()) }
        case "sms.stopped":
            edit({ _ in (nil, ()) }, then: { [self] in toLoad = loaded })  // after the pages still on their way in
        case "sms.error":
            problem = m["error"] as? String
        default: break
        }
    }

    // MARK: Actions

    /// Demo only: a load part way through, for the screenshot.
    func demoLoading() { loaded = 12_000; toLoad = 40_708 }

    /// How many of the newest texts to load, set in Settings; 0 loads them all.
    static let limitKey = "textsToLoad"

    /// Asks the phone for its texts: everything the first time, then only what changed since the newest one here.
    func syncWithPhone(full: Bool = false) {
        queue.async { [self] in
            let since = full || !store.complete ? 0 : store.newestID
            DispatchQueue.main.async {
                _ = Hub.shared.sendToPhone(["t": "sms.sync", "limit": UserDefaults.standard.integer(forKey: Self.limitKey), "since": since])
            }
        }
    }

    func send(to address: String, body: String) {
        let body = body.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !address.isEmpty, !body.isEmpty else { return }
        if !Hub.shared.sendToPhone(["t": "sms.send", "to": address, "body": body, "ref": UUID().uuidString]) {
            problem = "Your phone isn't connected, so the text wasn't sent."
        }
    }

    func markRead(_ c: Conversation) {
        guard c.unread > 0 else { return }
        edit({ store in
            let unread = store.ids(in: [c.id], unreadOnly: true)
            return (store.markRead(unread), unread)
        }, then: { [self] unread in
            guard !unread.isEmpty else { return }
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: unread.map { "text-\($0)" })
            if !Demo.on, !Hub.shared.sendToPhone(["t": "sms.read", "address": c.address, "name": c.title, "ids": unread]) {
                update { $0.read.formUnion(unread) }
            }
        })
    }

    /// Hidden on the Mac now; deleted on the phone with the next batch.
    func delete(_ ids: [Int64]) { delete { _ in ids } }
    func delete(_ conversations: [Conversation]) { delete { $0.ids(in: Set(conversations.map(\.id))) } }

    private func delete(_ find: @escaping (TextStore) -> [Int64]) {
        edit({ store in
            let ids = find(store)
            return (store.remove(ids), ids)
        }, then: { [self] ids in
            update { $0.delete.formUnion(ids); $0.read.subtract(ids) }
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: ids.map { "text-\($0)" })
        })
    }

    func block(_ addresses: [String]) {
        let fresh = addresses.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty && !isBlocked($0) }
        guard !fresh.isEmpty else { return }
        blocked = (blocked + fresh).sorted()
        defaults.set(blocked, forKey: "blocked")
        update { $0.block.formUnion(fresh); $0.unblock.subtract(fresh) }
        show()
    }

    func unblock(_ address: String) {
        blocked.removeAll { $0 == address }
        defaults.set(blocked, forKey: "blocked")
        update { if $0.block.remove(address) == nil { $0.unblock.insert(address) } }
        show()
    }

    /// Sends the batch; the phone asks you to approve it, since only its SMS app may change texts.
    func applyOnPhone() {
        guard !pending.isEmpty else { return }
        let message: [String: Any] = ["t": "sms.batch", "id": UUID().uuidString,
                                      "delete": Array(pending.delete), "read": Array(pending.read),
                                      "block": Array(pending.block), "unblock": Array(pending.unblock)]
        if Hub.shared.sendToPhone(message) { waitingForPhone = true }
        else { problem = "Your phone isn't connected. The changes are kept until it is." }
    }

    func exportBlocked() {
        let panel = NSSavePanel()
        panel.nameFieldStringValue = "Blocked numbers.csv"
        panel.allowedContentTypes = [.commaSeparatedText]
        guard panel.runModal() == .OK, let url = panel.url else { return }
        let names = Dictionary(conversations.map { (key($0.address), $0.title) }, uniquingKeysWith: { a, _ in a })
        let rows = blocked.map { n in [n, names[key(n)].flatMap { $0 == n ? nil : $0 } ?? ""].map(csv).joined(separator: ",") }
        do { try (["number,name"] + rows).joined(separator: "\n").appending("\n").write(to: url, atomically: true, encoding: .utf8) }
        catch { problem = "Couldn't save the file: \(error.localizedDescription)" }
    }

    func dismissProblem() { problem = nil }

    /// Senders worth asking the AI about: they texted you, you never wrote back, and they aren't blocked yet.
    func adCandidates() -> [(address: String, title: String, samples: [String])] {
        let never = conversations.filter { !$0.answered }
        return queue.sync { never.map { c in (c.address, c.title, store.messages(c.id, limit: 3).reversed().map(\.body)) } }
    }

    // MARK: Helpers

    /// Phone numbers match on their last 10 digits (+98912… and 0912… are the same); sender names match as text.
    func key(_ address: String) -> String {
        let digits = address.filter(\.isNumber)
        return digits.count >= 7 && digits.count >= address.filter { !$0.isWhitespace }.count - 1
            ? String(digits.suffix(10)) : address.lowercased().trimmingCharacters(in: .whitespaces)
    }

    func isBlocked(_ address: String) -> Bool { let k = key(address); return blocked.contains { key($0) == k } }

    private func csv(_ s: String) -> String { s.contains(where: { ",\"\n".contains($0) }) ? "\"\(s.replacingOccurrences(of: "\"", with: "\"\""))\"" : s }

    private static func ids(_ any: Any?) -> [Int64] { (any as? [NSNumber] ?? []).map(\.int64Value) }

    private func update(_ change: (inout PhoneBatch) -> Void) {
        change(&pending)
        if let d = try? JSONEncoder().encode(pending) { defaults.set(d, forKey: "pendingBatch") }
    }

    /// The texts in a message from the phone, without those you deleted here and with the read marks it hasn't heard of.
    private static func parse(_ list: Any?, _ pending: PhoneBatch) -> [TextMessage] {
        (list as? [[String: Any]] ?? []).compactMap(TextMessage.init)
            .filter { !pending.delete.contains($0.id) }
            .map { t in var t = t; if pending.read.contains(t.id) { t.read = true }; return t }
    }

    // MARK: Notifications

    private func notify(_ t: TextMessage) {
        let content = UNMutableNotificationContent()
        content.title = t.name ?? t.address
        if t.name != nil { content.subtitle = t.address }
        content.body = t.body
        content.sound = .default
        let code = t.body.codes.first
        content.categoryIdentifier = code == nil ? "text" : "text-code"
        content.threadIdentifier = String(t.thread)
        content.userInfo = ["id": t.id, "thread": t.thread, "code": code ?? ""]
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "text-\(t.id)", content: content, trigger: nil))
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let info = response.notification.request.content.userInfo
        let id = (info["id"] as? NSNumber)?.int64Value ?? -1
        let thread = (info["thread"] as? NSNumber)?.int64Value
        if response.notification.request.content.categoryIdentifier == "call" {
            await MainActor.run {
                switch response.actionIdentifier {
                case "answer": Calls.shared.answer()
                case "decline": Calls.shared.end()
                default: break
                }
            }
            return
        }
        await MainActor.run {
            let c = conversations.first { $0.id == thread }
            switch response.actionIdentifier {
            case "reply":
                if let c, let reply = response as? UNTextInputNotificationResponse {
                    send(to: c.address, body: reply.userText)
                    markRead(c)
                }
            case "read": if let c { markRead(c) }
            case "copy":
                if let code = info["code"] as? String, !code.isEmpty {
                    NSPasteboard.general.clearContents()
                    NSPasteboard.general.setString(code, forType: .string)
                }
            case "delete": delete([id])
            default:
                selection = thread.map { [$0] } ?? []
                MessagesWindow.show()
            }
        }
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .sound]
    }
}

/// Opens the SwiftUI Messages window from outside a view (notifications). An AppKit-made window
/// let the list scroll under the see-through toolbar with no blur, so the window comes from a Window scene.
/// The dial pad doubles as the call window: status, Hang Up and the keypad.
enum DialPadWindow {
    /// Set by the menu bar icon, like MessagesWindow.open.
    static var open: (() -> Void)?

    static func show() {
        open?()
        NSApp.activate()
    }
}

enum MessagesWindow {
    /// Set by the menu bar icon, which is always on screen and can reach SwiftUI's openWindow.
    static var open: (() -> Void)?

    static func show() {
        open?()
        NSApp.activate()
    }
}
