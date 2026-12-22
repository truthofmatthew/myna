import SwiftUI

/// Conversation list on the left, the selected conversation (or a new one) on the right.
struct MessagesView: View {
    @ObservedObject var texts: Texts
    @State private var showBlocked = false
    @State private var showAdCheck = false
    @State private var search = ""
    static let newMessage: Int64 = -1

    private var shown: [Conversation] {
        let q = search.trimmingCharacters(in: .whitespaces)
        guard !q.isEmpty else { return texts.conversations }
        return texts.conversations.filter { $0.title.localizedCaseInsensitiveContains(q) || $0.address.contains(q) || $0.last.body.localizedCaseInsensitiveContains(q) }
    }

    private func picked(_ ids: Set<Int64>) -> [Conversation] { texts.conversations.filter { ids.contains($0.id) } }

    var body: some View {
        NavigationSplitView {
            List(selection: $texts.selection) {
                ForEach(shown) { c in
                    ConversationRow(conversation: c).tag(c.id)
                }
            }
            .contextMenu(forSelectionType: Int64.self) { ids in
                let cs = picked(ids)
                if !cs.isEmpty {
                    BulkActions(texts: texts, conversations: cs)
                    Divider()
                }
                Button("Select All") { texts.selection = Set(shown.map(\.id)) }
            }
            .searchable(text: $search, placement: .sidebar, prompt: "Search")
            .navigationSplitViewColumnWidth(min: 240, ideal: 290)
            .overlay {
                if texts.conversations.isEmpty {
                    ContentUnavailableView("No texts yet", systemImage: "message",
                                           description: Text("Texts from your phone show up here once it's connected."))
                }
            }
            .toolbar {
                ToolbarItemGroup {
                    Button { showAdCheck = true } label: { Label("Find Ads", systemImage: "sparkles") }
                        .help("Find advertising texts with AI")
                    Button { showBlocked = true } label: { Label("Blocked Numbers", systemImage: "hand.raised") }
                        .help("Blocked numbers")
                    Button { texts.selection = [Self.newMessage] } label: { Label("New Message", systemImage: "square.and.pencil") }
                        .help("New message")
                }
            }
        } detail: {
            let cs = picked(texts.selection)
            Group {
                if texts.selection == [Self.newMessage] {
                    ConversationView(texts: texts, conversation: nil)
                } else if cs.count > 1 {
                    BulkView(texts: texts, conversations: cs, all: shown.map(\.id))
                } else if let c = cs.first {
                    ConversationView(texts: texts, conversation: c).id(c.id)
                } else {
                    ContentUnavailableView("Pick a conversation", systemImage: "message")
                }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { StatusBars(texts: texts) }
        .sheet(isPresented: $showBlocked) { BlockedView(texts: texts) }
        .sheet(isPresented: $showAdCheck) { AdCheckView(texts: texts) }
        .onAppear {
            if Demo.on { showAdCheck = Demo.scene == "ads"; showBlocked = Demo.scene == "blocked" }
        }
        .onChange(of: texts.selection) { _, ids in
            // Opening one conversation reads it; selecting several for bulk actions doesn't.
            if ids.count == 1, let c = picked(ids).first { texts.markRead(c) }
        }
    }
}

/// Mark Read, Block and Delete for one or many conversations; used in the context menu and the bulk view.
private struct BulkActions: View {
    @ObservedObject var texts: Texts
    let conversations: [Conversation]

    var body: some View {
        let n = conversations.count
        let what = n == 1 ? conversations[0].title : "\(n) Conversations"
        if conversations.contains(where: { $0.unread > 0 }) {
            Button("Mark \(n == 1 ? "" : "\(n) ")as Read") { conversations.forEach(texts.markRead) }
        }
        Button("Block \(n == 1 ? what : "\(n) Senders")") { texts.block(conversations.map(\.address)) }
        Button("Delete \(n == 1 ? "Conversation" : what)", role: .destructive) {
            texts.delete(conversations.flatMap { $0.messages.map(\.id) })
            texts.selection = []
        }
    }
}

/// Shown when several conversations are selected.
private struct BulkView: View {
    @ObservedObject var texts: Texts
    let conversations: [Conversation]
    let all: [Int64] // everything the list shows, for Select All

    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: "checkmark.circle").font(.system(size: 40)).foregroundStyle(.secondary)
            Text("\(conversations.count) conversations selected").font(.title3.weight(.semibold))
            Text("⌘-click or ⇧-click to change the selection, ⌘A to select all.")
                .foregroundStyle(.secondary)
            HStack {
                BulkActions(texts: texts, conversations: conversations)
            }
            .buttonStyle(.bordered)
            if conversations.count < all.count {
                Button("Select All \(all.count)") { texts.selection = Set(all) }.buttonStyle(.link)
            }
        }
        .padding(32)
    }
}

