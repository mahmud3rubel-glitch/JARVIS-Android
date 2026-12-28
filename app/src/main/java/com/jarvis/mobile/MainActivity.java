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
import android.graphics.Paint;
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
    private static final int BG = Color.rgb(5, 11, 22);
    private static final int PANEL = Color.rgb(12, 25, 43);
    private static final int CYAN = Color.rgb(53, 215, 255);
    private LinearLayout root, messages;
    private EditText input;
    private TextView status, wakeStatus;
    private Button micButton, wakeButton;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private boolean ttsReady = false, wakeEnabled = false, awaitingCommand = false, manualListening = false;
    private boolean listening = false;
    private boolean speaking = false;
    private JarvisFaceView faceView;
    private int listenGeneration = 0;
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
        tts = new TextToSpeech(this, result -> { ttsReady = result == TextToSpeech.SUCCESS; if (ttsReady) { tts.setLanguage(new Locale("bn", "BD"));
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
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(18), dp(18), dp(18), dp(12)); root.setBackgroundColor(BG);
        setContentView(root);
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL); header.setOrientation(LinearLayout.HORIZONTAL);
        TextView brand = new TextView(this); brand.setText("J.A.R.V.I.S"); brand.setTextColor(CYAN); brand.setTextSize(23); brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView version = new TextView(this); version.setText("  /  ANDROID 2.0"); version.setTextColor(0xff7894ad); version.setTextSize(10);
        header.addView(brand); header.addView(version); root.addView(header);
        status = new TextView(this); status.setText("●  ONLINE  •  GEMINI CONNECTION PENDING"); status.setTextColor(0xff83a8bd); status.setTextSize(10); status.setPadding(0, dp(8), 0, dp(12)); root.addView(status);

        faceView = new JarvisFaceView(this);
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(dp(190), dp(190)); op.gravity = Gravity.CENTER; op.topMargin = dp(4); op.bottomMargin = dp(10); root.addView(faceView, op);
        TextView tagline = new TextView(this); tagline.setText("HOW CAN I HELP YOU?"); tagline.setTextColor(0xffa7c5d7); tagline.setTextSize(11); tagline.setGravity(Gravity.CENTER); tagline.setPadding(0, 0, 0, dp(12)); root.addView(tagline);

        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(false); messages = new LinearLayout(this); messages.setOrientation(LinearLayout.VERTICAL); scroll.addView(messages);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1); root.addView(scroll, sp);
        input = new EditText(this); input.setSingleLine(false); input.setMinLines(1); input.setMaxLines(3); input.setTextColor(Color.WHITE); input.setHintTextColor(0xff7894ad); input.setHint("Message JARVIS..."); input.setTextSize(15); input.setPadding(dp(14), dp(10), dp(14), dp(10)); input.setBackground(round(PANEL, 14, 0xff24435b)); input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        root.addView(input, new LinearLayout.LayoutParams(-1, -2));
        input.setOnEditorActionListener((v, action, event) -> { if (action == EditorInfo.IME_ACTION_SEND) { sendTyped(); return true; } return false; });

        LinearLayout controls = new LinearLayout(this); controls.setOrientation(LinearLayout.HORIZONTAL); controls.setGravity(Gravity.CENTER); controls.setPadding(0, dp(10), 0, 0); root.addView(controls);
        Button send = button("SEND", true); controls.addView(send, weight()); send.setOnClickListener(v -> sendTyped());
        micButton = button("🎙  TALK", false); controls.addView(micButton, weight()); micButton.setOnClickListener(v -> startManualListening());
        wakeButton = button("WAKE: OFF", false); controls.addView(wakeButton, weight()); wakeButton.setOnClickListener(v -> toggleWake());
        wakeStatus = new TextView(this); wakeStatus.setText("Wake phrase works while this app is open and active."); wakeStatus.setTextColor(0xff718ba1); wakeStatus.setTextSize(10); wakeStatus.setGravity(Gravity.CENTER); wakeStatus.setPadding(0, dp(8), 0, 0); root.addView(wakeStatus);
        TextView settings = new TextView(this); settings.setText("GEMINI SETTINGS  ·  PRIVACY  ·  HELP"); settings.setTextColor(CYAN); settings.setGravity(Gravity.CENTER); settings.setTextSize(10); settings.setPadding(0, dp(12), 0, 0); root.addView(settings); settings.setOnClickListener(v -> showApiKeyDialog());
    }

    private LinearLayout.LayoutParams weight() { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(46), 1); p.setMargins(dp(3), 0, dp(3), 0); return p; }
    private Button button(String label, boolean primary) { Button b = new Button(this); b.setText(label); b.setTextSize(10); b.setAllCaps(false); b.setTextColor(primary ? BG : CYAN); b.setBackground(round(primary ? CYAN : PANEL, 12, primary ? CYAN : 0xff24435b)); return b; }
    private GradientDrawable round(int color, int radius, int stroke) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); if (stroke != 0) d.setStroke(dp(1), stroke); return d; }
    private int dp(int x) { return (int)(x * getResources().getDisplayMetrics().density + .5f); }

    private void addMessage(String who, String text) {
        TextView label = new TextView(this); label.setText(who.equals("YOU") ? "YOU" : "JARVIS"); label.setTextColor(who.equals("YOU") ? 0xff8ba4bb : CYAN); label.setTextSize(9); label.setTypeface(null, Typeface.BOLD); label.setPadding(0, dp(8), 0, dp(3)); messages.addView(label);
        TextView body = new TextView(this); body.setText(text); body.setTextColor(0xffe4f1fa); body.setTextSize(14); body.setPadding(dp(12), dp(10), dp(12), dp(10)); body.setBackground(round(PANEL, 12, 0xff1c3850)); messages.addView(body);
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
            saveTurn("user", prompt); status.setText("◌  আবহাওয়া আনছি");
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
                runOnUiThread(() -> { if (!result.startsWith("I couldn")) saveTurn("model", result); addMessage("JARVIS", result); status.setText("●  ONLINE  •  GEMINI READY"); speak(result); });
            });
            return;
        }
        String control = phoneControl(lower, prompt);
        if (control != null) { saveTurn("user", prompt); saveTurn("model", control); addMessage("JARVIS", control); speak(control); return; }
        saveTurn("user", prompt); status.setText(needsSearch(prompt) ? "◌  LIVE SEARCH  •  INTERNET" : "◌  THINKING  •  CONTACTING GEMINI");
        if (apiKey.isEmpty()) { status.setText("●  API KEY REQUIRED"); showApiKeyDialog(); return; }
        worker.execute(() -> {
            String answer;
            try { answer = callGemini(prompt); }
            catch (Exception e1) { if (needsSearch(prompt)) { try { answer = callGeminiNoSearch(prompt); } catch (Exception e2) { answer = "I couldn't reach Gemini: " + safeMessage(e2.getMessage()); } } else answer = "I couldn't reach Gemini: " + safeMessage(e1.getMessage()); }
            final String result = answer;
            runOnUiThread(() -> { saveTurn("model", result); addMessage("JARVIS", result); status.setText("●  ONLINE  •  GEMINI READY"); speak(result); if (wakeEnabled && !isFinishing()) micButton.postDelayed(() -> { if (wakeEnabled && !listening) startListening(true); }, 900); });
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
            if (lower.contains("volume") || lower.contains("ভলিউম") || lower.contains("ভলিয়ম") || lower.contains("সাউন্ড")) {
                AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                int target = cur;
                if (lower.contains("max") || lower.contains("full") || lower.contains("বাড়া") || lower.contains("আপ") || lower.contains("up")) target = Math.min(max, cur + Math.max(1, max/4));
                else if (lower.contains("mute") || lower.contains("বন্ধ") || lower.contains("অফ")) target = 0;
                else if (lower.contains("down") || lower.contains("কমা")) target = Math.max(0, cur - Math.max(1, max/4));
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
            if (lower.contains("brightness") || lower.contains("ব্রাইটনেস") || lower.contains("আলো বাড়া") || lower.contains("আলো কমা")) {
                android.view.WindowManager.LayoutParams lp2 = getWindow().getAttributes();
                float curB = lp2.screenBrightness < 0 ? 0.5f : lp2.screenBrightness;
                float targetB = (lower.contains("কমা") || lower.contains("down") || lower.contains("low")) ? Math.max(0.1f, curB - 0.25f) : Math.min(1f, curB + 0.25f);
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

    private void speak(String text) { setSpeaking(true); if (ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply"); else setSpeaking(false); }
    private void setSpeaking(boolean value) { speaking = value; if (faceView != null) faceView.invalidate(); }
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
            postDelayed(new Runnable() { public void run() { invalidate(); postDelayed(this, 80); } }, 80);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(getWidth(), getHeight()) / 2f - dp(4);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(0x5535D7FF); paint.setStrokeWidth(dp(1)); canvas.drawCircle(cx, cy, r, paint);
            paint.setColor(0xaa35D7FF); paint.setStrokeWidth(dp(2)); canvas.drawCircle(cx, cy, r - dp(14), paint);
            paint.setStyle(Paint.Style.FILL); paint.setColor(0xff0a2438); canvas.drawCircle(cx, cy, r - dp(28), paint);
            paint.setStyle(Paint.Style.STROKE); paint.setColor(CYAN); paint.setStrokeWidth(dp(3)); canvas.drawCircle(cx, cy, r - dp(28), paint);
            long now = System.currentTimeMillis();
            boolean blink = (now % 3400) < 140;
            float eyeY = cy - dp(16), eyeDx = dp(24);
            paint.setStyle(Paint.Style.FILL); paint.setColor(CYAN);
            paint.setShadowLayer(dp(10), 0, 0, CYAN);
            if (blink) {
                paint.setStrokeWidth(dp(3)); paint.setStyle(Paint.Style.STROKE);
                canvas.drawLine(cx - eyeDx - dp(8), eyeY, cx - eyeDx + dp(8), eyeY, paint);
                canvas.drawLine(cx + eyeDx - dp(8), eyeY, cx + eyeDx + dp(8), eyeY, paint);
            } else {
                canvas.drawCircle(cx - eyeDx, eyeY, dp(6), paint);
                canvas.drawCircle(cx + eyeDx, eyeY, dp(6), paint);
            }
            float mouthOpen = speaking ? (float)(dp(6) + Math.abs(Math.sin(now / 110.0)) * dp(14)) : dp(3);
            paint.setStyle(Paint.Style.FILL); paint.setColor(0xff35D7FF);
            RectF mouth = new RectF(cx - dp(20), cy + dp(16) - mouthOpen / 2f, cx + dp(20), cy + dp(16) + mouthOpen / 2f);
            canvas.drawOval(mouth, paint);
            paint.clearShadowLayer();
            if (speaking) {
                paint.setStyle(Paint.Style.STROKE); paint.setColor(0x6635D7FF); paint.setStrokeWidth(dp(2));
                float pulse = r - dp(6) + (float)(Math.sin(now / 160.0) * dp(3));
                canvas.drawCircle(cx, cy, pulse, paint);
            }
        }
    }
    private void showApiKeyDialog() {
        EditText field = new EditText(this); field.setSingleLine(true); field.setHint("Gemini API key"); field.setInputType( android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD); field.setText(apiKey);
        LinearLayout box = new LinearLayout(this); box.setPadding(dp(20), dp(8), dp(20), 0); box.addView(field);
        new AlertDialog.Builder(this).setTitle("Connect Gemini").setMessage("Enter a Gemini API key from Google AI Studio. The key is stored only in this app's private preferences. Never share it.").setView(box).setNegativeButton("CANCEL", null).setPositiveButton("SAVE", (d, w) -> { apiKey = field.getText().toString().trim(); prefs.edit().putString("gemini_key", apiKey).apply(); status.setText(apiKey.isEmpty() ? "●  API KEY REQUIRED" : "●  ONLINE  •  GEMINI READY"); }).show();
    }

    private boolean audioGranted() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }
    private void ensureAudio(Runnable action) { if (audioGranted()) action.run(); else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO); }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) { super.onRequestPermissionsResult(request, permissions, results); if (request == REQ_AUDIO && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) { if (manualListening) startListening(false); else if (wakeEnabled) startListening(true); } }

    private void startManualListening() { manualListening = true; ensureAudio(() -> startListening(false)); }
    private void toggleWake() {
        wakeEnabled = !wakeEnabled; wakeButton.setText(wakeEnabled ? "WAKE: ON" : "WAKE: OFF");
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
            public void onReadyForSpeech(Bundle p) { listening = true; micButton.setText("● LISTENING"); status.setText(wakeMode ? "◉  LISTENING FOR HEY JARVIS" : "◉  LISTENING"); }
            public void onBeginningOfSpeech() {} public void onRmsChanged(float r) {} public void onBufferReceived(byte[] b) {} public void onEndOfSpeech() { listening = false; }
            public void onError(int e) {
                if (gen != listenGeneration) { log("error stale gen=" + gen + " code=" + e); return; }
                log("error gen=" + gen + " code=" + e + " wakeMode=" + wakeMode);
                listening = false;
                micButton.setText("🎙  TALK");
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
        log("results wakeMode=" + wakeMode); listening = false; micButton.setText("🎙  TALK"); ArrayList<String> a = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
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
    private void stopListening() { listenGeneration++; log("stop gen=" + listenGeneration); if (recognizer != null) { try { recognizer.cancel(); recognizer.destroy(); } catch (Exception ignored) {} recognizer = null; } listening = false; micButton.setText("🎙  TALK"); }

    @Override protected void onPause() { super.onPause(); stopListening(); }
    @Override protected void onResume() { super.onResume(); if (wakeEnabled && audioGranted()) startListening(true); }
    @Override protected void onDestroy() { stopListening(); if (tts != null) { tts.stop(); tts.shutdown(); } worker.shutdownNow(); super.onDestroy(); }
}
