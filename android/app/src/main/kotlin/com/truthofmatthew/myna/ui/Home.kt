package com.truthofmatthew.myna.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.relocation.bringIntoViewRequester
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truthofmatthew.myna.MainActivity
import com.truthofmatthew.myna.sms.Block
import com.truthofmatthew.myna.sms.Category
import com.truthofmatthew.myna.sms.Kinds
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.PaddingValues
import com.truthofmatthew.myna.sms.Contact
import com.truthofmatthew.myna.sms.Conversation
import com.truthofmatthew.myna.sms.Local
import com.truthofmatthew.myna.sms.Phone
import com.truthofmatthew.myna.sms.Sim

/** A conversation with everything its row shows already resolved. */
data class Item(val c: Conversation, val title: String, val photo: Uri?, val pinned: Boolean, val draft: String?, val sub: Int,
                val sender: String = "", val category: Long? = null, val filed: Boolean = false)

data class HomeData(
    val items: List<Item> = emptyList(),
    val categories: List<Category> = emptyList(),
    val sims: List<Sim> = emptyList(),
    val isDefault: Boolean = true,
    val canRead: Boolean = true,
    val loaded: Boolean = false,
)

/** The last list loaded, so coming back from a chat shows it at once while it refreshes. */
internal var lastHome = HomeData()

@Composable
fun HomeScreen(go: (Route) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val data = live(lastHome) {
        val pinned = Local.pinned(this)
        val drafts = Local.drafts(this)
        val cats = Local.categories(this)
        val filed = Local.senderCategories(this)
        // Blocked senders' conversations leave the list; Block numbers and spam still opens them.
        val blocked = Block.numbers(this).map { it.filter(Char::isDigit).takeLast(9).ifEmpty { it } }.toSet()
        val items = Phone.conversations(this).filterNot { c -> c.addresses.size == 1 && c.addresses[0].filter(Char::isDigit).takeLast(9).ifEmpty { c.addresses[0] } in blocked }.map { c ->
            val contact = if (c.addresses.size == 1) Phone.contact(this, c.addresses[0]) else null
            val known = contact != null || (c.addresses.size > 1 && c.addresses.any { Phone.contact(this, it) != null })
            val sender = Kinds.key(c.addresses)
            Item(c, Phone.title(this, c.addresses), contact?.photo, c.thread in pinned, drafts[c.thread], -1, sender,
                Kinds.resolve(cats, filed[sender], known, c.addresses.joinToString(" "), c.snippet), sender in filed)
        }.sortedWith(compareBy<Item> { if (it.pinned) pinned.indexOf(it.c.thread) else Int.MAX_VALUE }.thenByDescending { it.c.date })
        HomeData(items, cats, Phone.sims(this), Phone.isDefault(this), Phone.canRead(this), true)
            .also { lastHome = it }
    }
    var selecting by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(ui.background)) {
        if (tab == 0) Conversations(data, go, selecting) { selecting = it } else ContactsTab(go)
        // In selection mode the selection actions take the bottom of the screen.
        if (!selecting) BottomTabs(tab, data.items.sumOf { it.c.unread }) { tab = it }
    }
}