/// Pending phone changes and problems, along the bottom of the window.
private struct StatusBars: View {
    @ObservedObject var texts: Texts

    var body: some View {
        VStack(spacing: 0) {
            if texts.isLoading {
                Divider()
                HStack(spacing: 12) {
                    Text("Loading texts from your phone: \(texts.loaded.formatted()) of \(texts.toLoad.formatted())")
                        .monospacedDigit()
                    Spacer()
                    ProgressView(value: Double(texts.loaded), total: Double(texts.toLoad))
                        .frame(width: 180)
                }
                .font(.callout)
                .padding(.horizontal, 14).padding(.vertical, 8)
                .background(.bar)
            }
            if !texts.pending.isEmpty {
                Divider()
                HStack {
                    Image(systemName: texts.waitingForPhone ? "iphone.radiowaves.left.and.right" : "clock")
                    Text(texts.waitingForPhone ? "Approve on your phone: tap Myna's notification there."
                                               : "Waiting for your phone: \(texts.pending.summary).")
                    Spacer()
                    Button(texts.waitingForPhone ? "Send Again" : "Apply on Phone") { texts.applyOnPhone() }
                }
                .font(.callout)
                .padding(.horizontal, 14).padding(.vertical, 8)
                .background(.bar)
            }
            if let problem = texts.problem {
                Divider()
                HStack {
                    Image(systemName: "exclamationmark.triangle").foregroundStyle(.orange)
                    Text(problem)
                    Spacer()
                    Button("Dismiss") { texts.dismissProblem() }
                }
                .font(.callout)
                .padding(.horizontal, 14).padding(.vertical, 8)
                .background(.bar)
            }
        }
    }
}

private struct ConversationRow: View {
    let conversation: Conversation

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Avatar(title: conversation.title)
            VStack(alignment: .leading, spacing: 2) {
                HStack(alignment: .firstTextBaseline) {
                    Text(conversation.title)
                        .font(.body.weight(conversation.unread > 0 ? .bold : .semibold))
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    Text(conversation.last.date.messageListStamp)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                HStack(alignment: .top) {
                    Text(conversation.last.body.replacingOccurrences(of: "\n", with: " "))
                        .font(.callout)
                        .foregroundStyle(conversation.unread > 0 ? .primary : .secondary)
                        .lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: conversation.last.body.isRightToLeft ? .trailing : .leading)
                        .multilineTextAlignment(conversation.last.body.isRightToLeft ? .trailing : .leading)
                    if conversation.unread > 0 {
                        Circle().fill(Color.accentColor).frame(width: 8, height: 8).padding(.top, 5)
                            .accessibilityLabel("\(conversation.unread) unread")
                    }
                }
            }
        }
        .padding(.vertical, 4)
    }
}

private struct Avatar: View {
    let title: String

