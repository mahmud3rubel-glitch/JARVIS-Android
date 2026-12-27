# JARVIS Wake Word (in-app)

The current app includes a basic "Hey JARVIS" wake phrase mode using Android's `SpeechRecognizer`.

## Use it
1. Open JARVIS and grant microphone permission.
2. Tap **WAKE: ON**.
3. Keep JARVIS open and in the foreground.
4. Say **Hey JARVIS**, wait for the acknowledgement, then speak your command.

## Important limitations
- This is foreground/in-app wake phrase detection, not an always-on background hotword service.
- Android's speech recognition provider may use network services and may stop sessions due to silence, battery policy, or provider limits.
- The app stops listening when it is paused, and resumes the wake loop when returned to the foreground.
- Do not use this as an emergency or safety-critical listener. Microphone permission is required.

This update improves recovery after speech-recognition timeouts while waiting for a command.
