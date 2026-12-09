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