@Composable
private fun Conversations(data: HomeData, go: (Route) -> Unit, selecting: Boolean, setSelecting: (Boolean) -> Unit) {
    val context = LocalContext.current
    var category by rememberSaveable { mutableStateOf(-1L) }
    var sim by rememberSaveable { mutableStateOf(-1) }
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var selectMenu by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(false) }
    var addCategory by remember { mutableStateOf(false) }
    var pickCategory by remember { mutableStateOf(false) }
    // Picking conversations to put in a category you just opened or made.
    var addingTo by rememberSaveable { mutableStateOf<Long?>(null) }
    var chipMenu by remember { mutableStateOf<Category?>(null) }
    var renaming by remember { mutableStateOf<Category?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }

    // Which SIM each conversation last used, read in the background and only on a phone with two SIMs.
    val simOf = live(emptyMap<Long, Int>(), data.sims.size) { if (data.sims.size > 1) SimMap.read(this) else emptyMap() }
    val visible = data.categories.filter { !it.hidden }
    // -1 is All; a category that was hidden or deleted falls back to All. Adding to a category picks from All.
    val open = if (addingTo == null) visible.firstOrNull { it.id == category } else null
    val shown = data.items.filter { (open == null || it.category == open.id) && (!unreadOnly || it.c.unread > 0) }
        .let { list -> if (sim < 0) list else list.filter { item -> simOf[item.c.thread] == sim } }
    fun exit() { setSelecting(false); selected = emptySet(); addingTo = null }
    fun file(threads: Set<Long>, to: Long?) {
        val senders = data.items.filter { it.c.thread in threads }.map { it.sender }.distinct()
        val before = Local.senderCategories(context).filterKeys { it in senders }
        Local.assign(context, senders, to)
        val name = data.categories.firstOrNull { it.id == to }?.name ?: Local.categories(context).firstOrNull { it.id == to }?.name
        Undo.show(if (to == null) "Myna will sort ${conversations(senders.size)} again" else "Moved ${conversations(senders.size)} to $name") {
            Local.assign(context, senders - before.keys, null); before.forEach { (s, c) -> Local.assign(context, listOf(s), c) }
        }
    }
    androidx.activity.compose.BackHandler(selecting) { exit() }
    fun blockSelected() {
        val numbers = data.items.filter { it.c.thread in selected }.flatMap { it.c.addresses }.distinct()
        Thread { numbers.forEach { Block.block(context, it, true) } }.start()
        Undo.show(blockedMessage(true, numbers.size, data.isDefault)) { numbers.forEach { Block.block(context, it, false) }; Local.changed() }
        exit()
    }

    Box(Modifier.fillMaxSize()) {
        LargeTitleList(
            title = when {
                addingTo != null -> "Add to ${data.categories.firstOrNull { it.id == addingTo }?.name.orEmpty()}"
                selecting -> if (selected.isEmpty()) "Select conversations" else "${selected.size} selected"
                else -> "Messages"
            },
            subtitle = if (!selecting) data.items.sumOf { it.c.unread }.takeIf { it > 0 }?.let { "$it unread message${if (it == 1) "" else "s"}" } else null,
            below = if (selecting) null else ({
                if (sim >= 0) Chip("${data.sims.firstOrNull { it.sub == sim }?.name ?: "SIM"} ✕", true, contentDescription = "Remove SIM filter") { sim = -1 }
                if (unreadOnly) Chip("Unread ✕", true, contentDescription = "Remove unread filter") { unreadOnly = false }
                Chip("All", open == null, data.items.sumOf { it.c.unread }) { category = -1 }
                visible.forEach { c ->
                    Box {
                        Chip(c.name, open?.id == c.id, data.items.filter { it.category == c.id }.sumOf { it.c.unread }, onLong = { chipMenu = c }) { category = c.id }
                        DropdownMenu(chipMenu?.id == c.id, { chipMenu = null }, shape = RoundedCornerShape(20.dp), containerColor = ui.card) {
                            @Composable fun item(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text, fontSize = 16.sp) }, { chipMenu = null; action() })
                            item("Add conversations") { addingTo = c.id; setSelecting(true) }
                            item("Rename") { renaming = c }
                            item("Hide") { Local.hideCategory(context, c.id, true); Undo.show("Hid ${c.name}") { Local.hideCategory(context, c.id, false) } }
                            item("Delete") { val restore = Local.deleteCategory(context, c.id); Undo.show("Deleted ${c.name}", restore) }
                            item("Edit categories") { go(Route.Categories) }
                        }
                    }
                }
                Chip("+", false, contentDescription = "New category") { addCategory = true }
            }),
            bar = { collapsed ->
                if (selecting && addingTo != null) {
                    Spacer(Modifier.weight(1f))
                    TextButton(::exit) { Text("Cancel", color = ui.text, fontSize = 16.sp) }
                    return@LargeTitleList
                }
                if (selecting) {
                    Checkbox(selected.size == shown.size && shown.isNotEmpty(), { all -> selected = if (all) shown.map { it.c.thread }.toSet() else emptySet() })
                    Text("All", color = ui.text)
                    Spacer(Modifier.weight(1f))
                    TextButton(::exit) { Text("Cancel", color = ui.text, fontSize = 16.sp) }
                    Box {
                        IconButton({ selectMenu = true }) { Icon(Ic.More, "Selection options", tint = ui.text) }
                        DropdownMenu(selectMenu, { selectMenu = false }, shape = RoundedCornerShape(20.dp), containerColor = ui.card) {
                            @Composable fun item(text: String, enabled: Boolean = true, action: () -> Unit) =
                                DropdownMenuItem({ Text(text, fontSize = 16.sp) }, { selectMenu = false; action() }, enabled = enabled)
                            item("Select all") { selected = shown.map { it.c.thread }.toSet() }
                            item("Deselect all", selected.isNotEmpty()) { selected = emptySet() }
                            item("Select unread") { selected = shown.filter { it.c.unread > 0 }.map { it.c.thread }.toSet() }
                            item("Mark selected as read", selected.isNotEmpty()) {
                                val t = selected; Thread { t.forEach { Phone.markRead(context, it) }; Local.changed() }.start(); exit()
                            }
                            item("Block selected", selected.isNotEmpty()) { blockSelected() }
                            item("Delete selected", selected.isNotEmpty()) { confirmDelete = true }
                        }
                    }
                    return@LargeTitleList
                }
                Spacer(Modifier.weight(1f))
                IconButton({ filter = true }) { Icon(Ic.Filter, "Filter", tint = if (sim >= 0 || unreadOnly) ui.accent else ui.text) }
                IconButton({ go(Route.Search) }) { Icon(Ic.Search, "Search", tint = ui.text) }
                Box {
                    IconButton({ menu = true }) { Icon(Ic.More, "More options", tint = ui.text) }
                    DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp), containerColor = ui.card) {
                        @Composable fun item(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text, fontSize = 16.sp) }, { menu = false; action() })
                        item("Select") { setSelecting(true) }
                        item("Mark all as read") { Thread { data.items.filter { it.c.unread > 0 }.forEach { Phone.markRead(context, it.c.thread) }; Local.changed() }.start() }
                        item("Edit categories") { go(Route.Categories) }
                        item("Reorder pinned") { go(Route.Pinned) }
                        item("Starred messages") { go(Route.Starred) }
                        item("Scheduled messages") { go(Route.Scheduled) }
                        item("Blocked messages") { go(Route.Blocked) }
                        item("Trash") { go(Route.Trash) }
                        item("Mac connection") { context.startActivity(Intent(context, MainActivity::class.java)) }
                        item("Settings") { go(Route.Settings) }
                    }
                }
            },
        ) {
            if (!data.canRead) item { Banner("Allow access to your messages", "Myna needs to read your texts and contacts to show your conversations.", "Allow") { context.activity.askPermissions() } }
            else if (!data.isDefault && data.loaded) item {
                Banner("Myna isn't your default messaging app", "You can read and send from here. To get notifications, delete, mark read and receive picture messages in Myna, make it the default.", "Set as default") { context.activity.becomeDefault() }
            }
            if (open != null && !selecting) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (open.rule == null) "" else ruleText(open.rule), Modifier.weight(1f), fontSize = 13.sp, color = ui.subtext)
                    TextButton({ addingTo = open.id; setSelecting(true) }) { Text("Add conversations", color = ui.accent) }
                }
            }
            if (data.loaded && shown.isEmpty()) item {
                Empty(when {
                    data.items.isEmpty() -> "No conversations"
                    unreadOnly -> "No unread conversations"
                    open != null -> "Nothing in ${open.name} yet"
                    else -> "No conversations from this SIM"
                })
            }
            val pinned = shown.filter { it.pinned }
            val rest = shown.filter { !it.pinned }
            listOf(pinned, rest).filter { it.isNotEmpty() }.forEach { group ->
                itemsIndexed(group, key = { _, it -> it.c.thread }) { i, item ->
                    Column(Modifier.cardItem(i == 0, i == group.lastIndex)) {
                        if (i > 0) Divider(start = 88.dp)
                        SwipeRow(item, enabled = !selecting, isDefault = data.isDefault) {
                            ConversationRow(item, data.sims.firstOrNull { it.sub == simOf[item.c.thread] }?.name, selecting, item.c.thread in selected,
                                onClick = {
                                    if (selecting) selected = selected.toggle(item.c.thread)
                                    else go(Route.Chat(item.c.thread, item.c.addresses))
                                },
                                onLong = { setSelecting(true); selected = selected + item.c.thread })
                        }
                    }
                }
            }
        }

        if (!selecting) Box(Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 20.dp, bottom = 92.dp)
            .size(64.dp).shadow(8.dp, CircleShape).clip(CircleShape).background(ui.card).clickable { go(Route.New()) }, contentAlignment = Alignment.Center) {
            Icon(Ic.Compose, "Compose new message", Modifier.size(30.dp), tint = ui.text)
        }

        AnimatedVisibility(addingTo != null && selected.isNotEmpty(), Modifier.align(Alignment.BottomCenter)) {
            Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 16.dp)) {
                PillButton("Add ${conversations(selected.size)}") { file(selected, addingTo); category = addingTo ?: -1; exit() }
            }
        }
        AnimatedVisibility(addingTo == null && selecting && selected.isNotEmpty(), Modifier.align(Alignment.BottomCenter)) {
            val items = data.items.filter { it.c.thread in selected }
            val allPinned = items.all { it.pinned }
            val anyUnread = items.any { it.c.unread > 0 }
            BottomActions(
                listOf(
                    Triple("Move", Ic.Label) { pickCategory = true },
                    Triple(if (allPinned) "Unpin" else "Pin", Ic.Pin) { Local.pin(context, selected, !allPinned); exit() },
                    Triple("Block", Ic.Block) { blockSelected() },
                    Triple("Delete", Ic.Delete) {
                        if (data.isDefault && Local.trashOn(context)) { val t = selected; deleteWithUndo(context, conversations(t.size)) { t.forEach { Phone.deleteThread(context, it) } }; exit() }
                        else confirmDelete = true
                    },
                    Triple("More", Ic.More) { more = true },
                ),
            )
            DropdownMenu(more, { more = false }, containerColor = ui.card) {
                DropdownMenuItem({ Text("Select all") }, { more = false; selected = shown.map { it.c.thread }.toSet() })
                DropdownMenuItem({ Text("Deselect all") }, { more = false; selected = emptySet() })
                DropdownMenuItem({ Text(if (anyUnread) "Mark as read" else "Mark as unread") }, {
                    more = false; val threads = selected
                    Thread { threads.forEach { if (anyUnread) Phone.markRead(context, it) else Phone.markUnread(context, it) }; Local.changed() }.start(); exit()
                })
                if (items.size == 1 && items[0].c.addresses.size == 1) DropdownMenuItem({ Text("Add to contacts") }, {
                    more = false; addContact(context, items[0].c.addresses[0]); exit()
                })
            }
        }
    }

    if (confirmDelete) Confirm(
        title = "Delete ${selected.size} conversation${if (selected.size == 1) "" else "s"}?",
        text = if (!data.isDefault) "Only your default messaging app can delete. Make Myna the default first." else if (Local.trashOn(context)) "They'll be in Trash for 30 days." else "This can't be undone.",
        action = if (data.isDefault) "Delete" else "Set as default",
        onDismiss = { confirmDelete = false },
    ) {
        confirmDelete = false
        if (!data.isDefault) context.activity.becomeDefault()
        else { val t = selected; Thread { t.forEach { Phone.deleteThread(context, it) }; Local.changed() }.start(); exit() }
    }

    if (filter) AlertDialog(onDismissRequest = { filter = false }, containerColor = ui.card,
        title = { Text("Filter conversations", fontSize = 18.sp) },
        text = {
            Column {
                Radio("All SIMs", sim < 0) { sim = -1 }
                data.sims.forEach { s -> Radio(s.name, sim == s.sub) { sim = s.sub } }
                Spacer(Modifier.height(8.dp))
                SwitchRow("Unread only", checked = unreadOnly) { unreadOnly = it }
            }
        },
        confirmButton = { TextButton({ filter = false }) { Text("Done") } })

    // A new category opens empty, ready for you to pick what goes in it.
    if (addCategory) TextPrompt("New category", "Name", "", onDismiss = { addCategory = false }) { name ->
        addCategory = false; val id = Local.addCategory(context, name); category = id; addingTo = id; setSelecting(true)
    }
    renaming?.let { c -> TextPrompt("Rename category", "Name", c.name, { renaming = null }) { renaming = null; Local.renameCategory(context, c.id, it) } }

    if (pickCategory) {
        val items = data.items.filter { it.c.thread in selected }
        CategorySheet(data.categories, items.map { it.category }.distinct().singleOrNull(), items.any { it.filed }, onDismiss = { pickCategory = false }) { to ->
            pickCategory = false; file(selected, to); exit()
        }
    }
}

