package com.truthofmatthew.myna.ui

import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.height
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truthofmatthew.myna.MainActivity
import com.truthofmatthew.myna.sms.Block
import com.truthofmatthew.myna.sms.Contact
import com.truthofmatthew.myna.sms.Local
import com.truthofmatthew.myna.sms.Message
import com.truthofmatthew.myna.sms.Phone
import com.truthofmatthew.myna.sms.Schedule
import com.truthofmatthew.myna.sms.Send
import com.truthofmatthew.myna.sms.Trash

/** Screen with a plain top bar and a scrolling body. */
@Composable
private fun Page(title: String, back: () -> Unit, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
                 body: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(ui.background).windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
        TopBar(title, back, actions)
        LazyColumn(Modifier.fillMaxSize(), content = body)
    }
}

// New conversation.

@Composable
fun NewScreen(route: Route.New, go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val recipients = remember { mutableStateListOf<String>() }
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val contacts = live(emptyList<Contact>()) { Phone.allContacts(this) }
    val recent = live(emptyList<List<String>>()) { Phone.conversations(this).take(20).map { it.addresses } }
    val matches = if (query.isBlank()) emptyList() else contacts.filter { it.name.contains(query, true) || it.number.filter(Char::isDigit).contains(query.filter(Char::isDigit).ifEmpty { "\u0000" }) }.take(50)
    fun add(n: String) { if (n.isNotBlank() && n !in recipients) recipients += n.trim(); query = "" }
    fun start(list: List<String>) = openChat(context, list, go, route.text, route.attachments)

    androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().background(ui.background).windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
        TopBar("New conversation", back)
        CardGroup {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    recipients.forEach { r ->
                        Row(Modifier.padding(vertical = 2.dp).clip(CircleShape).background(ui.chip).clickable { recipients.remove(r) }.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(Phone.name(context, r), fontSize = 15.sp, color = ui.text)
                            Icon(Ic.Close, "Remove", Modifier.padding(start = 6.dp).size(14.dp), tint = ui.subtext)
                        }
                    }
                    BasicTextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus).padding(vertical = 10.dp), singleLine = true,
                        textStyle = TextStyle(fontFamily = Vazir, textDirection = androidx.compose.ui.text.style.TextDirection.Content, color = ui.text, fontSize = 17.sp), cursorBrush = SolidColor(ui.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions { if (query.isNotBlank()) add(query) else if (recipients.isNotEmpty()) start(recipients) },
                        decorationBox = { inner -> if (query.isEmpty()) Text("Recipient", color = ui.subtext, fontSize = 17.sp); inner() })
                }
                IconButton({ if (query.isNotBlank()) add(query) }) { Icon(Ic.Add, "Add recipient", tint = ui.text) }
            }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (query.isBlank() && recipients.isEmpty()) {
                item { SectionLabel("Recent") }
                items(recent) { r ->
                    PersonRow(Phone.title(context, r), r.joinToString(", "), if (r.size == 1) Phone.contact(context, r[0])?.photo else null) { start(r) }
                }
            }
            if (query.isNotBlank() && matches.isEmpty()) item { PersonRow(query, "Send to this number", null) { add(query) } }
            items(matches, key = { it.name + it.number }) { c -> PersonRow(c.name, c.number, c.photo) { add(c.number) } }
        }
        if (recipients.isNotEmpty()) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.CenterEnd) {
            PillButton(if (route.attachments.isNotEmpty() || route.text.isNotEmpty()) "Continue" else "Write message") { start(recipients.toList()) }
        }
    }
}

