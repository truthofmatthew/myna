package com.truthofmatthew.myna

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** Pairing (from the QR link), permissions, and connect / disconnect. */
class MainActivity : Activity() {
    private lateinit var check: TextView
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var connect: Button
    private lateinit var forget: Button
    private lateinit var giveBack: Button
    private val handler = Handler(Looper.getMainLooper())
    /** Set by a fresh pairing; the screen shows a success step once that Mac connects. */
    private var justPaired = false
    private val refresh = object : Runnable {
        override fun run() { render(); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        check = TextView(this).apply {
            text = "✓"; textSize = 56f; setTextColor(0xFF00A287.toInt()); gravity = Gravity.CENTER; visibility = android.view.View.GONE
            contentDescription = "Paired"
        }
        title = TextView(this).apply { textSize = 22f }
        status = TextView(this).apply { textSize = 16f; setPadding(0, pad / 2, 0, pad) }
        connect = Button(this).apply { setOnClickListener { toggle() } }
        forget = Button(this).apply {
            text = "Forget this Mac"
            setOnClickListener { LinkService.stop(this@MainActivity); Pairing.forget(this@MainActivity); render() }
        }
        giveBack = Button(this).apply {
            text = "Make Samsung Messages the SMS app again"
            setOnClickListener { BatchActivity.handBack(this@MainActivity) }
        }
        val quiet = Switch(this).apply {
            text = "Fold away the connection notification"
            textSize = 16f
            setPadding(0, pad, 0, 0)
            isChecked = LinkService.quiet(this@MainActivity)
            setOnCheckedChangeListener { _, on -> LinkService.setQuiet(this@MainActivity, on) }
        }
        val quietHint = TextView(this).apply {
            text = "Android needs it while Myna is connected. Folded, it has no status bar icon and sits at the bottom of the shade, where Send clipboard still is."
            textSize = 13f
            alpha = 0.7f
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(check); addView(title); addView(status); addView(giveBack); addView(connect); addView(forget); addView(quiet); addView(quietHint)
        })
        handlePairing(intent)
        // Opening Myna means you want it connected; no need to tap Connect every time.
        if (intent?.data == null && savedInstanceState == null && Pairing.load(this) != null && LinkService.status == "Stopped") start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handlePairing(intent)
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }

    private fun handlePairing(intent: Intent?) {
        val uri = intent?.data ?: return
        val pairing = Pairing.parse(uri)
        if (pairing == null) { status.text = "That pairing code didn't work. Show a new one on your Mac."; return }
        LinkService.stop(this)
        pairing.save(this)
        justPaired = true
        start()
    }

    private fun toggle() {
        if (LinkService.status == "Stopped" || LinkService.status == "Not paired") start() else LinkService.stop(this)
        handler.postDelayed({ render() }, 300)
    }

    private fun start() {
        val missing = (required() + OPTIONAL).filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) LinkService.start(this) else requestPermissions(missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        // Texts are optional: without SMS access the camera and mic still work.
        if (required().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) LinkService.start(this)
        else status.text = "Myna needs the camera, microphone and local network to work as your Mac's webcam."
    }

    private fun render() {
        // Left over from a batch: while Myna is the SMS app, Samsung Messages doesn't get texts.
        giveBack.visibility = if (Batch.temporary(this)) android.view.View.VISIBLE else android.view.View.GONE
        val pairing = Pairing.load(this)
        if (pairing == null) {
            title.text = "Pair with your Mac"
            status.text = "On your Mac, open Myna from the menu bar and choose Pair Phone. Then scan the code with this phone's camera."
            connect.visibility = android.view.View.GONE
            forget.visibility = android.view.View.GONE
            return
        }
        if (justPaired && LinkService.status.startsWith("Connected")) {
            // Pairing worked: say so, and let Done take you to your messages.
            check.visibility = android.view.View.VISIBLE
            title.text = "Paired with ${pairing.name}"
            status.text = "Your texts, calls and camera now reach this Mac. Myna reconnects by itself whenever both are on the same Wi-Fi."
            connect.visibility = android.view.View.VISIBLE
            connect.text = "Done"
            connect.setOnClickListener {
                justPaired = false
                startActivity(android.content.Intent(this, com.truthofmatthew.myna.ui.MessagesActivity::class.java))
                finish()
            }
            forget.visibility = android.view.View.GONE
            return
        }
        check.visibility = android.view.View.GONE
        connect.setOnClickListener { toggle() }
        val stopped = LinkService.status == "Stopped"
        title.text = pairing.name
        status.text = LinkService.status
        connect.visibility = android.view.View.VISIBLE
        connect.text = if (stopped) "Connect" else "Disconnect"
        forget.visibility = android.view.View.VISIBLE
    }

    // Notifications (Android 13) and local network (Android 17) don't exist on older phones, which can't grant them.
    private fun required() = REQUIRED.filter {
        runCatching { packageManager.getPermissionInfo(it, 0) }.isSuccess
    }

    companion object {
        private val REQUIRED = listOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS,
            "android.permission.ACCESS_LOCAL_NETWORK",
        )
        private val OPTIONAL = listOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
    }
}
