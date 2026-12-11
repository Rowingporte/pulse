package com.pulse.app.recognize

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.pulse.app.MainActivity
import com.pulse.app.PulseApp
import com.pulse.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * A Shazam-style bubble over every app: tap it to listen (the ring turns), drag it along the screen edge.
 * A found title appears next to it in a small card; inside Pulse itself the result shows as a dialog instead.
 */
class BubbleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var windows: WindowManager
    private lateinit var controller: RecognizeController
    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var card: View? = null
    private var persistent = false
    private var collecting = false
    private val hideCard = Runnable { controller.dismiss() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windows = getSystemService(WindowManager::class.java)
        controller = (application as PulseApp).container.recognition
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            controller.dismiss()
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        persistent = intent?.getBooleanExtra(EXTRA_PERSISTENT, false) ?: false
        ensureBubble()
        if (!collecting) {
            collecting = true
            scope.launch { controller.state.collect { render(it) } }
            scope.launch { (application as PulseApp).container.settings.recognizeBubble.collect { on -> persistent = on; if (!on) settleIfIdle() } }
        }
        if (intent?.action == ACTION_LISTEN) controller.start()
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Bulle de reconnaissance", NotificationManager.IMPORTANCE_MIN))
        val stop = PendingIntent.getService(this, 1, Intent(this, BubbleService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pulse).setContentTitle("Bulle de reconnaissance").setContentText("Touche la bulle pour trouver un titre")
            .setContentIntent(open).addAction(Notification.Action.Builder(null, "Fermer", stop).build()).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(NOTIFICATION_ID, notification)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun overlayParams(width: Int = ViewGroup.LayoutParams.WRAP_CONTENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        WindowManager.LayoutParams(
            width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }

    private fun ensureBubble() {
        if (bubble != null) return
        val core = dp(50)
        val size = dp(84)
        val edge = (size - core) / 2
        val view = BubbleView(this, core.toFloat())
        val prefs = getSharedPreferences("bubble", Context.MODE_PRIVATE)
        val params = overlayParams(size, size).apply {
            x = if (prefs.getBoolean("left", false)) -edge else resources.displayMetrics.widthPixels - size + edge
            y = prefs.getInt("y", resources.displayMetrics.heightPixels / 3)
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragging = false
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; startX = params.x; startY = params.y; dragging = false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downX) > dp(8) || abs(event.rawY - downY) > dp(8)) dragging = true
                    if (dragging) {
                        params.x = startX + (event.rawX - downX).toInt()
                        params.y = startY + (event.rawY - downY).toInt()
                        windows.updateViewLayout(v, params)
                        removeCard()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        val onLeft = params.x + size / 2 < resources.displayMetrics.widthPixels / 2
                        params.x = if (onLeft) -edge else resources.displayMetrics.widthPixels - size + edge
                        params.y = params.y.coerceIn(dp(24), resources.displayMetrics.heightPixels - size - dp(48))
                        windows.updateViewLayout(v, params)
                        prefs.edit().putBoolean("left", onLeft).putInt("y", params.y).apply()
                    } else onTap()
                }
            }
            true
        }
        windows.addView(view, params)
        bubble = view
        bubbleParams = params
    }

    private fun onTap() {
        if (controller.state.value == RecognizeState.Listening) {
            controller.dismiss()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Ouvre Pulse pour autoriser le micro", Toast.LENGTH_LONG).show()
            return
        }
        controller.start()
    }

    private fun render(state: RecognizeState) {
        handler.removeCallbacks(hideCard)
        bubble?.listening = state == RecognizeState.Listening
        val inApp = (application as PulseApp).container.inForeground
        when (state) {
            RecognizeState.Idle -> { removeCard(); settleIfIdle() }
            RecognizeState.Listening -> removeCard()
            is RecognizeState.Result -> if (inApp) removeCard() else { showCard(state); handler.postDelayed(hideCard, 12_000) }
            is RecognizeState.Failed -> if (inApp) removeCard() else { showCard(state); handler.postDelayed(hideCard, 4_000) }
        }
    }

    private fun settleIfIdle() {
        if (!persistent && controller.state.value == RecognizeState.Idle) stopSelf()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun showCard(state: RecognizeState) {
        removeCard()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(8))
            background = GradientDrawable().apply { setColor(0xF01E1B2E.toInt()); cornerRadius = dp(16).toFloat() }
            elevation = dp(6).toFloat()
        }
        val container = (application as PulseApp).container
        when (state) {
            is RecognizeState.Result -> {
                root.addView(label(state.match.title, 16f, 0xFFFFFFFF.toInt(), true))
                root.addView(label(state.match.artist, 13f, 0xFFB8B4D0.toInt()))
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
                state.track?.let { track ->
                    actions.addView(action("▶ Lire") { container.recognition.play(track) })
                    actions.addView(action("♥ Favoris") { container.recognition.like(track) })
                }
                actions.addView(action("✕") { controller.dismiss() })
                root.addView(actions)
                root.setOnClickListener {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    controller.dismiss()
                }
            }
            is RecognizeState.Failed -> root.addView(label(state.message, 14f, 0xFFFFFFFF.toInt()))
            else -> return
        }
        root.measure(View.MeasureSpec.makeMeasureSpec(dp(250), View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
        val bubbleParams = bubbleParams ?: return
        val width = minOf(root.measuredWidth, dp(250))
        val edge = (dp(84) - dp(50)) / 2
        val onLeft = bubbleParams.x < resources.displayMetrics.widthPixels / 2
        val params = overlayParams(width).apply {
            x = if (onLeft) bubbleParams.x + edge + dp(50) + dp(8) else bubbleParams.x + edge - width - dp(8)
            y = bubbleParams.y + edge
        }
        windows.addView(root, params)
        card = root
    }

    private fun action(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text; textSize = 14f; setTextColor(0xFFB39DFF.toInt()); setPadding(0, dp(4), dp(16), dp(4))
        setOnClickListener { onClick() }
    }

    private fun removeCard() {
        card?.let { runCatching { windows.removeView(it) } }
        card = null
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideCard)
        removeCard()
        bubble?.let { runCatching { windows.removeView(it) } }
        bubble = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "recognize_bubble"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_LISTEN = "com.pulse.app.bubble.LISTEN"
        private const val ACTION_SHOW = "com.pulse.app.bubble.SHOW"
        private const val ACTION_STOP = "com.pulse.app.bubble.STOP"
        private const val EXTRA_PERSISTENT = "persistent"

        fun canShow(context: Context) = Settings.canDrawOverlays(context)

        fun show(context: Context) = start(context, Intent(context, BubbleService::class.java).setAction(ACTION_SHOW).putExtra(EXTRA_PERSISTENT, true))

        fun listen(context: Context, persistent: Boolean) = start(context, Intent(context, BubbleService::class.java).setAction(ACTION_LISTEN).putExtra(EXTRA_PERSISTENT, persistent))

        fun stop(context: Context) { context.stopService(Intent(context, BubbleService::class.java)) }

        fun overlaySettings(context: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        private fun start(context: Context, intent: Intent) {
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }
    }
}