    var body: some View {
        let letter = title.first(where: \.isLetter).map { String($0).uppercased() }
        ZStack {
            Circle().fill(Color.secondary.opacity(0.25))
            if let letter { Text(letter).font(.headline) } else { Image(systemName: "person.fill").foregroundStyle(.secondary) }
        }
        .frame(width: 34, height: 34)
        .accessibilityHidden(true)
    }
}

private struct ConversationView: View {
    @ObservedObject var texts: Texts
    let conversation: Conversation?
    @State private var to = ""
    @State private var draft: String
    /// The oldest unread text when the conversation opened; the "New messages" line goes above it.
    @State private var firstUnread: Int64?
    @State private var atBottom = true
    /// How many of the newest texts are drawn; scrolling to the top adds a page. Laying out all 10,000 of a busy
    /// conversation froze the window for seconds.
    @State private var shown: Int
    private static let page = 100
    @FocusState private var typing: Bool

    init(texts: Texts, conversation: Conversation?) {
        self.texts = texts
        self.conversation = conversation
        // Each conversation keeps its own unsent text, like the phone app's drafts.
        _draft = State(initialValue: texts.drafts[conversation?.id ?? MessagesView.newMessage] ?? "")
        let messages = conversation?.messages ?? []
        let unread = messages.firstIndex { !$0.mine && !$0.read }
        _firstUnread = State(initialValue: unread.map { messages[$0].id })
        _shown = State(initialValue: max(Self.page, unread.map { messages.count - $0 + 20 } ?? 0))
    }

    var body: some View {
        VStack(spacing: 0) {
            if conversation == nil {
                HStack {
                    Text("To:").foregroundStyle(.secondary)
                    TextField("Phone number", text: $to).textFieldStyle(.plain)
                }
                .padding(12)
                Divider()
            }
            ScrollViewReader { scroll in
                ScrollView {
                    LazyVStack(spacing: 4) {
                        let all = conversation?.messages ?? []
                        let messages = Array(all.suffix(shown))
                        if messages.count < all.count, let first = messages.first?.id {
                            ProgressView().controlSize(.small).padding(8)
                                .id("older-\(first)")  // a new row per page, so it can appear again
                                .onAppear {
                                    guard !atBottom else { return }
                                    shown += Self.page
                                    DispatchQueue.main.async { scroll.scrollTo(first, anchor: .top) }  // stay on the text you were reading
                                }
                        }
                        ForEach(Array(messages.enumerated()), id: \.element.id) { i, m in
                            // One view per text: with a bare `if` here SwiftUI builds every row just to count them.
                            VStack(spacing: 4) {
                                if i == 0 || m.date.timeIntervalSince(messages[i - 1].date) > 30 * 60 {
                                    Text(m.date.formatted(date: .abbreviated, time: .shortened))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .padding(.top, i == 0 ? 0 : 12)
                                        .padding(.bottom, 4)
                                }
                                if m.id == firstUnread {
                                    HStack {
                                        VStack { Divider().overlay(Color.accentColor) }
                                        Text("New messages").font(.caption.weight(.semibold)).foregroundStyle(Color.accentColor)
                                        VStack { Divider().overlay(Color.accentColor) }
                                    }
                                    .padding(.vertical, 6)
                                }
                                Bubble(message: m)
                                    .id(m.id)
                                    .onAppear { if m.id == messages.last?.id { atBottom = true } }
                                    .onDisappear { if m.id == messages.last?.id { atBottom = false } }
                                    .contextMenu {
                                        Button("Copy") { copy(m.body) }
                                        ForEach(m.body.codes, id: \.self) { code in
                                            Button("Copy Code \(code)") { copy(code) }
                                        }
                                        Button("Delete", role: .destructive) { texts.delete([m.id]) }
                                    }
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                }
                .defaultScrollAnchor(.bottom)
                .onChange(of: conversation?.last.id) { _, id in if let id { withAnimation { scroll.scrollTo(id, anchor: .bottom) } } }
                .overlay(alignment: .bottomTrailing) {
                    if !atBottom, let last = conversation?.last.id {
                        Button { withAnimation { scroll.scrollTo(last, anchor: .bottom) } } label: { Image(systemName: "arrow.down").font(.body.weight(.semibold)) }
                            .buttonStyle(.bordered)
                            .buttonBorderShape(.circle)
                            .controlSize(.large)
                            .padding(16)
                            .help("Latest messages")
                            .accessibilityLabel("Latest messages")
                    }
                }
            }
            Divider()
            HStack(alignment: .bottom, spacing: 8) {
                TextField("Text message", text: $draft, axis: .vertical)
                    .textFieldStyle(.plain)
                    .lineLimit(1...6)
                    .focused($typing)
                    .onSubmit(send)
                    .padding(.horizontal, 12).padding(.vertical, 7)
                    .background(RoundedRectangle(cornerRadius: 16).strokeBorder(.separator))
                Button(action: send) { Image(systemName: "arrow.up").font(.body.weight(.semibold)) }
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.circle)
                    .keyboardShortcut(.return, modifiers: .command)
                    .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || address.isEmpty)
                    .help("Send (⌘↩)")
                    .accessibilityLabel("Send")
            }
            .padding(12)
        }
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button { Calls.shared.dial(address) } label: { Label("Call", systemImage: "phone") }
                    .help(address.isEmpty ? "Type a number to call" : "Call \(address) from your phone")
                    .disabled(address.isEmpty)
            }
        }
        .navigationTitle(conversation?.title ?? "New Message")
        .navigationSubtitle(conversation.flatMap { $0.title == $0.address ? nil : $0.address } ?? "")
        .onAppear { typing = true }
        .onChange(of: draft) { _, text in texts.drafts[conversation?.id ?? MessagesView.newMessage] = text.isEmpty ? nil : text }
    }

    private var address: String { conversation?.address ?? to.trimmingCharacters(in: .whitespaces) }

    private func copy(_ text: String) {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
    }

    private func send() {
        guard !address.isEmpty else { return }
        texts.send(to: address, body: draft)
        draft = ""
    }
}

