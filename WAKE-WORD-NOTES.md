# JARVIS Wake Word (foreground only)

JARVIS uses Android's `SpeechRecognizer` for an in-app wake phrase loop.

## Use it
1. Open JARVIS and grant microphone permission.
2. Tap **Wake ON**.
3. Keep JARVIS open and in the foreground.
4. Say **Hey JARVIS** or a supported Bengali JARVIS phrase, wait for the acknowledgement, then speak your command.

## Lifecycle and limitations
- Listening is stopped when the activity leaves the foreground and may resume when the app returns.
- Delayed retries are guarded by the activity lifecycle so a pending wake retry does not intentionally restart microphone capture while the app is paused.
- The app does not include a background microphone foreground service or an always-on hotword engine.
- Android's speech-recognition provider may use network services and may stop sessions because of silence, provider limits, connectivity, or battery policy.
- Wake detection is best-effort; recognition accuracy depends on the device and speech provider.
- Do not use this as an emergency or safety-critical listener. Microphone permission is required.

The retry loop waits for text-to-speech to finish before restarting recognition. Partial-result matching avoids treating the standalone Bengali filler word “হেই” as a wake phrase.
