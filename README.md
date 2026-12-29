# JONAS AI for Android

A native Android JONAS AI voice assistant built by Mahmud Rubel.

## Features
- Hey Jonas wake phrase while the app is open and in the foreground
- Gemini AI chat with text and voice replies (Bangla/English)
- Persistent conversation history and explicit saved-memory controls
- Phone controls for supported actions such as flashlight and volume
- Live web search through Gemini grounding for current-information requests
- Animated black-and-neon-green HUD interface
- Gemini API key stored in the app's private SharedPreferences

## Voice and privacy
- Microphone access is requested at runtime and can be disabled with **Wake OFF**.
- Wake phrase recognition runs only while JONAS AI is open in the foreground; it does not run as a hidden or always-on background service.
- Android's speech-recognition provider may require network access and can stop listening because of provider, network, or battery conditions.
- The app does not promise emergency or safety-critical monitoring.

## Memory controls
- Use `remember ...` to save a fact.
- Use `forget ...` to remove a saved fact.
- Use `show memory` to review saved facts.
- Use `clear memory history` to clear conversation history, or `clear all memory` to clear both history and saved facts.
- Profile opens the Memory Manager.

## Download APK
Go to the **Actions** tab, open the latest successful **Build JONAS AI Android APK** run, and download the **JONAS-AI-debug-APK** artifact. Unzip it and install `app-debug.apk`.

You need your own Gemini API key from Google AI Studio. Never share your key.

## Build
Push to `main` or run the workflow manually; GitHub Actions builds the debug APK.
