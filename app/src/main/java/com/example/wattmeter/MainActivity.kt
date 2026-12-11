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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

data class PowerTelemetry(
    val percentage: Double = 0.0,
    val voltageVolts: Double = 0.0,
    val currentMa: Double = 0.0,
    val watts: Double = 0.0,
    val estInputWatts: Double? = null,
    val systemDrawWatts: Double = 0.0,
    val modemOn: Boolean = true,
    val tempFahrenheit: Double = 0.0,
    val maxChargerWatts: Double? = null,
    val minutesUntilFull: Long? = null,
    val isCharging: Boolean = false,
    val sourceLabel: String = "BATTERY"
)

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

class WattMeterService : Service() {
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val filter = TrimmedPowerFilter(windowSize = 5)
    @Volatile
    private var latestIntent: Intent? = null
    private lateinit var boltIcon: Icon
    private var lastTitle: String? = null
    private var lastBody: String? = null
    private var sessionPeakWatts: Double = 0.0
    private var previousWatts: Double? = null
    private var wasCharging: Boolean? = null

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

        val initial = readBatteryTelemetry(this, latestIntent, filter)
        updatePeak(initial)
        previousWatts = initial.watts
        val notification = buildNotification(initial, deltaWatts = 0.0)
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
                delay(2000L)
                val data = readBatteryTelemetry(this@WattMeterService, latestIntent, filter)
                updatePeak(data)
                val delta = data.watts - (previousWatts ?: data.watts)
                previousWatts = data.watts
                val (title, body) = formatNotificationText(data, delta)
                if (title != lastTitle || body != lastBody) {
                    lastTitle = title
                    lastBody = body
                    nm.notify(NOTIF_ID, buildNotification(data, delta, title, body))
                }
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

    private fun updatePeak(data: PowerTelemetry) {
        if (wasCharging != data.isCharging) {
            sessionPeakWatts = 0.0
            previousWatts = data.watts
            wasCharging = data.isCharging
        }
        val absW = abs(data.watts)
        if (absW > sessionPeakWatts) {
            sessionPeakWatts = absW
        }
    }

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
            lineTo(56f, 30f)
            lineTo(38f, 30f)
            close()
        }
        canvas.drawPath(path, paint)
        return Icon.createWithBitmap(bmp)
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Live WattMeter",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Displays live charging wattage on the lock screen and notification shade"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun formatNotificationText(data: PowerTelemetry, deltaWatts: Double): Pair<String, String> {
        val absW = abs(data.watts)
        val dir = if (data.isCharging) "IN" else "OUT"
        val deltaTag = if (abs(deltaWatts) >= 0.25) {
            String.format(Locale.US, " (%+.2f W)", deltaWatts)
        } else {
            ""
        }
        val estTag = data.estInputWatts?.let {
            String.format(Locale.US, " • ~%.1f W %s", it, if (data.sourceLabel == "WIRELESS") "PAD" else "CABLE")
        } ?: ""
        val etaTag = data.minutesUntilFull?.let { " • ~${it}m left" } ?: ""
        val modemTag = if (data.modemOn) "5G ON" else "5G OFF"

        val title = String.format(
            Locale.US,
            "%.2f W %s%s%s",
            absW,
            dir,
            deltaTag,
            estTag
        )
        val body = String.format(
            Locale.US,
            "%s • %d%% • %.3f V • %.1f mA • SYS ~%.2f W (%s) • %.1f°F (%s)%s • PEAK %.2f W",
            if (data.isCharging) data.sourceLabel else "BATTERY",
            data.percentage.toInt(),
            data.voltageVolts,
            data.currentMa,
            data.systemDrawWatts,
            modemTag,
            data.tempFahrenheit,
            getDeviceStateLabel(),
            etaTag,
            sessionPeakWatts
        )
        return title to body
    }

    private fun buildNotification(
        data: PowerTelemetry,
        deltaWatts: Double,
        titleOverride: String? = null,
        bodyOverride: String? = null
    ): Notification {
        val (defaultTitle, defaultBody) = formatNotificationText(data, deltaWatts)
        val title = titleOverride ?: defaultTitle
        val body = bodyOverride ?: defaultBody
        lastTitle = title
        lastBody = body

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(boltIcon)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "wattmeter_live_v3"
        private const val NOTIF_ID = 1001
    }
}

