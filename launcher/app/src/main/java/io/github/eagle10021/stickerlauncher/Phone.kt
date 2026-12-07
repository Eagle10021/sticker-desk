package io.github.eagle10021.stickerlauncher

import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.widget.Toast
import io.github.eagle10021.stickerlauncher.capsule.CapsuleService
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.LocalDateTime

/** Opens another screen, with a short notice when the phone has none for it. */
fun Context.open(intent: Intent) {
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Toast.makeText(this, "Nothing on this phone opens that", Toast.LENGTH_SHORT).show() }
}

/** Google's "Wallpaper & style" where installed, otherwise the system's wallpaper chooser. */
fun Context.pickWallpaper() {
    val google = Intent(Intent.ACTION_SET_WALLPAPER).setPackage("com.google.android.apps.wallpaper")
    if (google.resolveActivity(packageManager) != null) open(google)
    else open(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper"))
}

fun Context.openInternet() = open(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
fun Context.openBluetooth() = open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
fun Context.openDoNotDisturb() = open(Intent("android.settings.ZEN_MODE_SETTINGS"))
fun Context.openSystemSettings() = open(Intent(Settings.ACTION_SETTINGS))
fun Context.openClock() = open(Intent(AlarmClock.ACTION_SHOW_ALARMS))
/** The phone's weather app, or a web search for the forecast when it has none. */
fun Context.openWeather(city: String = "") {
    val main = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_WEATHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { startActivity(main) }.isSuccess) return
    // Phones that do not answer the standard request: Google's Weather app, Samsung's, then others.
    val known = listOf("com.google.android.apps.weather", "com.sec.android.daemonapp", "com.oneplus.weather", "com.miui.weather2", "com.huawei.android.totemweather")
    known.firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }?.let { open(it); return }
    open(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode("weather $city".trim()))))
}

fun Context.openCalendar() = open(Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath(System.currentTimeMillis().toString()).build()))
fun Context.openBattery() = open(Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
fun Context.openNotificationAccess() = open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
/**
 * Android's own notification shade, with the Quick Settings tiles as arranged on this phone.
 * The capsule's service can open it directly; otherwise the status bar service is asked.
 */
@SuppressLint("WrongConstant", "PrivateApi")
fun Context.openShade(): Boolean = CapsuleService.openNotifications() || runCatching {
    Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(getSystemService("statusbar"))
}.isSuccess

fun Context.openAccessibility() = open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
fun Context.openAppInfo() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
fun Context.openWriteSettings() = open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))

fun Context.isDefaultHome(): Boolean = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
fun Context.homeRequest(): Intent = getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME)

/**
 * Listens to a system broadcast only while the launcher is visible, so that nothing runs while
 * another app is in front or the screen is off.
 */
@Composable
fun WhileVisible(action: String, read: (Intent?) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(action, owner) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = read(intent)
        }
        var registered = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && !registered) {
                read(context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED))
                registered = true
            } else if (event == Lifecycle.Event.ON_STOP && registered) {
                context.unregisterReceiver(receiver)
                registered = false
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            if (registered) context.unregisterReceiver(receiver)
        }
    }
}

/** The wall clock, advanced by the system's once-a-minute tick. */
@Composable
fun rememberMinute(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    WhileVisible(Intent.ACTION_TIME_TICK) { now = LocalDateTime.now() }
    WhileVisible(Intent.ACTION_TIME_CHANGED) { now = LocalDateTime.now() }
    WhileVisible(Intent.ACTION_TIMEZONE_CHANGED) { now = LocalDateTime.now() }
    return now
}

data class Battery(val percent: Int, val charging: Boolean)

@Composable
fun rememberBattery(): Battery {
    var battery by remember { mutableStateOf(Battery(0, false)) }
    WhileVisible(Intent.ACTION_BATTERY_CHANGED) { intent ->
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
            battery = Battery(level * 100 / scale, status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
        }
    }
    return battery
}

/** The flashlight, following changes made elsewhere while observed. */
class Torch(context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val camera: String? = runCatching {
        manager.cameraIdList.firstOrNull { manager.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    }.getOrNull()
    val available get() = camera != null
    var on by mutableStateOf(false)
        private set
    private val callback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) { if (id == camera) on = enabled }
    }
    fun observe(active: Boolean) {
        if (active) manager.registerTorchCallback(callback, Handler(Looper.getMainLooper())) else manager.unregisterTorchCallback(callback)
    }
    fun toggle() { camera?.let { runCatching { manager.setTorchMode(it, !on) } } }
}

fun Context.mediaVolume(): Float {
    val audio = getSystemService(AudioManager::class.java)
    return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
}

fun Context.setMediaVolume(value: Float) {
    val audio = getSystemService(AudioManager::class.java)
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max + 0.5f).toInt().coerceIn(0, max), 0) }
}

fun Context.brightness(): Float = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f

fun Context.setBrightness(value: Float) {
    if (!Settings.System.canWrite(this)) return
    Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
    Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, (value * 255).toInt().coerceIn(1, 255))
}