private struct Bubble: View {
    let message: TextMessage

    var body: some View {
        HStack {
            if message.mine { Spacer(minLength: 80) }
            VStack(alignment: message.mine ? .trailing : .leading, spacing: 4) {
                Text(message.body.linked)
                    .textSelection(.enabled)
                    // Not a right-to-left layoutDirection: macOS then sometimes draws selectable text mirrored.
                    .multilineTextAlignment(message.body.isRightToLeft ? .trailing : .leading)
                    .tint(message.mine ? .white : .accentColor)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(message.failed ? Color.red.opacity(0.7) : message.mine ? Color.accentColor : Color.secondary.opacity(0.2),
                                in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    .foregroundStyle(message.mine ? .white : .primary)
                    .help(message.failed ? "Not sent" : message.date.formatted(date: .abbreviated, time: .shortened))
                if !message.mine { CodeButton(codes: message.body.codes) }
            }
            if !message.mine { Spacer(minLength: 80) }
        }
    }
}

/// "Copy Code 482910" under a verification text, like the phone app; a text with several codes gets a menu.
private struct CodeButton: View {
    let codes: [String]

    var body: some View {
        if codes.count == 1 {
            Button { copy(codes[0]) } label: { Label("Copy Code \(codes[0])", systemImage: "doc.on.doc") }
                .buttonStyle(.bordered).buttonBorderShape(.capsule).controlSize(.small)
        } else if codes.count > 1 {
            Menu {
                ForEach(codes, id: \.self) { code in Button("Copy \(code)") { copy(code) } }
            } label: { Label("Copy Code · \(codes.count)", systemImage: "doc.on.doc") }
                .menuStyle(.borderedButton).buttonBorderShape(.capsule).controlSize(.small).fixedSize()
        }
    }

