package com.kabir.app.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kabir.app.R
import com.kabir.app.engine
import com.kabir.app.presentation.MainActivity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Draws the Kabir bubble over other apps. It never uses the microphone: tapping the bubble
 * opens a small foreground activity, which is where listening happens.
 */
class FloatingService : Service() {
    private val scope = MainScope()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var windows: WindowManager
    private var orb: MiniOrbView? = null
    private lateinit var params: WindowManager.LayoutParams
    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    private val overlayWatcher = AppOpsManager.OnOpChangedListener { _, _ ->
        handler.postDelayed({ if (!Settings.canDrawOverlays(this)) stopSelf() }, 500)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windows = getSystemService(WindowManager::class.java)
        getSystemService(AppOpsManager::class.java)
            .startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, overlayWatcher)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        // A restart by the system arrives with a null intent; respect the saved choice.
        if (!isEnabled(this) || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (orb == null) show()
        return START_STICKY
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Floating assistant", NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 2, Intent(this, FloatingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_orb)
            .setContentTitle("Kabir is floating")
            .setContentText("The microphone is off until you tap it.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Stop Kabir", stop)
            .build()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun show() {
        val size = (60 * resources.displayMetrics.density).toInt()
        params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (prefs.getBoolean("right", true)) screenWidth() - size else 0
            y = prefs.getInt("y", screenHeight() / 3)
        }
        val view = MiniOrbView(this)
        view.contentDescription = "Open Kabir"
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragged = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) dragged = true
                    if (dragged) move(startX + dx.toInt(), startY + dy.toInt())
                }
                MotionEvent.ACTION_UP -> if (dragged) snap() else view.performClick()
                MotionEvent.ACTION_CANCEL -> if (dragged) snap()
            }
            true
        }
        view.setOnClickListener { openPanel() }
        try {
            windows.addView(view, params)
        } catch (e: Exception) {
            stopSelf()
            return
        }
        orb = view
        _running.value = true
        scope.launch { engine.ui.collect { view.state = it.orb } }
        scope.launch { engine.panelOpen.collect { view.visibility = if (it) View.GONE else View.VISIBLE } }
    }

    private fun openPanel() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        startActivity(Intent(this, PanelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun screenWidth() = resources.displayMetrics.widthPixels
    private fun screenHeight() = resources.displayMetrics.heightPixels

    private fun move(x: Int, y: Int) {
        val view = orb ?: return
        params.x = x.coerceIn(0, (screenWidth() - params.width).coerceAtLeast(0))
        params.y = y.coerceIn(0, (screenHeight() - params.height).coerceAtLeast(0))
        windows.updateViewLayout(view, params)
    }

    private fun snap() {
        val right = params.x + params.width / 2 > screenWidth() / 2
        val target = if (right) screenWidth() - params.width else 0
        ValueAnimator.ofInt(params.x, target).apply {
            duration = 220
            addUpdateListener { move(it.animatedValue as Int, params.y) }
            start()
        }
        prefs.edit().putBoolean("right", right).putInt("y", params.y).apply()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (orb != null) {
            move(params.x, params.y)
            snap()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        getSystemService(AppOpsManager::class.java).stopWatchingMode(overlayWatcher)
        scope.cancel()
        orb?.let { runCatching { windows.removeView(it) } }
        orb = null
        _running.value = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "floating"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "com.kabir.app.STOP_FLOATING"
        private const val PREFS = "floating"

        private val _running = MutableStateFlow(false)
        /** Reflects the real service: false again if Android killed the process. */
        val running: StateFlow<Boolean> = _running

        fun isEnabled(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false)

        private fun setEnabled(context: Context, value: Boolean) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", value).apply()

        /** Call only from a visible screen, after overlay access is granted. */
        fun start(context: Context): Boolean {
            if (!Settings.canDrawOverlays(context)) return false
            setEnabled(context, true)
            return runCatching {
                ContextCompat.startForegroundService(context, Intent(context, FloatingService::class.java))
            }.isSuccess
        }

        fun stop(context: Context) {
            setEnabled(context, false)
            context.stopService(Intent(context, FloatingService::class.java))
        }
    }
}
