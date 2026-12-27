# JARVIS for Android

An Android-native starter app based on the uploaded JARVIS 2.0.2 project. The original project is a desktop application (Rust desktop window + Python assistant core), so this Android app is a native companion implementation rather than a direct APK conversion. The upstream MIT license is included as `UPSTREAM-LICENSE.txt`.

## Current MVP features

- Dark, cyan JARVIS-inspired dashboard and chat interface.
- Gemini 2.5 Flash text responses through Google's Generative Language REST API.
- Android SpeechRecognizer microphone input and Android TextToSpeech replies.
- Tap-to-talk mode.
- In-app “Hey JARVIS” wake phrase mode while the app is open and in the foreground.
- English/Bangla response instruction (actual recognition language follows the device locale).
- API key entry in the app; stored in this app's private SharedPreferences. Do not share the key or include it in screenshots/source control.

## Important limitations

- The wake phrase is **not an always-on background hotword**. Android restricts background microphone use; this implementation listens only while the app is active. Closing or backgrounding the app stops listening.
- This first version does not inherit desktop-only capabilities such as controlling Windows/macOS/Linux, screen inspection, desktop window management, or the original Python plugin runtime.
- Gemini access, available models, quotas, and terms depend on the Google account/project and region. The app requires internet access and a user-provided API key.
- The API key is stored in app-private preferences in this MVP, not encrypted with Android Keystore. Use a dedicated key, restrict it where possible, and revoke it if exposed. A production release should add Keystore-backed encryption and a backend/proxy to avoid shipping a long-lived key in the client.
- Voice recognition depends on the speech recognition service installed on the device. Recognition may stop or behave differently across manufacturers.

## Build with Android Studio

1. Install current Android Studio and Android SDK Platform 35.
2. Open this `JARVIS-Android` folder as a project.
3. Let Gradle sync; use JDK 17.
4. Connect an Android phone with USB debugging enabled or start an emulator.
5. Select **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
6. Install the generated debug APK from `app/build/outputs/apk/debug/app-debug.apk`.
7. Open JARVIS, enter a Gemini API key in **GEMINI SETTINGS**, and grant microphone permission when prompted.

## Requirements

- Android 8.0 (API 26) or newer.
- Android SDK Platform 35 for compiling this project.
- JDK 17 and Android Gradle Plugin 8.6.1 (Gradle 8.7 compatible).

## Privacy

Voice input is transcribed by the device's configured Android speech-recognition service. The recognized prompt is sent to Google Gemini when you send it. Do not speak or submit passwords, private messages, or other sensitive information. The app does not include analytics or a JARVIS-operated background microphone service.
