# AaharSaathi Android

Open this directory in Android Studio, or build from a terminal with JDK 17, Android SDK 36, and Build Tools 36.0.0. Set `ANDROID_HOME` to the SDK directory if building outside Android Studio.

| Platform | Debug build |
| --- | --- |
| Windows | `.\gradlew.bat :app:assembleDebug :app:lintDebug` |
| macOS or Linux | `sh ./gradlew :app:assembleDebug :app:lintDebug` |

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Verify onboarding and API access

1. Install the APK on a device or emulator. The default backend is [the hosted AaharSaathi API](https://aahar-saathi.vercel.app/).
2. Complete onboarding, then open **Profile → Check backend connection**. The check verifies API health, syncs the local preference profile, and reads it back.
3. For local development, configure `backend/.env` using `backend/.env.example` and start FastAPI on port 8000. Override the Android URL with `-PaaharApiBaseUrl=http://10.0.2.2:8000` for the emulator. On a USB-connected device, use `adb reverse tcp:8000 tcp:8000` and build with `-PaaharApiBaseUrl=http://127.0.0.1:8000`.

The app saves preferences on the device, then syncs them to FastAPI using a per-install identifier. Recipe requests retry pending saves before requesting filtered results. Server credentials belong in the backend environment.

## Walk through discovery and cooking

1. Tap **Discover** and choose **Identify a dish** or **Cook with ingredients**. Use the example text or attach media through the camera, photo picker, or audio picker. **Scan dish** and **Scan fridge** open the corresponding camera flow directly.
2. Tap **Find recipes** to call the selected discovery route. For ingredient matches, **Cook now** and **Needs more ingredients** are separate lists. **Open offline preview** uses labeled bundled examples when you need to test without a backend.
3. Open a recipe and tap **Start cooking** to download translated directions and step narration in your chosen language. Navigation, playback, and timers use the downloaded data during the session. If the download fails, the app opens the original steps with optional on-device English narration.
4. Set a health goal or adjust the taste controls to expose **Personalize recipe**. The app shows accepted swaps and uses the adapted English steps with device narration. The current prefetch endpoint serves the original recipe.
5. **Hey Anjali** opens voice-note discovery. Wake-word detection and live cooking voice commands await backend routing.
