package com.truthofmatthew.myna.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** One line at the bottom that says what just happened, with Undo when it can be undone. Safe to call from any thread. */
object Undo {
    class Note(val text: String, val undo: (() -> Unit)?)
    val note = MutableStateFlow<Note?>(null)
    fun show(text: String, undo: (() -> Unit)? = null) { note.value = Note(text, undo) }
}

/** Deletes straight to Trash and offers Undo. Only for when Myna is the default app and Trash is on. */
fun deleteWithUndo(context: android.content.Context, what: String, delete: () -> Unit) = Thread {
    val undo = com.truthofmatthew.myna.sms.Trash.undoable(context, delete)
    com.truthofmatthew.myna.sms.Local.changed()
    Undo.show("Deleted $what", undo)
}.start()

@Composable
fun UndoBar(modifier: Modifier = Modifier) {
    val note by Undo.note.collectAsState()
    LaunchedEffect(note) { val n = note ?: return@LaunchedEffect; delay(if (n.undo != null) 8000 else 4000); Undo.note.compareAndSet(n, null) }
    // Keeps showing the last text while it slides away.
    var last by remember { mutableStateOf<Undo.Note?>(null) }
    if (note != null) last = note
    AnimatedVisibility(note != null, modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, bottom = 104.dp),
        enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        Row(Modifier.widthIn(max = 520.dp).shadow(10.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(ui.card)
            .padding(start = 20.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(last?.text.orEmpty(), Modifier.weight(1f, fill = false).padding(vertical = 12.dp), color = ui.text, fontSize = 15.sp)
            last?.undo?.let { undo ->
                TextButton({ Undo.note.value = null; Thread { undo() }.start() }) { Text("Undo", color = ui.accent, fontSize = 15.sp) }
            }
        }
    }
}
