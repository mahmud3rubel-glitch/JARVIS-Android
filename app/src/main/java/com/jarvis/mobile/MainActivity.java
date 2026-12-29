package com.jarvis.mobile;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_AUDIO = 41;
    private static final int BG = Color.rgb(5, 8, 6);
    private static final int PANEL = Color.argb(190, 10, 26, 16);
    private static final int CYAN = Color.rgb(0, 255, 102);
    private static final int NEON = Color.rgb(0, 255, 102);
    private static final int NEON_DIM = Color.rgb(0, 140, 62);
    private LinearLayout root, messages;
    private EditText input;
    private TextView status, wakeStatus, dashboard;
    private Button micButton, wakeButton;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady = false, wakeEnabled = false, awaitingCommand = false, manualListening = false;
    private boolean listening = false;
    private boolean speaking = false;
    private boolean thinking = false;
    private JarvisFaceView faceView;
    private int listenGeneration = 0;
    private String lastAdjust = "brightness";
    private long lastWakeAt = 0;
    private void log(String msg) { android.util.Log.d("JARVIS_WAKE", System.currentTimeMillis() + " " + msg); }
    private void scheduleRestart(long delayMs, boolean wakeMode) {
        final int gen = listenGeneration;
        micButton.postDelayed(() -> {
            if (gen != listenGeneration) { log("restart skipped stale gen=" + gen); return; }
            if (wakeEnabled && !listening && !isFinishing()) { log("restart wakeMode=" + wakeMode); startListening(wakeMode); }
        }, delayMs);
    }
    private String apiKey = "";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("jarvis", MODE_PRIVATE);
        apiKey = prefs.getString("gemini_key", "");
        buildUi();
        tts = new TextToSpeech(this, result -> { ttsReady = result == TextToSpeech.SUCCESS; if (ttsReady) { tts.setLanguage(new Locale("bn", "BD")); pickFemaleVoice();
            tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                public void onStart(String id) { log("tts start " + id); runOnUiThread(() -> setSpeaking(true)); }
                public void onDone(String id) { log("tts done " + id); runOnUiThread(() -> { setSpeaking(false); if (wakeEnabled && !listening) scheduleRestart(350, awaitingCommand ? false : true); }); }
                public void onError(String id) { log("tts error " + id); runOnUiThread(() -> { setSpeaking(false); if (wakeEnabled && !listening) scheduleRestart(500, awaitingCommand ? false : true); }); }
            }); } });
        loadMemory();
        addMessage("JARVIS", "Systems online. Good to see you. Configure your Gemini API key to begin.");
        if (apiKey.isEmpty()) showApiKeyDialog();
    }

    private void buildUi() {
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(16), dp(14), dp(16), dp(10));
        GradientDrawable bgGrad = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{Color.rgb(2, 4, 3), Color.rgb(8, 18, 11), Color.rgb(0, 0, 0)});
        root.setBackground(bgGrad);
        setContentView(root);
        // Header like reference: centered name + subtitle
        TextView brand = new TextView(this); brand.setText("JARVIS"); brand.setTextColor(NEON); brand.setTextSize(26); brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD); brand.setGravity(Gravity.CENTER); brand.setLetterSpacing(0.18f); root.addView(brand);
        TextView sub = new TextView(this); sub.setText("PERSONAL AI CORE"); sub.setTextColor(0xff7dffab); sub.setLetterSpacing(0.42f); sub.setTextSize(9); sub.setGravity(Gravity.CENTER); sub.setLetterSpacing(0.3f); root.addView(sub);
        status = new TextView(this); status.setText("\u25cf  ONLINE  \u2022  GEMINI CONNECTION PENDING"); status.setTextColor(0xff9dffc0); status.setLetterSpacing(0.12f); status.setTextSize(10); status.setGravity(Gravity.CENTER); status.setPadding(0, dp(6), 0, dp(10)); root.addView(status);

        dashboard = new TextView(this); dashboard.setTextColor(0xffc8ffd9); dashboard.setTextSize(10); dashboard.setGravity(Gravity.CENTER); dashboard.setLetterSpacing(0.08f); dashboard.setPadding(dp(8), dp(7), dp(8), dp(7)); dashboard.setBackground(round(PANEL, 14, NEON_DIM)); root.addView(dashboard);
        refreshDashboard();
        root.postDelayed(new Runnable() { public void run() { if (isFinishing()) return; refreshDashboard(); if (micButton != null) { float pulse = listening ? 1.10f : 1.0f + (float)(Math.sin(System.currentTimeMillis() / 420.0) * 0.035f); micButton.setScaleX(pulse); micButton.setScaleY(pulse); } root.postDelayed(this, 1000); } }, 1000);

        // Quick action chips: Notes / Tasks / Reminders / Wake
        LinearLayout chips = new LinearLayout(this); chips.setOrientation(LinearLayout.HORIZONTAL); root.addView(chips);
        Button notesChip = chip("\uD83D\uDCDD\nNotes"); chips.addView(notesChip, chipParams());
        notesChip.setOnClickListener(v -> ask("\u0986\u09ae\u09be\u09b0 \u09a8\u09cb\u099f"));
        Button tasksChip = chip("\u2714\nTasks"); chips.addView(tasksChip, chipParams());
        tasksChip.setOnClickListener(v -> { input.setText("note "); input.setSelection(input.getText().length()); input.requestFocus(); });
        Button pcChip = chip("\uD83D\uDCBB\nPC"); chips.addView(pcChip, chipParams());
        pcChip.setOnClickListener(v -> { try { startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS)); } catch (Exception ignored) {} });
        Button remChip = chip("\uD83D\uDD14\nReminders"); chips.addView(remChip, chipParams());
        remChip.setOnClickListener(v -> { input.setText("alarm "); input.setSelection(input.getText().length()); input.requestFocus(); });
        LinearLayout wakeRow = new LinearLayout(this); wakeRow.setOrientation(LinearLayout.HORIZONTAL); wakeRow.setGravity(Gravity.END); root.addView(wakeRow);
        wakeButton = chip("\uD83C\uDFA4 Wake OFF"); LinearLayout.LayoutParams wakeP = new LinearLayout.LayoutParams(dp(128), dp(38)); wakeP.topMargin = dp(8); wakeRow.addView(wakeButton, wakeP);
        wakeButton.setOnClickListener(v -> toggleWake());

        // Human-like neon hologram face, center
        faceView = new JarvisFaceView(this);
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(dp(250), dp(250)); op.gravity = Gravity.CENTER; op.topMargin = dp(6); op.bottomMargin = dp(2); root.addView(faceView, op);
        TextView tagline = new TextView(this); tagline.setText("How can I help you?"); tagline.setTextColor(0xffc8ffd9); tagline.setTextSize(13); tagline.setGravity(Gravity.CENTER); tagline.setPadding(0, 0, 0, dp(10)); root.addView(tagline);

        // Pill buttons like reference
        LinearLayout pills = new LinearLayout(this); pills.setOrientation(LinearLayout.HORIZONTAL); root.addView(pills);
        Button game = button("\uD83C\uDFAE  Game Zone\nFun & Play", false); pills.addView(game, weight());
        game.setOnClickListener(v -> ask("\u098f\u0995\u099f\u09be \u09ae\u099c\u09be\u09b0 \u0997\u09c7\u09ae \u09b8\u09be\u099c\u09c7\u09b8\u09cd\u099f \u0995\u09b0\u09cb"));
        Button chatPill = button("\uD83D\uDCAC  Chat with JARVIS\nLet's talk", false); pills.addView(chatPill, weight());
        chatPill.setOnClickListener(v -> input.requestFocus());

        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(false); messages = new LinearLayout(this); messages.setOrientation(LinearLayout.VERTICAL); scroll.addView(messages);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1); sp.topMargin = dp(8); root.addView(scroll, sp);

        LinearLayout inputRow = new LinearLayout(this); inputRow.setOrientation(LinearLayout.HORIZONTAL); inputRow.setGravity(Gravity.CENTER_VERTICAL); root.addView(inputRow);
        input = new EditText(this); input.setSingleLine(false); input.setMinLines(1); input.setMaxLines(3); input.setTextColor(Color.WHITE); input.setHintTextColor(0xff6fae82); input.setHint("Message JARVIS..."); input.setTextSize(15); input.setPadding(dp(14), dp(10), dp(14), dp(10)); input.setBackground(round(PANEL, 22, NEON_DIM)); input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        inputRow.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        Button send = button("SEND", true); LinearLayout.LayoutParams sendP = new LinearLayout.LayoutParams(dp(74), dp(46)); sendP.setMargins(dp(6), 0, 0, 0); inputRow.addView(send, sendP); send.setOnClickListener(v -> sendTyped());
        input.setOnEditorActionListener((v, action, event) -> { if (action == EditorInfo.IME_ACTION_SEND) { sendTyped(); return true; } return false; });

        wakeStatus = new TextView(this); wakeStatus.setText("Wake phrase works while this app is open and active."); wakeStatus.setTextColor(0xff6fae82); wakeStatus.setTextSize(10); wakeStatus.setGravity(Gravity.CENTER); wakeStatus.setPadding(0, dp(6), 0, dp(4)); root.addView(wakeStatus);

        // Bottom navigation: Home / Chat / START / Commands / Profile
        LinearLayout nav = new LinearLayout(this); nav.setOrientation(LinearLayout.HORIZONTAL); nav.setGravity(Gravity.CENTER_VERTICAL); nav.setPadding(dp(4), dp(6), dp(4), dp(6)); nav.setBackground(round(Color.argb(200, 6, 20, 11), 22, NEON_DIM)); root.addView(nav);
        Button homeNav = navButton("\uD83C\uDFE0\nHome"); nav.addView(homeNav, weight());
        homeNav.setOnClickListener(v -> { pressAnim(v); status.setText("\u25cf  ONLINE  \u2022  GEMINI READY"); refreshDashboard(); });
        Button chatNav = navButton("\uD83D\uDCAC\nChat"); nav.addView(chatNav, weight());
        chatNav.setOnClickListener(v -> input.requestFocus());
        micButton = new Button(this); micButton.setText("START"); micButton.setTextSize(13); micButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD); micButton.setAllCaps(false); micButton.setTextColor(Color.BLACK); micButton.setLetterSpacing(0.14f);
        GradientDrawable startBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{Color.rgb(120, 255, 150), Color.rgb(0, 200, 80)}); startBg.setCornerRadius(dp(32)); micButton.setBackground(startBg);
        LinearLayout.LayoutParams startP = new LinearLayout.LayoutParams(dp(78), dp(64)); startP.setMargins(dp(4), 0, dp(4), 0); nav.addView(micButton, startP);
        micButton.setOnClickListener(v -> startManualListening());
        Button cmdNav = navButton("\u2630\nCommands"); nav.addView(cmdNav, weight());
        cmdNav.setOnClickListener(v -> { String list = "Commands:\n\u2022 \u099f\u09b0\u09cd\u099a \u099c\u09cd\u09ac\u09be\u09b2\u09be\u0993 / \u09ac\u09a8\u09cd\u09a7 \u0995\u09b0\u09cb\n\u2022 \u09ad\u09b2\u09bf\u0989\u09ae \u09ac\u09be\u09a1\u09bc\u09be\u0993 / \u0995\u09ae\u09be\u0993\n\u2022 brightness \u09ac\u09be\u09a1\u09bc\u09be\u0993 / \u0995\u09ae\u09be\u0993\n\u2022 \u09ab\u09c7\u09b8\u09ac\u09c1\u0995 \u0996\u09cb\u09b2\u09cb, \u0987\u0989\u099f\u09bf\u0989\u09ac \u0996\u09cb\u09b2\u09cb\n\u2022 \u09ac\u09cd\u09af\u09be\u099f\u09be\u09b0\u09bf, \u09b8\u09ae\u09af\u09bc, \u0986\u09ac\u09b9\u09be\u0993\u09af\u09bc\u09be\n\u2022 alarm 7:30, timer 5\n\u2022 \u09ae\u09a8\u09c7 \u09b0\u09be\u0996\u09cb... / \u0995\u09bf \u09ae\u09a8\u09c7 \u0986\u099b\u09c7?"; addMessage("JARVIS", list); });
        Button profNav = navButton("\uD83D\uDC64\nProfile"); nav.addView(profNav, weight());
        profNav.setOnClickListener(v -> showApiKeyDialog());
    }

    private LinearLayout.LayoutParams chipParams() { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(58), 1); p.setMargins(dp(3), 0, dp(3), 0); return p; }
    private Button chip(String label) { Button b = new Button(this); b.setText(label); b.setTextSize(11); b.setAllCaps(false); b.setTextColor(0xffd9ffe4); b.setLetterSpacing(0.08f); b.setBackground(round(PANEL, 16, NEON_DIM)); return b; }
    private Button navButton(String label) { Button b = new Button(this); b.setText(label); b.setTextSize(10); b.setAllCaps(false); b.setTextColor(0xff9dffc0); b.setLetterSpacing(0.06f); b.setBackground(round(Color.TRANSPARENT, 14, 0)); return b; }

    private LinearLayout.LayoutParams weight() { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(46), 1); p.setMargins(dp(3), 0, dp(3), 0); return p; }
    private Button button(String label, boolean primary) { Button b = new Button(this); b.setText(label); b.setTextSize(10); b.setAllCaps(false); b.setTextColor(primary ? Color.BLACK : 0xffd9ffe4); b.setLetterSpacing(0.08f); b.setBackground(round(primary ? NEON : PANEL, 20, NEON_DIM)); return b; }
    private GradientDrawable round(int color, int radius, int stroke) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); if (stroke != 0) d.setStroke(dp(1), stroke); return d; }
    private int dp(int x) { return (int)(x * getResources().getDisplayMetrics().density + .5f); }
    private void pressAnim(View v) { v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()).start(); if (faceView != null) { faceView.setAlpha(0.72f); faceView.animate().alpha(1f).setDuration(280).start(); } }
    private void setThinking(boolean value) { thinking = value; if (faceView != null) faceView.invalidate(); }
    private void refreshDashboard() {
        if (dashboard == null) return;
        try {
            String when = new java.text.SimpleDateFormat("EEE dd MMM  •  hh:mm:ss a", Locale.ENGLISH).format(new java.util.Date());
            Intent bat = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int level = bat == null ? -1 : bat.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
            int scale = bat == null ? 100 : bat.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
            int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
            int st = bat == null ? -1 : bat.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1);
            boolean charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL;
            String state = speaking ? "SPEAKING" : listening ? "LISTENING" : thinking ? "THINKING" : "ONLINE";
            dashboard.setText(when + "\n🔋 " + (pct >= 0 ? pct + "%" : "--") + (charging ? " ⚡" : "") + "  •  " + android.os.Build.MODEL + "  •  ● " + state + (apiKey.isEmpty() ? "  •  API KEY NEEDED" : "  •  GEMINI READY"));
        } catch (Exception ignored) {}
    }

    private void addMessage(String who, String text) {
        TextView label = new TextView(this); label.setText(who.equals("YOU") ? "YOU" : "JARVIS"); label.setTextColor(who.equals("YOU") ? 0xff7dffab : CYAN); label.setLetterSpacing(0.18f); label.setTextSize(9); label.setTypeface(null, Typeface.BOLD); label.setPadding(0, dp(8), 0, dp(3)); messages.addView(label);
        TextView body = new TextView(this); body.setText(text); body.setTextColor(0xffeaffef); body.setTextSize(14); body.setPadding(dp(12), dp(10), dp(12), dp(10)); body.setBackground(round(PANEL, 16, NEON_DIM)); messages.addView(body);
    }

    private void sendTyped() { String text = input.getText().toString().trim(); if (!text.isEmpty()) { input.setText(""); ask(text); } }
    private void ask(String prompt) {
        addMessage("YOU", prompt);
        String lower = prompt.toLowerCase(Locale.ROOT).trim();
        if (lower.equals("clear memory") || lower.equals("memory clear") || lower.contains("স্মৃতি মুছে")) { prefs.edit().remove("memory_history").remove("memory_facts").apply(); addMessage("JARVIS", "Memory cleared."); speak("Memory cleared."); return; }
        if (lower.contains("কি মনে আছে") || lower.contains("কী মনে আছে") || lower.contains("what do you remember") || lower.contains("আমার সম্পর্কে কি জানো") || lower.contains("আমার সম্পর্কে কী জানো")) {
            String facts = factsText(); String reply = facts.isEmpty() ? "এখনো তোমার সম্পর্কে আলাদা করে কিছু মনে রাখিনি। বলো, মনে রাখবো।" : "আমার মনে আছে:\n" + facts;
            saveTurn("user", prompt); saveTurn("model", reply); addMessage("JARVIS", reply); speak(reply); return;
        }
        rememberFact(prompt, lower);
        if (lower.contains("weather") || lower.contains("আবহাওয়া") || lower.contains("তাপমাত্রা")) {
            saveTurn("user", prompt); setThinking(true); status.setText("◌  THINKING  •  আবহাওয়া আনছি");
            worker.execute(() -> {
                String w;
                try {
                    java.net.URL u = new java.net.URL("https://wttr.in/Riyadh?format=%C+%t");
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                    c.setConnectTimeout(6000); c.setReadTimeout(6000);
                    java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream()));
                    w = "রিয়াদের আবহাওয়া: " + r.readLine(); r.close();
                } catch (Exception e) { w = "আবহাওয়া আনতে পারলাম না, ইন্টারনেট চেক করো।"; }
                final String result = w;
                runOnUiThread(() -> { setThinking(false); if (!result.startsWith("I couldn")) saveTurn("model", result); addMessage("JARVIS", result); status.setText("●  ONLINE  •  GEMINI READY"); speak(result); });
            });
            return;
        }
        String control = phoneControl(lower, prompt);
        if (control != null) { saveTurn("user", prompt); saveTurn("model", control); addMessage("JARVIS", control); speak(control); return; }
        saveTurn("user", prompt); setThinking(true); status.setText(needsSearch(prompt) ? "◌  THINKING  •  LIVE SEARCH" : "◌  THINKING  •  CONTACTING GEMINI");
        if (apiKey.isEmpty()) { setThinking(false); status.setText("●  API KEY REQUIRED"); showApiKeyDialog(); return; }
        worker.execute(() -> {
            String answer;
            try { answer = callGemini(prompt); }
            catch (Exception e1) { if (needsSearch(prompt)) { try { answer = callGeminiNoSearch(prompt); } catch (Exception e2) { answer = "I couldn't reach Gemini: " + safeMessage(e2.getMessage()); } } else answer = "I couldn't reach Gemini: " + safeMessage(e1.getMessage()); }
            final String result = answer;
            runOnUiThread(() -> { setThinking(false); saveTurn("model", result); addMessage("JARVIS", result); status.setText("●  ONLINE  •  GEMINI READY"); speak(result); if (wakeEnabled && !isFinishing()) micButton.postDelayed(() -> { if (wakeEnabled && !listening) startListening(true); }, 900); });
        });
    }

    private String callGemini(String prompt) throws Exception { return callGemini(prompt, true); }
    private String callGeminiNoSearch(String prompt) throws Exception { return callGemini(prompt, false); }
    private String callGemini(String prompt, boolean allowSearch) throws Exception {
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent?key=" + URLEncoder.encode(apiKey, "UTF-8"));
        HttpURLConnection c = (HttpURLConnection) url.openConnection(); c.setRequestMethod("POST"); c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        JSONArray contents = loadHistoryArray();
        String facts = factsText();
        JSONObject sysPart = new JSONObject().put("text", "You are JARVIS, a helpful Android voice assistant with long-term memory. Known facts about the user: " + (facts.isEmpty() ? "(none yet)" : facts.replace("\n", "; ")) + ". Use these naturally, never invent facts, and update your understanding when the user corrects something. Remember name, preferences, family, work and plans from the conversation. Be concise, friendly, and clear. Greet with আসসালামু আলাইকুম or হ্যালো, never নমস্কার. Always reply in Bangla (Bengali script), friendly and natural, unless the user clearly asks for English. When live search results are used, mention the date or source briefly. You cannot directly control protected phone settings or silently perform actions. Give safe Android steps when needed.");
        JSONObject body = new JSONObject().put("system_instruction", new JSONObject().put("parts", new JSONArray().put(sysPart))).put("contents", contents);
        if (allowSearch && needsSearch(prompt)) {
            body.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));
        }
        try (OutputStream os = c.getOutputStream()) { os.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode(); BufferedReader r = new BufferedReader(new InputStreamReader(code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream(), StandardCharsets.UTF_8)); StringBuilder out = new StringBuilder(); String line; while ((line = r.readLine()) != null) out.append(line);
        JSONObject response = new JSONObject(out.toString());
        if (code < 200 || code >= 300) throw new Exception(response.optJSONObject("error") != null ? response.getJSONObject("error").optString("message", "HTTP " + code) : "HTTP " + code);
        JSONArray candidates = response.getJSONArray("candidates"); return candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).optString("text", "I received an empty response.").trim();
    }


    private String phoneControl(String lower, String prompt) {
        try {
            // Bare "কমাও/বাড়াও/komao/barao": adjust whatever was adjusted last (default brightness)
            String bare = lower.replaceAll("[.!?। ]+$", "").trim();
            boolean bareDown = bare.equals("কমাও") || bare.equals("কমা") || bare.equals("komao") || bare.equals("koma") || bare.equals("decrease") || bare.equals("down") || bare.equals("আরো কমাও") || bare.equals("aro komao");
            boolean bareUp = bare.equals("বাড়াও") || bare.equals("বাড়া") || bare.equals("barao") || bare.equals("bara") || bare.equals("increase") || bare.equals("up") || bare.equals("আরো বাড়াও") || bare.equals("aro barao");
            if (bareDown || bareUp) {
                if ("volume".equals(lastAdjust)) {
                    AudioManager amB = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                    int maxB = amB.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    int curB2 = amB.getStreamVolume(AudioManager.STREAM_MUSIC);
                    int targetB2 = bareUp ? Math.min(maxB, curB2 + Math.max(1, maxB/4)) : Math.max(0, curB2 - Math.max(1, maxB/4));
                    amB.setStreamVolume(AudioManager.STREAM_MUSIC, targetB2, AudioManager.FLAG_SHOW_UI);
                    return "Volume set to " + Math.round(targetB2 * 100f / maxB) + " percent.";
                }
                android.view.WindowManager.LayoutParams lpB = getWindow().getAttributes();
                float curBr = lpB.screenBrightness < 0 ? 0.5f : lpB.screenBrightness;
                float targetBr = bareUp ? Math.min(1f, curBr + 0.25f) : Math.max(0.1f, curBr - 0.25f);
                lpB.screenBrightness = targetBr; getWindow().setAttributes(lpB);
                return "Brightness " + Math.round(targetBr * 100) + " percent.";
            }
            boolean on = lower.contains("on") || lower.contains("জ্বাল") || lower.contains("চালু") || lower.contains("খোল");
            boolean off = lower.contains("off") || lower.contains("বন্ধ") || lower.contains("অফ") || lower.contains("নিভা");
            if (lower.contains("flashlight") || lower.contains("torch") || lower.contains("টর্চ") || lower.contains("ফ্ল্যাশ") || lower.contains("ফ্লাস") || lower.contains("টর্চ")) {
                CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
                String id = null;
                for (String cid : cm.getCameraIdList()) { Boolean flash = cm.getCameraCharacteristics(cid).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE); if (flash != null && flash) { id = cid; break; } }
                if (id == null) id = cm.getCameraIdList()[0];
                cm.setTorchMode(id, off ? false : true);
                return off ? "Flashlight off." : "Flashlight on.";
            }
            if (lower.contains("volume") || lower.contains("ভলিউম") || lower.contains("ভলিয়ম") || lower.contains("সাউন্ড") || lower.contains("sound barao") || lower.contains("sound komao")) {
                lastAdjust = "volume";
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                int target = cur;
                if (lower.contains("max") || lower.contains("full") || lower.contains("বাড়া") || lower.contains("আপ") || lower.contains("up") || lower.contains("barao")) target = Math.min(max, cur + Math.max(1, max/4));
                else if (lower.contains("mute") || lower.contains("বন্ধ") || lower.contains("অফ")) target = 0;
                else if (lower.contains("down") || lower.contains("কমা") || lower.contains("komao")) target = Math.max(0, cur - Math.max(1, max/4));
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
                return "Volume set to " + Math.round(target * 100f / max) + " percent.";
            }


            // Time and date
            if (lower.contains("time") || lower.contains("সময়") || lower.contains("কয়টা বাজে")) {
                return "এখন " + new java.text.SimpleDateFormat("h:mm a", new Locale("bn","BD")).format(new java.util.Date()) + " বাজে।";
            }
            if (lower.contains("date") || lower.contains("তারিখ") || lower.contains("আজ কি বার")) {
                return "আজ " + new java.text.SimpleDateFormat("EEEE, d MMMM yyyy", new Locale("bn","BD")).format(new java.util.Date()) + "।";
            }
            if (lower.contains("battery") || lower.contains("ব্যাটারি") || lower.contains("চার্জ")) {
                android.content.Intent bat = registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
                int level = bat.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
                int scale = bat.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
                return "ব্যাটারি " + Math.round(level * 100f / scale) + " শতাংশ আছে।";
            }
            // Open apps
            String[][] apps = {{"youtube","com.google.android.youtube"},{"ইউটিউব","com.google.android.youtube"},{"হোয়াটসঅ্যাপ","com.whatsapp"},{"ফেসবুক","com.facebook.katana"},{"মেসেঞ্জার","com.facebook.orca"},{"ক্রোম","com.android.chrome"},{"ইনস্টাগ্রাম","com.instagram.android"},{"টেলিগ্রাম","org.telegram.messenger"},{"whatsapp","com.whatsapp"},{"facebook","com.facebook.katana"},{"messenger","com.facebook.orca"},{"chrome","com.android.chrome"},{"instagram","com.instagram.android"},{"telegram","org.telegram.messenger"},{"spotify","com.spotify.music"},{"gmail","com.google.android.gm"},{"maps","com.google.android.apps.maps"}};
            if (lower.contains("open") || lower.contains("ওপেন") || lower.contains("খোল") || lower.contains("চালু কর")) {
                for (String[] a : apps) {
                    if (lower.contains(a[0])) {
                        android.content.Intent launch = getPackageManager().getLaunchIntentForPackage(a[1]);
                        if (launch != null) { startActivity(launch); return "Opening " + a[0] + "."; }
                        return a[0] + " is not installed.";
                    }
                }
                if (lower.contains("camera") || lower.contains("ক্যামেরা") || lower.contains("ক্যামরা")) { startActivity(new android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)); return "Opening camera."; }
                if (lower.contains("settings") || lower.contains("সেটিং")) { startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS)); return "Opening settings."; }
                if (lower.contains("wifi") || lower.contains("ওয়াইফাই")) { startActivity(new android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)); return "Opening Wi-Fi settings."; }
                if (lower.contains("bluetooth") || lower.contains("ব্লুটুথ")) { startActivity(new android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); return "Opening Bluetooth settings."; }
            }
            // Alarm: "alarm 7" / "alarm 7:30"
            if (lower.contains("alarm") || lower.contains("অ্যালার্ম") || lower.contains("এলার্ম")) {
                String norm = lower.replace("একটা","1").replace("দুইটা","2").replace("তিনটা","3").replace("চারটা","4").replace("পাঁচটা","5").replace("ছয়টা","6").replace("সাতটা","7").replace("আটটা","8").replace("নয়টা","9").replace("দশটা","10").replace("এগারোটা","11").replace("বারোটা","12").replace("এলার্ম","alarm").replace("অ্যালার্ম","alarm");
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2})(?::(\\d{2}))?").matcher(norm);
                if (m.find()) {
                    int hour = Integer.parseInt(m.group(1));
                    int minute = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
                    android.content.Intent alarm = new android.content.Intent(android.provider.AlarmClock.ACTION_SET_ALARM);
                    alarm.putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour);
                    alarm.putExtra(android.provider.AlarmClock.EXTRA_MINUTES, minute);
                    alarm.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "JARVIS alarm");
                    alarm.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false);
                    startActivity(alarm);
                    return "Alarm set for " + hour + ":" + String.format("%02d", minute) + ".";
                }
                return "Tell me the alarm time, like: alarm 7:30";
            }
            // Brightness of this app window (safe, no system permission)
            if (lower.contains("brightness") || lower.contains("ব্রাইটনেস") || lower.contains("আলো বাড়া") || lower.contains("আলো কমা") || lower.contains("আলো বাড়াও") || lower.contains("আলো কমাও")) {
                lastAdjust = "brightness";
                android.view.WindowManager.LayoutParams lp2 = getWindow().getAttributes();
                float curB = lp2.screenBrightness < 0 ? 0.5f : lp2.screenBrightness;
                float targetB = (lower.contains("কমা") || lower.contains("down") || lower.contains("low") || lower.contains("komao")) ? Math.max(0.1f, curB - 0.25f) : Math.min(1f, curB + 0.25f);
                if (lower.contains("full") || lower.contains("max") || lower.contains("সবচেয়ে")) targetB = 1f;
                lp2.screenBrightness = targetB; getWindow().setAttributes(lp2);
                return "Brightness " + Math.round(targetB * 100) + " percent.";
            }
            // Ringer mode
            if (lower.contains("silent") || lower.contains("সাইলেন্ট") || lower.contains("vibrate") || lower.contains("ভাইব্রেট") || lower.contains("ring mode") || lower.contains("রিং মোড") || lower.contains("সাউন্ড মোড")) {
                AudioManager am2 = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (lower.contains("vibrate") || lower.contains("ভাইব্রেট")) { am2.setRingerMode(AudioManager.RINGER_MODE_VIBRATE); return "Vibrate mode on."; }
                if (lower.contains("silent") || lower.contains("সাইলেন্ট")) { am2.setRingerMode(AudioManager.RINGER_MODE_SILENT); return "Silent mode on."; }
                am2.setRingerMode(AudioManager.RINGER_MODE_NORMAL); return "Ring mode on.";
            }
            if (lower.contains("vibrate কর") || lower.equals("vibrate")) {
                android.os.Vibrator vib = (android.os.Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (vib != null) vib.vibrate(400);
                return "Vibrating.";
            }
            // Direct settings screens
            if (lower.contains("wifi") || lower.contains("ওয়াইফাই")) { startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)); return "Opening Wi-Fi settings."; }
            if (lower.contains("bluetooth") || lower.contains("ব্লুটুথ")) { startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); return "Opening Bluetooth settings."; }
            if (lower.contains("mobile data") || lower.contains("মোবাইল ডাটা") || lower.contains("ডাটা সেটিং")) { startActivity(new Intent(android.provider.Settings.ACTION_DATA_ROAMING_SETTINGS)); return "Opening mobile data settings."; }
            if (lower.contains("display") || lower.contains("ডিসপ্লে")) { startActivity(new Intent(android.provider.Settings.ACTION_DISPLAY_SETTINGS)); return "Opening display settings."; }
            if (lower.contains("sound settings") || lower.contains("সাউন্ড সেটিং")) { startActivity(new Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)); return "Opening sound settings."; }
            if (lower.contains("calculator") || lower.contains("ক্যালকুলেটর")) {
                Intent calc = new Intent(Intent.ACTION_MAIN); calc.addCategory(Intent.CATEGORY_APP_CALCULATOR);
                try { startActivity(calc); return "Opening calculator."; } catch (Exception e) { return "Calculator app পাওয়া যায়নি।"; }
            }
            if (lower.contains("gallery") || lower.contains("গ্যালারি") || lower.contains("ছবি খোল")) {
                Intent gal = new Intent(Intent.ACTION_VIEW); gal.setType("image/*");
                try { startActivity(gal); return "Opening gallery."; } catch (Exception e) { return "Gallery app পাওয়া যায়নি।"; }
            }
            if (lower.contains("dialer") || lower.contains("ডায়ালার") || lower.contains("কল লিস্ট") || lower.contains("call log")) {
                startActivity(new Intent(Intent.ACTION_DIAL)); return "Opening dialer.";
            }
            // Timer: "timer 5" minutes / "টাইমার ৫"
            if (lower.contains("timer") || lower.contains("টাইমার")) {
                String normT = lower.replace("এক","1").replace("দুই","2").replace("তিন","3").replace("চার","4").replace("পাঁচ","5").replace("ছয়","6").replace("সাত","7").replace("আট","8").replace("নয়","9").replace("দশ","10");
                java.util.regex.Matcher mt = java.util.regex.Pattern.compile("(\\d{1,3})").matcher(normT);
                if (mt.find()) {
                    int mins = Integer.parseInt(mt.group(1));
                    Intent timer = new Intent(android.provider.AlarmClock.ACTION_SET_TIMER);
                    timer.putExtra(android.provider.AlarmClock.EXTRA_LENGTH, mins * 60);
                    timer.putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "JARVIS timer");
                    timer.putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false);
                    startActivity(timer);
                    return "Timer set for " + mins + " minutes.";
                }
                return "Tell me the timer minutes, like: timer 5";
            }
            // Web search intent
            if (lower.startsWith("google ") || lower.startsWith("search web ") || lower.startsWith("ওয়েবে খোঁজ ")) {
                String q = prompt.substring(prompt.indexOf(' ') + 1);
                Intent web = new Intent(Intent.ACTION_WEB_SEARCH); web.putExtra(android.app.SearchManager.QUERY, q);
                try { startActivity(web); return "Searching web for " + q + "."; } catch (Exception e) { return "Browser পাওয়া যায়নি।"; }
            }
            // Notes
            if (lower.startsWith("note ") || lower.startsWith("নোট ")) {
                String note = prompt.substring(prompt.indexOf(' ') + 1);
                String old = prefs.getString("notes", "");
                prefs.edit().putString("notes", old.isEmpty() ? note : old + "\n" + note).apply();
                return "Note saved.";
            }
            if (lower.contains("my notes") || lower.contains("আমার নোট")) {
                String notes = prefs.getString("notes", "");
                return notes.isEmpty() ? "You have no saved notes." : "Your notes:\n" + notes;
            }
        } catch (Exception e) { return "Phone control failed: " + safeMessage(e.getMessage()); }
        return null;
    }
    private JSONArray loadHistoryArray() {
        try { String raw = prefs.getString("memory_history", "[]"); JSONArray a = new JSONArray(raw); JSONArray out = new JSONArray();
            for (int i = Math.max(0, a.length() - 40); i < a.length(); i++) { JSONObject t = a.getJSONObject(i); out.put(new JSONObject().put("role", t.optString("role","user")).put("parts", new JSONArray().put(new JSONObject().put("text", t.optString("text",""))))); }
            return out;
        } catch (Exception e) { return new JSONArray(); }
    }
    private void saveTurn(String role, String text) {
        try { JSONArray a = new JSONArray(prefs.getString("memory_history", "[]")); a.put(new JSONObject().put("role", role).put("text", text));
            while (a.length() > 120) a.remove(0);
            prefs.edit().putString("memory_history", a.toString()).apply();
        } catch (Exception ignored) {}
    }
    private void loadMemory() {
        try { JSONArray a = new JSONArray(prefs.getString("memory_history", "[]"));
            int start = Math.max(0, a.length() - 20);
            for (int i = start; i < a.length(); i++) { JSONObject t = a.getJSONObject(i); addMessage(t.optString("role").equals("model") ? "JARVIS" : "YOU", t.optString("text","")); }
        } catch (Exception ignored) {}
    }
    private String safeMessage(String s) { if (s == null) return "Unknown error"; return s.length() > 220 ? s.substring(0, 220) : s; }


    private void pickFemaleVoice() {
        try {
            java.util.Set<android.speech.tts.Voice> voices = tts.getVoices();
            if (voices == null) return;
            android.speech.tts.Voice best = null; int bestScore = -1;
            for (android.speech.tts.Voice v : voices) {
                String name = v.getName() == null ? "" : v.getName().toLowerCase(Locale.ROOT);
                String lang = v.getLocale() == null ? "" : v.getLocale().getLanguage();
                int score = 0;
                if ("bn".equals(lang)) score += 40; else if ("hi".equals(lang)) score += 10; else continue;
                if (name.contains("female") || name.contains("-f-") || name.endsWith("-f") || name.contains("_f_") || name.contains("woman") || name.contains("girl")) score += 50;
                if (name.contains("male") && !name.contains("female")) score -= 50;
                // Google TTS variant letters: -x-...f / ...g often female-sounding variants
                if (name.matches(".*-x-[a-z]{2,4}[fg](-.*)?$")) score += 20;
                if (v.getFeatures() != null && v.getFeatures().contains("female")) score += 50;
                if (score > bestScore) { bestScore = score; best = v; }
            }
            if (best != null) { tts.setVoice(best); log("tts voice=" + best.getName() + " locale=" + best.getLocale()); }
            tts.setPitch(1.12f);
        } catch (Exception e) { log("pickFemaleVoice failed " + e); }
    }
    private void speak(String text) {
        setThinking(false); setSpeaking(true); status.setText("◉  SPEAKING");
        if (!ttsReady || tts == null) { setSpeaking(false); if (wakeEnabled && !listening) scheduleRestart(600, awaitingCommand ? false : true); return; }
        int r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply_" + System.currentTimeMillis());
        if (r == TextToSpeech.ERROR) { setSpeaking(false); if (wakeEnabled && !listening) scheduleRestart(600, awaitingCommand ? false : true); return; }
        long watchdogMs = Math.min(60000, 4000 + text.length() * 180L);
        micButton.postDelayed(() -> { if (speaking && (tts == null || !tts.isSpeaking())) { log("tts watchdog cleared stuck speaking"); setSpeaking(false); status.setText("●  ONLINE  •  GEMINI READY"); if (wakeEnabled && !listening) scheduleRestart(400, awaitingCommand ? false : true); } }, watchdogMs);
    }
    private void setSpeaking(boolean value) { speaking = value; if (faceView != null) faceView.invalidate(); refreshDashboard(); }
    private boolean needsSearch(String prompt) {
        String lp = prompt.toLowerCase(Locale.ROOT);
        String[] triggers = {"news","weather","search","latest","current","today","price","score","live","খবর","আবহাওয়া","আজ","খুঁজে","সার্চ","দাম","স্কোর","লাইভ","সর্বশেষ","ফলাফল","রেট","ডলার","রিয়াল","টাকার মান","খেলার","ম্যাচ","নির্বাচন","ভিসা","ফ্লাইট","google কর","ইন্টারনেটে দেখ"};
        for (String t : triggers) if (lp.contains(t)) return true;
        return false;
    }
    private String factsText() {
        try { JSONArray a = new JSONArray(prefs.getString("memory_facts", "[]")); StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length(); i++) { if (sb.length() > 0) sb.append("\n"); sb.append("• ").append(a.optString(i)); }
            return sb.toString();
        } catch (Exception e) { return ""; }
    }
    private void rememberFact(String prompt, String lower) {
        boolean isFact = lower.contains("আমার নাম") || lower.contains("my name is") || lower.contains("মনে রাখো") || lower.contains("মনে রেখো") || lower.contains("remember that") || lower.contains("আমি পছন্দ করি") || lower.contains("আমার পছন্দ") || lower.contains("আমি থাকি") || lower.contains("আমার বাড়ি") || lower.contains("আমি কাজ করি");
        if (!isFact) return;
        try { JSONArray a = new JSONArray(prefs.getString("memory_facts", "[]"));
            String fact = prompt.trim(); if (fact.length() > 160) fact = fact.substring(0, 160);
            for (int i = 0; i < a.length(); i++) if (a.optString(i).equals(fact)) return;
            a.put(fact); while (a.length() > 40) a.remove(0);
            prefs.edit().putString("memory_facts", a.toString()).apply();
        } catch (Exception ignored) {}
    }
    private class JarvisFaceView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        JarvisFaceView(Context context) {
            super(context);
            postDelayed(new Runnable() { public void run() { invalidate(); postDelayed(this, 60); } }, 60);
        }
        private void line(Canvas c, float x1, float y1, float x2, float y2, int color, float width) {
            paint.setShader(null); paint.setStyle(Paint.Style.STROKE); paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(color); paint.setStrokeWidth(width); c.drawLine(x1, y1, x2, y2, paint);
        }
        private void dot(Canvas c, float x, float y, float r, int color) {
            paint.setShader(null); paint.setStyle(Paint.Style.FILL); paint.setColor(color); c.drawCircle(x, y, r, paint);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            long now = System.currentTimeMillis();
            float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h * 0.50f;
            float rx = w * 0.30f, ry = h * 0.40f;
            int glow = speaking ? 0x5500ff66 : listening ? 0x4400ffaa : thinking ? 0x33aaff00 : 0x2200ff66;
            // outer state rings: listening expands, thinking rotates, speaking pulses
            paint.setShader(null); paint.setStyle(Paint.Style.STROKE);
            for (int i = 0; i < 3; i++) {
                float phase = ((now / (listening ? 9f : 22f)) + i * 28) % 84;
                float rr = rx + dp(14) + (listening ? phase * 0.55f : dp(8) * i + (float)(Math.sin(now / 500.0 + i) * dp(3)));
                paint.setColor(glow); paint.setStrokeWidth(dp(listening ? 2 : 1));
                canvas.drawCircle(cx, cy, rr, paint);
            }
            if (thinking) {
                paint.setColor(NEON); paint.setStrokeWidth(dp(3)); paint.setStrokeCap(Paint.Cap.ROUND);
                float start = (now / 4f) % 360;
                canvas.drawArc(new RectF(cx - rx - dp(24), cy - rx - dp(24), cx + rx + dp(24), cy + rx + dp(24)), start, 95, false, paint);
                for (int i = 0; i < 3; i++) dot(canvas, cx + (i - 1) * dp(18), cy + ry + dp(24) + (float)(Math.abs(Math.sin(now / 220.0 + i)) * dp(5)), dp(3), NEON);
            }
            // hologram head fill + outline (human-like: forehead, cheeks, jaw, chin)
            Path head = new Path();
            head.moveTo(cx - rx * 0.72f, cy - ry * 0.72f);
            head.cubicTo(cx - rx * 0.45f, cy - ry * 1.02f, cx + rx * 0.45f, cy - ry * 1.02f, cx + rx * 0.72f, cy - ry * 0.72f);
            head.cubicTo(cx + rx * 0.96f, cy - ry * 0.28f, cx + rx * 0.88f, cy + ry * 0.28f, cx + rx * 0.62f, cy + ry * 0.68f);
            head.cubicTo(cx + rx * 0.38f, cy + ry * 0.98f, cx - rx * 0.38f, cy + ry * 0.98f, cx - rx * 0.62f, cy + ry * 0.68f);
            head.cubicTo(cx - rx * 0.88f, cy + ry * 0.28f, cx - rx * 0.96f, cy - ry * 0.28f, cx - rx * 0.72f, cy - ry * 0.72f);
            head.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, cy - ry, 0, cy + ry, new int[]{0x2e00ff66, 0x0d00ff66, 0x2600cc55}, null, Shader.TileMode.CLAMP));
            canvas.drawPath(head, paint);
            paint.setShader(null); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2)); paint.setColor(NEON);
            canvas.drawPath(head, paint);
            // ears + neck/shoulders hint
            paint.setStrokeWidth(dp(1)); paint.setColor(0xaa00ff66);
            canvas.drawArc(new RectF(cx - rx - dp(10), cy - dp(16), cx - rx + dp(8), cy + dp(20)), 90, 180, false, paint);
            canvas.drawArc(new RectF(cx + rx - dp(8), cy - dp(16), cx + rx + dp(10), cy + dp(20)), -90, 180, false, paint);
            line(canvas, cx - dp(22), cy + ry * 0.96f, cx - dp(30), cy + ry + dp(18), 0x8800ff66, dp(1));
            line(canvas, cx + dp(22), cy + ry * 0.96f, cx + dp(30), cy + ry + dp(18), 0x8800ff66, dp(1));
            // circuit traces on forehead / cheeks
            float[][] traces = {{-0.55f,-0.72f,-0.30f,-0.72f},{-0.30f,-0.72f,-0.30f,-0.55f},{0.55f,-0.72f,0.30f,-0.72f},{0.30f,-0.72f,0.30f,-0.55f},{-0.78f,0.05f,-0.58f,0.05f},{-0.58f,0.05f,-0.58f,0.28f},{0.78f,0.05f,0.58f,0.05f},{0.58f,0.05f,0.58f,0.28f},{0f,-0.92f,0f,-0.68f}};
            for (float[] t : traces) line(canvas, cx + t[0] * rx, cy + t[1] * ry, cx + t[2] * rx, cy + t[3] * ry, 0x6600ff66, dp(1));
            dot(canvas, cx, cy - ry * 0.68f, dp(3), NEON);
            dot(canvas, cx - rx * 0.58f, cy + ry * 0.28f, dp(2), NEON);
            dot(canvas, cx + rx * 0.58f, cy + ry * 0.28f, dp(2), NEON);
            // brows (raise while listening, knit while thinking)
            float browY = cy - ry * 0.34f + (listening ? -dp(3) : thinking ? dp(2) : 0);
            float eyeDx = rx * 0.38f, eyeY = cy - ry * 0.16f;
            line(canvas, cx - eyeDx - dp(20), browY + (thinking ? dp(3) : 0), cx - eyeDx + dp(20), browY - (thinking ? dp(2) : dp(1)), NEON, dp(3));
            line(canvas, cx + eyeDx - dp(20), browY - (thinking ? dp(2) : dp(1)), cx + eyeDx + dp(20), browY + (thinking ? dp(3) : 0), NEON, dp(3));
            // eyes: almond outline, moving pupils, blink
            boolean blink = (now % 3200) < 140;
            float lookX = (float)(Math.sin(now / 1400.0) * dp(6));
            float lookY = (float)(Math.sin(now / 1900.0 + 1.2) * dp(3)) + (thinking ? -dp(3) : 0);
            for (int side = -1; side <= 1; side += 2) {
                float ex = cx + side * eyeDx;
                if (blink) {
                    line(canvas, ex - dp(19), eyeY, ex + dp(19), eyeY, NEON, dp(3));
                } else {
                    paint.setShader(null); paint.setStyle(Paint.Style.STROKE); paint.setColor(NEON); paint.setStrokeWidth(dp(2));
                    Path eye = new Path();
                    eye.moveTo(ex - dp(21), eyeY);
                    eye.quadTo(ex, eyeY - dp(15), ex + dp(21), eyeY);
                    eye.quadTo(ex, eyeY + dp(13), ex - dp(21), eyeY);
                    canvas.drawPath(eye, paint);
                    paint.setStyle(Paint.Style.FILL); paint.setColor(0x3300ff66);
                    canvas.drawCircle(ex + lookX, eyeY + lookY, dp(10), paint);
                    dot(canvas, ex + lookX, eyeY + lookY, dp(5), NEON);
                    dot(canvas, ex + lookX + dp(2), eyeY + lookY - dp(2), dp(2), Color.WHITE);
                }
            }
            // nose
            Path nose = new Path();
            nose.moveTo(cx + dp(2), cy - ry * 0.08f);
            nose.lineTo(cx - dp(7), cy + ry * 0.20f);
            nose.quadTo(cx, cy + ry * 0.27f, cx + dp(9), cy + ry * 0.21f);
            paint.setShader(null); paint.setStyle(Paint.Style.STROKE); paint.setColor(0xcc00ff66); paint.setStrokeWidth(dp(2)); paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawPath(nose, paint);
            // lips / lip-sync
            float mouthY = cy + ry * 0.48f;
            if (speaking) {
                float open = dp(4) + (float)(Math.abs(Math.sin(now / 95.0)) * dp(13) + Math.abs(Math.sin(now / 47.0)) * dp(4));
                paint.setStyle(Paint.Style.FILL); paint.setColor(0x88002211);
                canvas.drawOval(new RectF(cx - dp(24), mouthY - open * 0.45f, cx + dp(24), mouthY + open), paint);
                paint.setStyle(Paint.Style.STROKE); paint.setColor(NEON); paint.setStrokeWidth(dp(2));
                canvas.drawOval(new RectF(cx - dp(24), mouthY - open * 0.45f, cx + dp(24), mouthY + open), paint);
                // speaking waveform under chin
                for (int i = -4; i <= 4; i++) {
                    float bh = dp(4) + (float)(Math.abs(Math.sin(now / 120.0 + i * 0.9)) * dp(14));
                    line(canvas, cx + i * dp(11), cy + ry + dp(26) - bh / 2f, cx + i * dp(11), cy + ry + dp(26) + bh / 2f, NEON, dp(3));
                }
            } else {
                Path lips = new Path();
                lips.moveTo(cx - dp(26), mouthY);
                lips.quadTo(cx - dp(10), mouthY - dp(7), cx, mouthY - dp(2));
                lips.quadTo(cx + dp(10), mouthY - dp(7), cx + dp(26), mouthY);
                lips.quadTo(cx, mouthY + dp(11), cx - dp(26), mouthY);
                paint.setShader(null); paint.setStyle(Paint.Style.STROKE); paint.setColor(NEON); paint.setStrokeWidth(dp(2));
                canvas.drawPath(lips, paint);
            }
            // state label inside face view bottom
            paint.setShader(null); paint.setStyle(Paint.Style.FILL); paint.setColor(0xff9dffc0);
            paint.setTextSize(dp(10)); paint.setTextAlign(Paint.Align.CENTER); paint.setLetterSpacing(0.25f);
            canvas.drawText(speaking ? "SPEAKING" : listening ? "LISTENING" : thinking ? "THINKING" : "ONLINE", cx, h - dp(4), paint);
            paint.setLetterSpacing(0f);
        }
    }
    private void showApiKeyDialog() {
        EditText field = new EditText(this); field.setSingleLine(true); field.setHint("Gemini API key"); field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD); field.setText(apiKey);
        TextView info = new TextView(this); info.setText((apiKey.isEmpty() ? "● API key: not set" : "● API key: saved (hidden)") + "\nFemale Bangla voice: ON\nWake word: " + (wakeEnabled ? "ON" : "OFF") + "\nMemory facts: " + factsText().split("\n").length + " saved\n\nKey is stored only in this app's private preferences. Never share it."); info.setTextSize(13); info.setPadding(0, dp(6), 0, dp(10));
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(20), dp(8), dp(20), 0); box.addView(info); box.addView(field);
        new AlertDialog.Builder(this).setTitle("Profile / Settings").setView(box)
            .setNegativeButton("CANCEL", null)
            .setNeutralButton("CLEAR KEY", (d, w) -> { apiKey = ""; prefs.edit().remove("gemini_key").apply(); status.setText("●  API KEY REQUIRED"); refreshDashboard(); })
            .setPositiveButton("SAVE KEY", (d, w) -> { apiKey = field.getText().toString().trim(); prefs.edit().putString("gemini_key", apiKey).apply(); status.setText(apiKey.isEmpty() ? "●  API KEY REQUIRED" : "●  ONLINE  •  GEMINI READY"); refreshDashboard(); }).show();
    }

    private boolean audioGranted() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }
    private void ensureAudio(Runnable action) { if (audioGranted()) action.run(); else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO); }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) { super.onRequestPermissionsResult(request, permissions, results); if (request == REQ_AUDIO && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) { if (manualListening) startListening(false); else if (wakeEnabled) startListening(true); } }

    private void startManualListening() { manualListening = true; ensureAudio(() -> startListening(false)); }
    private void toggleWake() {
        wakeEnabled = !wakeEnabled; wakeButton.setText(wakeEnabled ? "\uD83C\uDFA4 Wake ON" : "\uD83C\uDFA4 Wake OFF");
        if (wakeEnabled) { wakeStatus.setText("Listening for “Hey JARVIS” while app is open."); ensureAudio(() -> startListening(true)); }
        else { wakeStatus.setText("Wake phrase is off."); awaitingCommand = false; manualListening = false; stopListening(); }
    }
    private void startListening(boolean wakeMode) {
        if (listening) { log("start skipped already listening wakeMode=" + wakeMode); return; }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { Toast.makeText(this, "Speech recognition is not available on this device.", Toast.LENGTH_LONG).show(); return; }
        stopListening();
        listening = true;
        final int gen = ++listenGeneration;
        log("start gen=" + gen + " wakeMode=" + wakeMode + " awaiting=" + awaitingCommand);
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle p) { listening = true; if (faceView != null) faceView.invalidate(); refreshDashboard(); micButton.setText("● LISTENING"); status.setText(wakeMode ? "◉  LISTENING FOR HEY JARVIS" : "◉  LISTENING"); }
            public void onBeginningOfSpeech() {} public void onRmsChanged(float r) {} public void onBufferReceived(byte[] b) {} public void onEndOfSpeech() { listening = false; if (faceView != null) faceView.invalidate(); }
            public void onError(int e) {
                if (gen != listenGeneration) { log("error stale gen=" + gen + " code=" + e); return; }
                log("error gen=" + gen + " code=" + e + " wakeMode=" + wakeMode);
                listening = false;
                micButton.setText("START");
                // SpeechRecognizer commonly ends a session after silence or a short timeout.
                // Retry the command capture if the wake phrase was already heard; otherwise
                // return to wake-phrase detection. This keeps the in-app loop alive.
                if (wakeEnabled && !isFinishing()) {
                    long delay = (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) ? 1500 : (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) ? 400 : 900;
                    scheduleRestart(delay, awaitingCommand ? false : true);
                }
            }
            public void onResults(Bundle b) { handleSpeech(b, wakeMode); }
            public void onPartialResults(Bundle b) {
                if (wakeMode && !awaitingCommand) {
                    ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (a != null) for (String t : a) { String l = t.toLowerCase(Locale.ROOT);
                        status.setText("◉  শুনছি: " + t); if (l.contains("jarvis") || l.contains("জার্ভিস") || l.contains("হায়দার") || l.contains("জারভিস") || l.contains("জার্ভিস") || l.contains("হেই")) {
                            long now = System.currentTimeMillis();
                            if (now - lastWakeAt < 2500) { log("partial wake debounced"); return; }
                            lastWakeAt = now; log("partial wake heard: " + t);
                            awaitingCommand = true; stopListening(); speak("হ্যাঁ, বলুন"); status.setText("◉  YES? SPEAK YOUR COMMAND"); return;
                        } }
                }
            }
            public void onEvent(int t, Bundle p) {}
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH); i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM); i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true); i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3); i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD");
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200);
        try { recognizer.startListening(i); } catch (Exception e) { log("start failed gen=" + gen + " " + e); listening = false; if (wakeEnabled) scheduleRestart(1200, wakeMode); }
    }
    private void handleSpeech(Bundle b, boolean wakeMode) {
        log("results wakeMode=" + wakeMode); listening = false; micButton.setText("START"); ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (a != null && !a.isEmpty()) {
            String spoken = a.get(0).trim();
            if (wakeMode && !awaitingCommand) { for (String alt : a) { String al = alt.toLowerCase(Locale.ROOT); if (al.contains("jarvis") || al.contains("জার্ভিস") || al.contains("হায়দার")) { spoken = alt.trim(); break; } } } String lower = spoken.toLowerCase(Locale.ROOT);
            if (wakeMode && !awaitingCommand) {
                String[] wakes = {"hey jarvis", "jarvis", "হে জার্ভিস", "জার্ভিস", "হায়দার বিষ", "হায়দার বিশ্ব", "হাই জার্ভিস"};
                int at = -1; String wakeWord = "";
                for (String w : wakes) { int i = lower.indexOf(w); if (i >= 0) { at = i; wakeWord = w; break; } }
                if (at >= 0) {
                    String rest = spoken.substring(at + wakeWord.length()).trim();
                    if (!rest.isEmpty()) { awaitingCommand = false; ask(rest); }
                    else { awaitingCommand = true; lastWakeAt = System.currentTimeMillis(); log("final wake heard"); speak("হ্যাঁ, বলুন"); status.setText("◉  YES? SPEAK YOUR COMMAND"); }
                } else if (wakeEnabled) { log("no wake word in: " + spoken); scheduleRestart(400, true); }
            } else { awaitingCommand = false; manualListening = false; ask(spoken); }
        } else if (wakeEnabled && !isFinishing()) { log("empty results"); scheduleRestart(500, awaitingCommand ? false : true); }
    }
    private void stopListening() { listenGeneration++; log("stop gen=" + listenGeneration); if (recognizer != null) { try { recognizer.cancel(); recognizer.destroy(); } catch (Exception ignored) {} recognizer = null; } listening = false; micButton.setText("START"); }

    @Override protected void onPause() { super.onPause(); stopListening(); }
    @Override protected void onResume() { super.onResume(); if (wakeEnabled && audioGranted()) startListening(true); }
    @Override protected void onDestroy() { stopListening(); if (tts != null) { tts.stop(); tts.shutdown(); } worker.shutdownNow(); super.onDestroy(); }
}
