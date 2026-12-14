package com.example.wattmeter

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Icon
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class PowerTelemetry(
    val percentage: Double = 0.0,
    val voltageVolts: Double = 0.0,
    val currentMa: Double = 0.0,
    val watts: Double = 0.0,
    val tempFahrenheit: Double = 0.0,
    val maxChargerWatts: Double? = null,
    val estimatedCableWatts: Double? = null,
    val estimatedSystemWatts: Double = 0.0,
    val isModemActive: Boolean = true,
    val isCharging: Boolean = false,
    val isWireless: Boolean = false,
    val sourceLabel: String = "BATTERY",
    val etaMinutes: Int? = null,
    val updatedAtMs: Long = 0L
)

object TelemetryRepository {
    private val _telemetry = MutableStateFlow(PowerTelemetry())
    val telemetry: StateFlow<PowerTelemetry> = _telemetry.asStateFlow()

    @Volatile
    private var lastNonZeroChargeCurrentMa: Double = 0.0
    @Volatile
    private var lastNonZeroChargeAtMs: Long = 0L

    fun publish(data: PowerTelemetry) {
        _telemetry.value = data
    }

    private fun normalizeToMilliamps(raw: Int): Double {
        if (raw == Int.MIN_VALUE || raw == Int.MAX_VALUE) return 0.0
        return if (abs(raw) >= 15_000) {
            raw / 1000.0
        } else {
            raw.toDouble()
        }
    }

    suspend fun sampleBurst(context: Context, stickyIntent: Intent?): PowerTelemetry {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val samples = DoubleArray(5)
        for (i in samples.indices) {
            samples[i] = normalizeToMilliamps(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
            if (i < samples.lastIndex) delay(60L)
        }
        samples.sort()
        val trimmedCurrentMa = (samples[1] + samples[2] + samples[3]) / 3.0
        val result = buildTelemetry(context, stickyIntent, bm, trimmedCurrentMa)
        publish(result)
        return result
    }

    fun sampleSync(context: Context, stickyIntent: Intent?): PowerTelemetry {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val rawCurrentMa = normalizeToMilliamps(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
        val result = buildTelemetry(context, stickyIntent, bm, rawCurrentMa)
        publish(result)
        return result
    }

    private fun buildTelemetry(
        context: Context,
        stickyIntent: Intent?,
        bm: BatteryManager,
        rawCurrentMa: Double
    ): PowerTelemetry {
        val intent = stickyIntent ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val now = SystemClock.elapsedRealtime()

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100.0 / scale) else 0.0

        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val voltageVolts = voltageMv / 1000.0

        val tempTenthsC = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenthsC / 10.0
        val tempFahrenheit = tempC * 9.0 / 5.0 + 32.0

        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            (plugged != 0 && status != BatteryManager.BATTERY_STATUS_DISCHARGING && rawCurrentMa > 0.0)
        val isWireless = plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS

        val sourceLabel = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "WIRELESS"
            else -> "BATTERY"
        }

        val maxCurrentUa = intent?.getIntExtra("max_charging_current", -1) ?: -1
        val maxVoltageUv = intent?.getIntExtra("max_charging_voltage", -1) ?: -1
        val maxChargerWatts = if (maxCurrentUa > 0 && maxVoltageUv > 0) {
            (maxCurrentUa / 1_000_000.0) * (maxVoltageUv / 1_000_000.0)
        } else null

        var effectiveRawMa = rawCurrentMa
        if (abs(effectiveRawMa) < 15.0) {
            val avgMa = normalizeToMilliamps(bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE))
            if (abs(avgMa) >= 15.0) {
                effectiveRawMa = avgMa
            } else if (isCharging && lastNonZeroChargeCurrentMa > 15.0 && (now - lastNonZeroChargeAtMs) < 3500L) {
                effectiveRawMa = lastNonZeroChargeCurrentMa
            }
        }

        val currentMa = when {
            isCharging && effectiveRawMa < 0 -> abs(effectiveRawMa)
            !isCharging && effectiveRawMa > 0 -> -effectiveRawMa
            else -> effectiveRawMa
        }

        if (isCharging && currentMa > 15.0) {
            lastNonZeroChargeCurrentMa = currentMa
            lastNonZeroChargeAtMs = now
        } else if (!isCharging) {
            lastNonZeroChargeCurrentMa = 0.0
        }

