package com.truthofmatthew.myna.ui

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.SmsMessage
import android.util.Patterns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.truthofmatthew.myna.sms.Block
import com.truthofmatthew.myna.sms.Local
import com.truthofmatthew.myna.sms.Message
import com.truthofmatthew.myna.sms.Mms
import com.truthofmatthew.myna.sms.Notify
import com.truthofmatthew.myna.sms.Part
import com.truthofmatthew.myna.sms.Phone
import com.truthofmatthew.myna.sms.Schedule
import com.truthofmatthew.myna.sms.Scheduled
import com.truthofmatthew.myna.sms.Send
import com.truthofmatthew.myna.sms.Sim
import com.truthofmatthew.myna.sms.replySub
import kotlinx.coroutines.launch
import java.util.Calendar

data class ChatData(
    val addresses: List<String> = emptyList(),
    val messages: List<Message> = emptyList(),
    val scheduled: List<Scheduled> = emptyList(),
    val starred: Set<String> = emptySet(),
    val sims: List<Sim> = emptyList(),
    val names: Map<String, String> = emptyMap(),
    val photo: Uri? = null,
    val pinned: Boolean = false,
    val blocked: Boolean = false,
    val keptQuiet: Boolean = false,
    val known: Boolean = true,
    val isDefault: Boolean = true,
    val categories: List<com.truthofmatthew.myna.sms.Category> = emptyList(),
    val category: Long? = null,
    val filed: Boolean = false,
    val loaded: Boolean = false,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(route: Route.Chat, go: (Route) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    val thread = route.thread
    // Older messages load in pages as you scroll up (see the effect below the list state).
    var limit by remember(thread) { mutableIntStateOf(PAGE) }
    val data = live(ChatData(), thread, limit) {
        val addresses = route.addresses.ifEmpty { Phone.addressesOf(this, thread) }
        val blocked = addresses.size == 1 && Block.isBlocked(this, addresses[0])
        val aside = if (blocked) Phone.blockedTexts(this).filter { Block.same(it.address, addresses[0]) } else emptyList()
        val all = (Phone.messages(this, thread, limit, addresses) + aside).sortedBy { it.date }
        val known = addresses.size != 1 || Phone.contact(this, addresses[0]) != null
        val cats = Local.categories(this)
        val manual = Local.senderCategories(this)[com.truthofmatthew.myna.sms.Kinds.key(addresses)]
        val category = com.truthofmatthew.myna.sms.Kinds.resolve(cats, manual, addresses.any { Phone.contact(this, it) != null },
            addresses.joinToString(" "), all.maxByOrNull { it.date }?.body.orEmpty())
        ChatData(addresses, all, Local.scheduled(this).filter { s -> s.addresses.toSet() == addresses.toSet() }, Local.starred(this), Phone.sims(this),
            addresses.associateWith { Phone.name(this, it) }, addresses.singleOrNull()?.let { Phone.contact(this, it)?.photo },
            thread in Local.pinned(this), blocked, blocked && Block.handles(this),
            known, Phone.isDefault(this), cats, category, manual != null, true)
    }
    val addresses = route.addresses.ifEmpty { data.addresses }
    val title = addresses.joinToString(", ") { data.names[it] ?: it }

    // Opening a chat reads it, like Samsung Messages; new texts that arrive while it's open are read too.
    LaunchedEffect(data.messages.size) {
        if (data.messages.any { it.incoming && !it.read }) Thread { Phone.markRead(context, thread) }.start()
        Notify.cancel(context, thread)
    }
    DisposableEffect(thread) {
        MessagesActivity.visibleThread = thread
        onDispose { MessagesActivity.visibleThread = -1 }
    }

    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var searching by remember { mutableStateOf(route.focus != null) }
    var query by remember { mutableStateOf("") }
    var hit by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<Message?>(null) }
    var selectText by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<List<Message>?>(null) }
    var pickCategory by remember { mutableStateOf(false) }
    var scale by remember { mutableFloatStateOf(Local.prefs(context).getFloat("chat_scale", 1f)) }
    val list = rememberLazyListState()
    var firstUnread by remember(thread) { mutableStateOf<String?>(null) }
    var unreadChecked by remember(thread) { mutableStateOf(false) }
    if (data.loaded && !unreadChecked) {
        unreadChecked = true
        firstUnread = data.messages.firstOrNull { it.incoming && !it.read }?.key
    }
    val scope = rememberCoroutineScope()

    // Newest at the bottom: the list is reversed so it opens there.
    val rows = remember(data.messages, data.scheduled) {
        data.messages.map { ChatRow.Msg(it) } + data.scheduled.map { ChatRow.Later(it) }
    }.asReversed()
    val hits = remember(query, rows) { if (query.length < 2) emptyList() else rows.indices.filter { (rows[it] as? ChatRow.Msg)?.m?.body?.let { b -> com.truthofmatthew.myna.sms.Words.has(b, query) } == true } }
    LaunchedEffect(route.focus, rows.size) {
        val key = route.focus ?: return@LaunchedEffect
        val at = rows.indexOfFirst { (it as? ChatRow.Msg)?.m?.key == key }
        // A search result older than what's loaded: load more until it's there.
        if (at >= 0) list.scrollToItem(at) else if (data.loaded && data.messages.size >= limit) limit += PAGE * 3
    }
    // Near the oldest loaded message: load the next page.
    val nearOldest by remember { androidx.compose.runtime.derivedStateOf {
        val info = list.layoutInfo
        info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 15
    } }
    LaunchedEffect(nearOldest, data.messages.size) { if (nearOldest && data.loaded && data.messages.size >= limit) limit += PAGE }
    LaunchedEffect(hits, hit) { hits.getOrNull(hit)?.let { list.animateScrollToItem(it) } }

    Column(Modifier.fillMaxSize().background(ui.background).windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
        // Top bar.
        Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (selecting) { selecting = false; selected = emptySet() } else if (searching) { searching = false; query = "" } else back() }) {
                Icon(Ic.Back, "Back", tint = ui.text)
            }
            when {
                selecting -> Text(if (selected.isEmpty()) "Select messages" else "${selected.size} selected", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = ui.text)
                searching -> {
                    BasicTextField(query, { query = it; hit = 0 }, Modifier.weight(1f).clip(CircleShape).background(ui.chip).padding(horizontal = 16.dp, vertical = 10.dp),
                        singleLine = true, textStyle = TextStyle(fontFamily = Vazir, textDirection = androidx.compose.ui.text.style.TextDirection.Content, color = ui.text, fontSize = 17.sp), cursorBrush = SolidColor(ui.accent),
                        decorationBox = { inner -> if (query.isEmpty()) Text("Search messages", color = ui.subtext, fontSize = 17.sp); inner() })
                    Text(if (hits.isEmpty()) "" else "${hit + 1}/${hits.size}", Modifier.padding(horizontal = 6.dp), color = ui.subtext, fontSize = 13.sp)
                    IconButton({ if (hits.isNotEmpty()) hit = (hit + 1) % hits.size }) { Icon(Ic.Up, "Older", tint = ui.text) }
                    IconButton({ if (hits.isNotEmpty()) hit = (hit - 1 + hits.size) % hits.size }) { Icon(Ic.Down, "Newer", tint = ui.text) }
                }
                else -> {
                    Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable {
                        if (addresses.size == 1) openContact(context, addresses[0]) else Undo.show(title)
                    }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(title, data.photo, 36.dp, group = addresses.size > 1)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ui.text)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (addresses.size == 1 && data.names[addresses[0]] != addresses[0])
                                    Text(addresses[0], Modifier.weight(1f, fill = false).padding(end = 6.dp), fontSize = 13.sp, color = ui.subtext, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (data.loaded) Text((data.categories.firstOrNull { it.id == data.category }?.name ?: "No category") + " ▾",
                                    Modifier.clip(CircleShape).background(ui.chip).clickable { pickCategory = true }.padding(horizontal = 8.dp, vertical = 1.dp),
                                    fontSize = 12.sp, color = ui.subtext, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    if (addresses.size == 1) IconButton({ context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${addresses[0]}"))) }) { Icon(Ic.Call, "Call", tint = ui.text) }
                    Box {
                        IconButton({ menu = true }) { Icon(Ic.More, "More options", tint = ui.text) }
                        DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp), containerColor = ui.card) {
                            @Composable fun item(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) =
                                DropdownMenuItem({ Text(text, fontSize = 16.sp) }, { menu = false; action() }, leadingIcon = { Icon(icon, null, tint = ui.subtext) })
                            item("Delete messages", Ic.Delete) { selecting = true }
                            item("Search messages", Ic.Search) { searching = true }
                            item(if (data.pinned) "Unpin conversation" else "Pin conversation", Ic.Pin) { Local.pin(context, listOf(thread), !data.pinned) }
                            item("Move to category", Ic.Label) { pickCategory = true }
                            item("Notification sound", Ic.Bell) { Notify.soundSettings(context) }
                            if (addresses.size == 1 && !data.known) item("Add to contacts", Ic.Person) { addContact(context, addresses[0]) }
                            if (addresses.size == 1) item(if (data.blocked) "Unblock number" else "Block number", Ic.Block) {
                                val number = addresses[0]
                                val blocking = !data.blocked
                                Thread {
                                    val phoneWide = Block.block(context, number, blocking)
                                    Undo.show(blockedMessage(blocking, 1, phoneWide)) { Block.block(context, number, !blocking); Local.changed() }
                                }.start()
                                if (blocking) back()
                            }
                        }
                    }
                }
            }
            if (selecting) {
                val all = rows.filterIsInstance<ChatRow.Msg>().map { it.m.key }.toSet()
                Checkbox(selected == all && all.isNotEmpty(), { selected = if (it) all else emptySet() })
            }
        }

        if (data.blocked) Text(if (data.keptQuiet) "You've blocked this number. Its texts are kept here without a notification, and its calls are rejected." else "You've blocked this number. Texts from it won't reach you.", Modifier.fillMaxWidth().background(ui.chip).padding(12.dp),
            fontSize = 13.sp, color = ui.subtext)

        // Messages.
        Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(Modifier.fillMaxSize().transformable(rememberTransformableState { zoom, _, _ ->
            scale = (scale * zoom).coerceIn(0.8f, 2f); Local.prefs(context).edit().putFloat("chat_scale", scale).apply()
        }, canPan = { false }), state = list, reverseLayout = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 12.dp)) {
            itemsIndexed(rows, key = { _, r -> r.key }) { i, row ->
                val older = rows.getOrNull(i + 1)
                Column {
                    if (older == null || !sameDay(older.date, row.date)) Text(dayLabel(context, row.date), Modifier.fillMaxWidth().padding(vertical = 14.dp),
                        fontSize = 13.sp, color = ui.subtext, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (row.key == firstUnread) Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        HorizontalDivider(Modifier.weight(1f), color = ui.accent.copy(alpha = 0.5f))
                        Text("New messages", Modifier.padding(horizontal = 10.dp), fontSize = 13.sp, color = ui.accent, fontWeight = FontWeight.Medium)
                        HorizontalDivider(Modifier.weight(1f), color = ui.accent.copy(alpha = 0.5f))
                    }
                    when (row) {
                        is ChatRow.Later -> LaterBubble(row.s, scale) { go(Route.Scheduled) }
                        is ChatRow.Msg -> {
                            val m = row.m
                            val newer = rows.getOrNull(i - 1) as? ChatRow.Msg
                            val showName = addresses.size > 1 && m.incoming && (older !is ChatRow.Msg || older.m.address != m.address || !older.m.incoming)
                            Bubble(m, starred = m.key in data.starred, name = if (showName) data.names[m.address] ?: Phone.name(context, m.address) else null,
                                scale = scale, highlight = query.takeIf { searching && it.length >= 2 },
                                last = newer == null || newer.m.incoming != m.incoming || !sameMinute(newer.m.date, m.date) || (data.sims.size > 1 && newer.m.sub != m.sub),
                                sim = data.sims.takeIf { it.size > 1 }?.firstOrNull { it.sub == m.sub }?.name,
                                selecting = selecting, checked = m.key in selected,
                                onToggle = { selected = if (m.key in selected) selected - m.key else selected + m.key },
                                onAction = { action ->
                                    when (action) {
                                        "select" -> selectText = m.body
                                        "forward" -> go(Route.New(m.body, m.parts.mapNotNull { Files.copy(context, it) }))
                                        "share" -> Files.share(context, m.body, m.parts)
                                        "star" -> Local.star(context, m, m.key !in data.starred)
                                        "details" -> details = m
                                        "delete" -> if (data.isDefault && Local.trashOn(context)) deleteWithUndo(context, "1 message") { Phone.deleteMessage(context, m) } else confirmDelete = listOf(m)
                                        "retry" -> { Thread { Phone.deleteMessage(context, m); Send.message(context, addresses, m.body, m.sub) }.start() }
                                        "download" -> Thread { Mms.download(context, m) }.start()
                                        "save" -> m.parts.forEach { Files.save(context, it) }
                                    }
                                })
                        }
                    }
                }
            }
        }
            // Jump back to the newest message once you've scrolled up.
            val away by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 400 } }
            androidx.compose.animation.AnimatedVisibility(visible = away, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(ui.card).clickable { scope.launch { list.animateScrollToItem(0) } },
                    contentAlignment = Alignment.Center) { Icon(Ic.Down, "Latest messages", tint = ui.text) }
            }
        }

        if (selecting) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            BottomActions(listOf(Triple("Delete", Ic.Delete) {
                val victims = data.messages.filter { it.key in selected }
                if (data.isDefault && Local.trashOn(context)) {
                    deleteWithUndo(context, "${victims.size} message${if (victims.size == 1) "" else "s"}") { victims.forEach { Phone.deleteMessage(context, it) } }
                    selecting = false; selected = emptySet()
                } else confirmDelete = victims
            }))
        } else {
            // Text and files from a link or share fill the editor once; when the chat is shown again it starts from the draft.
            val first = remember(route) { usedPrefill.add(route) }
            Composer(thread, addresses, data, initialText = route.text.takeIf { first && it.isNotEmpty() } ?: remember(thread) { Local.draft(context, thread) },
                initialAttachments = if (first) route.attachments else emptyList(), onSent = { scope.launch { list.animateScrollToItem(0) } })
        }
    }

    confirmDelete?.let { victims ->
        Confirm(if (victims.size == 1) "Delete this message?" else "Delete ${victims.size} messages?",
            if (!data.isDefault) "Only your default messaging app can delete. Make Myna the default first." else if (Local.trashOn(context)) "It'll be in Trash for 30 days." else "This can't be undone.",
            if (data.isDefault) "Delete" else "Set as default", { confirmDelete = null }) {
            confirmDelete = null
            if (!data.isDefault) context.activity.becomeDefault()
            else { Thread { victims.forEach { Phone.deleteMessage(context, it) }; Local.changed() }.start(); selecting = false; selected = emptySet() }
        }
    }
    details?.let { m -> MessageDetails(m, data.sims) { details = null } }
    selectText?.let { text ->
        AlertDialog(onDismissRequest = { selectText = null }, containerColor = ui.card, title = { Text("Select text", fontSize = 18.sp) },
            text = { SelectionContainer { Text(text, fontSize = 17.sp) } }, confirmButton = { TextButton({ selectText = null }) { Text("Done") } })
    }
    if (pickCategory) CategorySheet(data.categories, data.category, data.filed, { pickCategory = false }) { to ->
        pickCategory = false
        val sender = com.truthofmatthew.myna.sms.Kinds.key(addresses)
        val before = Local.senderCategories(context)[sender]
        Local.assign(context, listOf(sender), to)
        Undo.show(if (to == null) "Myna will sort this again" else "Moved to ${Local.categories(context).firstOrNull { it.id == to }?.name.orEmpty()}") {
            Local.assign(context, listOf(sender), before)
        }
    }
}