@Composable
private fun PersonRow(name: String, number: String, photo: Uri?, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, photo, 44.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 17.sp, color = ui.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(number, fontSize = 13.sp, color = ui.subtext, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

// Search.

@Composable
fun SearchScreen(go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    // Search once typing pauses, not on every letter: each search reads the whole message store.
    var settled by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(query) { kotlinx.coroutines.delay(300); settled = query.trim() }
    val focus = remember { FocusRequester() }
    val conversations = live(emptyList<Item>(), settled) {
        val query = settled
        if (query.isBlank()) emptyList() else Phone.conversations(this).map { c -> Item(c, Phone.title(this, c.addresses), null, false, null, -1) }
            .filter { it.c.addresses.any { a -> Block.matches(query, a, it.title) } }
    }
    val messages = live(emptyList<Message>(), settled) { if (settled.length < 2) emptyList() else Phone.search(this, settled) }
    val blocked = live(emptyList<Message>(), settled) { if (settled.length < 2) emptyList() else Phone.blockedTexts(this, settled).take(300) }
    androidx.compose.runtime.LaunchedEffect(Unit) { focus.requestFocus() }
    Column(Modifier.fillMaxSize().background(ui.background).windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
        TopBar("", back) {
            BasicTextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus).clip(CircleShape).background(ui.chip).padding(horizontal = 16.dp, vertical = 10.dp),
                singleLine = true, textStyle = TextStyle(fontFamily = Vazir, textDirection = androidx.compose.ui.text.style.TextDirection.Content, color = ui.text, fontSize = 17.sp), cursorBrush = SolidColor(ui.accent),
                decorationBox = { inner -> if (query.isEmpty()) Text("Search", color = ui.subtext, fontSize = 17.sp); inner() })
            Spacer(Modifier.width(12.dp))
        }
        LazyColumn {
            if (conversations.isNotEmpty()) {
                item { SectionLabel("Conversations") }
                item { CardGroup { conversations.take(10).forEachIndexed { i, it -> if (i > 0) Divider(88.dp); ConversationRow(it, null, false, false, { go(Route.Chat(it.c.thread, it.c.addresses)) }, {}) } } }
            }
            if (messages.isNotEmpty()) {
                item { SectionLabel("Messages (${messages.size})") }
                items(messages, key = { it.key }) { m -> MessageRow(m, query) { go(Route.Chat(m.thread, emptyList(), focus = m.key)) } }
            }
            if (blocked.isNotEmpty()) {
                item { SectionLabel("Blocked messages (${blocked.size})") }
                items(blocked, key = { it.key }) { m -> MessageRow(m, query) { openChat(context, listOf(m.address), go, focus = m.key) } }
            }
            if (query.length > 1 && conversations.isEmpty() && messages.isEmpty() && blocked.isEmpty()) item { Empty("No results found") }
        }
    }
}

/** [body] from just before the word that was searched for, when that word comes late. */
private fun around(body: String, query: String): String =
    com.truthofmatthew.myna.sms.Words.at(body, query).let { i -> if (i > 25) "…" + body.substring(i - 15) else body }

@Composable
private fun MessageRow(m: Message, query: String?, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val context = LocalContext.current
    ListRow(Phone.name(context, m.address.substringBefore(',')),
        m.body.ifEmpty { if (m.parts.isNotEmpty()) "Attachment" else "" }.let { b ->
            if (query.isNullOrBlank()) b else around(b, query)
        }.take(160) + "\n" + shortTime(context, m.date),
        onLong = onLong, onClick = onClick)
}

// Starred.

@Composable
fun StarredScreen(go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val messages = live(emptyList<Message>()) { Local.starred(this).mapNotNull { Phone.message(this, it) }.sortedByDescending { it.date } }
    Page("Starred messages", back) {
        item { Hint("To star a message, touch and hold it, then tap Star message.") }
        if (messages.isEmpty()) item { Empty("No starred messages") }
        items(messages, key = { it.key }) { m -> MessageRow(m, null, onLong = { Local.star(context, m, false) }) { go(Route.Chat(m.thread, emptyList(), focus = m.key)) } }
    }
}

// Trash.