private fun <T> Set<T>.toggle(x: T) = if (x in this) this - x else this + x

/**
 * The SIM each conversation last used: one pass over the texts instead of a query per conversation, and after that only
 * over the texts that came since.
 */
private object SimMap {
    private val sims = HashMap<Long, Int>()
    private var lastId = 0L

    @Synchronized fun read(context: android.content.Context): Map<Long, Int> {
        context.contentResolver.query(android.provider.Telephony.Sms.CONTENT_URI, arrayOf("_id", "thread_id", "sub_id"), "sub_id >= 0 AND _id > $lastId", null, "date ASC")?.use { c ->
            while (c.moveToNext()) { sims[c.getLong(1)] = c.getInt(2); lastId = maxOf(lastId, c.getLong(0)) }
        }
        return HashMap(sims)
    }
}

/** Swipe right to call, left to mark read or unread; the row springs back either way. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRow(item: Item, enabled: Boolean, isDefault: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val canCall = item.c.addresses.size == 1
    val state = androidx.compose.material3.rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        when (value) {
            androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd ->
                if (canCall) context.startActivity(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:${item.c.addresses[0]}")))
            androidx.compose.material3.SwipeToDismissBoxValue.EndToStart -> {
                if (!isDefault) Undo.show("Make Myna your default messaging app to mark messages read")
                else Thread { if (item.c.unread > 0) Phone.markRead(context, item.c.thread) else Phone.markUnread(context, item.c.thread); Local.changed() }.start()
            }
            else -> {}
        }
        false
    })
    androidx.compose.material3.SwipeToDismissBox(state, enableDismissFromStartToEnd = enabled && canCall, enableDismissFromEndToStart = enabled,
        backgroundContent = {
            val toCall = state.dismissDirection == androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd
            Row(Modifier.fillMaxSize().background(if (toCall) Color(0xFF3DB85C) else ui.accent).padding(horizontal = 28.dp),
                horizontalArrangement = if (toCall) Arrangement.Start else Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Icon(if (toCall) Ic.Call else Ic.ReadAll, null, tint = Color.White)
                Text(if (toCall) "  Call" else if (item.c.unread > 0) "  Mark as read" else "  Mark as unread", color = Color.White, fontSize = 15.sp)
            }
        }) { Box(Modifier.background(ui.card)) { content() } }
}

@Composable
fun ConversationRow(item: Item, sim: String?, selecting: Boolean, checked: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    val context = LocalContext.current
    val c = item.c
    Row(Modifier.fillMaxWidth().background(if (checked) ui.pressed else Color.Transparent).combinedClickableSafe(onClick, onLong)
        .padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selecting) { Checkbox(checked, { onClick() }); Spacer(Modifier.width(4.dp)) }
        Avatar(item.title, item.photo, 52.dp, group = c.addresses.size > 1)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ui.text)
                if (sim != null) Text(sim, Modifier.padding(horizontal = 8.dp).widthIn(max = 90.dp), fontSize = 12.sp, color = ui.subtext, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(remember(c.date) { shortTime(context, c.date) }, fontSize = 14.sp, color = if (c.unread > 0) ui.accent else ui.subtext)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val snippet = when {
                    item.draft != null -> "Draft: ${item.draft}"
                    c.snippet.isNotBlank() -> c.snippet
                    c.hasAttachment -> "Attachment"
                    else -> ""
                }
                Text(snippet, Modifier.weight(1f).padding(top = 2.dp), fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (item.draft != null) ui.badge else ui.subtext, lineHeight = 20.sp)
                if (c.error) Icon(Ic.Error, "Not sent", Modifier.padding(start = 6.dp).size(18.dp), tint = Color(0xFFE5484D))
                if (c.unread > 0) Box(Modifier.padding(start = 8.dp)) { Badge(c.unread) }
                else if (item.pinned) Icon(Ic.Pin, "Pinned", Modifier.padding(start = 8.dp).size(18.dp), tint = ui.subtext)
            }
        }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, unread: Int = 0, onLong: (() -> Unit)? = null, contentDescription: String? = null, onClick: () -> Unit) {
    // A chip you pick scrolls into view, even a new category at the end of the row. Not when the screen first
    // shows: that would also scroll the conversation list back to the top on returning from a chat.
    val seen = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(on) { if (on && shown) seen.bringIntoView(); shown = true }
    Row(Modifier.bringIntoViewRequester(seen).padding(end = 6.dp).clip(CircleShape).background(if (on) ui.chip else Color.Transparent)
        .then(if (on) Modifier else Modifier.border(1.dp, ui.divider, CircleShape)).combinedClickableSafe(onClick, onLong)
        .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
        .padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = ui.text, fontSize = 17.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
        if (unread > 0) Text(" $unread", color = ui.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Banner(title: String, text: String, action: String, onClick: () -> Unit) = CardGroup {
    Column(Modifier.padding(20.dp)) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = ui.text)
        Text(text, Modifier.padding(top = 6.dp, bottom = 12.dp), fontSize = 14.sp, color = ui.subtext)
        PillButton(action, onClick = onClick)
    }
}

@Composable
fun BottomActions(actions: List<Triple<String, androidx.compose.ui.graphics.vector.ImageVector, () -> Unit>>) {
    Row(Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 16.dp).shadow(10.dp, CircleShape).clip(CircleShape)
        .background(ui.card).padding(horizontal = 8.dp, vertical = 6.dp)) {
        actions.forEach { (label, icon, action) ->
            Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = action).padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, null, Modifier.size(22.dp), tint = ui.text)
                Text(label, fontSize = 12.sp, color = ui.text)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.BottomTabs(tab: Int, unread: Int, onTab: (Int) -> Unit) {
    Row(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 12.dp)
        .shadow(10.dp, CircleShape).clip(CircleShape).background(ui.card).padding(6.dp)) {
        listOf("Conversations" to Ic.Chat, "Contacts" to Ic.Person).forEachIndexed { i, (label, icon) ->
            Column(Modifier.clip(CircleShape).background(if (tab == i) ui.chip else Color.Transparent).clickable { onTab(i) }
                .padding(horizontal = 26.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box {
                    Icon(icon, null, Modifier.size(24.dp), tint = ui.text)
                    if (i == 0 && unread > 0) Box(Modifier.align(Alignment.TopEnd).padding(start = 18.dp).offsetBadge()) { Badge(unread) }
                }
                Text(label, fontSize = 13.sp, color = ui.text, fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

private fun Modifier.offsetBadge() = this.then(Modifier.padding(bottom = 10.dp))

@Composable
private fun ContactsTab(go: (Route) -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val contacts = live(emptyList<Contact>()) { Phone.allContacts(this) }
    val shown = contacts.filter { query.isBlank() || it.name.contains(query, true) || it.number.filter(Char::isDigit).contains(query.filter(Char::isDigit).ifEmpty { "\u0000" }) }
    LargeTitleList("Contacts", "${contacts.size} contacts", bar = {
        OutlinedTextField(query, { query = it }, Modifier.weight(1f), placeholder = { Text("Search") }, singleLine = true,
            leadingIcon = { Icon(Ic.Search, null) }, shape = CircleShape)
        IconButton({ context.startActivity(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)) }) { Icon(Ic.Add, "Add contact", tint = ui.text) }
    }) {
        if (shown.isEmpty()) item { Empty(if (contacts.isEmpty()) "No contacts" else "No results") }
        items(shown, key = { it.name + it.number }) { c ->
            Row(Modifier.fillMaxWidth().clickable { openChat(context, listOf(c.number), go) }
                .padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(c.name, c.photo, 44.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontSize = 17.sp, color = ui.text)
                    Text(c.number, fontSize = 13.sp, color = ui.subtext)
                }
            }
        }
    }
}

/** What blocking did: phone-wide as the default SMS app, otherwise only in Myna until it becomes the default. */
fun blockedMessage(on: Boolean, count: Int, phoneWide: Boolean): String {
    val who = if (count == 1) "this number" else "$count numbers"
    return when {
        !on -> "Unblocked $who"
        phoneWide -> "Blocked $who. Its texts and calls won't reach you."
        else -> "Blocked $who in Myna. Make Myna your default messaging app to block it for the whole phone."
    }
}

