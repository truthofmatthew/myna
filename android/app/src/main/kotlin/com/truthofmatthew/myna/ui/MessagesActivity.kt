package com.truthofmatthew.myna.ui

import androidx.compose.foundation.layout.fillMaxSize
import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.truthofmatthew.myna.Batch
import com.truthofmatthew.myna.BatchActivity
import com.truthofmatthew.myna.Clip
import com.truthofmatthew.myna.sms.Local
import com.truthofmatthew.myna.sms.Notify
import com.truthofmatthew.myna.sms.Phone
import com.truthofmatthew.myna.sms.Trash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface Route {
    data object Home : Route
    data class Chat(val thread: Long, val addresses: List<String>, val text: String = "", val attachments: List<Uri> = emptyList(), val focus: String? = null) : Route
    data class New(val text: String = "", val attachments: List<Uri> = emptyList()) : Route
    data object Search : Route
    data object Starred : Route
    data object Trash : Route
    data class TrashOf(val address: String) : Route
    data object Blocked : Route
    data object Scheduled : Route
    data object Categories : Route
    data object Pinned : Route
    data object Settings : Route
    data object More : Route
    data object Quick : Route
}

/** The messaging app: conversations, chats, and everything Samsung Messages has in its menus. */
class MessagesActivity : ComponentActivity() {
    private val stack = mutableStateListOf<Route>(Route.Home)
    private val handler = Handler(Looper.getMainLooper())
    private val bump = Runnable { Local.changed() }
    // The phone's store changes when texts arrive or Samsung Messages writes; refresh, at most every 300 ms.
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) { handler.removeCallbacks(bump); handler.postDelayed(bump, 300) }
    }
    private val roleRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Phone.isDefault(this)) { Batch.setTemporary(this, false); Thread { com.truthofmatthew.myna.sms.Block.sync(this) }.start() }
        Local.changed()
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { Phone.forgetNames(); Local.changed() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Notify.channels(this)
        if (savedInstanceState == null) route(intent)
        Thread { runCatching { Trash.expire(this) } }.start()
        setContent {
            MynaTheme {
                val top = stack.last()
                BackHandler(stack.size > 1) { stack.removeAt(stack.lastIndex) }
                // Each screen keeps its scroll position and state while it's in the back stack.
                val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    AnimatedContent(top, transitionSpec = {
                        (slideInHorizontally { it / 6 } + fadeIn()) togetherWith fadeOut()
                    }, label = "screen") { route -> saved.SaveableStateProvider(route.toString()) { Screen(route) } }
                    UndoBar(androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
                }
            }
        }
        if (missing().isNotEmpty()) askPermissions()
    }

    @Composable
    private fun Screen(route: Route) {
        val go: (Route) -> Unit = { stack.add(it) }
        val back: () -> Unit = { if (stack.size > 1) stack.removeAt(stack.lastIndex) else finish() }
        when (route) {
            Route.Home -> HomeScreen(go)
            is Route.Chat -> ChatScreen(route, go, back)
            is Route.New -> NewScreen(route, go = { stack.removeAt(stack.lastIndex); stack.add(it) }, back)
            Route.Search -> SearchScreen(go, back)
            Route.Starred -> StarredScreen(go, back)
            Route.Trash -> TrashScreen(go, back)
            is Route.TrashOf -> TrashOfScreen(route.address, back)
            Route.Blocked -> BlockedScreen(go, back)
            Route.Scheduled -> ScheduledScreen(go, back)
            Route.Categories -> CategoriesScreen(back)
            Route.Pinned -> PinnedScreen(back)
            Route.Settings -> SettingsScreen(go, back)
            Route.More -> MoreSettingsScreen(go, back)
            Route.Quick -> QuickScreen(back)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        route(intent)
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
        com.truthofmatthew.myna.LinkService.wake()
        // A role may have changed in the phone's settings since last time.
        Thread { com.truthofmatthew.myna.sms.Block.sync(this) }.start()
        Local.changed()
    }

    override fun onStop() {
        super.onStop()
        contentResolver.unregisterContentObserver(observer)
    }

    override fun onPause() { super.onPause(); visibleThread = -1 }

    // Opening Myna is a moment Android lets us read the clipboard: hand a new clip to the Mac.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Clip.toMac(this, onlyIfNew = true)
    }

    /** Notification taps, sms: links from other apps, and shares. */
    private fun route(intent: Intent?) {
        intent ?: return
        val thread = intent.getLongExtra("thread", -1)
        if (thread >= 0) {
            stack.retainAll { it == Route.Home }
            stack.add(Route.Chat(thread, Phone.addressesOf(this, thread)))
            return
        }
        when (intent.action) {
            Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                if (data.scheme !in setOf("sms", "smsto", "mms", "mmsto")) return
                val to = Uri.decode(data.schemeSpecificPart.substringBefore('?')).split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                val body = intent.getStringExtra("sms_body") ?: intent.getStringExtra(Intent.EXTRA_TEXT)
                    ?: data.schemeSpecificPart.substringAfter("body=", "").substringBefore('&').let(Uri::decode)
                if (to.isEmpty()) stack.add(Route.New(body)) else openChat(this, to, { stack.add(it) }, body)
            }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                val uris = if (intent.action == Intent.ACTION_SEND) listOfNotNull(intent.parcelable<Uri>(Intent.EXTRA_STREAM))
                else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                stack.add(Route.New(text, uris))
            }
        }
    }

    private inline fun <reified T> Intent.parcelable(key: String): T? = getParcelableExtra(key, T::class.java)

    fun missing() = PERMISSIONS.filter { p ->
        checkSelfPermission(p) != android.content.pm.PackageManager.PERMISSION_GRANTED && runCatching { packageManager.getPermissionInfo(p, 0) }.isSuccess
    }

    fun askPermissions() = permissions.launch(missing().toTypedArray())

    fun becomeDefault() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleHeld(RoleManager.ROLE_SMS)) roleRequest.launch(roles.createRequestRoleIntent(RoleManager.ROLE_SMS))
    }

    /** Apps can't give the SMS role away; Default apps is where the user picks Samsung Messages again. */
    fun handBack() = BatchActivity.handBack(this)

    /** With this role Myna can keep the block list itself (see [com.truthofmatthew.myna.sms.Block]). */
    fun screenCalls() = roleRequest.launch(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))

    companion object {
        /** The chat on screen, whose new messages need no notification. */
        @Volatile var visibleThread = -1L

        val PERMISSIONS = listOf(
            Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.RECEIVE_MMS,
            Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_PHONE_NUMBERS,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    }
}

val Context.activity get() = this as MessagesActivity

/** Opens the chat with [numbers]; finding (or making) its conversation id asks the phone's store, so it runs in the background. */
fun openChat(context: Context, numbers: List<String>, go: (Route) -> Unit, text: String = "", attachments: List<Uri> = emptyList(), focus: String? = null) {
    val main = Handler(Looper.getMainLooper())
    Thread { val thread = Phone.threadFor(context, numbers); main.post { go(Route.Chat(thread, numbers, text, attachments, focus)) } }.start()
}

/** Loads [load] off the main thread, again whenever messages, settings or Myna's own data change. */
@Composable
fun <T> live(initial: T, vararg keys: Any?, load: Context.() -> T): T {
    val context = LocalContext.current
    val version by Local.changes.collectAsState()
    return produceState(initial, version, *keys) { value = withContext(Dispatchers.IO) { runCatching { context.load() }.getOrDefault(value) } }.value
}
