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
    private String lastPartial = "";
    private long lastEventAt = 0, sessionStartedAt = 0;
    private boolean keepAliveRunning = false;

    private void log(String m) { Log.d("JONAS_BG_WAKE", System.currentTimeMillis() + " " + m); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "stop".equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        createChannel();
        Notification n = buildNotification("Listening for “Jonas” in background. Tap to open JONAS.");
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
            lastEventAt = System.currentTimeMillis();
            handler.postDelayed(() -> { startListening(); ensureKeepAlive(); }, 900); // let MainActivity recognizer release mic
        }
        return START_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "JONAS background wake", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Shows while JONAS listens for Jonas in background");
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

    // Fuzzy wake matching, same as MainActivity: bn-BD hears "Hey Jonas"
    // as "এই জনার" / "জোনার" / "জনাস" etc.
    private boolean isWakeToken(String tok) {
        String x = tok.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
        if (x.isEmpty()) return false;
        if (x.startsWith("হায়দার") || x.startsWith("হাইদার")) return true;
        for (String stem : new String[]{"জোন", "জন", "জুন", "যোন", "জার্ভিস", "জারভিস", "জার্ভিশ", "জারবিস"}) {
            if (x.startsWith(stem)) {
                String suf = x.substring(stem.length());
                if (suf.matches("া|ার|াস|াশ|েস|াছ|াচ|াসের|ারের|াকে|াসকে")) return true;
            }
        }
        return x.matches("jonas|jarvis|jonash|jones|jonah|jonar|jona|janus|jonus|janas|yonas|jonaas|jonass|jarvish|jarbis|jarves")
                || (x.startsWith("jon") && x.length() <= 6)
                || (x.startsWith("jar") && x.length() <= 7 && x.contains("v"));
    }

    private int wakeEndIndex(String spoken) {
        String lower = spoken.toLowerCase(Locale.ROOT);
        String[] phrases = {"হায়দার বিষ", "হায়দার বিশ্ব", "hey jonas", "hey jarvis",
                "হে জোনাস", "হেই জোনাস", "এই জোনাস", "হে জনার", "হেই জনার", "এই জনার",
                "হে জোনার", "এই জোনার", "হাই জার্ভিস", "হে জার্ভিস"};
        for (String w : phrases) { int i = lower.indexOf(w); if (i >= 0) return i + w.length(); }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\S+").matcher(spoken);
        boolean first = true;
        while (m.find()) {
            String tok = m.group();
            if (isWakeToken(tok)) return m.end();
            if (first) {
                String clean = tok.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
                if (clean.matches("জন|জোন|জুন|যোন")) return m.end();
            }
            first = false;
        }
        return -1;
    }

    private boolean isWake(String t) { return t != null && wakeEndIndex(t) >= 0; }

    private String restAfterWake(String spoken) {
        int end = wakeEndIndex(spoken);
        return end >= 0 ? spoken.substring(end).trim() : "";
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

    // Mic keep-alive: recognizer sessions end by themselves and
    // sometimes no result/error ever arrives (onEndOfSpeech only).
    // Without this, background mic silently stayed off.
    private void ensureKeepAlive() {
        if (keepAliveRunning) return;
        keepAliveRunning = true;
        handler.postDelayed(new Runnable() {
            public void run() {
                if (!running || fired) { keepAliveRunning = false; return; }
                long now = System.currentTimeMillis();
                if (!listening && now - lastEventAt > 2500 && now - sessionStartedAt > 2500) {
                    log("keepAlive: mic was off, restarting");
                    startListening();
                }
                handler.postDelayed(this, 2000);
            }
        }, 2000);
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
        if (recognizer != null) { try { recognizer.cancel(); } catch (Exception ignored) {} }
        listening = true;
        sessionStartedAt = System.currentTimeMillis();
        lastEventAt = sessionStartedAt;
        lastPartial = "";
        final int gen = ++generation;
        log("start gen=" + gen);
        if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle p) { if (gen == generation) { listening = true; lastEventAt = System.currentTimeMillis(); } }
            public void onBeginningOfSpeech() { if (gen == generation) lastEventAt = System.currentTimeMillis(); }
            public void onRmsChanged(float r) { if (gen == generation) lastEventAt = System.currentTimeMillis(); }
            public void onBufferReceived(byte[] b) {}
            public void onEndOfSpeech() { if (gen == generation) { listening = false; lastEventAt = System.currentTimeMillis(); } }
            public void onError(int e) {
                if (gen != generation) return;
                lastEventAt = System.currentTimeMillis();
                log("error gen=" + gen + " code=" + e + " partial=" + lastPartial);
                listening = false;
                if ((e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        && isWake(lastPartial)) {
                    String heard = lastPartial; lastPartial = ""; pendingRest = null;
                    log("NO_MATCH wake rescued: " + heard);
                    fireWake(restAfterWake(heard));
                    return;
                }
                long delay = (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) ? 600
                        : (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) ? 60 : 400;
                scheduleRestart(delay);
            }
            public void onResults(Bundle b) {
                if (gen != generation) return;
                lastEventAt = System.currentTimeMillis();
                listening = false;
                ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (a != null) for (String t : a) if (isWake(t)) { pendingRest = null; fireWake(restAfterWake(t)); return; }
                scheduleRestart(80);
            }
            public void onPartialResults(Bundle b) {
                if (gen != generation) return;
                lastEventAt = System.currentTimeMillis();
                ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (a != null && !a.isEmpty()) lastPartial = a.get(0);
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
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD");
        i.putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", new String[]{"en-US"});
        // Long silence windows: one mic session stays alive much
        // longer; partial wake still fires instantly.
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6000);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2500);
        try { recognizer.startListening(i); }
        catch (Exception e) { log("start failed " + e); listening = false; scheduleRestart(600); }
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
