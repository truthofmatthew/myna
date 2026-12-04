package com.truthofmatthew.myna.ui

import android.content.Context
import android.net.Uri
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.util.Calendar

val ui @Composable get() = LocalOneUi.current

/** Letter tile or contact photo, like Samsung's 48dp avatar panel. */
@Composable
fun Avatar(name: String?, photo: Uri?, size: Dp = 48.dp, group: Boolean = false) {
    val colors = listOf(0xFF5AA0E6, 0xFF8BC34A, 0xFFF5A623, 0xFFE57373, 0xFF9575CD, 0xFF4DB6AC, 0xFFFF8A65)
    val letter = name?.firstOrNull { it.isLetter() }?.uppercaseChar()
    Box(Modifier.size(size).clip(CircleShape).background(if (letter != null) Color(colors[Math.floorMod(name.hashCode(), colors.size)]) else ui.chip),
        contentAlignment = Alignment.Center) {
        when {
            photo != null -> AsyncImage(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            group -> Icon(Ic.Group, null, Modifier.size(size * 0.55f), tint = ui.subtext)
            letter != null -> Text(letter.toString(), color = Color.White, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Medium)
            else -> Icon(Ic.Person, null, Modifier.size(size * 0.55f), tint = ui.subtext)
        }
    }
}

@Composable
fun Badge(count: Int) {
    if (count <= 0) return
    Box(Modifier.height(20.dp).clip(CircleShape).background(ui.badge).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
        Text(if (count > 999) "999+" else count.toString(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** The rounded group cards One UI puts list rows into. */
@Composable
fun CardGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(26.dp)).background(ui.card), content = content)
}

/** One row of a [CardGroup] split across lazy items, so long lists only draw what's on screen. */
@Composable
fun Modifier.cardItem(first: Boolean, last: Boolean): Modifier = fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = if (first) 6.dp else 0.dp, bottom = if (last) 6.dp else 0.dp)
    .clip(RoundedCornerShape(topStart = if (first) 26.dp else 0.dp, topEnd = if (first) 26.dp else 0.dp, bottomStart = if (last) 26.dp else 0.dp, bottomEnd = if (last) 26.dp else 0.dp))
    .background(ui.card)

@Composable
fun Divider(start: Dp = 20.dp) = HorizontalDivider(Modifier.padding(start = start, end = 20.dp), thickness = 0.5.dp, color = ui.divider)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ListRow(title: String, summary: String? = null, icon: ImageVector? = null, enabled: Boolean = true, onLong: (() -> Unit)? = null,
        trailing: @Composable (RowScope.() -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null || onLong != null) Modifier.combinedClickable(enabled = enabled, onLongClick = onLong) { onClick?.invoke() } else Modifier)
        .padding(horizontal = 20.dp, vertical = if (summary == null) 16.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(22.dp), tint = ui.subtext); Spacer(Modifier.size(16.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, color = if (enabled) ui.text else ui.subtext)
            if (summary != null) Text(summary, fontSize = 13.sp, color = if (summary.startsWith("!")) ui.accent else ui.subtext)
        }
        trailing?.invoke(this)
    }
}

@Composable
fun SwitchRow(title: String, summary: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    ListRow(title, summary, enabled = enabled, trailing = {
        Switch(checked, onChange, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = ui.accent))
    }) { onChange(!checked) }

@Composable
fun SectionLabel(text: String) = Text(text, Modifier.padding(start = 32.dp, top = 18.dp, bottom = 4.dp), fontSize = 14.sp, color = ui.subtext, fontWeight = FontWeight.Medium)

@Composable
fun Hint(text: String) = Text(text, Modifier.padding(horizontal = 32.dp, vertical = 6.dp), fontSize = 13.sp, color = ui.subtext)

@Composable
fun TopBar(title: String, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack) { Icon(Ic.Back, "Back", tint = ui.text) } else Spacer(Modifier.size(16.dp))
        if (title.isNotEmpty()) Text(title, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, color = ui.text)
        actions()
    }
}

/**
 * One UI's collapsing header: a big centered title over the top third of the screen that scrolls away,
 * leaving [bar] pinned with the small title.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LargeTitleList(title: String, subtitle: String? = null, bar: @Composable RowScope.(collapsed: Boolean) -> Unit,
                   modifier: Modifier = Modifier, below: (@Composable RowScope.() -> Unit)? = null, content: LazyListScope.() -> Unit) {
    val state = rememberLazyListState()
    val collapsed by remember { derivedStateOf { state.firstVisibleItemIndex > 0 } }
    val header = (LocalConfiguration.current.screenHeightDp * 0.33f).dp
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize().background(ui.background)) {
        LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
            item(key = "header") {
                Column(Modifier.fillMaxWidth().height(header).windowInsetsPadding(WindowInsets.statusBars), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(title, fontSize = 38.sp, fontWeight = FontWeight.SemiBold, color = ui.text, textAlign = TextAlign.Center)
                    if (subtitle != null) Text(subtitle, fontSize = 15.sp, color = ui.subtext, modifier = Modifier.padding(top = 6.dp))
                }
            }
            stickyHeader(key = "bar") {
                Column(Modifier.fillMaxWidth().background(ui.background).then(if (collapsed) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)) {
                    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { bar(collapsed) }
                    if (below != null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) { below() }
                }
            }
            content()
            item { Spacer(Modifier.height(120.dp)) }
        }
        FastScroller(state, Modifier.align(Alignment.CenterEnd))
    }
}

/**
 * A scrollbar for long lists: shows while scrolling, fades shortly after, and can be dragged to jump through
 * a thousand conversations. It takes touches only while it's visible, so it never blocks taps near the edge.
 */