@Composable
fun TrashScreen(go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    // One row per contact, like the conversation list: newest deletion first.
    val groups = live(emptyList<Pair<String, List<Trash.Item>>>()) {
        Trash.items(this).groupBy { trashKey(it.address) }.values.map { it.first().address to it.sortedByDescending { t -> t.date } }
            .sortedByDescending { it.second.first().date }
    }
    val count = groups.sumOf { it.second.size }
    var confirm by remember { mutableStateOf(false) }
    Page("Trash", back, actions = { if (count > 0) TextButton({ confirm = true }) { Text("Empty", color = ui.text) } }) {
        item { Hint(if (Local.trashOn(context)) "Deleted messages stay here for 30 days. Tap a contact to see and restore its messages."
            else "Trash is off, so deleted messages are gone at once. Turn it on in Messages settings.") }
        if (groups.isEmpty()) item { Empty("No messages in Trash") }
        itemsIndexed(groups, key = { _, g -> "trash-" + trashKey(g.first) }) { i, (address, list) ->
            Column(Modifier.cardItem(first = i == 0, last = i == groups.lastIndex)) {
                if (i > 0) Divider()
                val newest = list.first()
                ListRow(Phone.title(context, address.split(',')),
                    "${list.size} message${if (list.size == 1) "" else "s"} · ${shortTime(context, newest.date)} · " + newest.body.ifEmpty { "Attachment" }.replace('\n', ' ').take(60),
                    trailing = {
                        IconButton({ restoreAll(context, list) }) { Icon(Ic.Restore, "Restore all", tint = ui.subtext) }
                    }) { go(Route.TrashOf(address)) }
            }
        }
    }
    if (confirm) Confirm("Empty Trash?", "All $count messages will be deleted permanently. This can't be undone.", "Delete", { confirm = false }) {
        confirm = false; Thread { Trash.empty(context) }.start()
    }
}

/** One contact's deleted messages, each restorable on its own. */
@Composable
fun TrashOfScreen(address: String, back: () -> Unit) {
    val context = LocalContext.current
    val list = live(emptyList<Trash.Item>(), address) { Trash.items(this).filter { trashKey(it.address) == trashKey(address) }.sortedByDescending { it.date } }
    var confirm by remember { mutableStateOf(false) }
    Page(Phone.title(context, address.split(',')), back, actions = {
        if (list.isNotEmpty()) {
            TextButton({ restoreAll(context, list); back() }) { Text("Restore all", color = ui.text) }
            TextButton({ confirm = true }) { Text("Delete", color = ui.text) }
        }
    }) {
        if (list.isEmpty()) item { Empty("No messages in Trash") }
        itemsIndexed(list, key = { _, t -> t.row }) { i, t ->
            var menu by remember { mutableStateOf(false) }
            Column(Modifier.cardItem(first = i == 0, last = i == list.lastIndex)) {
                if (i > 0) Divider()
                Box {
                    ListRow(t.body.ifEmpty { "${t.files.size} attachment(s)" }.take(200), (if (t.box == 1) "Received " else "Sent ") + shortTime(context, t.date)) { menu = true }
                    DropdownMenu(menu, { menu = false }, containerColor = ui.card) {
                        DropdownMenuItem({ Text("Restore") }, { menu = false; restoreAll(context, listOf(t)) })
                        DropdownMenuItem({ Text("Delete permanently") }, { menu = false; Trash.forget(context, t) })
                    }
                }
            }
        }
    }
    if (confirm) Confirm("Delete ${list.size} message${if (list.size == 1) "" else "s"}?", "They'll be gone for good. This can't be undone.", "Delete", { confirm = false }) {
        confirm = false; val l = list; Thread { l.forEach { Trash.forget(context, it) } }.start(); back()
    }
}

private fun trashKey(address: String) = address.split(',').joinToString(",") { it.filter(Char::isDigit).takeLast(9).ifEmpty { it } }

private fun restoreAll(context: android.content.Context, list: List<Trash.Item>) {
    if (!Phone.isDefault(context)) Undo.show("Make Myna your default messaging app to restore")
    else Thread { list.forEach { Trash.restore(context, it) }; Local.changed() }.start()
}

// Block numbers and spam.

/** A blocked number with its newest message, for the Blocked list. */
data class BlockedRow(val number: String, val name: String, val date: Long?, val snippet: String?, val focus: String? = null)

/** The last blocked numbers and search results loaded: a list that starts empty loses its scroll position on the way back from a chat. */
private var lastBlocked = emptyList<BlockedRow>()
private var lastFound = emptyMap<String, Message>()