        val watts = voltageVolts * (currentMa / 1000.0)
        val absWatts = abs(watts)

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val isScreenOn = pm.isInteractive
        val isLocked = km.isKeyguardLocked
        val isModemActive = SystemLoadTracker.isModemEnabled(context)

        val sysWatts = SystemLoadTracker.updateAndEstimate(
            context = context,
            isCharging = isCharging,
            isScreenOn = isScreenOn,
            isLocked = isLocked,
            isModemOn = isModemActive,
            batteryWattsAbs = absWatts
        )

        val estimatedCableWatts = if (isCharging && absWatts > 0.05) {
            val chargeEfficiency = when {
                isWireless -> 0.78
                absWatts >= 12.0 || (maxChargerWatts ?: 0.0) >= 18.0 -> 0.945
                plugged == BatteryManager.BATTERY_PLUGGED_AC -> 0.90
                else -> 0.88
            }
            val sysRailEfficiency = if (isWireless) 0.80 else 0.94
            (absWatts / chargeEfficiency) + (sysWatts / sysRailEfficiency)
        } else {
            null
        }

        val etaMinutes = if (isCharging && currentMa > 50.0 && pct < 100.0) {
            val rawCounter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            val chargeCounterMah = if (rawCounter > 15_000) rawCounter / 1000.0 else rawCounter.toDouble()
            val remainingMah = if (chargeCounterMah > 0 && pct > 1.0) {
                val estimatedFullMah = chargeCounterMah / (pct / 100.0)
                (estimatedFullMah - chargeCounterMah).coerceAtLeast(0.0)
            } else {
                ((100.0 - pct) / 100.0) * 4500.0
            }
            val hours = remainingMah / currentMa
            (hours * 60.0).roundToInt().coerceIn(1, 600)
        } else {
            null
        }

        return PowerTelemetry(
            percentage = pct,
            voltageVolts = voltageVolts,
            currentMa = currentMa,
            watts = watts,
            tempFahrenheit = tempFahrenheit,
            maxChargerWatts = maxChargerWatts,
            estimatedCableWatts = estimatedCableWatts,
            estimatedSystemWatts = sysWatts,
            isModemActive = isModemActive,
            isCharging = isCharging,
            isWireless = isWireless,
            sourceLabel = sourceLabel,
            etaMinutes = etaMinutes,
            updatedAtMs = now
        )
    }
}

class MainActivity : ComponentActivity() {

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startMonitorService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ensureNotificationAndService()

        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFF050608)
                ) {
                    WattMeterScreen()
                }
            }
        }
    }

    private fun ensureNotificationAndService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) {
                startMonitorService()
            } else {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            startMonitorService()
        }
    }

    private fun startMonitorService() {
        try {
            val intent = Intent(this, WattMeterService::class.java)
            startForegroundService(intent)
        } catch (_: Exception) {
        }
    }
}

object SystemLoadTracker {
    private const val PREFS_NAME = "wattmeter_sys_load_v5"
    private const val KEY_ON_5G = "on_5g"
    private const val KEY_ON_NO5G = "on_no5g"
    private const val KEY_OFF_5G = "off_5g"
    private const val KEY_OFF_NO5G = "off_no5g"

    @Volatile
    private var loaded = false
    private var baselineOn5g = 1.85
    private var baselineOnNo5g = 1.35
    private var baselineOff5g = 0.85
    private var baselineOffNo5g = 0.50

    private var lastScreenOn: Boolean? = null
    private var lastModemOn: Boolean? = null
    private var lastStateFlipMs: Long = 0L

