# WattMeter — exact file paths for GitHub's "Create new file"

GitHub's mobile upload picker won't let you select a folder, but **"Add file →
Create new file"** has a trick: whatever you type in the filename box,
including slashes, becomes the full path — and GitHub auto-creates every
folder in it. So for each file below:

1. Go to `github.com/isleepy20/wattmeter`
2. Tap **Add file → Create new file**
3. In the "Name your file..." box, paste the **exact path** shown below
   (e.g. `app/build.gradle.kts`) — don't type it into a separate folder field,
   it all goes in that one box
4. Paste the file's content underneath
5. Scroll down, tap **Commit changes...** → **Commit directly to the `main`
   branch**
6. Repeat for all 12 files below, in any order

Once the last one is committed, open the **Actions** tab — the signed build
starts automatically.

---

## 1. Path: `build.gradle.kts`

```kotlin
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
```

---

## 2. Path: `settings.gradle.kts`

```kotlin
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "WattMeter"
include(":app")
```

---

## 3. Path: `gradle.properties`

```properties
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
android.useAndroidX=true
kotlin.code.style=official
android.nonTransitiveRClass=true
```

---

## 4. Path: `gradle/libs.versions.toml`

```toml
[versions]
agp = "8.7.3"
kotlin = "2.0.21"
coreKtx = "1.15.0"
lifecycleRuntimeKtx = "2.8.7"
activityCompose = "1.9.3"
composeBom = "2024.11.00"

[libraries]
androidx-core-ktx = { group = "androidx.core", name = "core-ktx", version.ref = "coreKtx" }
androidx-lifecycle-runtime-ktx = { group = "androidx.lifecycle", name = "lifecycle-runtime-ktx", version.ref = "lifecycleRuntimeKtx" }
androidx-activity-compose = { group = "androidx.activity", name = "activity-compose", version.ref = "activityCompose" }
androidx-compose-bom = { group = "androidx.compose", name = "compose-bom", version.ref = "composeBom" }
androidx-ui = { group = "androidx.compose.ui", name = "ui" }
androidx-ui-graphics = { group = "androidx.compose.ui", name = "ui-graphics" }
androidx-material3 = { group = "androidx.compose.material3", name = "material3" }

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
```

---

## 5. Path: `app/build.gradle.kts`

```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.wattmeter"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.wattmeter"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
}
```

---

## 6. Path: `app/proguard-rules.pro`

```
# Add project specific ProGuard rules here.
```

---

## 7. Path: `app/src/main/AndroidManifest.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <application
        android:allowBackup="true"
        android:label="@string/app_name"
        android:supportsRtl="true"
        android:theme="@style/Theme.WattMeter">
        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:theme="@style/Theme.WattMeter">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>

</manifest>
```

---

## 8. Path: `app/src/main/java/com/example/wattmeter/MainActivity.kt`

```kotlin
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