private const val PAGE = 300

private val usedPrefill: MutableSet<Route.Chat> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

sealed interface ChatRow {
    val key: String
    val date: Long
    data class Msg(val m: Message) : ChatRow { override val key = m.key; override val date = m.date }
    data class Later(val s: Scheduled) : ChatRow { override val key = "later${s.id}"; override val date = s.at }
}

private fun sameMinute(a: Long, b: Long) = a / 60_000 == b / 60_000

@Composable
private fun Bubble(m: Message, starred: Boolean, name: String?, scale: Float, highlight: String?, last: Boolean, sim: String?, selecting: Boolean, checked: Boolean,
                   onToggle: () -> Unit, onAction: (String) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    val mine = !m.incoming
    val failed = m.box == 5 || (m.mms && m.box == 4 && System.currentTimeMillis() - m.date > 10 * 60_000)
    val color = when { failed -> ui.failed; mine -> ui.sent; else -> ui.received }
    val textColor = if (mine) ui.sentText else ui.receivedText

    Row(Modifier.fillMaxWidth().padding(top = if (last) 2.dp else 1.dp, bottom = if (last) 6.dp else 1.dp)
        .then(if (selecting) Modifier.clickable(onClick = onToggle) else Modifier),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom) {
        if (selecting) Checkbox(checked, { onToggle() })
        if (mine) { Meta(m, starred, last, failed, sim); Spacer(Modifier.width(6.dp)) }
        Column(Modifier.weight(1f, fill = false), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (name != null) Text(name, Modifier.padding(start = 12.dp, bottom = 2.dp), fontSize = 13.sp, color = ui.subtext)
            Box {
                Column(Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(20.dp)).background(color)
                    .combinedClickableSafe(onClick = { if (selecting) onToggle() else if (failed) onAction("retry") }, onLong = { if (!selecting) menu = true })) {
                    m.subject?.takeIf { it.isNotBlank() }?.let {
                        Text(it, Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp), fontWeight = FontWeight.SemiBold, color = textColor, fontSize = (15 * scale).sp)
                    }
                    m.parts.forEach { p -> Attachment(p, textColor) }
                    if (m.pending) Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Picture message", color = textColor, fontSize = (15 * scale).sp, modifier = Modifier.weight(1f, false))
                        Spacer(Modifier.width(10.dp))
                        Box(Modifier.clip(CircleShape).background(ui.card).clickable { onAction("download") }.padding(8.dp)) { Icon(Ic.Download, "Download", tint = ui.text) }
                    }
                    val linkColor = if (mine) ui.sentText else ui.link
                    if (m.body.isNotEmpty()) Text(remember(m.body, highlight, linkColor) { linkify(m.body, highlight, linkColor) }, Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        color = textColor, fontSize = (16 * scale).sp, lineHeight = (21 * scale).sp)
                    if (m.incoming && !selecting) CodeButton(m.body)
                }
                BubbleMenu(menu, m, starred, failed, { menu = false }) { action ->
                    menu = false
                    if (action == "copy") scope.launch { clipboard.setClipEntry(ClipData.newPlainText("Message", m.body).toClipEntry()) }
                    else onAction(action)
                }
            }
        }
        if (!mine) { Spacer(Modifier.width(6.dp)); Meta(m, starred, last, failed, sim) }
    }
}