    private var lastTrafficBytes: Long = -1L
    private var lastTrafficTimeMs: Long = 0L

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            baselineOn5g = prefs.getFloat(KEY_ON_5G, 1.85f).toDouble()
            baselineOnNo5g = prefs.getFloat(KEY_ON_NO5G, 1.35f).toDouble()
            baselineOff5g = prefs.getFloat(KEY_OFF_5G, 0.85f).toDouble()
            baselineOffNo5g = prefs.getFloat(KEY_OFF_NO5G, 0.50f).toDouble()
            loaded = true
        }
    }

    fun isModemEnabled(context: Context): Boolean {
        return try {
            val cr = context.contentResolver
            val airplane = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
            if (airplane) return false
            Settings.Global.getInt(cr, "mobile_data", 1) == 1
        } catch (_: Exception) {
            true
        }
    }

    private fun readBrightnessFraction(context: Context): Double {
        return try {
            val b = Settings.System.getInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                110
            )
            (b.coerceIn(0, 255)) / 255.0
        } catch (_: Exception) {
            0.43
        }
    }

    private fun sampleNetworkMbps(): Double {
        val now = SystemClock.elapsedRealtime()
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        if (rx < 0L || tx < 0L) return 0.0
        val total = rx + tx
        val prevBytes = lastTrafficBytes
        val prevTime = lastTrafficTimeMs
        lastTrafficBytes = total
        lastTrafficTimeMs = now
        if (prevBytes < 0L || now <= prevTime) return 0.0
        val dtSec = (now - prevTime) / 1000.0
        val deltaBytes = (total - prevBytes).coerceAtLeast(0L)
        return (deltaBytes * 8.0) / (dtSec * 1_000_000.0)
    }

    private fun blendAsymmetric(current: Double, sample: Double): Double {
        val alpha = if (sample < current) 0.06 else 0.015
        return current * (1.0 - alpha) + sample * alpha
    }

    @Synchronized
    fun updateAndEstimate(
        context: Context,
        isCharging: Boolean,
        isScreenOn: Boolean,
        isLocked: Boolean,
        isModemOn: Boolean,
        batteryWattsAbs: Double
    ): Double {
        ensureLoaded(context)
        val now = SystemClock.elapsedRealtime()
        if (lastScreenOn != isScreenOn || lastModemOn != isModemOn) {
            lastScreenOn = isScreenOn
            lastModemOn = isModemOn
            lastStateFlipMs = now
        }

        val netMbps = sampleNetworkMbps()

        val maxIdleBound = if (isScreenOn) 4.5 else 1.8
        if (!isCharging && batteryWattsAbs in 0.15..maxIdleBound && (now - lastStateFlipMs) >= 4000L && netMbps < 0.5) {
            when {
                isScreenOn && !isLocked && isModemOn -> baselineOn5g = blendAsymmetric(baselineOn5g, batteryWattsAbs)
                isScreenOn && !isLocked && !isModemOn -> baselineOnNo5g = blendAsymmetric(baselineOnNo5g, batteryWattsAbs)
                !isScreenOn && isModemOn -> baselineOff5g = blendAsymmetric(baselineOff5g, batteryWattsAbs)
                !isScreenOn && !isModemOn -> baselineOffNo5g = blendAsymmetric(baselineOffNo5g, batteryWattsAbs)
            }
            if (baselineOff5g < baselineOffNo5g + 0.15) {
                baselineOff5g = baselineOffNo5g + 0.15
            }
            if (baselineOn5g < baselineOnNo5g + 0.20) {
                baselineOn5g = baselineOnNo5g + 0.20
            }
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putFloat(KEY_ON_5G, baselineOn5g.toFloat())
                .putFloat(KEY_ON_NO5G, baselineOnNo5g.toFloat())
                .putFloat(KEY_OFF_5G, baselineOff5g.toFloat())
                .putFloat(KEY_OFF_NO5G, baselineOffNo5g.toFloat())
                .apply()
        }

        val offBase = if (isModemOn) baselineOff5g else baselineOffNo5g
        val onBase = if (isModemOn) baselineOn5g else baselineOnNo5g
        val base = when {
            !isScreenOn -> offBase
            isLocked -> offBase + (onBase - offBase) * 0.40
            else -> onBase
        }

        val brightnessAdd = if (isScreenOn && !isLocked) {
            val frac = readBrightnessFraction(context)
            ((frac - 0.35) * 1.40).coerceIn(-0.30, 1.25)
        } else {
            0.0
        }

        val trafficAdd = when {
            netMbps >= 20.0 -> if (isModemOn) 1.25 else 0.70
            netMbps >= 5.0 -> if (isModemOn) 0.75 else 0.40
            netMbps >= 0.5 -> if (isModemOn) 0.30 else 0.18
            else -> 0.0
        }

        val thermalAdd = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                when (pm.currentThermalStatus) {
                    PowerManager.THERMAL_STATUS_MODERATE -> 0.20
                    PowerManager.THERMAL_STATUS_SEVERE -> 0.40
                    PowerManager.THERMAL_STATUS_CRITICAL,
                    PowerManager.THERMAL_STATUS_EMERGENCY,
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> 0.60
                    else -> 0.0
                }
            } catch (_: Exception) {
                0.0
            }
        } else {
            0.0
        }

        return (base + brightnessAdd + trafficAdd + thermalAdd).coerceAtLeast(0.30)
    }
}