@Composable
fun WattMeterScreen() {
    val context = LocalContext.current
    var telemetry by remember { mutableStateOf(readBatteryTelemetry(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            telemetry = readBatteryTelemetry(context)
            delay(750L)
        }
    }

    val absWatts = abs(telemetry.watts)
    val maxScaleWatts = 30f

    val animatedWatts by animateFloatAsState(
        targetValue = absWatts,
        animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
        label = "watts"
    )

    val targetSweep = ((animatedWatts / maxScaleWatts).coerceIn(0f, 1f)) * 260f
    val isZero = animatedWatts < 0.05f

    val accentColor by animateColorAsState(
        targetValue = when {
            isZero -> Color(0xFF262A34)
            telemetry.isCharging -> Color(0xFF00E5A3)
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
                    telemetry.isCharging -> "CHARGING • ${telemetry.sourceLabel}"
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
                value = String.format(Locale.US, "%.2f V", telemetry.voltageVolts)
            )
            MetricItem(
                label = "CURRENT",
                value = "${telemetry.currentMa.toInt()} mA"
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
```

---

## 9. Path: `app/src/main/res/values/strings.xml`

```xml
<resources>
    <string name="app_name">WattMeter</string>
</resources>
```

---

## 10. Path: `app/src/main/res/values/themes.xml`

```xml
<resources>
    <style name="Theme.WattMeter" parent="android:Theme.Material.NoActionBar">
        <item name="android:statusBarColor">#050608</item>
        <item name="android:navigationBarColor">#050608</item>
        <item name="android:windowBackground">#050608</item>
    </style>
</resources>
```

---

## 11. Path: `README.md`

```markdown
# WattMeter (Native Android)

Clean AMOLED battery & wattage meter using Android's `BatteryManager` API with zero toggles or extra controls.

## How to Build the APK

Push this whole folder (with `.github/workflows/build-signed-apk.yml` included) to the
`main` branch of a GitHub repo. GitHub Actions will automatically:

1. Build a release APK
2. Generate a signing keystore
3. Zipalign and sign the APK with v1 + v2 + v3 + v4 signatures
4. Upload `WattMeter-signed.apk` (plus the keystore and its password) as a downloadable
   build artifact under the Actions tab

You can also open this folder in **Android Studio** and click **Run**, or choose
**Build > Build Bundle(s) / APK(s) > Build APK(s)**.
```

---

## 12. Path: `.github/workflows/build-signed-apk.yml`

This is the important one — it's what actually builds and signs the APK.

```yaml
name: Build Signed APK

on:
  push:
    branches: [ main ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'

      - name: Set up Android SDK
        uses: android-actions/setup-android@v3

      - name: Set up Gradle
        uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.10.2'

      - name: Build unsigned release APK
        run: gradle :app:assembleRelease --no-daemon

      - name: Generate signing keystore
        run: |
          STOREPASS="$(openssl rand -hex 16)"
          echo "STOREPASS=$STOREPASS" >> "$GITHUB_ENV"
          keytool -genkeypair -v \
            -keystore release-key.jks \
            -alias wattmeter \
            -keyalg RSA -keysize 2048 -validity 10000 \
            -storepass "$STOREPASS" -keypass "$STOREPASS" \
            -dname "CN=WattMeter, OU=Casey, O=Casey, L=NA, S=NA, C=US"

      - name: Locate build-tools
        run: |
          BUILD_TOOLS_VERSION="$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -n1)"
          echo "BUILD_TOOLS_VERSION=$BUILD_TOOLS_VERSION" >> "$GITHUB_ENV"
          echo "Using build-tools $BUILD_TOOLS_VERSION"

      - name: Zipalign
        run: |
          "$ANDROID_HOME/build-tools/$BUILD_TOOLS_VERSION/zipalign" -v -p 4 \
            app/build/outputs/apk/release/app-release-unsigned.apk \
            app-release-aligned.apk

      - name: Sign APK (v1 + v2 + v3 + v4)
        run: |
          "$ANDROID_HOME/build-tools/$BUILD_TOOLS_VERSION/apksigner" sign \
            --ks release-key.jks \
            --ks-pass "pass:$STOREPASS" \
            --ks-key-alias wattmeter \
            --key-pass "pass:$STOREPASS" \
            --v1-signing-enabled true \
            --v2-signing-enabled true \
            --v3-signing-enabled true \
            --v4-signing-enabled true \
            --out WattMeter-signed.apk \
            app-release-aligned.apk

      - name: Verify signatures
        run: |
          "$ANDROID_HOME/build-tools/$BUILD_TOOLS_VERSION/apksigner" verify -v --print-certs WattMeter-signed.apk

      - name: Write keystore info
        run: |
          cat > KEYSTORE-INFO.txt << EOF
          Keystore file: release-key.jks
          Key alias: wattmeter
          Store password: ${STOREPASS}
          Key password: ${STOREPASS}

          Keep this file and the .jks somewhere safe. You need this EXACT
          keystore (and these passwords) to sign any future update to this
          app — Android will refuse to install an update signed with a
          different key over the existing app.
          EOF

      - name: Upload signed APK + keystore
        uses: actions/upload-artifact@v4
        with:
          name: WattMeter-signed-apk
          path: |
            WattMeter-signed.apk
            WattMeter-signed.apk.idsig
            release-key.jks
            KEYSTORE-INFO.txt
```

---

Once all 12 files are committed, open the **Actions** tab in the repo — you'll
see "Build Signed APK" running. It takes a few minutes. When it's green,
tap into the run, scroll to **Artifacts**, and download **WattMeter-signed-apk**
— that zip has your signed APK plus the keystore info.
