// Checks TextStore without the app or a phone:
//   swiftc -O mac/Sources/TextStore.swift mac/checks/main.swift -o /tmp/text-store-check && /tmp/text-store-check
import Foundation

func check(_ ok: Bool, _ what: String) { print(ok ? "ok    \(what)" : "FAIL  \(what)"); if !ok { failed = true } }
var failed = false
func time(_ what: String, _ f: () -> Void) { let s = Date(); f(); print(String(format: "%7.1f ms  %@", Date().timeIntervalSince(s) * 1000, what)) }

let dir = FileManager.default.temporaryDirectory.appendingPathComponent("myna-check-\(UUID().uuidString)")
try! FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
let file = dir.appendingPathComponent("texts.db"), key = Data(repeating: 1, count: 32)
func t(_ id: Int64, _ thread: Int64, _ date: Double, _ body: String, type: Int = 1, read: Bool = true, name: String? = nil) -> TextMessage {
    TextMessage(id: id, thread: thread, address: "+98912000\(thread)", name: name, body: body, date: Date(timeIntervalSince1970: date), type: type, read: read)
}

do {
    let s = TextStore(path: file, pairingKey: key)
    // Pages arrive newest first; an older page must not rename the conversation.
    s.add([t(12, 1, 30, "newest secretword", read: false, name: "Sara"), t(11, 1, 20, "mine", type: 2)])
    check(s.add([t(10, 1, 10, "oldest", read: false, name: "Old name"), t(13, 2, 25, "سلام")]) == [1, 2], "add reports the threads it touched")
    let one = s.conversations([1]).first!
    check(one.title == "Sara" && one.last.body == "newest secretword" && one.count == 3 && one.unread == 2 && one.answered, "a list row")
    check(s.conversations().count == 2 && !s.conversations([2])[0].answered, "all rows; never answered")
    check(s.messages(1, limit: 2).map(\.id) == [11, 12] && s.messages(2, limit: 9)[0].body == "سلام", "newest page, oldest first")
    check(s.firstUnread(1)?.id == 10 && s.firstUnread(1)?.newer == 3 && s.firstUnread(2) == nil, "first unread")
    check(s.markRead(s.ids(in: [1], unreadOnly: true)) == [1] && s.conversations([1])[0].unread == 0, "mark read")
    s.reconcile(onPhone: [10, 11, 12], unread: [12], names: ["+989120001": "Sara K."])
    check(s.conversations().map(\.id) == [1] && s.conversations()[0].unread == 1 && s.conversations()[0].title == "Sara K.", "reconcile: deleted, unread and renamed on the phone")
    s.reconcile(onPhone: [10, 11, 12], unread: [], names: nil)
    check(s.conversations()[0].title == "Sara K." && s.conversations()[0].unread == 0, "an older phone app sends no names: keep them")
    check(s.remove([12]) == [1] && s.conversations()[0].last.id == 11 && s.newestID == 11, "delete a text")
    s.complete = true
}
do {
    let s = TextStore(path: file, pairingKey: key)
    check(s.complete && s.conversations()[0].count == 2, "still there after a restart")
}
var raw = Data()
for f in try! FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) { raw += try! Data(contentsOf: f) }
check(["oldest", "Sara", "98912000", "secretword"].allSatisfy { raw.range(of: Data($0.utf8)) == nil }, "no text, name or number readable in the file")
check(TextStore(path: file, pairingKey: Data(repeating: 2, count: 32)).conversations().isEmpty, "another pairing starts empty")
try! Data("not a database, just junk that is long enough to be read as one".utf8).write(to: file)
check(TextStore(path: file, pairingKey: key).add([t(1, 1, 1, "x")]) == [1], "a damaged file is replaced")

let s = TextStore(path: dir.appendingPathComponent("big.db"), pairingKey: key)
let many: [TextMessage] = (0..<40_000).map { i in
    let thread: Int64 = i % 4 == 0 ? 1 : Int64(i % 1200 + 2)
    return t(Int64(i + 1), thread, Double(i), "Your code is 482910, text number \(i) with a usual length of about this", read: i % 50 != 0)
}
time("save 40,000 texts in pages of 1,000") { for p in stride(from: 39_000, through: 0, by: -1000) { s.add(Array(many[p..<p + 1000])) } }
time("read the whole list") { check(s.conversations().count == 901, "list") }
time("read one row") { _ = s.conversations([1]) }
time("open the 10,000-text conversation") { check(s.messages(1, limit: 100).count == 100, "page") }
time("one new text and its row") { _ = s.conversations(s.add([t(50_000, 1, 50_000, "new")])) }
time("reconnect: compare all 40,000") { s.reconcile(onPhone: Set(many.map { $0.id } + [50_000]), unread: [], names: nil) }
time("open the file again and read the list") { _ = TextStore(path: dir.appendingPathComponent("big.db"), pairingKey: key).conversations() }
try? FileManager.default.removeItem(at: dir)
exit(failed ? 1 : 0)
