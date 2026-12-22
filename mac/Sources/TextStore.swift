import CryptoKit
import Foundation
import SQLite3

struct TextMessage: Identifiable, Hashable {
    let id: Int64
    let thread: Int64
    let address: String
    let name: String?
    let body: String
    let date: Date
    let type: Int // Android's: 1 received, 2 sent, 4 sending, 5 failed, 6 queued
    var read: Bool
    var mine: Bool { type != 1 }
    var failed: Bool { type == 5 }
}

extension TextMessage {
    init?(_ m: [String: Any]) {
        guard let id = (m["id"] as? NSNumber)?.int64Value, let thread = (m["thread"] as? NSNumber)?.int64Value,
              let address = m["address"] as? String, let date = (m["date"] as? NSNumber)?.doubleValue else { return nil }
        self.init(id: id, thread: thread, address: address, name: m["name"] as? String, body: m["body"] as? String ?? "",
                  date: Date(timeIntervalSince1970: date / 1000), type: (m["type"] as? NSNumber)?.intValue ?? 1, read: m["read"] as? Bool ?? true)
    }
}

/// One row of the list. The texts themselves stay in the store until a conversation is opened.
struct Conversation: Identifiable, Equatable {
    let id: Int64
    let address: String
    let name: String?
    let last: TextMessage
    let count: Int
    let unread: Int
    let answered: Bool // you wrote in it at least once
    var title: String { name ?? address }
}

/// The phone's texts in a database on this Mac, so Messages opens with everything already there. What people wrote, their
/// numbers and their names are encrypted with a key made from the pairing key in the Keychain; pair another phone and the
/// old texts can't be read any more, so the store starts empty. Not thread-safe: Texts uses it from one queue.
final class TextStore {
    private var db: OpaquePointer?
    private var statements: [String: OpaquePointer] = [:]
    private let key: SymmetricKey

