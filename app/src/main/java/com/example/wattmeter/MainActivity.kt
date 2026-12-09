package com.example.wattmeter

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
    val percentage: Float = 0f,
    val voltageVolts: Float = 0f,
    val currentMa: Float = 0f,
    val watts: Float = 0f,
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

/**
 * Raw BATTERY_PROPERTY_CURRENT_NOW readings are noisy on most phones — they can
 * swing by hundreds of mA between samples even while the charger's actual output
 * barely changes. An exponential moving average (EMA) smooths that out: each new
 * sample only nudges the displayed value a bit, so the number settles instead of
 * bouncing, while still tracking real changes (plugging/unplugging, fast-charge
 * ramping) within a second or two.
 */
private const val SMOOTHING_ALPHA = 0.18f
private const val SAMPLE_INTERVAL_MS = 400L

@Composable
fun WattMeterScreen() {
    val context = LocalContext.current

    val initial = remember { readBatteryTelemetry(context) }
    var rawTelemetry by remember { mutableStateOf(initial) }
    var smoothedWatts by remember { mutableFloatStateOf(initial.watts) }
    var smoothedCurrentMa by remember { mutableFloatStateOf(initial.currentMa) }
    var smoothedVoltage by remember { mutableFloatStateOf(initial.voltageVolts) }

    LaunchedEffect(Unit) {
        while (true) {
            val fresh = readBatteryTelemetry(context)
            rawTelemetry = fresh
            smoothedWatts += SMOOTHING_ALPHA * (fresh.watts - smoothedWatts)
            smoothedCurrentMa += SMOOTHING_ALPHA * (fresh.currentMa - smoothedCurrentMa)
            smoothedVoltage += SMOOTHING_ALPHA * (fresh.voltageVolts - smoothedVoltage)
            delay(SAMPLE_INTERVAL_MS)
        }
    }

    val absWatts = abs(smoothedWatts)
    val maxScaleWatts = 30f

    val animatedWatts by animateFloatAsState(
        targetValue = absWatts,
        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
        label = "watts"
    )

    val targetSweep = ((animatedWatts / maxScaleWatts).coerceIn(0f, 1f)) * 260f
    val isZero = animatedWatts < 0.05f

    val accentColor by animateColorAsState(
        targetValue = when {
            isZero -> Color(0xFF262A34)
            rawTelemetry.isCharging -> Color(0xFF00E5A3)
            else -> Color(0xFFFF8A3D)
        },
        animationSpec = tween(400),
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
        Box(
            modifier = Modifier
                .background(Color(0xFF111319), RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                text = when {
                    isZero -> "IDLE • 0.0 W"
                    rawTelemetry.isCharging -> "CHARGING • ${rawTelemetry.sourceLabel}"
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

                if (!isZero && targetSweep > 1f) {
                    drawArc(
                        color = accentColor.copy(alpha = 0.22f),
                        startAngle = 140f,
                        sweepAngle = targetSweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth + 14.dp.toPx(), cap = StrokeCap.Round)
                    )

                    drawArc(
                        color = accentColor,
                        startAngle = 140f,
                        sweepAngle = targetSweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = String.format(Locale.US, "%.1f", animatedWatts),
                    color = if (isZero) Color(0xFF3E4452) else Color.White,
                    fontSize = 58.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1.5).sp
                )
                Text(
                    text = if (isZero) "0 WATTS" else if (rawTelemetry.isCharging) "WATTS IN" else "WATTS OUT",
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
                value = "${rawTelemetry.percentage.toInt()}%"
            )
            MetricItem(
                label = "VOLTAGE",
                value = String.format(Locale.US, "%.2f V", smoothedVoltage)
            )
            MetricItem(
                label = "CURRENT",
                value = "${smoothedCurrentMa.toInt()} mA"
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
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

fun readBatteryTelemetry(context: Context): PowerTelemetry {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val pct = if (level >= 0 && scale > 0) (level * 100f) / scale else 0f

    val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
    val voltageV = voltageMv / 1000f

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

    val rawCurrent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    val magMa = if (abs(rawCurrent) > 10_000) abs(rawCurrent) / 1000f else abs(rawCurrent).toFloat()
    val signedMa = if (isCharging) magMa else -magMa
    val watts = voltageV * (signedMa / 1000f)

    return PowerTelemetry(
        percentage = pct,
        voltageVolts = voltageV,
        currentMa = signedMa,
        watts = watts,
        isCharging = isCharging,
        sourceLabel = sourceLabel
    )
}