fun addContact(context: android.content.Context, number: String) = context.startActivity(
    Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE).putExtra(ContactsContract.Intents.Insert.PHONE, number))

@Composable
fun Radio(text: String, on: Boolean, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically) { RadioButton(on, onClick); Text(text, fontSize = 17.sp, color = ui.text) }

@Composable
fun Confirm(title: String, text: String?, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) =
    AlertDialog(onDismissRequest = onDismiss, containerColor = ui.card, title = { Text(title, fontSize = 18.sp) }, text = text?.let { { Text(it) } },
        confirmButton = { TextButton(onConfirm) { Text(action, color = if (action == "Delete") Color(0xFFE5484D) else ui.accent) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = ui.text) } })

@Composable
fun TextPrompt(title: String, label: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = ui.card, title = { Text(title, fontSize = 18.sp) },
        text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = false) },
        confirmButton = { TextButton({ onDone(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = ui.text) } })
}

fun conversations(n: Int) = "$n conversation${if (n == 1) "" else "s"}"

fun ruleShort(rule: String?) = when (rule) {
    Kinds.CONTACTS -> "Automatic: saved contacts"
    Kinds.BANKS -> "Automatic: banks"
    Kinds.OTHER -> "Automatic: everything else"
    else -> "Only what you add"
}

