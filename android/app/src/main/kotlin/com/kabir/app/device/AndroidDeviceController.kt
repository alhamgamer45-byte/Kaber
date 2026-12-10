package com.kabir.app.device

import android.Manifest
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import com.kabir.app.contacts.ContactRepository
import com.kabir.app.notifications.ReminderWorker
import com.kabir.app.permissions.Permissions
import com.kabir.core.*
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Every method performs a real platform call and reports what actually happened. */
class AndroidDeviceController(
    private val context: Context,
    private val onRequestAccess: (Access) -> Unit,
) : DeviceGateway {
    private val contacts = ContactRepository(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val cameras = context.getSystemService(CameraManager::class.java)
    private var torchOn = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == flashCameraId()) torchOn = enabled
        }
    }

    init {
        cameras.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
    }

    fun close() = cameras.unregisterTorchCallback(torchCallback)

    override fun has(access: Access) = Permissions.has(context, access)
    override fun request(access: Access) = onRequestAccess(access)

    private fun inForeground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun start(intent: Intent, success: String, missing: String): Outcome {
        // Android 10+ silently drops launches from the background, so don't claim success there.
        // Holding the overlay permission exempts the app from that rule.
        if (!inForeground() && !Settings.canDrawOverlays(context)) return Outcome.failure("Come back to Kabir and ask again; Android blocks me from opening screens in the background.")
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Outcome.success(success)
        } catch (e: ActivityNotFoundException) {
            Outcome.failure(missing)
        } catch (e: SecurityException) {
            Outcome.failure("Android did not allow that.")
        }
    }

    // --- Apps ---
    override fun launchableApps(): List<InstalledApp> {
        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(main, 0)
            .map { InstalledApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
    }

    override fun launch(app: InstalledApp): Outcome {
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName)
            ?: return Outcome.failure("${app.label} can't be opened.")
        return start(intent, "Opened ${app.label}.", "${app.label} can't be opened.")
    }

    // --- Brightness ---
    // The raw range is 0..255 on standard Android; some manufacturers use a different curve.
    override fun brightnessPercent(): Int? {
        val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        return if (raw < 0) null else Levels.toPercent(raw, 0, 255)
    }

    override fun setBrightness(percent: Int): Outcome {
        val resolver = context.contentResolver
        val manual = Settings.System.putInt(
            resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
        )
        val set = Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, Levels.toRaw(percent, 0, 255))
        return if (manual && set) Outcome.success("Brightness set to about $percent percent.")
        else Outcome.failure("Android did not accept the brightness change.")
    }

    // --- Volume ---
    private fun streamId(s: VolumeStream) = when (s) {
        VolumeStream.MEDIA -> AudioManager.STREAM_MUSIC
        VolumeStream.RING -> AudioManager.STREAM_RING
        VolumeStream.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
        VolumeStream.ALARM -> AudioManager.STREAM_ALARM
    }

    private fun levelOf(stream: VolumeStream): Int {
        val id = streamId(stream)
        return Levels.toPercent(audio.getStreamVolume(id), audio.getStreamMinVolume(id), audio.getStreamMaxVolume(id))
    }

    private fun volume(stream: VolumeStream, change: (Int) -> Unit): Outcome {
        if (audio.isVolumeFixed) return Outcome.failure("This device has fixed volume.")
        return try {
            change(streamId(stream))
            Outcome.success("${stream.name.lowercase().replaceFirstChar { it.uppercase() }} volume is now ${levelOf(stream)} percent.")
        } catch (e: SecurityException) {
            Outcome.failure("Do Not Disturb is blocking that volume change.")
        }
    }

    override fun setVolume(stream: VolumeStream, percent: Int) = volume(stream) { id ->
        val level = Levels.toRaw(percent, audio.getStreamMinVolume(id), audio.getStreamMaxVolume(id))
        audio.setStreamVolume(id, level, AudioManager.FLAG_SHOW_UI)
    }

    override fun adjustVolume(stream: VolumeStream, direction: Direction) = volume(stream) { id ->
        val adjust = when (direction) {
            Direction.UP -> AudioManager.ADJUST_RAISE
            Direction.DOWN -> AudioManager.ADJUST_LOWER
            Direction.MUTE -> AudioManager.ADJUST_MUTE
            Direction.UNMUTE -> AudioManager.ADJUST_UNMUTE
        }
        audio.adjustStreamVolume(id, adjust, AudioManager.FLAG_SHOW_UI)
    }

    // --- Flashlight ---
    private fun flashCameraId(): String? = runCatching {
        cameras.cameraIdList.firstOrNull {
            cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()

    override fun flashlight(state: TorchState): Outcome {
        val id = flashCameraId() ?: return Outcome.failure("This phone has no flashlight.")
        val on = when (state) {
            TorchState.ON -> true
            TorchState.OFF -> false
            TorchState.TOGGLE -> !torchOn
        }
        return try {
            cameras.setTorchMode(id, on)
            torchOn = on
            Outcome.success(if (on) "Flashlight is on." else "Flashlight is off.")
        } catch (e: Exception) {
            Outcome.failure("The flashlight is busy. Close the camera and try again.")
        }
    }

    // --- Settings and system screens ---
    override fun openPanel(panel: Panel): Outcome {
        val action = when (panel) {
            Panel.WIFI -> Settings.Panel.ACTION_WIFI
            Panel.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            Panel.INTERNET -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            Panel.NFC -> Settings.Panel.ACTION_NFC
            Panel.VOLUME -> Settings.Panel.ACTION_VOLUME
            Panel.BATTERY -> Intent.ACTION_POWER_USAGE_SUMMARY
            Panel.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
            Panel.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            Panel.DO_NOT_DISTURB -> Settings.ACTION_SOUND_SETTINGS
            Panel.NOTIFICATIONS -> "android.settings.NOTIFICATION_SETTINGS"
            Panel.SETTINGS -> Settings.ACTION_SETTINGS
        }
        val name = if (panel == Panel.DO_NOT_DISTURB) "sound settings, where Do Not Disturb lives"
        else "the ${panel.name.lowercase()} screen"
        return start(Intent(action), "I opened $name. Nothing has been changed.", "This phone doesn't offer that screen.")
    }

    override fun openScreen(screen: Screen): Outcome = when (screen) {
        Screen.CAMERA -> start(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "Opened the camera.", "No camera app found.")
        Screen.GALLERY -> start(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY),
            "Opened the gallery.", "No gallery app found.",
        )
        Screen.DIALER -> start(Intent(Intent.ACTION_DIAL), "Opened the dialer.", "No dialer found.")
    }

    // --- Time based ---
    override fun setAlarm(hour: Int, minute: Int, label: String) = start(
        Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        String.format(Locale.US, "I asked your clock app to set an alarm for %02d:%02d.", hour, minute),
        "No clock app accepts alarms on this phone.",
    )

    override fun setTimer(seconds: Int, label: String) = start(
        Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        "I asked your clock app to start a timer for $seconds seconds.",
        "No clock app accepts timers on this phone.",
    )

    override fun scheduleReminder(inMinutes: Int, text: String): Outcome {
        ReminderWorker.schedule(context, inMinutes, text)
        return Outcome.success("Reminder scheduled in about $inMinutes minutes.")
    }

    override fun createEvent(title: String, start: String, durationMinutes: Int, location: String): Outcome {
        val begin = runCatching { LocalDateTime.parse(start).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
            .getOrNull() ?: return Outcome.failure("That date and time isn't valid.")
        val intent = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.Events.EVENT_LOCATION, location)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + durationMinutes * 60_000L)
        return start(intent, "I filled in the event. Review it and tap Save.", "No calendar app found.")
    }

    // --- Information ---
    override fun battery(): Outcome {
        val manager = context.getSystemService(BatteryManager::class.java)
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return Outcome.success("Battery is at $level percent${if (plugged) ", plugged in" else ""}.")
    }

    override fun deviceInfo() = Outcome.success(
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}).",
    )

    override fun currentTime(): Outcome {
        val now = ZonedDateTime.now()
        val format = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, h:mm a", Locale.ENGLISH)
        return Outcome.success("It is ${now.format(format)} (${now.zone}).")
    }

    // --- People ---
    override suspend fun findContacts(query: String) = contacts.find(query)

    override fun openDialer(number: String) = start(
        Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)),
        "The dialer is open. Tap the call button when ready.", "No dialer found.",
    )

    override fun callDirectly(number: String): Outcome {
        if (!Permissions.granted(context, Manifest.permission.CALL_PHONE)) return Outcome.failure(Access.CALL_PHONE.explanation)
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            return Outcome.failure("This device can't make calls.")
        }
        return start(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)), "Calling now.", "No phone app found.")
    }

    override fun openSms(number: String, message: String) = start(
        Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", message),
        "The message is ready in your SMS app. It is not sent until you tap Send.", "No messaging app found.",
    )

    override fun openWhatsApp(internationalDigits: String, message: String): Outcome {
        val uri = Uri.parse("https://wa.me/$internationalDigits?text=${Uri.encode(message)}")
        val installed = listOf("com.whatsapp", "com.whatsapp.w4b")
            .firstOrNull { context.packageManager.getLaunchIntentForPackage(it) != null }
            ?: return Outcome.failure("WhatsApp is not installed.")
        return start(
            Intent(Intent.ACTION_VIEW, uri).setPackage(installed),
            "WhatsApp is opening with your message filled in. Check it and tap Send.",
            "WhatsApp couldn't open that link.",
        )
    }
}
