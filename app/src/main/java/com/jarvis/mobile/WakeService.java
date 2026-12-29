package com.jarvis.mobile;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.util.ArrayList;
import java.util.Locale;

/** Foreground service that keeps listening for "Hey JONAS/JARVIS" while the app is in background. */
public class WakeService extends Service {
    private static final String CHANNEL = "jonas_bg_wake";
    private static final int NOTIF_ID = 77;
    private static final int WAKE_NOTIF_ID = 78;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private PowerManager.WakeLock wakeLock;
    private boolean running = false, listening = false, fired = false;
    private int generation = 0;
    private long lastWakeAt = 0;
    private String pendingRest = null;

    private void log(String m) { Log.d("JONAS_BG_WAKE", System.currentTimeMillis() + " " + m); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        createChannel();
        Notification n = buildNotification("Listening for “Hey Jonas” in background. Tap to open JONAS.");
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(NOTIF_ID, n);
        } catch (Exception e) { log("startForeground failed " + e); stopSelf(); return START_NOT_STICKY; }
        if (!running) {
            running = true; fired = false;
            try {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jonas:bgwake");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(4 * 60 * 60 * 1000L);
            } catch (Exception ignored) {}
            handler.postDelayed(() -> startListening(), 900); // let MainActivity recognizer release mic
        }
        return START_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "JONAS background wake", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Shows while JONAS listens for Hey Jonas in background");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private PendingIntent openIntent(String command) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("wake_command", true);
        if (command != null && !command.trim().isEmpty()) i.putExtra("wake_text", command.trim());
        return PendingIntent.getActivity(this, 99, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification(String text) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setContentTitle("JONAS AI — background wake ON")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(openIntent(null))
                .setOngoing(true)
                .build();
    }

    private boolean isWake(String t) {
        String l = t.toLowerCase(Locale.ROOT);
        return l.contains("jonas") || l.contains("jarvis") || l.contains("জোনাস")
                || l.contains("জার্ভিস") || l.contains("জারভিস") || l.contains("হায়দার");
    }

    private String restAfterWake(String spoken) {
        String lower = spoken.toLowerCase(Locale.ROOT);
        String[] wakes = {"hey jonas", "jonas", "হে জোনাস", "জোনাস", "হেই জোনাস",
                "hey jarvis", "jarvis", "হে জার্ভিস", "জার্ভিস", "হায়দার বিষ", "হায়দার বিশ্ব", "হাই জার্ভিস"};
        for (String w : wakes) {
            int at = lower.indexOf(w);
            if (at >= 0) return spoken.substring(at + w.length()).trim();
        }
        return "";
    }

    private void fireWake(String command) {
        long now = System.currentTimeMillis();
        if (fired || now - lastWakeAt < 3000) return;
        fired = true; lastWakeAt = now;
        log("wake fired command=" + command);
        stopRecognizer();
        // Full-screen intent notification: reliable way to open the app from background/screen-off.
        try {
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
            Notification n = b.setContentTitle("JONAS AI")
                    .setContentText("হ্যাঁ, বলুন")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentIntent(openIntent(command))
                    .setFullScreenIntent(openIntent(command), true)
                    .setCategory(Notification.CATEGORY_CALL)
                    .setPriority(Notification.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .build();
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.notify(WAKE_NOTIF_ID, n);
        } catch (Exception e) { log("fullScreen notif failed " + e); }
        try {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra("wake_command", true);
            if (command != null && !command.trim().isEmpty()) i.putExtra("wake_text", command.trim());
            startActivity(i);
        } catch (Exception e) { log("startActivity failed " + e); }
        // Activity takes over listening; service restarts on next onPause if BG wake still on.
        handler.postDelayed(this::stopSelf, 800);
    }

    private void scheduleRestart(long delay) {
        final int gen = generation;
        handler.postDelayed(() -> {
            if (running && !fired && gen == generation && !listening) startListening();
        }, delay);
    }

    private void stopRecognizer() {
        generation++;
        if (recognizer != null) {
            try { recognizer.cancel(); recognizer.destroy(); } catch (Exception ignored) {}
            recognizer = null;
        }
        listening = false;
    }

    private void startListening() {
        if (!running || fired || listening) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { log("recognizer unavailable"); return; }
        stopRecognizer();
        listening = true;
        final int gen = ++generation;
        log("start gen=" + gen);
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle p) { if (gen == generation) listening = true; }
            public void onBeginningOfSpeech() {}
            public void onRmsChanged(float r) {}
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() { if (gen == generation) listening = false; }
            public void onError(int e) {
                if (gen != generation) return;
                log("error gen=" + gen + " code=" + e);
                listening = false;
                long delay = (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) ? 2000
                        : (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) ? 500 : 1200;
                scheduleRestart(delay);
            }
            public void onResults(Bundle b) {
                if (gen != generation) return;
                listening = false;
                ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (a != null) for (String t : a) if (isWake(t)) { pendingRest = null; fireWake(restAfterWake(t)); return; }
                scheduleRestart(400);
            }
            public void onPartialResults(Bundle b) {
                if (gen != generation) return;
                ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (a != null) for (String t : a) if (isWake(t)) {
                    String rest = restAfterWake(t);
                    if (pendingRest == null) {
                        pendingRest = rest;
                        log("partial wake: " + t + " (grace for same-breath command)");
                        handler.postDelayed(() -> {
                            if (pendingRest == null || fired) return;
                            String r = pendingRest; pendingRest = null;
                            fireWake(r);
                        }, 1100);
                    } else if (rest.trim().length() > pendingRest.trim().length()) {
                        pendingRest = rest;
                    }
                    return;
                }
            }
            public void onEvent(int t, Bundle p) {}
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD");
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3500);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2000);
        try { recognizer.startListening(i); }
        catch (Exception e) { log("start failed " + e); listening = false; scheduleRestart(1500); }
    }

    @Override public void onDestroy() {
        running = false;
        stopRecognizer();
        handler.removeCallbacksAndMessages(null);
        if (wakeLock != null && wakeLock.isHeld()) { try { wakeLock.release(); } catch (Exception ignored) {} }
        log("destroyed");
        super.onDestroy();
    }
}