@Composable
fun BlockedScreen(go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    // Names and each number's newest message are looked up here, off the main thread. Newest first, like the
    // conversation list, so the latest senders are on top; numbers that never texted go last.
    val numbers = live(lastBlocked) {
        val newest = HashMap<String, Pair<Long, String>>()
        fun seen(address: String, date: Long, text: String) { newest.merge(Block.key(address), date to text) { a, b -> if (b.first > a.first) b else a } }
        Phone.conversations(this).filter { it.addresses.size == 1 }.forEach { seen(it.addresses[0], it.date, it.snippet) }
        Phone.blockedTexts(this).forEach { seen(it.address, it.date, it.body) }
        Block.numbers(this).map { n -> val c = newest[Block.key(n)]; BlockedRow(n, Phone.name(this, n), c?.first, c?.second) }
            .sortedWith(compareByDescending<BlockedRow> { it.date ?: 0L }.thenBy { it.number })
            .also { lastBlocked = it }
    }
    val phrases = live(emptyList<String>()) { Local.phrases(this) }
    val texts = live(emptyList<com.truthofmatthew.myna.sms.BlockedText>()) { Local.blockedTexts(this) }
    val isDefault = live(true) { Phone.isDefault(this) }
    val handles = live(true) { Block.handles(this) }
    val flag = flags()
    var addNumber by remember { mutableStateOf(false) }
    var addPhrase by remember { mutableStateOf(false) }
    var find by rememberSaveable { mutableStateOf("") }
    // Words are looked for in every text from a blocked number, not just its newest, once typing pauses.
    var settled by rememberSaveable { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(find) { kotlinx.coroutines.delay(300); settled = find.trim() }
    val found = live(lastFound, settled) {
        if (settled.length < 2) emptyMap() else (Phone.search(this, settled, limit = 0) + Phone.blockedTexts(this, settled))
            .sortedByDescending { it.date }.groupBy { Block.key(it.address) }.mapValues { it.value.first() }.also { lastFound = it }
    }
    val shownNumbers = remember(numbers, find, found) {
        if (find.isBlank()) numbers else numbers.mapNotNull { r ->
            val m = found[Block.key(r.number)]
            // The row shows the text that has the word, so you can see why it's there.
            if (m != null) r.copy(date = m.date, snippet = around(m.body, settled), focus = m.key) else r.takeIf { Block.matches(find, it.number, it.name) }
        }.sortedByDescending { it.date ?: 0L }
    }
    Page("Block numbers and spam", back) {
        if (!isDefault) item { Banner("Myna isn't your default messaging app", "Numbers you block here are hidden in Myna. Make Myna the default to block them for the whole phone and see the phone's own block list.", "Set as default") { context.activity.becomeDefault() } }
        else if (!handles) item { Banner("See texts from blocked numbers", "Right now the phone deletes them before Myna gets them. Let Myna screen calls too, and it keeps those texts here without a notification and still rejects the calls.", "Turn on") { context.activity.screenCalls() } }
        item { CardGroup { SwitchRow("Block unknown senders", "Set aside texts from numbers that aren't in your contacts.", flag(Local.BLOCK_UNKNOWN, false)) { Local.setFlag(context, Local.BLOCK_UNKNOWN, it) } } }
        item { SectionLabel("Blocked numbers (${numbers.size})") }
        if (numbers.size > 8) item {
            BasicTextField(find, { find = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(CircleShape).background(ui.card)
                .padding(horizontal = 18.dp, vertical = 12.dp), singleLine = true, cursorBrush = SolidColor(ui.accent),
                textStyle = TextStyle(fontFamily = Vazir, textDirection = androidx.compose.ui.text.style.TextDirection.Content, color = ui.text, fontSize = 16.sp),
                decorationBox = { inner -> if (find.isEmpty()) Text("Search blocked numbers", color = ui.subtext, fontSize = 16.sp); inner() })
        }
        // One lazy row per number: with hundreds blocked, drawing them all at once froze the screen.
        item(key = "add-number") {
            Column(Modifier.cardItem(first = true, last = shownNumbers.isEmpty())) { ListRow("Add number", icon = Ic.Add) { addNumber = true } }
        }
        itemsIndexed(shownNumbers, key = { _, it -> "blocked-" + it.number }) { i, (n, name, date, snippet, focus) ->
            Column(Modifier.cardItem(first = false, last = i == shownNumbers.lastIndex)) {
                Divider()
                // Tap a number to read its messages, like any conversation.
                val summary = listOfNotNull(n.takeIf { name != n }, date?.let { shortTime(context, it) },
                    snippet?.replace('\n', ' ')?.take(60)).joinToString(" · ").ifEmpty { "No messages" }
                ListRow(name, summary, trailing = {
                    IconButton({ Thread { Block.block(context, n, false) }.start() }) { Icon(Ic.Close, "Unblock", tint = ui.subtext) }
                }) { openChat(context, listOf(n), go, focus = focus) }
            }
        }
        if (find.isNotBlank() && shownNumbers.isEmpty()) item { Hint("No blocked numbers match") }
        item { SectionLabel("Blocked phrases") }
        item {
            CardGroup {
                ListRow("Add phrase", icon = Ic.Add) { addPhrase = true }
                phrases.forEach { p -> Divider(); ListRow(p, trailing = { IconButton({ Local.deletePhrase(context, p) }) { Icon(Ic.Close, "Remove", tint = ui.subtext) } }) }
            }
        }
        item { SectionLabel("Blocked messages") }
        if (texts.isEmpty()) item { Hint("No blocked messages") }
        else itemsIndexed(texts, key = { _, t -> "text-${t.id}" }) { i, t ->
            Column(Modifier.cardItem(first = i == 0, last = i == texts.lastIndex)) {
                    var menu by remember { mutableStateOf(false) }
                    if (i > 0) Divider()
                    Box {
                        ListRow(Phone.name(context, t.address), t.body.take(140) + "\n" + shortTime(context, t.date)) { menu = true }
                        DropdownMenu(menu, { menu = false }, containerColor = ui.card) {
                            DropdownMenuItem({ Text("Restore to Inbox") }, {
                                menu = false
                                if (!isDefault) return@DropdownMenuItem
                                context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, ContentValues().apply {
                                    put("address", t.address); put("body", t.body); put("date", t.date); put("read", 1); put("seen", 1)
                                })
                                Local.deleteBlocked(context, t.id)
                            })
                            DropdownMenuItem({ Text("Delete") }, { menu = false; Local.deleteBlocked(context, t.id) })
                        }
                    }
            }
        }
    }
    if (addNumber) TextPrompt("Block number", "Phone number", "", { addNumber = false }) { addNumber = false; val n = it.trim(); Thread { Block.block(context, n, true) }.start() }
    if (addPhrase) TextPrompt("Block phrase", "Texts containing this are blocked", "", { addPhrase = false }) { addPhrase = false; Local.addPhrase(context, it) }
}

// Scheduled.

@Composable
fun ScheduledScreen(go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val list = live(emptyList<com.truthofmatthew.myna.sms.Scheduled>()) { Local.scheduled(this) }
    Page("Scheduled messages", back) {
        item { Hint("To schedule a message, tap + in a conversation, then Schedule message.") }
        if (list.isEmpty()) item { Empty("No scheduled messages") }
        items(list, key = { it.id }) { s ->
            var menu by remember { mutableStateOf(false) }
            Box {
                ListRow(Phone.title(context, s.addresses), s.body.ifEmpty { "${s.attachments.size} attachment(s)" }.take(140) + "\n" +
                    dayLabel(context, s.at) + " " + clockTime(context, s.at)) { menu = true }
                DropdownMenu(menu, { menu = false }, containerColor = ui.card) {
                    DropdownMenuItem({ Text("Send now") }, {
                        menu = false; Schedule.cancel(context, s.id); Send.message(context, s.addresses, s.body, s.sub, s.attachments.map(Uri::parse))
                    })
                    DropdownMenuItem({ Text("Open conversation") }, { menu = false; openChat(context, s.addresses, go) })
                    DropdownMenuItem({ Text("Delete") }, { menu = false; Schedule.cancel(context, s.id) })
                }
            }
        }
    }
}

// Categories and pins.

@Composable
fun CategoriesScreen(back: () -> Unit) {
    val context = LocalContext.current
    val cats = live(emptyList<com.truthofmatthew.myna.sms.Category>()) { Local.categories(this) }
    var renaming by remember { mutableStateOf<com.truthofmatthew.myna.sms.Category?>(null) }
    var add by remember { mutableStateOf(false) }
    Page("Edit categories", back, actions = { IconButton({ add = true }) { Icon(Ic.Add, "New category", tint = ui.text) } }) {
        if (cats.isEmpty()) item { Empty("No categories") }
        else item {
            DragList(cats, { it.id }, { Local.reorderCategories(context, it.map { c -> c.id }) }) { c ->
                Column(Modifier.weight(1f).clickable { renaming = c }.padding(vertical = 8.dp)) {
                    Text(c.name, fontSize = 17.sp, color = if (c.hidden) ui.subtext else ui.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${conversations(lastHome.items.count { it.category == c.id })} · ${ruleShort(c.rule)}", fontSize = 13.sp, color = ui.subtext,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
                }
                IconButton({ Local.hideCategory(context, c.id, !c.hidden) }) {
                    Icon(if (c.hidden) Ic.Hidden else Ic.Shown, if (c.hidden) "Show ${c.name}" else "Hide ${c.name}", tint = ui.subtext)
                }
                IconButton({ val restore = Local.deleteCategory(context, c.id); Undo.show("Deleted ${c.name}", restore) }) {
                    Icon(Ic.Delete, "Delete ${c.name}", tint = ui.subtext)
                }
            }
        }
        item { Hint("Drag to reorder. Rules apply top to bottom, so a saved contact who is also a bank goes to whichever comes first. Tap a name to rename it.") }
    }
    renaming?.let { c -> TextPrompt("Rename category", "Name", c.name, { renaming = null }) { renaming = null; Local.renameCategory(context, c.id, it) } }
    if (add) TextPrompt("New category", "Name", "", { add = false }) { add = false; Local.addCategory(context, it) }
}

@Composable
fun PinnedScreen(back: () -> Unit) {
    val context = LocalContext.current
    val pinned = live(emptyList<Pair<Long, String>>()) {
        val all = Phone.conversations(this).associateBy { it.thread }
        Local.pinned(this).mapNotNull { t -> all[t]?.let { t to Phone.title(this, it.addresses) } }
    }
    Page("Reorder pinned", back) {
        if (pinned.isEmpty()) item { Empty("No pinned conversations") }
        else item {
            DragList(pinned, { it.first }, { Local.reorderPinned(context, it.map { p -> p.first }) }) { (_, title) ->
                Text(title, Modifier.weight(1f).padding(end = 16.dp), fontSize = 17.sp, color = ui.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        item { Hint("Drag to reorder.") }
    }
}

// Settings.

@Composable
fun SettingsScreen(go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val isDefault = live(true) { Phone.isDefault(this) }
    val sims = live(emptyList<com.truthofmatthew.myna.sms.Sim>()) { Phone.sims(this) }
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "" }
    val flag = flags()
    Page("Messages settings", back) {
        item {
            if (isDefault) Banner("Myna is your messaging app", "Texts arrive here. You can switch back to Samsung Messages any time.", "Switch back") { context.activity.handBack() }
            else Banner("Use Myna as your messaging app", "Right now you can read and send. Make it the default to get notifications, delete, block and receive picture messages here.", "Set as default") { context.activity.becomeDefault() }
        }
        item { CardGroup { SwitchRow("Trash", checked = flag(Local.TRASH, true)) { Local.setFlag(context, Local.TRASH, it) } } }
        item { Hint("Keep deleted messages for 30 days.") }
        item {
            CardGroup {
                ListRow("Notifications") { com.truthofmatthew.myna.sms.Notify.soundSettings(context) }
                Divider()
                SwitchRow("Show message previews", "Show the text and pictures of new messages in notifications.", flag(Local.PREVIEW, true)) { Local.setFlag(context, Local.PREVIEW, it) }
                Divider()
                ListRow("Block numbers and spam") { go(Route.Blocked) }
                Divider()
                ListRow("More settings") { go(Route.More) }
            }
        }
        if (sims.isNotEmpty()) {
            item { SectionLabel("SIM cards") }
            item { CardGroup { sims.forEachIndexed { i, sim -> if (i > 0) Divider(); ListRow(sim.name, sim.number.ifEmpty { "Number unknown" }) } } }
        }
        item { SectionLabel("Your Mac") }
        item { CardGroup { ListRow("Mac connection", "Texts, calls and the camera on your Mac") { context.startActivity(Intent(context, MainActivity::class.java)) } } }
        item { SectionLabel("Privacy") }
        item {
            CardGroup {
                ListRow("Permissions") {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }
            }
        }
        item { CardGroup { ListRow("About Messages", "Myna $version") {} } }
    }
}

@Composable
fun MoreSettingsScreen(go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val flag = flags()
    Page("More settings", back) {
        item { SectionLabel("Text messages") }
        item {
            CardGroup {
                SwitchRow("Delivery reports", "Get a report when each text is delivered.", flag(Local.DELIVERY_REPORTS, false)) { Local.setFlag(context, Local.DELIVERY_REPORTS, it) }
                Divider()
                SwitchRow("Show text counter", "Show how many characters are left in a text.", flag(Local.TEXT_COUNTER, false)) { Local.setFlag(context, Local.TEXT_COUNTER, it) }
            }
        }
        item { SectionLabel("Multimedia messages") }
        item {
            CardGroup {
                SwitchRow("Send as SMS only", "Never send picture messages. Long texts go as several SMS parts, group texts go to each person separately, and attachments are off.",
                    flag(Local.SMS_ONLY, false)) { Local.setFlag(context, Local.SMS_ONLY, it) }
                Divider()
                SwitchRow("Download automatically", checked = flag(Local.AUTO_DOWNLOAD, true)) { Local.setFlag(context, Local.AUTO_DOWNLOAD, it) }
                Divider()
                SwitchRow("Download automatically while roaming", "Roaming charges may apply.", flag(Local.AUTO_DOWNLOAD_ROAMING, false)) { Local.setFlag(context, Local.AUTO_DOWNLOAD_ROAMING, it) }
                Divider()
                SwitchRow("Always show subject field", checked = flag(Local.SHOW_SUBJECT, false), enabled = !flag(Local.SMS_ONLY, false)) { Local.setFlag(context, Local.SHOW_SUBJECT, it) }
                Divider()
                SwitchRow("Group conversations", "Send one picture message to everyone instead of separate texts.", flag(Local.GROUP_MMS, true), enabled = !flag(Local.SMS_ONLY, false)) { Local.setFlag(context, Local.GROUP_MMS, it) }
            }
        }
        item { SectionLabel("Other") }
        item {
            CardGroup {
                ListRow("Quick responses") { go(Route.Quick) }
                Divider()
                SwitchRow("Delete old messages", "Delete the oldest messages when a conversation passes 1,000 texts or 100 picture messages. Starred messages stay.",
                    flag(Local.DELETE_OLD, false)) { Local.setFlag(context, Local.DELETE_OLD, it) }
            }
        }
    }
}

@Composable
fun QuickScreen(back: () -> Unit) {
    val context = LocalContext.current
    val list = live(emptyList<Pair<Long, String>>()) { Local.quick(this) }
    var edit by remember { mutableStateOf<Pair<Long?, String>?>(null) }
    Page("Quick responses", back, actions = { IconButton({ edit = null to "" }) { Icon(Ic.Add, "Add quick response", tint = ui.text) } }) {
        if (list.isEmpty()) item { Empty("No quick responses") }
        item {
            CardGroup {
                list.forEachIndexed { i, (id, text) ->
                    if (i > 0) Divider()
                    ListRow(text, onClick = { edit = id to text }, trailing = { IconButton({ Local.deleteQuick(context, id) }) { Icon(Ic.Delete, "Delete", tint = ui.subtext) } })
                }
            }
        }
    }
    edit?.let { (id, text) ->
        TextPrompt(if (id == null) "Add quick response" else "Edit quick response", "Quick response", text, { edit = null }) { edit = null; Local.saveQuick(context, id, it) }
    }
}

/**
 * Settings as of the latest change. Lazy list rows only redraw when what they read changes, so they read
 * this snapshot instead of SharedPreferences directly.
 */
@Composable
private fun flags(): (String, Boolean) -> Boolean {
    val context = LocalContext.current
    val tick = Local.changes.collectAsState().value
    val all = remember(tick) { Local.prefs(context).all }
    return { key, default -> all[key] as? Boolean ?: default }
}
