package com.freefall.skydive;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * SkyDive AI Ultra v2.0 Control Center & Diagnostics Dashboard.
 */
public class MainActivity extends Activity {

    private static final int REQ_PERMS = 101;
    private static final int REQ_PROJECTION = 102;

    private static final String[] LIVE_VOICES = {"Fola", "Aoede", "Puck", "Kore", "Charon", "Fenrir"};

    private EditText apiKeyBox;
    private TextView keyStatusView;
    private Button modelPickerBtn;
    private Button searchToggleBtn;
    private Button voicePickerBtn;

    private Button ultraModeBtn;
    private Button fastModeBtn;
    private Button liveModeBtn;
    private Button ecoModeBtn;

    private EditText personaBox;
    private TextView memoryView;
    private TextView permStatusView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF070B14);
        getWindow().setNavigationBarColor(0xFF070B14);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF070B14);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(30));
        scroll.addView(root);

        // Header Banner
        TextView badge = new TextView(this);
        badge.setText("GEMINI 4 FRONTIER · SET-OF-MARK · GOOGLE SEARCH");
        badge.setTextColor(0xFF818CF8);
        badge.setTextSize(10.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(badge);

        TextView title = new TextView(this);
        title.setText("🧠 SkyDive AI Ultra v2.0");
        title.setTextColor(Color.WHITE);
        title.setTextSize(24f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(2), 0, dp(2));
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("1080p HD Ekran & Erişilebilirlik Ağacı okuma, derin muhakeme (Thinking), canlı Google Arama doğrulaması ve kendi kendini kontrol eden otonom Android asistanı.");
        subtitle.setTextColor(0xFF94A3B8);
        subtitle.setTextSize(13f);
        subtitle.setPadding(0, 0, 0, dp(14));
        root.addView(subtitle);

        SharedPreferences sp = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE);

        // ==================== 1. API KEY & MODEL ROUTER CARD ====================
        LinearLayout keyCard = makeCard();
        keyCard.addView(makeSectionTitle("1. Gemini API & Beyin Seçimi"));

        apiKeyBox = new EditText(this);
        apiKeyBox.setHint("AIzaSy... Gemini API anahtarınızı yapıştırın");
        apiKeyBox.setHintTextColor(0xFF64748B);
        apiKeyBox.setText(sp.getString(SkyDiveService.KEY_API, ""));
        apiKeyBox.setTextColor(Color.WHITE);
        apiKeyBox.setTextSize(14f);
        apiKeyBox.setSingleLine(true);
        apiKeyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        apiKeyBox.setPadding(dp(12), dp(11), dp(12), dp(11));
        apiKeyBox.setBackground(roundBg(0xFF0B1120, 0xFF334155, 12));
        keyCard.addView(apiKeyBox, topMarginLp(8));

        Button testKeyBtn = makeButton("🔑 Anahtarı Kaydet & En Zeki Modelleri Keşfet", 0xFF4F46E5);
        testKeyBtn.setOnClickListener(v -> saveAndVerifyApiKey());
        keyCard.addView(testKeyBtn, topMarginLp(10));

        keyStatusView = new TextView(this);
        keyStatusView.setTextColor(0xFF93C5FD);
        keyStatusView.setTextSize(12f);
        keyStatusView.setPadding(0, dp(8), 0, 0);
        keyStatusView.setText(apiKeyBox.getText().length() > 10
                ? "✓ Anahtar kayıtlı. Modelleri görmek için 'Keşfet'e dokunabilirsiniz."
                : "Google AI Studio (aistudio.google.com) anahtarınızı girin.");
        keyCard.addView(keyStatusView);

        modelPickerBtn = makeButton("", 0xFF1E293B);
        modelPickerBtn.setOnClickListener(v -> showModelPickerDialog());
        keyCard.addView(modelPickerBtn, topMarginLp(8));

        LinearLayout togglesRow = new LinearLayout(this);
        togglesRow.setOrientation(LinearLayout.HORIZONTAL);

        searchToggleBtn = makeButton("", 0xFF1E293B);
        searchToggleBtn.setTextSize(12f);
        searchToggleBtn.setOnClickListener(v -> {
            boolean next = !CognitiveMemory.isWebSearchEnabled(this);
            CognitiveMemory.setWebSearchEnabled(this, next);
            refreshBrainConfigButtons();
        });
        LinearLayout.LayoutParams t1Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        t1Lp.rightMargin = dp(6);
        togglesRow.addView(searchToggleBtn, t1Lp);

        voicePickerBtn = makeButton("", 0xFF1E293B);
        voicePickerBtn.setTextSize(12f);
        voicePickerBtn.setOnClickListener(v -> cycleLiveVoice());
        LinearLayout.LayoutParams t2Lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        togglesRow.addView(voicePickerBtn, t2Lp);

        keyCard.addView(togglesRow, topMarginLp(8));
        root.addView(keyCard);

        // ==================== 2. INTELLIGENCE & MODE CARD ====================
        LinearLayout modeCard = makeCard();
        modeCard.addView(makeSectionTitle("2. Zeka Seviyesi & Çalışma Modu"));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);

        ultraModeBtn = makeModeTile("🧠 Ultra Zeka\n(Derin Muhakeme)", () -> selectMode("ultra"));
        LinearLayout.LayoutParams r1a = new LinearLayout.LayoutParams(0, dp(58), 1f);
        r1a.rightMargin = dp(6);
        row1.addView(ultraModeBtn, r1a);

        fastModeBtn = makeModeTile("⚡ Hızlı Zeka\n(Dengeli & Seri)", () -> selectMode("fast"));
        LinearLayout.LayoutParams r1b = new LinearLayout.LayoutParams(0, dp(58), 1f);
        row1.addView(fastModeBtn, r1b);
        modeCard.addView(row1, topMarginLp(8));

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);

        liveModeBtn = makeModeTile("🔴 Canlı Ses Pro\n(Gemini Live 1)", () -> selectMode("live"));
        LinearLayout.LayoutParams r2a = new LinearLayout.LayoutParams(0, dp(58), 1f);
        r2a.rightMargin = dp(6);
        row2.addView(liveModeBtn, r2a);

        ecoModeBtn = makeModeTile("🪙 Ekonomik\n(Düşük Kota)", () -> selectMode("eco"));
        LinearLayout.LayoutParams r2b = new LinearLayout.LayoutParams(0, dp(58), 1f);
        row2.addView(ecoModeBtn, r2b);
        modeCard.addView(row2, topMarginLp(6));

        TextView modeDesc = new TextView(this);
        modeDesc.setText("• 🧠 Ultra Zeka (Önerilen): En güçlü Gemini 4 Carbon / Neon modelini HIGH Thinking (16K bütçe), 1080p Set-of-Mark UI etiketleme, 3x Büyüteç ve Google Arama ile çalıştırır.\n"
                + "• ⚡ Hızlı Zeka: MEDIUM Thinking ile daha hızlı tepki verir.\n"
                + "• 🔴 Canlı Ses Pro: Kesintisiz çift yönlü sesli sohbet + canlı ekran + Google Arama + UI araçları.");
        modeDesc.setTextColor(0xFF94A3B8);
        modeDesc.setTextSize(11.8f);
        modeDesc.setPadding(0, dp(8), 0, 0);
        modeCard.addView(modeDesc);
        root.addView(modeCard, topMarginLp(12));

        // ==================== 3. CUSTOM PERSONA & LONG-TERM MEMORY CARD ====================
        LinearLayout memCard = makeCard();
        memCard.addView(makeSectionTitle("3. Özel Talimatlar & Uzun Süreli Hafıza"));

        personaBox = new EditText(this);
        personaBox.setHint("Özel talimat (Örn: Matematik sorularını formüllerle adım adım çöz, alışverişte en F/P ürünü seç, bana abi de...)");
        personaBox.setHintTextColor(0xFF64748B);
        personaBox.setText(CognitiveMemory.getCustomPersona(this));
        personaBox.setTextColor(Color.WHITE);
        personaBox.setTextSize(13f);
        personaBox.setMinLines(2);
        personaBox.setMaxLines(4);
        personaBox.setPadding(dp(11), dp(9), dp(11), dp(9));
        personaBox.setBackground(roundBg(0xFF0B1120, 0xFF334155, 12));
        memCard.addView(personaBox, topMarginLp(8));

        LinearLayout memBtnRow = new LinearLayout(this);
        memBtnRow.setOrientation(LinearLayout.HORIZONTAL);

        Button savePersonaBtn = makeButton("💾 Talimatı Kaydet", 0xFF059669);
        savePersonaBtn.setTextSize(12f);
        savePersonaBtn.setOnClickListener(v -> {
            CognitiveMemory.setCustomPersona(this, personaBox.getText().toString());
            Toast.makeText(this, "Özel talimat kaydedildi!", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams mp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        mp1.rightMargin = dp(6);
        memBtnRow.addView(savePersonaBtn, mp1);

        Button clearMemBtn = makeButton("🗑️ Hafızayı Sıfırla", 0xFF334155);
        clearMemBtn.setTextSize(12f);
        clearMemBtn.setOnClickListener(v -> {
            CognitiveMemory.clearFacts(this);
            CognitiveMemory.clearSessionTurns();
            refreshMemorySummary();
            Toast.makeText(this, "Hafıza temizlendi.", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams mp2 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        memBtnRow.addView(clearMemBtn, mp2);
        memCard.addView(memBtnRow, topMarginLp(8));

        memoryView = new TextView(this);
        memoryView.setTextColor(0xFFCBD5E1);
        memoryView.setTextSize(12f);
        memoryView.setPadding(0, dp(8), 0, 0);
        memCard.addView(memoryView);
        root.addView(memCard, topMarginLp(12));

        // ==================== 4. PERMISSIONS & DIAGNOSTICS CARD ====================
        LinearLayout permCard = makeCard();
        permCard.addView(makeSectionTitle("4. İzinler & Set-of-Mark Ekran Zekası"));

        permStatusView = new TextView(this);
        permStatusView.setTextColor(0xFFE2E8F0);
        permStatusView.setTextSize(12.5f);
        permStatusView.setPadding(0, dp(6), 0, dp(6));
        permCard.addView(permStatusView);

        Button accBtn = makeButton("⭐ 1) Erişilebilirlik Ekran Zekasını Aç (Çok Önemli!)", 0xFF4338CA);
        accBtn.setOnClickListener(v -> {
            Toast.makeText(this, "İndirilen Uygulamalar -> 'SkyDive Ultra Ekran Zekası & Kontrolü'nü AÇIN", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });
        permCard.addView(accBtn, topMarginLp(6));

        Button overlayBtn = makeButton("2) Diğer Uygulamaların Üstünde Göster İzni", 0xFF1E293B);
        overlayBtn.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        });
        permCard.addView(overlayBtn, topMarginLp(6));

        Button micBtn = makeButton("3) Mikrofon & Bildirim İzni Ver", 0xFF1E293B);
        micBtn.setOnClickListener(v -> requestAudioAndNotifPerms());
        permCard.addView(micBtn, topMarginLp(6));
        root.addView(permCard, topMarginLp(12));

        // ==================== 5. LAUNCH & STOP BUTTONS ====================
        Button startBtn = makeButton("🚀 SkyDive AI Ultra'yı Başlat (1080p HD + Yüzen Asistan)", 0xFF059669);
        startBtn.setTextSize(15.5f);
        startBtn.setMinimumHeight(dp(56));
        startBtn.setOnClickListener(v -> launchSkyDive());
        root.addView(startBtn, topMarginLp(16));

        Button stopBtn = makeButton("⏹ SkyDive Servisini Durdur", 0xFF7F1D1D);
        stopBtn.setOnClickListener(v -> {
            stopService(new Intent(this, SkyDiveService.class));
            Toast.makeText(this, "SkyDive durduruldu.", Toast.LENGTH_SHORT).show();
        });
        root.addView(stopBtn, topMarginLp(10));

        setContentView(scroll);
        ensureDefaultUltraMode();
        refreshModeButtons();
        refreshBrainConfigButtons();
        refreshMemorySummary();
        requestAudioAndNotifPerms();
        autoDiscoverModelsSilentlyIfNeeded();
    }

    private void autoDiscoverModelsSilentlyIfNeeded() {
        final String key = apiKeyBox.getText().toString().trim();
        if (key.length() > 15 && CognitiveMemory.getDiscoveredModels(this).isEmpty()) {
            new Thread(() -> {
                final GeminiClient.KeyCheckResult r = GeminiClient.verifyKey(key);
                if (r.ok) {
                    CognitiveMemory.saveDiscoveredModels(MainActivity.this, r.allVisionModels);
                    runOnUiThread(() -> {
                        keyStatusView.setText("✅ " + r.message);
                        keyStatusView.setTextColor(0xFF6EE7B7);
                        refreshBrainConfigButtons();
                    });
                }
            }).start();
        }
    }

    private void ensureDefaultUltraMode() {
        SharedPreferences sp = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE);
        if (!sp.contains("upgraded_v2_ultra_default")) {
            sp.edit()
                    .putString(SkyDiveService.KEY_MODE, "ultra")
                    .putBoolean("upgraded_v2_ultra_default", true)
                    .apply();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissionStatus();
        refreshMemorySummary();
        refreshBrainConfigButtons();
    }

    private void saveStateSilently() {
        String k = apiKeyBox.getText().toString().trim();
        if (!k.isEmpty()) {
            getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                    .edit().putString(SkyDiveService.KEY_API, k).apply();
        }
        CognitiveMemory.setCustomPersona(this, personaBox.getText().toString());
    }

    private void saveAndVerifyApiKey() {
        final String key = apiKeyBox.getText().toString().trim();
        if (key.isEmpty()) {
            keyStatusView.setText("⚠️ Lütfen AIza... ile başlayan Gemini API anahtarınızı yapıştırın.");
            return;
        }
        saveStateSilently();
        keyStatusView.setText("⏳ Google sunucularından en zeki Gemini 4 / Live modelleri sorgulanıyor...");
        new Thread(() -> {
            final GeminiClient.KeyCheckResult r = GeminiClient.verifyKey(key);
            if (r.ok) {
                CognitiveMemory.saveDiscoveredModels(MainActivity.this, r.allVisionModels);
                if (r.ultraModel != null) {
                    getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                            .edit().putString(SkyDiveService.KEY_VISION_MODEL, r.ultraModel).apply();
                }
            }
            runOnUiThread(() -> {
                keyStatusView.setText((r.ok ? "✅ " : "❌ ") + r.message);
                keyStatusView.setTextColor(r.ok ? 0xFF6EE7B7 : 0xFFFCA5A5);
                refreshBrainConfigButtons();
            });
        }).start();
    }

    private void showModelPickerDialog() {
        List<String> discovered = CognitiveMemory.getDiscoveredModels(this);
        List<String> options = new ArrayList<>();
        options.add("Otomatik (En Zeki Frontier Model — Önerilen)");
        if (!discovered.isEmpty()) {
            options.addAll(discovered);
        } else {
            for (String m : GeminiClient.ULTRA_MODELS) options.add(m);
        }
        final String[] items = options.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("Aktif Gemini Beyni Seçin")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        CognitiveMemory.setLockedModel(this, "");
                    } else {
                        CognitiveMemory.setLockedModel(this, items[which]);
                    }
                    refreshBrainConfigButtons();
                })
                .show();
    }

    private void cycleLiveVoice() {
        SharedPreferences sp = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE);
        String cur = sp.getString(CognitiveMemory.KEY_VOICE_NAME, "Fola");
        int idx = 0;
        for (int i = 0; i < LIVE_VOICES.length; i++) {
            if (LIVE_VOICES[i].equalsIgnoreCase(cur)) {
                idx = (i + 1) % LIVE_VOICES.length;
                break;
            }
        }
        sp.edit().putString(CognitiveMemory.KEY_VOICE_NAME, LIVE_VOICES[idx]).apply();
        refreshBrainConfigButtons();
    }

    private void refreshBrainConfigButtons() {
        String locked = CognitiveMemory.getLockedModel(this);
        modelPickerBtn.setText("🧠 Model: " + (locked.isEmpty() ? "Otomatik (En Zeki Frontier)" : locked) + "  ▾");

        boolean web = CognitiveMemory.isWebSearchEnabled(this);
        searchToggleBtn.setText(web ? "🌐 Google Arama: AÇIK" : "🌐 Google Arama: KAPALI");
        searchToggleBtn.setBackground(roundBg(web ? 0xFF065F46 : 0xFF1E293B, web ? 0xFF34D399 : 0xFF334155, 12));

        String voice = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .getString(CognitiveMemory.KEY_VOICE_NAME, "Fola");
        voicePickerBtn.setText("🗣️ Canlı Ses: " + voice);
    }

    private void refreshMemorySummary() {
        List<String> facts = CognitiveMemory.getFacts(this);
        if (facts.isEmpty()) {
            memoryView.setText("🧠 Uzun Süreli Hafıza: Henüz kayıtlı kişisel bilgi yok (konuşmalarınızdan önemli tercihlerinizi otomatik öğrenir).");
        } else {
            StringBuilder sb = new StringBuilder("🧠 Öğrenilen Hafıza (" + facts.size() + " kayıt):\n");
            int start = Math.max(0, facts.size() - 6);
            for (int i = start; i < facts.size(); i++) {
                sb.append("• ").append(facts.get(i)).append("\n");
            }
            memoryView.setText(sb.toString().trim());
        }
    }

    private void selectMode(String mode) {
        getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .edit().putString(SkyDiveService.KEY_MODE, mode).apply();
        refreshModeButtons();
    }

    private void refreshModeButtons() {
        String m = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .getString(SkyDiveService.KEY_MODE, "ultra");
        styleModeTile(ultraModeBtn, "ultra".equals(m), 0xFF6D28D9, 0xFFA78BFA);
        styleModeTile(fastModeBtn, "fast".equals(m), 0xFFB45309, 0xFFFBBF24);
        styleModeTile(liveModeBtn, "live".equals(m), 0xFFB91C1C, 0xFFF87171);
        styleModeTile(ecoModeBtn, "eco".equals(m), 0xFF047857, 0xFF34D399);
    }

    private void styleModeTile(Button b, boolean active, int activeFill, int activeStroke) {
        b.setBackground(roundBg(active ? activeFill : 0xFF162033, active ? activeStroke : 0xFF2B3B59, 12));
        b.setTextColor(Color.WHITE);
    }

    private void requestAudioAndNotifPerms() {
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshPermissionStatus();
    }

    private void refreshPermissionStatus() {
        boolean acc = SkyDiveAccessibilityService.getInstance() != null;
        boolean overlay = Settings.canDrawOverlays(this);
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        String txt = (acc ? "✅" : "⭐") + " Erişilebilirlik Set-of-Mark Zekası: "
                + (acc ? "AÇIK (Milimetrik #ID okuma & otomatik kontrol aktif!)" : "KAPALI — Maksimum zeka ve kusursuz tıklama için 1. butondan açın!")
                + "\n" + (overlay ? "✅" : "⚠️") + " Üstte Gösterme (Yüzen HUD): " + (overlay ? "Açık" : "Kapalı (2. butona basın)")
                + "\n" + (mic ? "✅" : "⚠️") + " Mikrofon: " + (mic ? "Açık" : "Kapalı (3. butona basın)");
        permStatusView.setText(txt);
    }

    private void launchSkyDive() {
        saveStateSilently();
        String key = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .getString(SkyDiveService.KEY_API, "").trim();
        if (key.isEmpty()) {
            Toast.makeText(this, "Önce Gemini API anahtarınızı yapıştırın!", Toast.LENGTH_LONG).show();
            apiKeyBox.requestFocus();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Önce 'Üstte Gösterme' iznini açın!", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestAudioAndNotifPerms();
            Toast.makeText(this, "Lütfen Mikrofon iznini onaylayın.", Toast.LENGTH_LONG).show();
            return;
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, SkyDiveService.class);
                svc.putExtra(SkyDiveService.EXTRA_RESULT_CODE, resultCode);
                svc.putExtra(SkyDiveService.EXTRA_RESULT_DATA, data);
                startForegroundService(svc);
                // Keep Activity in TOP foreground state for 380ms so Android 14/15 startForeground() completes cleanly
                apiKeyBox.postDelayed(() -> moveTaskToBack(true), 380L);
            } else {
                Toast.makeText(this, "Ekran görme izni iptal edildi.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    // ==================== UI HELPERS ====================

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable roundBg(int fill, int stroke, int radDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radDp));
        if (stroke != 0) gd.setStroke(dp(1), stroke);
        return gd;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(roundBg(0xFF111827, 0xFF24324D, 16));
        return card;
    }

    private TextView makeSectionTitle(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(15f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private Button makeModeTile(String label, Runnable onClick) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private Button makeButton(String label, int color) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setBackground(roundBg(color, 0, 12));
        return b;
    }

    private LinearLayout.LayoutParams topMarginLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }
}