/** "Copy code 482910"; with several codes in one text, "Copy code · 2" opens a menu of them. */
@Composable
private fun CodeButton(body: String) {
    val context = LocalContext.current
    val codes = remember(body) { com.truthofmatthew.myna.sms.Codes.all(body) }
    if (codes.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
        Row(Modifier.clip(CircleShape).background(ui.card)
            .clickable { if (codes.size == 1) com.truthofmatthew.myna.sms.Codes.copy(context, codes[0]) else open = true }
            .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ic.Copy, null, Modifier.size(16.dp), tint = ui.text)
            Text(if (codes.size == 1) " Copy code ${codes[0]}" else " Copy code · ${codes.size}", fontSize = 14.sp, color = ui.text)
            if (codes.size > 1) Icon(Ic.Down, null, Modifier.size(18.dp), tint = ui.text)
        }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(20.dp), containerColor = ui.card) {
            codes.forEach { code ->
                DropdownMenuItem({ Text("Copy $code", fontSize = 16.sp) }, { open = false; com.truthofmatthew.myna.sms.Codes.copy(context, code) },
                    leadingIcon = { Icon(Ic.Copy, null, tint = ui.subtext) })
            }
        }
    }
}

@Composable
private fun Meta(m: Message, starred: Boolean, last: Boolean, failed: Boolean, sim: String?) {
    val context = LocalContext.current
    Column(horizontalAlignment = if (m.incoming) Alignment.Start else Alignment.End, modifier = Modifier.padding(bottom = 4.dp)) {
        if (starred) Icon(Ic.Star, "Starred", Modifier.size(14.dp), tint = Color(0xFFF5A623))
        when {
            failed -> Icon(Ic.Error, "Not sent. Tap to send again.", Modifier.size(16.dp), tint = Color(0xFFE5484D))
            m.box == 4 || m.box == 6 -> Text("Sending", fontSize = 11.sp, color = ui.subtext)
            last -> {
                if (!m.incoming && m.status == 0) Text("Delivered", fontSize = 11.sp, color = ui.subtext)
                if (sim != null) Text(sim, Modifier.widthIn(max = 72.dp), fontSize = 11.sp, color = ui.subtext, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(clockTime(context, m.date), fontSize = 11.sp, color = ui.subtext, softWrap = false)
            }
        }
    }
}

@Composable
private fun BubbleMenu(open: Boolean, m: Message, starred: Boolean, failed: Boolean, onDismiss: () -> Unit, onAction: (String) -> Unit) {
    DropdownMenu(open, onDismiss, shape = RoundedCornerShape(22.dp), containerColor = ui.card) {
        @Composable fun item(text: String, key: String) = DropdownMenuItem({ Text(text, fontSize = 16.sp) }, { onAction(key) })
        if (failed) item("Send again", "retry")
        if (m.body.isNotEmpty()) item("Select text", "select")
        item("Forward", "forward")
        item(if (starred) "Unstar message" else "Star message", "star")
        if (m.parts.isNotEmpty()) item("Save attachment", "save")
        item("View details", "details")
        HorizontalDivider(color = ui.divider)
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            listOf(Triple("Copy text", Ic.Copy, "copy"), Triple("Share", Ic.Share, "share"), Triple("Delete", Ic.Delete, "delete"))
                .filter { it.third != "copy" || m.body.isNotEmpty() }.forEach { (label, icon, key) ->
                    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable { onAction(key) }.padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, null, tint = ui.text); Text(label, fontSize = 12.sp, color = ui.text)
                    }
                }
        }
    }
}