    private func copy(_ code: String) {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(code, forType: .string)
    }
}

extension String {
    /// Persian and Arabic texts read right to left; the first letter decides.
    var isRightToLeft: Bool {
        unicodeScalars.first { $0.properties.isAlphabetic }
            .map { (0x0590...0x08FF).contains($0.value) || (0xFB1D...0xFEFF).contains($0.value) } ?? false
    }
}

/// Compiled once: building these for every text drawn was most of the time spent opening a conversation.
private enum Patterns {
    static let links = try! NSDataDetector(types: NSTextCheckingResult.CheckingType.link.rawValue)
    static let keyword = try! NSRegularExpression(pattern: "(?<!\\p{L})(code|otp|pin|password|passcode|verification|verify|کد|رمز|پین|تایید|تأیید)(?!\\p{L})", options: .caseInsensitive)
    static let digits = try! NSRegularExpression(pattern: "(?<![\\d/:,*-])(?<!\\d\\.)\\d{4,12}(?![\\d/:,*-])(?!\\.\\d)")
    static let money = try! NSRegularExpression(pattern: "^\\s*(ریال|ريال|تومان|rial|toman|irr)", options: .caseInsensitive)
}

extension String {
    /// The text with web links clickable, as an attributed string for Text.
    var linked: AttributedString {
        var out = AttributedString(self)
        for m in Patterns.links.matches(in: self, range: NSRange(startIndex..., in: self)) {
            guard let url = m.url, let r = Range(m.range, in: self), let ar = Range(r, in: out) else { continue }
            out[ar].link = url
            out[ar].underlineStyle = .single
        }
        return out
    }

    /// One-time codes in a text, by the same rules as the phone app (android/…/sms/Codes.kt): 4-12 digits right next to
    /// a word like code, OTP, PIN, کد or رمز (same line, up to 40 characters before or 20 after); never national IDs, postal codes, mobile numbers or amounts in rials.
    var codes: [String] {
        let latin = String(unicodeScalars.map { s -> Character in
            switch s.value {
            case 0x06F0...0x06F9: return Character(UnicodeScalar(s.value - 0x06F0 + 48)!)
            case 0x0660...0x0669: return Character(UnicodeScalar(s.value - 0x0660 + 48)!)
            default: return Character(s)
            }
        })
        let text = latin.replacingOccurrences(of: "(کد\\s*ملی|کد\\s*پستی|national\\s*code|postal\\s*code)", with: "_",
                                              options: [.regularExpression, .caseInsensitive])
        let ns = text as NSString
        func has(_ re: NSRegularExpression, _ s: String) -> Bool { re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil }
        var found: [String] = []
        for m in Patterns.digits.matches(in: text, range: NSRange(location: 0, length: ns.length)) {
            let value = ns.substring(with: m.range)
            let before = ns.substring(with: NSRange(location: max(0, m.range.location - 40), length: min(40, m.range.location)))
                .components(separatedBy: "\n").last ?? ""
            let afterStart = m.range.location + m.range.length
            let after = ns.substring(with: NSRange(location: afterStart, length: min(20, ns.length - afterStart)))
            let afterLine = after.components(separatedBy: "\n").first ?? ""
            let mobile = value.range(of: "^(09|989)\\d{9}$", options: .regularExpression) != nil
            if !has(Patterns.money, after) && !mobile && (has(Patterns.keyword, before) || has(Patterns.keyword, afterLine)) && !found.contains(value) { found.append(value) }
        }
        return found
    }
}

extension Date {
    /// Time today, weekday this week, date before that.
    var messageListStamp: String {
        let cal = Calendar.current
        if cal.isDateInToday(self) { return formatted(date: .omitted, time: .shortened) }
        if let days = cal.dateComponents([.day], from: self, to: .now).day, days < 7 { return formatted(.dateTime.weekday(.abbreviated)) }
        return formatted(date: .numeric, time: .omitted)
    }
}
