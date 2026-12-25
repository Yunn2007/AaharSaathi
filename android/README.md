# AaharSaathi Android

Open this directory in Android Studio, or build from a terminal with JDK 17, Android SDK 36, and Build Tools 36.0.0. Set `ANDROID_HOME` to the SDK directory if building outside Android Studio.

| Platform | Debug build |
| --- | --- |
| Windows | `.\gradlew.bat :app:assembleDebug :app:lintDebug` |
| macOS or Linux | `sh ./gradlew :app:assembleDebug :app:lintDebug` |

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Verify onboarding and API access

1. Start FastAPI from the repo's `backend/` directory with `python -m uvicorn app.main:app --host 127.0.0.1 --port 8000` in an environment with the backend requirements installed.
2. Launch the debug app in an Android emulator and save a preference profile. Reopen the app and tap **Edit preferences** to verify the saved selections.
3. Open **Settings** from the home screen and tap **Check backend connection**. The default emulator URL is `http://10.0.2.2:8000`, and the check calls `GET /health`.
4. To use a different backend, append `-PaaharApiBaseUrl=https://YOUR_BACKEND_HOST` to the build command. For a USB-connected Android device running against localhost, use `adb reverse tcp:8000 tcp:8000` and build with `-PaaharApiBaseUrl=http://127.0.0.1:8000`.

The profile saves on the device. Server sync depends on the planned preferences endpoint. The specification leaves the ten language codes open. The picker uses two-letter codes and defaults to Hindi, matching the existing database default. Confirm the final list with the backend team before discovery and translation integration.

## Walk through the local preview

1. Open **Identify a dish** or **Cook with ingredients**. Type, use the example text, or attach media using the system camera, photo picker, or audio recorder/file picker. Attachments stay local.
2. Tap **Show sample results**. Both modes use bundled examples. The dish results show an unverified recipe. Ingredient results show **Cook now** and a recipe that needs lemon. The examples are fixed and do not use your input or dietary profile to generate results.
3. Open a recipe and tap **Start cooking**. On the second step, start its timer, navigate to another step, then return to verify the countdown continued. Switch on airplane mode and use **Previous** and **Next step** again.
4. Tap **Read step aloud**. The preview requires an installed offline English voice. Sarvam translation, audio prefetch, wake-word routing, and live cooking Q&A are pending integration.