@Composable
private fun Attachment(p: Part, textColor: Color) {
    val context = LocalContext.current
    when {
        p.type.startsWith("image/") -> AsyncImage(p.uri, p.name, Modifier.widthIn(max = 290.dp).heightIn(max = 360.dp).clickable { Files.open(context, p) },
            contentScale = ContentScale.FillWidth)
        else -> Row(Modifier.clickable { Files.open(context, p) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(when {
                p.type.startsWith("video/") -> Ic.Video; p.type.startsWith("audio/") -> Ic.Audio
                p.type.contains("vcard", true) -> Ic.Card; else -> Ic.File
            }, null, tint = textColor)
            Spacer(Modifier.width(10.dp))
            Text(p.name ?: p.type, color = textColor, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun LaterBubble(s: Scheduled, scale: Float, onClick: () -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.Bottom) {
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(end = 6.dp, bottom = 4.dp)) {
            Icon(Ic.Clock, "Scheduled", Modifier.size(14.dp), tint = ui.subtext)
            Text(shortTime(context, s.at) + " " + clockTime(context, s.at), fontSize = 11.sp, color = ui.subtext)
        }
        Text(s.body.ifEmpty { "${s.attachments.size} attachment(s)" }, Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(20.dp))
            .background(ui.sent.copy(alpha = 0.55f)).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp), color = ui.sentText, fontSize = (16 * scale).sp)
    }
}

/** Links, phone numbers and emails tappable, and search matches marked. */
private fun linkify(text: String, highlight: String?, linkColor: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    val style = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    listOf(Patterns.WEB_URL to { s: String -> if (s.contains("://")) s else "https://$s" }, Patterns.EMAIL_ADDRESS to { s: String -> "mailto:$s" },
        Patterns.PHONE to { s: String -> "tel:$s" }).forEach { (pattern, url) ->
        val matcher = pattern.matcher(text)
        while (matcher.find()) {
            val s = matcher.group()
            // Shorter runs are codes or amounts; dots and slashes make a date (1405.07.08), not a phone number.
            if (pattern == Patterns.PHONE && (s.count(Char::isDigit) < 7 || s.any { it == '.' || it == '/' })) continue
            // WEB_URL also matches bare non-Latin words; a link needs a scheme, www. or a Latin domain.
            if (pattern == Patterns.WEB_URL && !(s.contains("://") || s.startsWith("www.", true) || Regex("[A-Za-z0-9-]+\\.[A-Za-z]{2,}").containsMatchIn(s))) continue
            addLink(LinkAnnotation.Url(url(s), style), matcher.start(), matcher.end())
        }
    }
    if (highlight != null) {
        var i = text.indexOf(highlight, ignoreCase = true)
        while (i >= 0) { addStyle(SpanStyle(background = Color(0x66FFD54F)), i, i + highlight.length); i = text.indexOf(highlight, i + 1, ignoreCase = true) }
    }
}

private fun openContact(context: android.content.Context, number: String) {
    val lookup = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
    val id = runCatching { context.contentResolver.query(lookup, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else null } }.getOrNull()
    if (id != null) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, id.toString())))
    else addContact(context, number)
}