@Composable
fun FastScroller(state: androidx.compose.foundation.lazy.LazyListState, modifier: Modifier = Modifier) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var dragging by remember { androidx.compose.runtime.mutableStateOf(false) }
    var visible by remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(state.isScrollInProgress, dragging) {
        if (state.isScrollInProgress || dragging) visible = true else { kotlinx.coroutines.delay(1200); visible = false }
    }
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (visible) 1f else 0f, label = "scrollbar")
    val total = state.layoutInfo.totalItemsCount
    val shownCount = state.layoutInfo.visibleItemsInfo.size
    if (total <= shownCount + 2 || alpha == 0f) return
    val fraction = (state.firstVisibleItemIndex.toFloat() / (total - shownCount).coerceAtLeast(1)).coerceIn(0f, 1f)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxHeight().width(28.dp)
        .then(if (visible) Modifier.pointerInput(total) {
            fun jump(y: Float) { val f = (y / size.height).coerceIn(0f, 1f); scope.launch { state.scrollToItem((f * (total - 1)).toInt()) } }
            detectVerticalDragGestures(onDragStart = { dragging = true; jump(it.y) }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false }) { change, _ -> jump(change.position.y) }
        } else Modifier)) {
        val thumb = 56.dp
        Box(Modifier.align(Alignment.TopEnd).padding(end = 4.dp).offset(y = (maxHeight - thumb) * fraction)
            .size(width = if (dragging) 8.dp else 5.dp, height = thumb).clip(CircleShape).background(ui.subtext.copy(alpha = 0.7f * alpha)))
    }
}

/** "13:48" today, "Dec 1" this year, "12/1/24" before. */
fun shortTime(context: Context, millis: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = millis }
    return when {
        DateUtils.isToday(millis) -> DateFormat.getTimeFormat(context).format(millis)
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) -> DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
        else -> DateFormat.getDateFormat(context).format(millis)
    }
}

fun clockTime(context: Context, millis: Long): String = DateFormat.getTimeFormat(context).format(millis)

fun dayLabel(context: Context, millis: Long): String =
    DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_YEAR)

fun sameDay(a: Long, b: Long): Boolean {
    val x = Calendar.getInstance().apply { timeInMillis = a }
    val y = Calendar.getInstance().apply { timeInMillis = b }
    return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR)
}

@Composable
fun Empty(text: String) = Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
    Text(text, color = ui.subtext, fontSize = 16.sp, textAlign = TextAlign.Center)
}

@Composable
fun PillButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.clip(CircleShape).background(ui.chip).combinedClickableSafe(onClick).padding(horizontal = 18.dp, vertical = 10.dp)) {
        Text(text, color = ui.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }

@OptIn(ExperimentalFoundationApi::class)
fun Modifier.combinedClickableSafe(onClick: () -> Unit, onLong: (() -> Unit)? = null) =
    combinedClickable(role = Role.Button, onLongClick = onLong, onClick = onClick)

/** A card of rows you reorder by dragging the handle; [onDrop] gets the new order when you let go. */
@Composable
fun <T> DragList(items: List<T>, id: (T) -> Any, onDrop: (List<T>) -> Unit, row: @Composable RowScope.(T) -> Unit) {
    var order by remember(items) { mutableStateOf(items) }
    var dragging by remember { mutableStateOf<Any?>(null) }
    var offset by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val height = 72.dp
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { height.toPx() }
    CardGroup {
        order.forEach { item ->
            val k = id(item)
            // Keyed, so a row keeps its gesture while it changes places.
            androidx.compose.runtime.key(k) {
                val lifted = dragging == k
                Row(Modifier.fillMaxWidth().height(height).zIndex(if (lifted) 1f else 0f).graphicsLayer { translationY = if (lifted) offset else 0f }
                    .background(if (lifted) ui.pressed else ui.card).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ic.Drag, "Drag to reorder", Modifier.size(48.dp).padding(12.dp).pointerInput(k) {
                        detectDragGestures(
                            onDragStart = { dragging = k; offset = 0f },
                            onDragEnd = { dragging = null; offset = 0f; onDrop(order) },
                            onDragCancel = { dragging = null; offset = 0f },
                        ) { change, drag ->
                            change.consume(); offset += drag.y
                            val i = order.indexOfFirst { id(it) == k }
                            if (offset > px / 2 && i < order.lastIndex) { order = order.toMutableList().apply { add(i + 1, removeAt(i)) }; offset -= px }
                            else if (offset < -px / 2 && i > 0) { order = order.toMutableList().apply { add(i - 1, removeAt(i)) }; offset += px }
                        }
                    }, tint = ui.subtext)
                    row(item)
                }
            }
        }
    }
}
