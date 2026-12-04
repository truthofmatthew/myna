package com.truthofmatthew.myna.ui

import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import com.truthofmatthew.myna.sms.Contact
import com.truthofmatthew.myna.sms.Conversation
import com.truthofmatthew.myna.sms.Local
import com.truthofmatthew.myna.sms.Phone
import com.truthofmatthew.myna.sms.Sim

/** A conversation with everything its row shows already resolved. */
data class Item(val c: Conversation, val title: String, val photo: Uri?, val pinned: Boolean, val draft: String?, val categories: Set<Long>, val sub: Int,
                val kind: Int = com.truthofmatthew.myna.sms.Kinds.OTHER)

data class HomeData(
    val items: List<Item> = emptyList(),
    val categories: List<Category> = emptyList(),
    val sims: List<Sim> = emptyList(),
    val isDefault: Boolean = true,
    val canRead: Boolean = true,
    val categoriesOn: Boolean = false,
    val loaded: Boolean = false,
)

/** The last list loaded, so coming back from a chat shows it at once while it refreshes. */
private var lastHome = HomeData()

@Composable
fun HomeScreen(go: (Route) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val data = live(lastHome) {
        val pinned = Local.pinned(this)
        val drafts = Local.drafts(this)
        val cats = Local.threadCategories(this)
        // Blocked senders' conversations leave the list; Block numbers and spam still opens them.
        val blocked = Block.numbers(this).map { it.filter(Char::isDigit).takeLast(9).ifEmpty { it } }.toSet()
        val items = Phone.conversations(this).filterNot { c -> c.addresses.size == 1 && c.addresses[0].filter(Char::isDigit).takeLast(9).ifEmpty { c.addresses[0] } in blocked }.map { c ->
            val contact = if (c.addresses.size == 1) Phone.contact(this, c.addresses[0]) else null
            val known = contact != null || (c.addresses.size > 1 && c.addresses.any { Phone.contact(this, it) != null })
            Item(c, Phone.title(this, c.addresses), contact?.photo, c.thread in pinned, drafts[c.thread], cats[c.thread].orEmpty(), -1,
                com.truthofmatthew.myna.sms.Kinds.of(c.addresses.joinToString(" "), known, c.snippet))
        }.sortedWith(compareBy<Item> { if (it.pinned) pinned.indexOf(it.c.thread) else Int.MAX_VALUE }.thenByDescending { it.c.date })
        HomeData(items, Local.categories(this), Phone.sims(this), Phone.isDefault(this), Phone.canRead(this), Local.flag(this, Local.CATEGORIES, false), true)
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
    var confirmDelete by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }

    // Which SIM each conversation last used, read in the background and only while the SIM filter is on.
    val simOf = live(emptyMap<Long, Int>(), sim >= 0) { if (sim >= 0) simMap(this) else emptyMap() }
    // category: -1 All, -2 Contacts, -3 Banks, -4 Other (built in), or one of your own categories' ids.
    val shown = data.items.filter {
        val inCategory = when (category) {
            -1L -> true
            -2L -> it.kind == com.truthofmatthew.myna.sms.Kinds.CONTACT
            -3L -> it.kind == com.truthofmatthew.myna.sms.Kinds.BANK
            -4L -> it.kind == com.truthofmatthew.myna.sms.Kinds.OTHER
            else -> category in it.categories
        }
        inCategory && (!unreadOnly || it.c.unread > 0)
    }
        .let { list -> if (sim < 0) list else list.filter { item -> simOf[item.c.thread] == sim } }
    fun exit() { setSelecting(false); selected = emptySet() }
    androidx.activity.compose.BackHandler(selecting) { exit() }
    fun blockSelected() {
        val numbers = data.items.filter { it.c.thread in selected }.flatMap { it.c.addresses }.distinct()
        Thread { numbers.forEach { Block.block(context, it, true) } }.start()
        android.widget.Toast.makeText(context, blockedMessage(true, numbers.size, data.isDefault), android.widget.Toast.LENGTH_LONG).show()
        exit()
    }

    Box(Modifier.fillMaxSize()) {
        LargeTitleList(
            title = if (selecting) (if (selected.isEmpty()) "Select conversations" else "${selected.size} selected") else "Messages",
            subtitle = if (!selecting) data.items.sumOf { it.c.unread }.takeIf { it > 0 }?.let { "$it unread message${if (it == 1) "" else "s"}" } else null,
            bar = { collapsed ->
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
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    run {
                        Chip("All", category == -1L) { category = -1 }
                        Chip("Contacts", category == -2L) { category = -2 }
                        Chip("Banks", category == -3L) { category = -3 }
                        Chip("Other", category == -4L) { category = -4 }
                        if (data.categoriesOn) {
                            data.categories.forEach { c -> Chip(c.name, category == c.id) { category = c.id } }
                            IconButton({ addCategory = true }) { Icon(Ic.Add, "Add category", tint = ui.text) }
                        }
                    }
                }
                IconButton({ filter = true }) { Icon(Ic.Filter, "Filter", tint = if (sim >= 0 || unreadOnly) ui.accent else ui.text) }
                IconButton({ go(Route.Search) }) { Icon(Ic.Search, "Search", tint = ui.text) }
                Box {
                    IconButton({ menu = true }) { Icon(Ic.More, "More options", tint = ui.text) }
                    DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp), containerColor = ui.card) {
                        @Composable fun item(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text, fontSize = 16.sp) }, { menu = false; action() })
                        item("Select") { setSelecting(true) }
                        item("Delete") { setSelecting(true) }
                        item("Mark all as read") { Thread { data.items.filter { it.c.unread > 0 }.forEach { Phone.markRead(context, it.c.thread) }; Local.changed() }.start() }
                        if (data.categoriesOn) item("Edit categories") { go(Route.Categories) }
                        item("Reorder pinned") { go(Route.Pinned) }
                        item("Starred messages") { go(Route.Starred) }
                        item("Scheduled messages") { go(Route.Scheduled) }
                        item("Blocked messages") { go(Route.Blocked) }
                        if (Local.trashOn(context)) item("Trash") { go(Route.Trash) }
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
            if (data.loaded && shown.isEmpty()) item { Empty(if (data.items.isEmpty()) "No conversations" else "No conversations here") }
            val pinned = shown.filter { it.pinned }
            val rest = shown.filter { !it.pinned }
            listOf(pinned, rest).filter { it.isNotEmpty() }.forEach { group ->
                itemsIndexed(group, key = { _, it -> it.c.thread }) { i, item ->
                    Column(Modifier.cardItem(i == 0, i == group.lastIndex)) {
                        if (i > 0) Divider(start = 88.dp)
                        SwipeRow(item, enabled = !selecting, isDefault = data.isDefault) {
                            ConversationRow(item, selecting, item.c.thread in selected,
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

        AnimatedVisibility(selecting && selected.isNotEmpty(), Modifier.align(Alignment.BottomCenter)) {
            val items = data.items.filter { it.c.thread in selected }
            val allPinned = items.all { it.pinned }
            val anyUnread = items.any { it.c.unread > 0 }
            BottomActions(
                listOf(
                    Triple(if (allPinned) "Unpin" else "Pin", Ic.Pin) { Local.pin(context, selected, !allPinned); exit() },
                    Triple(if (anyUnread) "Read" else "Unread", Ic.ReadAll) {
                        val threads = selected
                        Thread { threads.forEach { if (anyUnread) Phone.markRead(context, it) else Phone.markUnread(context, it) }; Local.changed() }.start(); exit()
                    },
                    Triple("Block", Ic.Block) { blockSelected() },
                    Triple("Delete", Ic.Delete) { confirmDelete = true },
                    Triple("More", Ic.More) { more = true },
                ),
            )
            DropdownMenu(more, { more = false }, containerColor = ui.card) {
                DropdownMenuItem({ Text("Select all") }, { more = false; selected = shown.map { it.c.thread }.toSet() })
                DropdownMenuItem({ Text("Deselect all") }, { more = false; selected = emptySet() })
                if (data.categoriesOn) DropdownMenuItem({ Text("Change category") }, { more = false; pickCategory = true })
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
        title = { Text("Choose what to show in the All tab", fontSize = 18.sp) },
        text = {
            Column {
                Radio("All SIMs", sim < 0) { sim = -1 }
                data.sims.forEach { s -> Radio(s.name, sim == s.sub) { sim = s.sub } }
                Spacer(Modifier.height(8.dp))
                SwitchRow("Unread only", checked = unreadOnly) { unreadOnly = it }
            }
        },
        confirmButton = { TextButton({ filter = false }) { Text("Done") } })

    if (addCategory) TextPrompt("Add category", "Category name", "", onDismiss = { addCategory = false }) { name ->
        addCategory = false; if (name.isNotBlank()) Local.addCategory(context, name)
    }

    if (pickCategory) CategoryPicker(data.categories, data.items.filter { it.c.thread in selected }.flatMap { it.categories }.toSet(),
        onDismiss = { pickCategory = false }) { chosen -> Local.setCategories(context, selected, chosen); pickCategory = false; exit() }
}

private fun <T> Set<T>.toggle(x: T) = if (x in this) this - x else this + x

/** The SIM each conversation last used: one pass over the texts instead of a query per conversation. */
private fun simMap(context: android.content.Context): Map<Long, Int> = buildMap {
    context.contentResolver.query(android.provider.Telephony.Sms.CONTENT_URI, arrayOf("thread_id", "sub_id"), null, null, "date DESC")?.use { c ->
        while (c.moveToNext()) if (!containsKey(c.getLong(0))) put(c.getLong(0), c.getInt(1))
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
                if (!isDefault) android.widget.Toast.makeText(context, "Make Myna your default messaging app to mark messages read", android.widget.Toast.LENGTH_SHORT).show()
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
fun ConversationRow(item: Item, selecting: Boolean, checked: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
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
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) =
    Box(Modifier.padding(end = 6.dp).clip(CircleShape).background(if (on) ui.chip else Color.Transparent)
        .then(if (on) Modifier else Modifier.border(1.dp, ui.divider, CircleShape)).clickable(onClick = onClick)
        .padding(horizontal = 18.dp, vertical = 10.dp)) {
        Text(text, color = ui.text, fontSize = 17.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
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

@Composable
fun CategoryPicker(categories: List<Category>, current: Set<Long>, onDismiss: () -> Unit, onDone: (Set<Long>) -> Unit) {
    var chosen by remember { mutableStateOf(current) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = ui.card, title = { Text("Change category", fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (categories.isEmpty()) Text("No categories yet. Add one with + next to All.", color = ui.subtext)
                categories.forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { chosen = chosen.toggle(c.id) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(c.id in chosen, { chosen = chosen.toggle(c.id) }); Text(c.name, fontSize = 17.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton({ onDone(chosen) }) { Text("Done") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel", color = ui.text) } })
}