@Composable
fun WattMeterScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val filter = remember { TrimmedPowerFilter(windowSize = 5) }
    var isForeground by remember { mutableStateOf(true) }
    var latestIntent by remember {
        mutableStateOf(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
    }
    var telemetry by remember { mutableStateOf(readBatteryTelemetry(context, latestIntent, filter)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isForeground = true
                Lifecycle.Event.ON_PAUSE -> isForeground = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent != null) {
                    latestIntent = intent
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose {
            context.unregisterReceiver(receiver)
        }
    }

    LaunchedEffect(isForeground) {
        while (isForeground) {
            val next = withContext(Dispatchers.IO) {
                readBatteryTelemetry(context, latestIntent, filter)
            }
            telemetry = next
            delay(1000L)
        }
    }

    val absWatts = abs(telemetry.watts)
    val maxScaleWatts = (telemetry.maxChargerWatts ?: 30.0).coerceAtLeast(15.0).toFloat()

    val animatedSweep by animateFloatAsState(
        targetValue = ((absWatts.toFloat() / maxScaleWatts).coerceIn(0f, 1f)) * 260f,
        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
        label = "sweep"
    )

    val isZero = absWatts < 0.01

    val accentColor by animateColorAsState(
        targetValue = when {
            isZero -> Color(0xFF262A34)
            telemetry.isCharging -> Color(0xFF00E5A3)
            else -> Color(0xFFFF8A3D)
        },
        animationSpec = tween(300),
        label = "accent"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF050608))
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        val maxTag = telemetry.maxChargerWatts?.let {
            String.format(Locale.US, " • %.0fW MAX", it)
        } ?: ""

        Box(
            modifier = Modifier
                .background(Color(0xFF111319), RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                text = when {
                    isZero -> "IDLE • 0.00 W"
                    telemetry.isCharging -> "CHARGING • ${telemetry.sourceLabel}$maxTag"
                    else -> "DISCHARGING • BATTERY"
                },
                color = if (isZero) Color(0xFF5A6070) else accentColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.2.sp
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(280.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeWidth = 18.dp.toPx()
                val inset = strokeWidth / 2f
                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                val topLeft = Offset(inset, inset)

                drawArc(
                    color = Color(0xFF161922),
                    startAngle = 140f,
                    sweepAngle = 260f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )

                if (!isZero && animatedSweep > 1f) {
                    drawArc(
                        color = accentColor.copy(alpha = 0.22f),
                        startAngle = 140f,
                        sweepAngle = animatedSweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth + 14.dp.toPx(), cap = StrokeCap.Round)
                    )

                    drawArc(
                        color = accentColor,
                        startAngle = 140f,
                        sweepAngle = animatedSweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = String.format(Locale.US, "%.2f", absWatts),
                    color = if (isZero) Color(0xFF3E4452) else Color.White,
                    fontSize = 52.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1.5).sp
                )
                Text(
                    text = if (isZero) "0 WATTS" else if (telemetry.isCharging) "WATTS IN" else "WATTS OUT",
                    color = if (isZero) Color(0xFF3E4452) else Color(0xFF8A91A2),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.5.sp
                )
                telemetry.estInputWatts?.let { estW ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = String.format(
                            Locale.US,
                            "~%.2f W %s",
                            estW,
                            if (telemetry.sourceLabel == "WIRELESS") "EST PAD" else "EST CABLE"
                        ),
                        color = Color(0xFF666D80),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.8.sp
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0E1016), RoundedCornerShape(20.dp))
                .padding(vertical = 18.dp, horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            MetricItem(
                label = "BATTERY",
                value = "${telemetry.percentage.toInt()}%"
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
            color = Color(0xFF666D80),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            color = Color(0xFFECEFF4),
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

object SystemLoadTracker {
    private var initialized = false
    private var onModemOnW = 2.25
    private var onModemOffW = 1.65
    private var offModemOnW = 0.55
    private var offModemOffW = 0.25
    private var lastScreenState: Boolean? = null
    private var screenFlipTimeMs = 0L
    private var sampleCounter = 0

    @Synchronized
    private fun ensureInit(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences("wattmeter_sys_load_v3", Context.MODE_PRIVATE)
        onModemOnW = prefs.getFloat("on_modem_on", 2.25f).toDouble()
        onModemOffW = prefs.getFloat("on_modem_off", 1.65f).toDouble()
        offModemOnW = prefs.getFloat("off_modem_on", 0.55f).toDouble()
        offModemOffW = prefs.getFloat("off_modem_off", 0.25f).toDouble()
        initialized = true
    }

    @Synchronized
    fun recordDischarge(context: Context, wattsOut: Double, isScreenOn: Boolean, isModemOn: Boolean) {
        ensureInit(context)
        val now = SystemClock.elapsedRealtime()
        if (lastScreenState != isScreenOn) {
            lastScreenState = isScreenOn
            screenFlipTimeMs = now
        }
        // Ignore the first 4 seconds after screen wake/sleep so CPU spikes don't pollute baseline
        if (now - screenFlipTimeMs < 4000L) return

        val alpha = 0.04
        when {
            isScreenOn && isModemOn && wattsOut in 0.4..8.0 ->
                onModemOnW = onModemOnW * (1.0 - alpha) + wattsOut * alpha
            isScreenOn && !isModemOn && wattsOut in 0.3..7.0 ->
                onModemOffW = onModemOffW * (1.0 - alpha) + wattsOut * alpha
            !isScreenOn && isModemOn && wattsOut in 0.05..3.0 ->
                offModemOnW = offModemOnW * (1.0 - alpha) + wattsOut * alpha
            !isScreenOn && !isModemOn && wattsOut in 0.03..2.5 ->
                offModemOffW = offModemOffW * (1.0 - alpha) + wattsOut * alpha
        }

        sampleCounter++
        if (sampleCounter % 15 == 0) {
            context.applicationContext
                .getSharedPreferences("wattmeter_sys_load_v3", Context.MODE_PRIVATE)
                .edit()
                .putFloat("on_modem_on", onModemOnW.toFloat())
                .putFloat("on_modem_off", onModemOffW.toFloat())
                .putFloat("off_modem_on", offModemOnW.toFloat())
                .putFloat("off_modem_off", offModemOffW.toFloat())
                .apply()
        }
    }

    @Synchronized
    fun currentSystemDraw(context: Context, isScreenOn: Boolean, isModemOn: Boolean): Double {
        ensureInit(context)
        return when {
            isScreenOn && isModemOn -> onModemOnW
            isScreenOn && !isModemOn -> onModemOffW
            !isScreenOn && isModemOn -> offModemOnW
            else -> offModemOffW
        }
    }
}

class TrimmedPowerFilter(private val windowSize: Int) {
    private val maSamples = ArrayDeque<Double>()
    private val wattSamples = ArrayDeque<Double>()
    private var emaMa: Double? = null
    private var emaWatts: Double? = null
    private var lastCharging: Boolean? = null

    @Synchronized
    fun update(rawMa: Double, rawWatts: Double, isCharging: Boolean): Pair<Double, Double> {
        if (lastCharging != isCharging) {
            maSamples.clear()
            wattSamples.clear()
            emaMa = null
            emaWatts = null
            lastCharging = isCharging
        }
        if (maSamples.size >= windowSize) maSamples.removeFirst()
        if (wattSamples.size >= windowSize) wattSamples.removeFirst()
        maSamples.addLast(rawMa)
        wattSamples.addLast(rawWatts)

        val trimmedMa = trimmedMean(maSamples)
        val trimmedW = trimmedMean(wattSamples)

        val prevMa = emaMa
        val prevW = emaWatts
        return if (prevMa == null || prevW == null) {
            emaMa = trimmedMa
            emaWatts = trimmedW
            trimmedMa to trimmedW
        } else {
            val alpha = if (abs(trimmedMa - prevMa) > 250.0) 0.70 else 0.35
            val nextMa = prevMa + alpha * (trimmedMa - prevMa)
            val nextW = prevW + alpha * (trimmedW - prevW)
            emaMa = nextMa
            emaWatts = nextW
            nextMa to nextW
        }
    }

    private fun trimmedMean(values: ArrayDeque<Double>): Double {
        val sorted = values.sorted()
        return if (sorted.size >= 5) {
            sorted.subList(1, sorted.size - 1).average()
        } else {
            sorted.average()
        }
    }
}

fun isCellularModemActive(context: Context): Boolean {
    return try {
        val airplaneOn = Settings.Global.getInt(
            context.contentResolver,
            Settings.Global.AIRPLANE_MODE_ON,
            0
        ) != 0
        val mobileDataOn = Settings.Global.getInt(
            context.contentResolver,
            "mobile_data",
            1
        ) != 0
        !airplaneOn && mobileDataOn
    } catch (_: Exception) {
        true
    }
}

fun readBatteryTelemetry(
    context: Context,
    cachedIntent: Intent?,
    filter: TrimmedPowerFilter
): PowerTelemetry {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    val intent = cachedIntent ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val pct = if (level >= 0 && scale > 0) (level * 100.0) / scale else 0.0

    val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
    val voltageV = voltageMv / 1000.0

    val tempTenthsC = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
    val tempF = (tempTenthsC / 10.0) * 9.0 / 5.0 + 32.0

    val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL

    val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    val sourceLabel = when (plugged) {
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "WIRELESS"
        BatteryManager.BATTERY_PLUGGED_AC -> "AC"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB"
        else -> "BATTERY"
    }

    val maxUa = intent?.getIntExtra("max_charging_current", -1) ?: -1
    val maxUv = intent?.getIntExtra("max_charging_voltage", -1) ?: -1
    val maxChargerWatts = if (isCharging && maxUa > 0 && maxUv > 0) {
        (maxUv / 1_000_000.0) * (maxUa / 1_000_000.0)
    } else {
        null
    }

    val minutesUntilFull = if (isCharging && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val ms = bm.computeChargeTimeRemaining()
        if (ms > 0L) (ms / 60_000L).coerceAtLeast(1L) else null
    } else {
        null
    }

    val rawCurrent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    val magMa = if (abs(rawCurrent) > 10_000) abs(rawCurrent) / 1000.0 else abs(rawCurrent).toDouble()
    val signedMa = if (isCharging) magMa else -magMa
    val instantWatts = voltageV * (signedMa / 1000.0)

    val (steadyMa, steadyWatts) = filter.update(signedMa, instantWatts, isCharging)
    val isScreenOn = pm.isInteractive
    val modemOn = isCellularModemActive(context)

    if (!isCharging) {
        SystemLoadTracker.recordDischarge(context, abs(steadyWatts), isScreenOn, modemOn)
    }

    val sysDrawW = if (isCharging) {
        SystemLoadTracker.currentSystemDraw(context, isScreenOn, modemOn)
    } else {
        abs(steadyWatts)
    }

    val estInputWatts = if (isCharging && abs(steadyWatts) > 0.05) {
        val efficiency = if (sourceLabel == "WIRELESS") 0.78 else 0.91
        val rawEst = (abs(steadyWatts) + sysDrawW) / efficiency
        maxChargerWatts?.let { rawEst.coerceAtMost(it * 1.08) } ?: rawEst
    } else {
        null
    }

    return PowerTelemetry(
        percentage = pct,
        voltageVolts = voltageV,
        currentMa = steadyMa,
        watts = steadyWatts,
        estInputWatts = estInputWatts,
        systemDrawWatts = sysDrawW,
        modemOn = modemOn,
        tempFahrenheit = tempF,
        maxChargerWatts = maxChargerWatts,
        minutesUntilFull = minutesUntilFull,
        isCharging = isCharging,
        sourceLabel = sourceLabel
    )
}