class WattMeterService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile
    private var latestIntent: Intent? = null
    private lateinit var boltIcon: Icon
    private var lastTitle: String? = null
    private var lastBody: String? = null

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent != null) latestIntent = intent
        }
    }

    override fun onCreate() {
        super.onCreate()
        boltIcon = createBoltIcon()
        createNotificationChannel()
        latestIntent = registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

        val initial = TelemetryRepository.sampleSync(this, latestIntent)
        val notification = buildNotification(initial)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
            stopSelf()
            return
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        serviceScope.launch {
            while (isActive) {
                val data = TelemetryRepository.sampleBurst(this@WattMeterService, latestIntent)
                val (title, body) = formatNotificationText(data)
                if (title != lastTitle || body != lastBody) {
                    lastTitle = title
                    lastBody = body
                    nm.notify(NOTIF_ID, buildNotification(data, title, body))
                }
                delay(750L)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
        serviceScope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun getDeviceStateLabel(): String {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return when {
            !pm.isInteractive -> "SCREEN OFF"
            km.isKeyguardLocked -> "LOCKED"
            else -> "UNLOCKED"
        }
    }

    private fun createBoltIcon(): Icon {
        val size = 72
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.FILL
        }
        val path = Path().apply {
            moveTo(41f, 6f)
            lineTo(16f, 40f)
            lineTo(34f, 40f)
            lineTo(29f, 66f)
            lineTo(56f, 32f)
            lineTo(38f, 32f)
            close()
        }
        canvas.drawPath(path, paint)
        return Icon.createWithBitmap(bmp)
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Live Wattage Monitor",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Live battery and cable power draw"
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun formatNotificationText(data: PowerTelemetry): Pair<String, String> {
        val modemLabel = if (data.isModemActive) "5G ON" else "5G OFF"
        val stateLabel = getDeviceStateLabel()

        if (data.isCharging) {
            val cableTag = if (data.isWireless) "PAD" else "CABLE"
            val cablePart = data.estimatedCableWatts?.let {
                String.format(Locale.US, " • ~%.1f W %s", it, cableTag)
            } ?: ""
            val title = String.format(Locale.US, "%.2f W IN%s", abs(data.watts), cablePart)

            val capPart = data.maxChargerWatts?.let {
                String.format(Locale.US, " (%.0fW CAP)", it)
            } ?: ""
            val etaPart = data.etaMinutes?.let { mins ->
                if (mins >= 60) " • ~${mins / 60}h ${mins % 60}m left" else " • ~${mins}m left"
            } ?: ""

            val line1 = String.format(
                Locale.US,
                "%s%s • %d%% • %.3f V • %.1f mA",
                data.sourceLabel,
                capPart,
                data.percentage.roundToInt(),
                data.voltageVolts,
                data.currentMa
            )
            val line2 = String.format(
                Locale.US,
                "SYS ~%.2f W (%s) • %.1f°F (%s)%s",
                data.estimatedSystemWatts,
                modemLabel,
                data.tempFahrenheit,
                stateLabel,
                etaPart
            )
            return title to "$line1\n$line2"
        } else {
            val title = String.format(Locale.US, "%.2f W OUT", abs(data.watts))
            val line1 = String.format(
                Locale.US,
                "%s • %d%% • %.3f V • %.1f mA",
                data.sourceLabel,
                data.percentage.roundToInt(),
                data.voltageVolts,
                data.currentMa
            )
            val line2 = String.format(
                Locale.US,
                "%s • %.1f°F (%s)",
                modemLabel,
                data.tempFahrenheit,
                stateLabel
            )
            return title to "$line1\n$line2"
        }
    }

    private fun buildNotification(
        data: PowerTelemetry,
        preTitle: String? = null,
        preBody: String? = null
    ): Notification {
        val (title, body) = if (preTitle != null && preBody != null) {
            preTitle to preBody
        } else {
            formatNotificationText(data)
        }
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(boltIcon)
            .setContentTitle(title)
            .setContentText(body.replace("\n", " • "))
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .setColor(if (data.isCharging) 0xFF00E676.toInt() else 0xFFFF9100.toInt())
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "wattmeter_live_v4"
        private const val NOTIF_ID = 1001
    }
}

@Composable
fun WattMeterScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val telemetry by TelemetryRepository.telemetry.collectAsState()
    var isVisible by remember { mutableStateOf(true) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isVisible = true
                Lifecycle.Event.ON_PAUSE -> isVisible = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(isVisible) {
        if (!isVisible) return@LaunchedEffect
        while (isActive) {
            val ageMs = SystemClock.elapsedRealtime() - telemetry.updatedAtMs
            if (telemetry.updatedAtMs == 0L || ageMs > 2000L) {
                withContext(Dispatchers.IO) {
                    val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    TelemetryRepository.sampleBurst(context, sticky)
                }
            }
            delay(1000L)
        }
    }

    val absWatts = abs(telemetry.watts)
    val gaugeMaxWatts = if (telemetry.isCharging) {
        max(25.0, max(telemetry.maxChargerWatts ?: 25.0, (telemetry.estimatedCableWatts ?: absWatts) * 1.15))
    } else {
        max(10.0, absWatts * 1.25)
    }

    val targetProgress = (absWatts / gaugeMaxWatts).toFloat().coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "gauge_progress"
    )

    val accentColor by animateColorAsState(
        targetValue = when {
            telemetry.isCharging -> Color(0xFF00E676)
            absWatts > 0.05 -> Color(0xFFFF9100)
            else -> Color(0xFF2B313C)
        },
        animationSpec = tween(durationMillis = 400),
        label = "accent_color"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050608))
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        val statusText = buildString {
            append(if (telemetry.isCharging) "CHARGING • ${telemetry.sourceLabel}" else "DISCHARGING • ${telemetry.sourceLabel}")
            telemetry.maxChargerWatts?.let {
                if (telemetry.isCharging) append(String.format(Locale.US, " • %.0fW CAP", it))
            }
        }

        Box(
            modifier = Modifier
                .background(Color(0xFF101318), RoundedCornerShape(50))
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            Text(
                text = statusText,
                color = if (telemetry.isCharging) Color(0xFF00E676) else Color(0xFFFF9100),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.4.sp
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(290.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeWidth = 18.dp.toPx()
                val inset = strokeWidth / 2f
                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                val startAngle = 140f
                val sweepTotal = 260f

                drawArc(
                    color = Color(0xFF161A22),
                    startAngle = startAngle,
                    sweepAngle = sweepTotal,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )

                if (animatedProgress > 0.005f) {
                    drawArc(
                        color = accentColor.copy(alpha = 0.20f),
                        startAngle = startAngle,
                        sweepAngle = sweepTotal * animatedProgress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeWidth * 1.65f, cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = accentColor,
                        startAngle = startAngle,
                        sweepAngle = sweepTotal * animatedProgress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = String.format(Locale.US, "%.2f", absWatts),
                    color = Color.White,
                    fontSize = 58.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1.5).sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (telemetry.isCharging) "WATTS IN" else "WATTS OUT",
                    color = Color(0xFF7D8590),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 2.sp
                )
                if (telemetry.isCharging && telemetry.estimatedCableWatts != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val cableLabel = if (telemetry.isWireless) "EST PAD" else "EST CABLE"
                    Text(
                        text = String.format(Locale.US, "~%.2f W %s", telemetry.estimatedCableWatts, cableLabel),
                        color = Color(0xFF9AA4B2),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0D1015), RoundedCornerShape(20.dp))
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MetricItem(
                label = "BATTERY",
                value = String.format(Locale.US, "%d%%", telemetry.percentage.roundToInt())
            )
            MetricItem(
                label = "VOLTAGE",
                value = String.format(Locale.US, "%.3f V", telemetry.voltageVolts)
            )
            MetricItem(
                label = "CURRENT",
                value = String.format(Locale.US, "%.1f mA", telemetry.currentMa)
            )
        }
    }
}

@Composable
private fun MetricItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            color = Color(0xFF6B7280),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