@Composable
private fun MessageDetails(m: Message, sims: List<Sim>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lines = listOfNotNull(
        "Type" to if (m.mms) "Multimedia message" else "Text message",
        (if (m.incoming) "From" else "To") to m.address.split(',').joinToString(", ") { a -> Phone.name(context, a).let { n -> if (n == a) a else "$n ($a)" } },
        (if (m.incoming) "Received" else "Sent") to dayLabel(context, m.date) + " " + clockTime(context, m.date),
        sims.firstOrNull { it.sub == m.sub }?.let { "SIM" to it.name },
        m.subject?.let { "Subject" to it },
        m.parts.takeIf { it.isNotEmpty() }?.let { "Attachments" to it.joinToString { p -> p.name ?: p.type } },
        if (!m.incoming && !m.mms && m.status >= 0) "Delivery report" to when (m.status) { 0 -> "Delivered"; 64 -> "Failed"; else -> "Pending" } else null,
    )
    AlertDialog(onDismissRequest = onDismiss, containerColor = ui.card, title = { Text("Message details", fontSize = 18.sp) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { lines.forEach { (k, v) -> Column { Text(k, fontSize = 13.sp, color = ui.subtext); Text(v, fontSize = 16.sp) } } } },
        confirmButton = { TextButton(onDismiss) { Text("OK") } })
}