fun ruleText(rule: String?) = when (rule) {
    Kinds.CONTACTS -> "Saved contacts land here on their own"
    Kinds.BANKS -> "Banks land here on their own"
    Kinds.OTHER -> "Anything no other category takes lands here"
    else -> "Only what you put here"
}

/** Where a conversation goes. One tap moves it and closes; "Let Myna sort it" hands it back to the rules. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CategorySheet(categories: List<Category>, current: Long?, filed: Boolean, onDismiss: () -> Unit, onPick: (Long?) -> Unit) {
    val context = LocalContext.current
    var naming by remember { mutableStateOf(false) }
    androidx.compose.material3.ModalBottomSheet(onDismiss, containerColor = ui.card) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 28.dp)) {
            Text("Move to", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = ui.text)
            Spacer(Modifier.height(14.dp))
            androidx.compose.foundation.layout.FlowRow(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { c -> Chip(c.name, c.id == current) { onPick(c.id) } }
                Chip("+ New", false) { naming = true }
            }
            Spacer(Modifier.height(10.dp))
            if (filed) TextButton({ onPick(null) }, contentPadding = PaddingValues(0.dp)) { Text("Let Myna sort it", color = ui.accent, fontSize = 16.sp) }
            Text("Myna puts saved contacts and banks in place on its own. Where you move something, it stays.", fontSize = 13.sp, color = ui.subtext)
        }
    }
    if (naming) TextPrompt("New category", "Name", "", { naming = false }) { name -> naming = false; onPick(Local.addCategory(context, name)) }
}
