package com.truthofmatthew.myna

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.RemoteViews
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Keeps the connection to the paired Mac and runs the camera and mic when the Mac asks.
 * A foreground service of type camera|microphone, so it can open them while the app is in the background.
 */
class LinkService : Service() {
    @Volatile private var running = false
    @Volatile private var link: Link? = null
    @Volatile private var wantCamera = false
    @Volatile private var wifiDown = false
    private var camera: CameraStream? = null
    private var mic: MicStream? = null
    private var texts: Texts? = null
    private var calls: Calls? = null
    private var callAudio: CallAudio? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        startForeground(1, notification(if (running) status else "Looking for your Mac"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        instance = this
        if (running) wake() else {
            running = true
            watch()
            Thread(::connectLoop, "myna-link").start()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        running = false
        wake()
        runCatching { unregisterReceiver(screenOn) }
        runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifiUp) }
        link?.close()
        stopMedia()
        status = "Stopped"
    }

    // While the Mac is away each try costs six seconds of Bluetooth scanning, so the tries spread out to one every 30
    // seconds. Turning on the screen or opening Myna tries at once; joining a Wi-Fi network starts the quick tries over.
    private val pause = Object()
    @Volatile private var failures = 0
    private fun wake() = synchronized(pause) { pause.notifyAll() }
    private val screenOn = object : android.content.BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = wake() }
    private val wifiUp = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) { failures = 0; wake() }
    }
    private fun watch() {
        registerReceiver(screenOn, android.content.IntentFilter(Intent.ACTION_SCREEN_ON))
        runCatching {
            getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                android.net.NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiUp)
        }
    }

    private fun connectLoop() {
        while (running) {
            val pairing = Pairing.load(this) ?: run { setStatus("Not paired"); stopSelf(); return }
            // The Mac is only reachable on the local network; never let Android send this over mobile data.
            val wifi = wifiNetwork()
            try {
                setStatus("Connecting to ${pairing.name}")
                // Bluetooth first: it carries texts and calls and doesn't drop with the Wi-Fi. The camera needs Wi-Fi.
                val bluetooth = { Bluetooth.connect(this, pairing)?.let { Link(it.inputStream, it.outputStream, it, pairing.key, bluetooth = true) } }
                wifiDown = false
                val over = (if (wantCamera) connectWifi(pairing, wifi) ?: run { wifiDown = true; bluetooth() } else bluetooth() ?: connectWifi(pairing, wifi))
                    ?: run {
                        if (wifi == null) setStatus("Turn on Wi-Fi, your hotspot or Bluetooth to reach ${pairing.name}")
                        throw java.io.IOException("can't reach ${pairing.name}")
                    }
                over.use { l ->
                    link = l
                    active = l
                    failures = 0
                    l.onReceiving = progress(RECEIVING)
                    l.sendMessage(JSONObject().put("t", "hello").put("name", deviceName()).put("app", 1))
                    texts = Texts(this) { runCatching { l.sendMessage(it) } }.also { it.start() }
                    // Port busy (another Myna process) only costs call audio, not the connection.
                    callAudio = runCatching {
                        CallAudio(this, toMac = { runCatching { l.send(TYPE_CALL_AUDIO, it) } },
                            onReady = { on -> runCatching { l.sendMessage(JSONObject().put("t", "call.audio.ready").put("on", on)) } },
                            onEnded = { why -> calls?.audioEnded(why) })
                    }.onFailure { Log.i(TAG, "call audio: $it") }.getOrNull()
                    calls = Calls(this, callAudio) { runCatching { l.sendMessage(it) } }.also { it.start() }
                    setStatus("Connected to ${pairing.name}${if (l.bluetooth) " over Bluetooth" else ""}")
                    while (running) {
                        val (type, body) = l.receive()
                        if (type == TYPE_MESSAGE) handle(l, JSONObject(String(body)))
                        else if (type == TYPE_CALL_AUDIO) callAudio?.fromMac(body)
                    }
                }
            } catch (e: Exception) {
                Log.i(TAG, "connection ended: $e")
            } finally {
                link = null
                active = null
                getSystemService(NotificationManager::class.java).cancel(RECEIVING)
                texts?.stop(); texts = null
                calls?.stop(); calls = null
                callAudio?.close(); callAudio = null
                stopMedia()
            }
            if (running) {
                setStatus("Waiting for ${Pairing.load(this)?.name ?: "your Mac"}")
                synchronized(pause) { if (running) pause.wait(minOf(30_000L, 2_000L shl minOf(failures++, 4))) }
            }
        }
    }

    /** Shows how far a picture is, as a notification with a bar; it goes away at 100% when receiving, and on the Mac's answer when sending. */
    private fun progress(id: Int): (Int) -> Unit {
        var shown = 0L
        return { percent ->
            val now = System.nanoTime()
            if (id == RECEIVING && percent == 100) getSystemService(NotificationManager::class.java).cancel(id)
            // Android drops updates that come faster than a few a second.
            else if (now - shown > 500_000_000L) { shown = now; showProgress(id, percent) }
        }
    }

    private fun showProgress(id: Int, percent: Int?) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_PICTURE, "Pictures to and from your Mac", NotificationManager.IMPORTANCE_LOW))
        manager.notify(id, Notification.Builder(this, CHANNEL_PICTURE)
            .setSmallIcon(R.drawable.ic_clip)
            .setContentTitle(if (id == SENDING) "Sending a picture to your Mac" else "Getting a picture from your Mac")
            .setContentText(percent?.let { "$it%" })
            .setProgress(100, percent ?: 0, percent == null)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build())
    }

    private fun wifiNetwork(): android.net.Network? {
        val cm = getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") // allNetworks is the simplest way to pick the Wi-Fi network once
        // Samsung keeps extra, restricted Wi-Fi networks (Quick Share and the like); binding to one fails with EPERM.
        return cm.allNetworks.firstOrNull {
            cm.getNetworkCapabilities(it)?.run {
                hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
            } == true
        }
    }

    /**
     * Sends a picture over Wi-Fi or the hotspot on a connection of its own, while Bluetooth stays the main one; null if
     * the Mac isn't reachable that way.
     */
    private fun clipOverWifi(message: JSONObject): Clip.Got? {
        val pairing = Pairing.load(this) ?: return null
        val wifi = wifiNetwork()
        if (wifi == null && hotspots().isEmpty()) return null
        return runCatching {
            connectWifi(pairing, wifi)?.use { l ->
                l.sendMessage(message, progress(SENDING))
                var answer: JSONObject
                do answer = JSONObject(String(l.receive().second)) while (answer.optString("t") != "clip.got")
                got(answer)
            }
        }.onFailure { Log.i(TAG, "picture over Wi-Fi: $it") }.getOrNull()
    }

    /** Connects over Wi-Fi or the phone's hotspot; null if the Mac isn't reachable that way. */
    private fun connectWifi(pairing: Pairing, wifi: android.net.Network?): Link? {
        val address = discover(pairing) ?: findOnHotspot(pairing.port) ?: InetSocketAddress(pairing.host, pairing.port)
        // First over Wi-Fi the phone has joined. Then unpinned: that reaches a Mac on the phone's own
        // hotspot (Android has no Network object for it), and copes with Android refusing the pin (EPERM).
        val socket = (if (wifi != null) listOf(wifi, null) else listOf(null)).firstNotNullOfOrNull { network ->
            val s = Socket()
            runCatching {
                if (network != null) network.bindSocket(s)
                s.connect(address, 5000)
                s
            }.onFailure { Log.i(TAG, "${if (network != null) "over Wi-Fi" else "unpinned"}: $it"); s.close() }.getOrNull()
        } ?: return null
        socket.apply { soTimeout = 30_000; tcpNoDelay = true }
        // Remember where the Mac was, for when Bonjour can't find it next time.
        address.address.hostAddress?.let { if (it != pairing.host) pairing.copy(host = it).save(this) }
        return Link(socket.getInputStream(), socket.getOutputStream(), socket, pairing.key)
    }

    private fun handle(l: Link, message: JSONObject) {
        val t = message.optString("t")
        if (t.startsWith("sms.")) { texts?.handle(message); return }
        if (t.startsWith("call.")) { calls?.handle(message); return }
        when (t) {
            "ping" -> l.sendMessage(JSONObject().put("t", "pong"))
            "clip" -> Clip.fromMac(this, message)
            "clip.got" -> answers.offer(got(message))
            "caps" -> { l.deflate = message.optBoolean("deflate"); l.clips = message.optBoolean("clips") }
            "camera" -> {
                camera?.stop(); camera = null
                wantCamera = message.optBoolean("on")
                // Video is too much for Bluetooth: reconnect over Wi-Fi, and the Mac asks for the camera again on hello.
                // If Wi-Fi just failed, make do with Bluetooth.
                if (wantCamera && l.bluetooth && !wifiDown) { l.close(); return }
                if (wantCamera) {
                    camera = CameraStream(this, message.optString("camera") != "back",
                        onPacket = { flags, pts, data -> l.sendMedia(TYPE_VIDEO, flags, pts, data) },
                        onRotation = { w, h, r -> l.sendMessage(JSONObject().put("t", "video").put("w", w).put("h", h).put("rotation", r)) },
                    ).also { it.start() }
                }
            }
            "keyframe" -> camera?.run { requestKeyFrame(); announce() }
            "mic" -> {
                mic?.stop(); mic = null
                if (message.optBoolean("on")) mic = MicStream { pts, data -> l.sendMedia(TYPE_AUDIO, 0, pts, data) }.also { it.start() }
            }
        }
    }

    private fun stopMedia() {
        camera?.stop(); camera = null
        mic?.stop(); mic = null
    }

    /**
     * When the Mac is on this phone's hotspot, Bonjour doesn't reach it: try Myna's port on each address of the
     * hotspot's subnet. The handshake that follows still proves it's the paired Mac.
     */
    private fun findOnHotspot(port: Int): InetSocketAddress? {
        val subnets = hotspots()
        if (subnets.isEmpty()) return null
        val pool = java.util.concurrent.Executors.newFixedThreadPool(32)
        try {
            val tries = subnets.flatMap { sub ->
                val own = sub.address.address
                (1..254).filter { it != (own[3].toInt() and 0xff) }.map { last ->
                    val host = java.net.InetAddress.getByAddress(byteArrayOf(own[0], own[1], own[2], last.toByte()))
                    java.util.concurrent.Callable {
                        Socket().use { it.connect(InetSocketAddress(host, port), 400) }
                        InetSocketAddress(host, port)
                    }
                }
            }
            return runCatching { pool.invokeAny(tries, 3, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
        } finally {
            pool.shutdownNow()
        }
    }

    /** The subnets of this phone's own hotspot, if it's on. */
    private fun hotspots() = java.net.NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && (it.name.startsWith("swlan") || it.name.startsWith("ap") || it.name.startsWith("softap")) }
        .flatMap { it.interfaceAddresses }
        .filter { it.address is java.net.Inet4Address && it.networkPrefixLength >= 24 }

    /** Finds the paired Mac over Bonjour by its id; null if it doesn't show up within 3 s. */
    private fun discover(pairing: Pairing): InetSocketAddress? {
        val nsd = getSystemService(NsdManager::class.java)
        val found = CountDownLatch(1)
        var result: InetSocketAddress? = null
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                @Suppress("DEPRECATION") // registerServiceInfoCallback is overkill for a one-shot lookup
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val id = resolved.attributes["id"]?.let { String(it) }
                        @Suppress("DEPRECATION") // hostAddresses needs Android 14
                        val host = if (android.os.Build.VERSION.SDK_INT >= 34) resolved.hostAddresses.firstOrNull() else resolved.host
                        if (id == pairing.id && host != null) { result = InetSocketAddress(host, resolved.port); found.countDown() }
                    }
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                })
            }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, errorCode: Int) { found.countDown() }
            override fun onStopDiscoveryFailed(type: String, errorCode: Int) = Unit
        }
        nsd.discoverServices("_myna._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        found.await(3, TimeUnit.SECONDS)
        runCatching { nsd.stopServiceDiscovery(listener) }
        return result
    }

    private fun setStatus(text: String) {
        status = text
        getSystemService(NotificationManager::class.java).notify(1, notification(text))
    }

    private fun notification(text: String): Notification {
        val channel = channel(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, LinkService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        // Actions only show once a notification is expanded, so the collapsed view carries its own Send clipboard button.
        val collapsed = RemoteViews(packageName, R.layout.notification_link).apply {
            setTextViewText(R.id.status, text)
            setOnClickPendingIntent(R.id.send, sendClip(this@LinkService))
        }
        return Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Myna")
            .setContentText(text)
            .setContentIntent(open)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(collapsed)
            .addAction(Notification.Action.Builder(null, "Send clipboard", sendClip(this)).build())
            .addAction(Notification.Action.Builder(null, "Disconnect", stop).build())
            .setOngoing(true)
            .build()
    }

    private fun deviceName() = android.provider.Settings.Global.getString(contentResolver, "device_name") ?: Build.MODEL

    companion object {
        private const val TAG = "MynaLink"
        private const val CHANNEL = "link"
        private const val CHANNEL_HIDDEN = "link_hidden"
        private const val CHANNEL_CLIP = "clip"
        private const val CHANNEL_PICTURE = "picture"
        private const val SENDING = 4
        private const val RECEIVING = 5
        private const val ACTION_STOP = "stop"
        @Volatile var status = "Stopped"
        @Volatile private var instance: LinkService? = null
        @Volatile private var active: Link? = null

        /** For parts of the app outside the connection loop; dropped if the Mac isn't connected. */
        fun sendToMac(message: JSONObject) = runCatching { active!!.sendMessage(message) }.isSuccess

        private val answers = java.util.concurrent.LinkedBlockingQueue<Clip.Got>()
        private fun got(answer: JSONObject) = if (answer.optBoolean("ok")) Clip.Got.YES else Clip.Got.REFUSED

        /** Sends a clip and waits for the Mac's answer; one at a time, so an answer belongs to the clip before it. */
        @Synchronized fun sendClip(message: JSONObject): Clip.Got {
            val service = instance ?: return Clip.Got.NO
            if (!message.has("image")) return service.sendClip(message, null)
            service.showProgress(SENDING, null)
            try { return service.sendClip(message, service.progress(SENDING)) }
            finally { service.getSystemService(NotificationManager::class.java).cancel(SENDING) }
        }

        private fun LinkService.sendClip(message: JSONObject, progress: ((Int) -> Unit)?): Clip.Got {
            val link = active ?: return Clip.Got.NO
            if (link.bluetooth && link.clips && message.has("image")) clipOverWifi(message)?.let { return it }
            answers.clear()
            if (runCatching { link.sendMessage(message, progress) }.isFailure) return Clip.Got.NO
            if (!link.clips) return Clip.Got.YES  // a Mac before 0.3.10 doesn't answer
            // Bluetooth still holds the end of a big picture when the send returns.
            return answers.poll(60, TimeUnit.SECONDS) ?: Clip.Got.NO
        }
        val connected get() = active != null

        /** Android won't run the connection without a notification; quiet posts it to a channel the person turns off. */
        fun quiet(context: Context) = context.getSharedPreferences("link", Context.MODE_PRIVATE).getBoolean("quiet", false)
        fun setQuiet(context: Context, on: Boolean) {
            context.getSharedPreferences("link", Context.MODE_PRIVATE).edit().putBoolean("quiet", on).apply()
            if (status != "Stopped") start(context)  // reposts the notification on the other channel
        }

        /**
         * The channel the connection notification goes to. Android raises a running service's channel to at least low
         * importance, so only the person can hide it: the hidden setting gets a channel of its own for them to turn off,
         * and Android 13 and later keep the connection running without showing it.
         */
        fun channel(context: Context): String {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.deleteNotificationChannel("link_quiet")  // 0.3's folded channel, which Android kept showing
            return if (quiet(context) || (sentAway && hidden(context))) CHANNEL_HIDDEN.also {
                manager.createNotificationChannel(NotificationChannel(it, "Connection to your Mac, hidden", NotificationManager.IMPORTANCE_MIN))
            } else CHANNEL.also {
                manager.createNotificationChannel(NotificationChannel(it, "Connection to your Mac", NotificationManager.IMPORTANCE_LOW))
            }
        }

        /** True once the person has turned the hidden channel off in Android's settings. */
        fun hidden(context: Context) =
            context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL_HIDDEN)?.importance == NotificationManager.IMPORTANCE_NONE

        private fun sendClip(context: Context) = PendingIntent.getActivity(context, 2,
            Intent(context, SendToMacActivity::class.java).putExtra(SendToMacActivity.FROM_NOTIFICATION, true), PendingIntent.FLAG_IMMUTABLE)

        /**
         * After Send clipboard on the notification worked, the notification goes away until the Mac sends a copy or
         * Myna is opened. Android won't let the connection run without it, so it moves to the hidden channel, which
         * only disappears once the person has turned that channel off.
         */
        @Volatile private var sentAway = false
        fun sentFromNotification(context: Context) = setSentAway(context, true)
        fun showAgain(context: Context) = setSentAway(context, false)
        private fun setSentAway(context: Context, on: Boolean) {
            if (sentAway == on) return
            sentAway = on
            // Repost through the running service: starting it again from the background isn't allowed.
            instance?.setStatus(status)
        }

        /** With the connection notification hidden, a copy from the Mac says it's ready to paste, for a couple of minutes. */
        fun clipArrived(context: Context, preview: String) {
            if (!quiet(context)) return
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_CLIP, "Clipboard from your Mac", NotificationManager.IMPORTANCE_LOW))
            manager.notify(3, Notification.Builder(context, CHANNEL_CLIP)
                .setSmallIcon(R.drawable.ic_clip)
                .setContentTitle("Copied from your Mac, ready to paste")
                .setContentText(preview)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setTimeoutAfter(120_000)
                .build())
        }

        /** Myna is on screen: look for the Mac now rather than at the next try. */
        fun wake() { instance?.wake() }

        fun start(context: Context) = context.startForegroundService(Intent(context, LinkService::class.java))
        fun stop(context: Context) = context.stopService(Intent(context, LinkService::class.java))
    }
}