/** The bottom editor: gallery, camera, attach panel, text, SIM, schedule, voice and send. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Composer(thread: Long, addresses: List<String>, data: ChatData, initialText: String, initialAttachments: List<Uri>, onSent: () -> Unit) {
    val context = LocalContext.current
    var text by remember(thread) { mutableStateOf(initialText) }
    val attachments = remember(thread) { mutableStateListOf<Uri>().apply { addAll(initialAttachments) } }
    var panel by remember { mutableStateOf(false) }
    val smsOnly = Local.flag(context, Local.SMS_ONLY, false)
    var subjectOn by remember { mutableStateOf(Local.flag(context, Local.SHOW_SUBJECT, false) && !smsOnly) }
    var subject by remember { mutableStateOf("") }
    // The SIM you tapped, else the one that got their last message, which can change while the chat is open.
    var picked by remember(thread) { mutableStateOf<Int?>(null) }
    val sub = picked ?: remember(data.messages, data.sims) { replySub(data.messages, data.sims).takeIf { it >= 0 } ?: data.sims.firstOrNull()?.sub ?: -1 }
    var at by remember { mutableStateOf<Long?>(null) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf<Long?>(null) }
    var quick by remember { mutableStateOf(false) }
    val recorder = remember { Files.Recorder(context) }
    var recording by remember { mutableStateOf(false) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    DisposableEffect(thread) { onDispose { Local.saveDraft(context, thread, text); if (recorder.recording) recorder.stop() } }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { attachments.addAll(it) }
    val video = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(attachments::add) }
    val audio = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { it?.let(attachments::add) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) cameraUri?.let(attachments::add) }
    val contact = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        context.contentResolver.query(uri, arrayOf(ContactsContract.Contacts.LOOKUP_KEY), null, null, null)?.use { c ->
            if (c.moveToFirst()) attachments += Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, c.getString(0))
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) recording = recorder.start() }

    fun send() {
        val body = text.trim()
        if (body.isEmpty() && attachments.isEmpty()) return
        if (smsOnly && attachments.isNotEmpty()) {
            Undo.show("SMS only is on, so attachments can't be sent. Remove them or turn it off in More settings.")
            return
        }
        val time = at
        if (time != null) {
            Schedule.add(context, Scheduled(0, addresses, body, time, sub, attachments.map { Files.keep(context, it).toString() }))
            Undo.show("Scheduled")
        } else Send.message(context, addresses, body, sub, attachments.toList(), subject.takeIf { subjectOn })
        text = ""; subject = ""; attachments.clear(); at = null; panel = false
        Local.saveDraft(context, thread, "")
        onSent()
    }

    Column(Modifier.fillMaxWidth().background(ui.background)) {
        if (attachments.isNotEmpty() || at != null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            at?.let { t ->
                Row(Modifier.clip(CircleShape).background(ui.chip).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ic.Clock, null, Modifier.size(16.dp), tint = ui.text)
                    Text(" ${shortTime(context, t)} ${clockTime(context, t)}", fontSize = 14.sp, color = ui.text)
                    IconButton({ at = null }) { Icon(Ic.Close, "Don't schedule", Modifier.size(16.dp), tint = ui.text) }
                }
            }
            attachments.forEach { uri ->
                Box(Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(ui.chip)) {
                    val type = context.contentResolver.getType(uri).orEmpty()
                    if (type.startsWith("image/") || type.startsWith("video/")) AsyncImage(uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Icon(if (type.startsWith("audio/")) Ic.Audio else if (type.contains("vcard", true)) Ic.Card else Ic.File, null, Modifier.align(Alignment.Center), tint = ui.text)
                    Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(22.dp).clip(CircleShape).background(Color(0xAA000000)).clickable { attachments.remove(uri) },
                        contentAlignment = Alignment.Center) { Icon(Ic.Close, "Remove", Modifier.size(14.dp), tint = Color.White) }
                }
            }
        }
        if (data.sims.size > 1) Row(Modifier.padding(start = 16.dp, top = 4.dp)) {
            val current = data.sims.firstOrNull { it.sub == sub } ?: data.sims.first()
            Box(Modifier.clip(CircleShape).background(ui.chip).clickable {
                picked = data.sims[(data.sims.indexOf(current) + 1) % data.sims.size].sub
            }.padding(horizontal = 14.dp, vertical = 6.dp)) { Text(current.name, fontSize = 14.sp, color = ui.text) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
            if (!recording) {
                IconButton({ panel = !panel }) { Icon(if (panel) Ic.Close else Ic.Add, "More", tint = if (panel) ui.accent else ui.text) }
            }
            Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(ui.card).padding(horizontal = 16.dp, vertical = 11.dp)) {
                if (recording) Text("Recording… tap stop to attach", color = Color(0xFFE5484D), fontSize = 16.sp)
                else {
                    if (subjectOn) {
                        BasicTextField(subject, { subject = it }, Modifier.fillMaxWidth(), singleLine = true, cursorBrush = SolidColor(ui.accent),
                            textStyle = TextStyle(fontFamily = Vazir, textDirection = androidx.compose.ui.text.style.TextDirection.Content, color = ui.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                            decorationBox = { inner -> if (subject.isEmpty()) Text("Subject", color = ui.subtext, fontSize = 16.sp); inner() })
                        HorizontalDivider(Modifier.padding(vertical = 6.dp), color = ui.divider)
                    }
                    BasicTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(max = 140.dp), cursorBrush = SolidColor(ui.accent),
                        textStyle = TextStyle(fontFamily = Vazir, textDirection = androidx.compose.ui.text.style.TextDirection.Content, color = ui.text, fontSize = 17.sp),
                        decorationBox = { inner -> if (text.isEmpty()) Text(if (at != null) "Scheduled message" else "Message", color = ui.subtext, fontSize = 17.sp); inner() })
                    if (Local.flag(context, Local.TEXT_COUNTER, false) && text.isNotEmpty() && attachments.isEmpty() && !subjectOn) {
                        val (parts, _, left) = SmsMessage.calculateLength(text, false).let { Triple(it[0], it[1], it[2]) }
                        Text("$left / $parts", Modifier.align(Alignment.End), fontSize = 11.sp, color = ui.subtext)
                    }
                }
            }
            val canSend = text.isNotBlank() || attachments.isNotEmpty()
            Box(Modifier.padding(start = 6.dp, bottom = 2.dp).size(44.dp).clip(CircleShape)
                .background(if (canSend || recording) ui.sent else Color.Transparent).clickable {
                    when {
                        recording -> { recorder.stop()?.let(attachments::add); recording = false }
                        canSend -> send()
                        smsOnly -> {}
                        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> recording = recorder.start()
                        else -> mic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }, contentAlignment = Alignment.Center) {
                Icon(when { recording -> Ic.Stop; canSend && at != null -> Ic.Clock; canSend || smsOnly -> Ic.Send; else -> Ic.Mic },
                    if (canSend) "Send" else "Record voice", Modifier.size(22.dp), tint = if (canSend || recording) Color.White else ui.text)
            }
        }
        AnimatedVisibility(panel) {
            LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxWidth().heightIn(max = 260.dp).padding(horizontal = 12.dp, vertical = 8.dp)) {
                val tiles = if (smsOnly) listOf(
                    Tile("Schedule message", Ic.Clock, Color(0xFF3E91FF)) { pickDate = true },
                    Tile("Quick response", Ic.Quick, Color(0xFF3E91FF)) { quick = true },
                ) else listOf(
                    Tile("Gallery", Ic.Image, Color(0xFFEF5DA8)) { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                    Tile("Camera", Ic.Camera, Color(0xFF4CAF50)) { cameraUri = Files.cameraTarget(context); camera.launch(cameraUri!!) },
                    Tile("Video", Ic.Video, Color(0xFF9B6CFF)) { video.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                    Tile("Audio", Ic.Audio, Color(0xFF7C8CFF)) { audio.launch("audio/*") },
                    Tile("Contacts", Ic.Card, Color(0xFFFF8A3D)) { contact.launch(null) },
                    Tile("Schedule message", Ic.Clock, Color(0xFF3E91FF)) { pickDate = true },
                    Tile("Quick response", Ic.Quick, Color(0xFF3E91FF)) { quick = true },
                    Tile("Subject", Ic.Subject, Color(0xFF3E91FF)) { subjectOn = !subjectOn },
                )
                items(tiles) { (label, icon, tint, action) ->
                    Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = action)
                        .padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(52.dp).clip(CircleShape).background(ui.card), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint) }
                        Text(label, Modifier.padding(top = 6.dp), fontSize = 12.sp, color = ui.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = 14.sp)
                    }
                }
            }
        }
    }

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = System.currentTimeMillis(),
            selectableDates = object : androidx.compose.material3.SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= System.currentTimeMillis() - 86_400_000
            })
        DatePickerDialog({ pickDate = false }, confirmButton = { TextButton({ pickDate = false; pickTime = state.selectedDateMillis }) { Text("Next") } },
            dismissButton = { TextButton({ pickDate = false }) { Text("Cancel") } }) { DatePicker(state) }
    }
    pickTime?.let { day ->
        val now = Calendar.getInstance().apply { add(Calendar.MINUTE, 5) }
        val state = rememberTimePickerState(now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(context))
        AlertDialog(onDismissRequest = { pickTime = null }, containerColor = ui.card, title = { Text("Schedule message", fontSize = 18.sp) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton({
                    // The date picker gives UTC midnight; rebuild the moment in local time.
                    val utc = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = day }
                    val local = Calendar.getInstance().apply {
                        set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), state.hour, state.minute, 0)
                    }.timeInMillis
                    if (local <= System.currentTimeMillis()) Undo.show("Pick a time in the future")
                    else { at = local; pickTime = null; panel = false }
                }) { Text("Done") }
            },
            dismissButton = { TextButton({ pickTime = null }) { Text("Cancel") } })
    }
    if (quick) {
        val responses = live(emptyList<Pair<Long, String>>()) { Local.quick(this) }
        AlertDialog(onDismissRequest = { quick = false }, containerColor = ui.card, title = { Text("Quick responses", fontSize = 18.sp) },
            text = {
                LazyColumn { itemsIndexed(responses) { _, (_, r) ->
                    Text(r, Modifier.fillMaxWidth().clickable { text = if (text.isBlank()) r else "$text $r"; quick = false; panel = false }.padding(vertical = 12.dp), fontSize = 16.sp)
                } }
            },
            confirmButton = { TextButton({ quick = false }) { Text("Cancel") } })
    }
}

private data class Tile(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val tint: Color, val action: () -> Unit)