    /// `path` nil keeps the texts in memory (the demo, or no pairing yet).
    init(path: URL?, pairingKey: Data) {
        key = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: pairingKey), info: Data("myna1 texts on this mac".utf8), outputByteCount: 32)
        if open(path) { return }
        // Damaged, or from another pairing: the phone has it all, so start over.
        close()
        if let path { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path.path + end) } }
        if !open(path) { close(); _ = open(nil) }
    }

    deinit { close() }

    private func open(_ path: URL?) -> Bool {
        guard sqlite3_open(path?.path ?? ":memory:", &db) == SQLITE_OK,
              // secure_delete: a deleted text is overwritten, not left in a free page.
              sqlite3_exec(db, """
                PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL; PRAGMA secure_delete = ON;
                CREATE TABLE IF NOT EXISTS text (id INTEGER PRIMARY KEY, thread INTEGER NOT NULL, date REAL NOT NULL, type INTEGER NOT NULL, read INTEGER NOT NULL, body BLOB NOT NULL);
                CREATE INDEX IF NOT EXISTS text_thread ON text (thread, date);
                CREATE TABLE IF NOT EXISTS thread (id INTEGER PRIMARY KEY, who BLOB NOT NULL);
                CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value BLOB NOT NULL);
                """, nil, nil, nil) == SQLITE_OK else { return false }
        if let check = value("check") { return unseal(check) == Data("myna".utf8) }
        setValue("check", seal(Data("myna".utf8)))
        return true
    }

    private func close() {
        statements.values.forEach { sqlite3_finalize($0) }
        statements = [:]
        sqlite3_close(db)
        db = nil
    }

    // MARK: Reading

    /// A load finished once; from then on the phone only sends what changed.
    var complete: Bool {
        get { value("complete") != nil }
        set { if newValue { setValue("complete", Data([1])) } else { run("DELETE FROM meta WHERE key = 'complete'") } }
    }

    var newestID: Int64 {
        var id: Int64 = 0
        run("SELECT max(id) FROM text") { id = $0.int(0) }
        return id
    }

    /// The list rows for these threads, or for all of them. A thread whose texts are gone has none.
    func conversations(_ threads: Set<Int64>? = nil) -> [Conversation] {
        var out: [Conversation] = []
        // With a single max() SQLite takes the other columns from the row that has it: the newest text.
        run("""
            SELECT t.thread, count(*), sum(t.type = 1 AND t.read = 0), sum(t.type <> 1), t.id, max(t.date), t.type, t.read, t.body, w.who
            FROM text t LEFT JOIN thread w ON w.id = t.thread \(threads == nil ? "" : "WHERE t.thread IN (SELECT value FROM json_each(?))") GROUP BY t.thread
            """, threads.map { [Self.json($0)] } ?? []) { r in
            let who = self.who(r.data(9))
            let last = TextMessage(id: r.int(4), thread: r.int(0), address: who.address, name: who.name, body: self.text(r.data(8)),
                                   date: Date(timeIntervalSince1970: r.double(5)), type: Int(r.int(6)), read: r.int(7) != 0)
            out.append(Conversation(id: r.int(0), address: who.address, name: who.name, last: last,
                                    count: Int(r.int(1)), unread: Int(r.int(2)), answered: r.int(3) > 0))
        }
        return out
    }

    /// The newest `limit` texts of a conversation, oldest first.
    func messages(_ thread: Int64, limit: Int) -> [TextMessage] {
        var who = (address: "", name: String?.none)
        run("SELECT who FROM thread WHERE id = ?", [thread]) { who = self.who($0.data(0)) }
        var out: [TextMessage] = []
        run("SELECT id, date, type, read, body FROM text WHERE thread = ? ORDER BY date DESC, id DESC LIMIT ?", [thread, limit]) { r in
            out.append(TextMessage(id: r.int(0), thread: thread, address: who.address, name: who.name, body: self.text(r.data(4)),
                                   date: Date(timeIntervalSince1970: r.double(1)), type: Int(r.int(2)), read: r.int(3) != 0))
        }
        return out.reversed()
    }

    /// The oldest unread text of a conversation, and how many texts there are from it on.
    func firstUnread(_ thread: Int64) -> (id: Int64, newer: Int)? {
        var first: (id: Int64, date: Double)?
        run("SELECT id, date FROM text WHERE thread = ? AND type = 1 AND read = 0 ORDER BY date, id LIMIT 1", [thread]) { first = ($0.int(0), $0.double(1)) }
        guard let first else { return nil }
        var newer = 0
        run("SELECT count(*) FROM text WHERE thread = ? AND date >= ?", [thread, first.date]) { newer = Int($0.int(0)) }
        return (first.id, newer)
    }

    func ids(in threads: Set<Int64>, unreadOnly: Bool = false) -> [Int64] {
        var out: [Int64] = []
        run("SELECT id FROM text WHERE thread IN (SELECT value FROM json_each(?))\(unreadOnly ? " AND type = 1 AND read = 0" : "")", [Self.json(threads)]) { out.append($0.int(0)) }
        return out
    }

    // MARK: Changing. Each returns the threads it touched.

    func removeAll() { run("DELETE FROM text"); run("DELETE FROM thread"); complete = false }

    @discardableResult
    func add(_ texts: [TextMessage]) -> Set<Int64> {
        transaction {
            for (thread, group) in Dictionary(grouping: texts, by: \.thread) {
                // Pages of a load run backwards in time: only a newer text may rename a conversation.
                let newest = group.max { $0.date < $1.date }!
                var known = -Double.infinity
                run("SELECT max(date) FROM text WHERE thread = ? HAVING count(*) > 0", [thread]) { known = $0.double(0) }
                if newest.date.timeIntervalSince1970 >= known { setWho(thread, newest.address, newest.name) }
            }
            for t in texts {
                run("INSERT OR REPLACE INTO text (id, thread, date, type, read, body) VALUES (?, ?, ?, ?, ?, ?)",
                    [t.id, t.thread, t.date.timeIntervalSince1970, t.type, t.read ? 1 : 0, seal(Data(t.body.utf8))])
            }
        }
        return Set(texts.map(\.thread))
    }

    @discardableResult
    func remove(_ ids: some Collection<Int64>) -> Set<Int64> {
        let touched = threads(of: ids)
        transaction {
            run("DELETE FROM text WHERE id IN (SELECT value FROM json_each(?))", [Self.json(ids)])
            run("DELETE FROM thread WHERE id NOT IN (SELECT thread FROM text)")
        }
        return touched
    }

    @discardableResult
    func markRead(_ ids: some Collection<Int64>) -> Set<Int64> {
        run("UPDATE text SET read = 1 WHERE id IN (SELECT value FROM json_each(?))", [Self.json(ids)])
        return threads(of: ids)
    }

    /// Matches what a reconnecting phone reports: drops texts it no longer has, takes its read marks and contact names
    /// (address → name; nil from an older phone app, which doesn't send them).
    func reconcile(onPhone: Set<Int64>, unread: Set<Int64>, names: [String: String]?) {
        var gone: [Int64] = [], nowRead: [Int64] = [], nowUnread: [Int64] = []
        run("SELECT id, type, read FROM text") { r in
            let id = r.int(0)
            if !onPhone.contains(id) { gone.append(id) }
            else if r.int(1) == 1, unread.contains(id) == (r.int(2) != 0) { if unread.contains(id) { nowUnread.append(id) } else { nowRead.append(id) } }
        }
        if !gone.isEmpty { remove(gone) }
        transaction {
            run("UPDATE text SET read = 1 WHERE id IN (SELECT value FROM json_each(?))", [Self.json(nowRead)])
            run("UPDATE text SET read = 0 WHERE id IN (SELECT value FROM json_each(?))", [Self.json(nowUnread)])
            guard let names else { return }
            var renamed: [(Int64, String, String?)] = []
            run("SELECT id, who FROM thread") { r in
                let who = self.who(r.data(1))
                if names[who.address] != who.name { renamed.append((r.int(0), who.address, names[who.address])) }
            }
            for (id, address, name) in renamed { setWho(id, address, name) }
        }
    }

    private func threads(of ids: some Collection<Int64>) -> Set<Int64> {
        var out: Set<Int64> = []
        run("SELECT DISTINCT thread FROM text WHERE id IN (SELECT value FROM json_each(?))", [Self.json(ids)]) { out.insert($0.int(0)) }
        return out
    }

    private func setWho(_ thread: Int64, _ address: String, _ name: String?) {
        run("INSERT OR REPLACE INTO thread (id, who) VALUES (?, ?)", [thread, seal(try! JSONEncoder().encode([address] + (name.map { [$0] } ?? [])))])
    }

    private func who(_ sealed: Data) -> (address: String, name: String?) {
        let parts = unseal(sealed).flatMap { try? JSONDecoder().decode([String].self, from: $0) } ?? []
        return (parts.first ?? "", parts.count > 1 ? parts[1] : nil)
    }

    // MARK: Encryption

    private func seal(_ data: Data) -> Data { try! AES.GCM.seal(data, using: key).combined! }
    private func unseal(_ data: Data) -> Data? { (try? AES.GCM.SealedBox(combined: data)).flatMap { try? AES.GCM.open($0, using: key) } }
    private func text(_ sealed: Data) -> String { unseal(sealed).map { String(decoding: $0, as: UTF8.self) } ?? "" }

    // MARK: SQLite

    private struct Row {
        let s: OpaquePointer
        func int(_ i: Int32) -> Int64 { sqlite3_column_int64(s, i) }
        func double(_ i: Int32) -> Double { sqlite3_column_double(s, i) }
        func data(_ i: Int32) -> Data { sqlite3_column_blob(s, i).map { Data(bytes: $0, count: Int(sqlite3_column_bytes(s, i))) } ?? Data() }
    }

    private static func json(_ ids: some Collection<Int64>) -> String { "[" + ids.map(String.init).joined(separator: ",") + "]" }

    private func value(_ key: String) -> Data? {
        var out: Data?
        run("SELECT value FROM meta WHERE key = ?", [key]) { out = $0.data(0) }
        return out
    }
    private func setValue(_ key: String, _ value: Data) { run("INSERT OR REPLACE INTO meta (key, value) VALUES (?, ?)", [key, value]) }

    private func transaction(_ body: () -> Void) { run("BEGIN"); body(); run("COMMIT") }

    private func run(_ sql: String, _ arguments: [Any] = [], _ each: ((Row) -> Void)? = nil) {
        if statements[sql] == nil {
            var s: OpaquePointer?
            guard sqlite3_prepare_v2(db, sql, -1, &s, nil) == SQLITE_OK, let s else { return NSLog("Myna texts: %@", String(cString: sqlite3_errmsg(db))) }
            statements[sql] = s
        }
        let s = statements[sql]!, copy = unsafeBitCast(-1, to: sqlite3_destructor_type.self) // SQLITE_TRANSIENT
        for (i, a) in arguments.enumerated() {
            let i = Int32(i + 1)
            switch a {
            case let n as Int64: sqlite3_bind_int64(s, i, n)
            case let n as Int: sqlite3_bind_int64(s, i, Int64(n))
            case let n as Double: sqlite3_bind_double(s, i, n)
            case let d as Data: _ = d.withUnsafeBytes { sqlite3_bind_blob(s, i, $0.baseAddress, Int32($0.count), copy) }
            case let t as String: sqlite3_bind_text(s, i, t, -1, copy)
            default: assertionFailure("can't store \(type(of: a))")
            }
        }
        var result = sqlite3_step(s)
        while result == SQLITE_ROW { each?(Row(s: s)); result = sqlite3_step(s) }
        if result != SQLITE_DONE { NSLog("Myna texts: %@", String(cString: sqlite3_errmsg(db))) }
        sqlite3_reset(s)
        sqlite3_clear_bindings(s)
    }
}
