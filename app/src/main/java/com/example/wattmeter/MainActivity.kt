package com.example.wattmeter

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

data class PowerTelemetry(
    val percentage: Double = 0.0,
    val voltageVolts: Double = 0.0,
    val currentMa: Double = 0.0,
    val watts: Double = 0.0,
    val maxChargerWatts: Double? = null,
    val isCharging: Boolean = false,
    val sourceLabel: String = "BATTERY"
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
}

@Composable
fun WattMeterScreen() {
    val context = LocalContext.current
    val stabilizer = remember { MedianCurrentStabilizer(windowSize = 5) }
    var latestIntent by remember {
        mutableStateOf(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
    }
    var telemetry by remember { mutableStateOf(readBatteryTelemetry(context, latestIntent, stabilizer)) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent != null) {
                    latestIntent = intent
                    telemetry = readBatteryTelemetry(context, intent, stabilizer)
                }
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose {
            context.unregisterReceiver(receiver)
        }
    }

    // 4 Hz (250ms) sampling with 5-sample median stabilization
    LaunchedEffect(Unit) {
        while (true) {
            telemetry = readBatteryTelemetry(context, latestIntent, stabilizer)
            delay(250L)
        }
    }

    val absWatts = abs(telemetry.watts)
    val maxScaleWatts = (telemetry.maxChargerWatts ?: 30.0).coerceAtLeast(15.0).toFloat()

    val animatedSweep by animateFloatAsState(
        targetValue = ((absWatts.toFloat() / maxScaleWatts).coerceIn(0f, 1f)) * 260f,
        animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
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

class MedianCurrentStabilizer(private val windowSize: Int) {
    private val samples = ArrayDeque<Double>()
    private var lastCharging: Boolean? = null

    fun update(rawSignedMa: Double, isCharging: Boolean): Double {
        if (lastCharging != isCharging) {
            samples.clear()
            lastCharging = isCharging
        }
        if (samples.size >= windowSize) samples.removeFirst()
        samples.addLast(rawSignedMa)
        val sorted = samples.sorted()
        return sorted[sorted.size / 2]
    }
}

fun readBatteryTelemetry(
    context: Context,
    cachedIntent: Intent?,
    stabilizer: MedianCurrentStabilizer
): PowerTelemetry {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val intent = cachedIntent ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val pct = if (level >= 0 && scale > 0) (level * 100.0) / scale else 0.0

    val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
    val voltageV = voltageMv / 1000.0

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

    val rawCurrent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    val magMa = if (abs(rawCurrent) > 10_000) abs(rawCurrent) / 1000.0 else abs(rawCurrent).toDouble()
    val signedMa = if (isCharging) magMa else -magMa
    val steadyMa = stabilizer.update(signedMa, isCharging)
    val watts = voltageV * (steadyMa / 1000.0)

    return PowerTelemetry(
        percentage = pct,
        voltageVolts = voltageV,
        currentMa = steadyMa,
        watts = watts,
        maxChargerWatts = maxChargerWatts,
        isCharging = isCharging,
        sourceLabel = sourceLabel
    )
}
