package com.freefall.skydive;

import android.Manifest;
import android.app.Activity;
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
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_PERMS = 101;
    private static final int REQ_PROJECTION = 102;

    private EditText apiKeyBox;
    private TextView keyStatusView;
    private TextView permStatusView;
    private Button ecoModeBtn;
    private Button liveModeBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xFF0B0F19);
        getWindow().setNavigationBarColor(0xFF0B0F19);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0B0F19);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(22), dp(18), dp(28));
        scroll.addView(root);

        // App Header
        TextView title = new TextView(this);
        title.setText("🎯 SkyDive AI");
        title.setTextColor(Color.WHITE);
        title.setTextSize(25f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Ekranınızı gören, Türkçe konuşan ve minimum Gemini token harcayan yüzen canlı asistan.");
        subtitle.setTextColor(0xFF94A3B8);
        subtitle.setTextSize(13.5f);
        subtitle.setPadding(0, dp(4), 0, dp(16));
        root.addView(subtitle);

        // 1. Gemini API Key Card
        LinearLayout keyCard = makeCard();
        keyCard.addView(makeSectionTitle("1. Gemini API Anahtarı"));

        SharedPreferences sp = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE);
        apiKeyBox = new EditText(this);
        apiKeyBox.setHint("AIzaSy... anahtarınızı buraya yapıştırın");
        apiKeyBox.setHintTextColor(0xFF64748B);
        apiKeyBox.setText(sp.getString(SkyDiveService.KEY_API, ""));
        apiKeyBox.setTextColor(Color.WHITE);
        apiKeyBox.setTextSize(14.5f);
        apiKeyBox.setSingleLine(true);
        apiKeyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        apiKeyBox.setPadding(dp(12), dp(12), dp(12), dp(12));
        apiKeyBox.setBackground(roundBg(0xFF0F172A, 0xFF334155, 12));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.topMargin = dp(8);
        keyCard.addView(apiKeyBox, boxLp);

        Button testKeyBtn = makeButton("🔑 Anahtarı Kaydet & Doğrula", 0xFF2563EB);
        testKeyBtn.setOnClickListener(v -> saveAndVerifyApiKey());
        keyCard.addView(testKeyBtn, topMarginLp(10));

        keyStatusView = new TextView(this);
        keyStatusView.setTextColor(0xFF93C5FD);
        keyStatusView.setTextSize(12.5f);
        keyStatusView.setPadding(0, dp(8), 0, 0);
        keyStatusView.setText(apiKeyBox.getText().length() > 10
                ? "✓ Kayıtlı anahtar mevcut."
                : "Google AI Studio (aistudio.google.com) üzerinden ücretsiz Gemini API anahtarı alabilirsiniz.");
        keyCard.addView(keyStatusView);
        root.addView(keyCard);

        // 2. Mode Picker Card (Token-Saver vs Full Live)
        LinearLayout modeCard = makeCard();
        modeCard.addView(makeSectionTitle("2. Çalışma Modu Seçin"));

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = topMarginLp(8);

        ecoModeBtn = new Button(this);
        ecoModeBtn.setAllCaps(false);
        ecoModeBtn.setText("⚡ Ekonomik\n(En Az Token)");
        ecoModeBtn.setTextSize(12.5f);
        ecoModeBtn.setOnClickListener(v -> selectMode("eco"));
        LinearLayout.LayoutParams m1Lp = new LinearLayout.LayoutParams(0, dp(56), 1f);
        m1Lp.rightMargin = dp(6);
        modeRow.addView(ecoModeBtn, m1Lp);

        liveModeBtn = new Button(this);
        liveModeBtn.setAllCaps(false);
        liveModeBtn.setText("🔴 Canlı Ses\n(Gemini Live)");
        liveModeBtn.setTextSize(12.5f);
        liveModeBtn.setOnClickListener(v -> selectMode("live"));
        LinearLayout.LayoutParams m2Lp = new LinearLayout.LayoutParams(0, dp(56), 1f);
        modeRow.addView(liveModeBtn, m2Lp);

        modeCard.addView(modeRow, rowLp);

        TextView modeHint = new TextView(this);
        modeHint.setText("• Ekonomik Mod: Cihaz içi ücretsiz ses tanıma/konuşma + sadece sorduğunuz an 1 sıkıştırılmış ekran karesi gönderir (~10 kat daha az token harcar).\n• Canlı Mod: Kesintisiz çift yönlü Gemini Live ses + değişim kontrollü canlı ekran akışı.");
        modeHint.setTextColor(0xFF94A3B8);
        modeHint.setTextSize(12f);
        modeHint.setPadding(0, dp(8), 0, 0);
        modeCard.addView(modeHint);
        root.addView(modeCard, topMarginLp(12));

        // 3. Permissions Card
        LinearLayout permCard = makeCard();
        permCard.addView(makeSectionTitle("3. İzinler"));

        permStatusView = new TextView(this);
        permStatusView.setTextColor(0xFFE2E8F0);
        permStatusView.setTextSize(13f);
        permStatusView.setPadding(0, dp(6), 0, dp(6));
        permCard.addView(permStatusView);

        Button overlayBtn = makeButton("1) Diğer Uygulamaların Üstünde Göster İzni", 0xFF1E293B);
        overlayBtn.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        });
        permCard.addView(overlayBtn, topMarginLp(6));

        Button micBtn = makeButton("2) Mikrofon & Bildirim İzni Ver", 0xFF1E293B);
        micBtn.setOnClickListener(v -> requestAudioAndNotifPerms());
        permCard.addView(micBtn, topMarginLp(6));

        Button accBtn = makeButton("3) Opsiyonel: Otomatik Tıklama (Erişilebilirlik)", 0xFF1E293B);
        accBtn.setOnClickListener(v -> {
            Toast.makeText(this, "İndirilen Uygulamalar -> SkyDive Ekran Kontrolü'nü açın", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });
        permCard.addView(accBtn, topMarginLp(6));
        root.addView(permCard, topMarginLp(12));

        // 4. Launch SkyDive Button
        Button startBtn = makeButton("🚀 SkyDive'ı Başlat (Ekran Gör + Yüzen Balon)", 0xFF059669);
        startBtn.setTextSize(16f);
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
        refreshModeButtons();
        requestAudioAndNotifPerms();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissionStatus();
    }

    private void saveKeySilently() {
        String k = apiKeyBox.getText().toString().trim();
        if (!k.isEmpty()) {
            getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                    .edit().putString(SkyDiveService.KEY_API, k).apply();
        }
    }

    private void saveAndVerifyApiKey() {
        final String key = apiKeyBox.getText().toString().trim();
        if (key.isEmpty()) {
            keyStatusView.setText("⚠️ Lütfen AIza... ile başlayan Gemini API anahtarınızı yapıştırın.");
            return;
        }
        saveKeySilently();
        keyStatusView.setText("⏳ Anahtar Google sunucularında doğrulanıyor...");
        new Thread(() -> {
            final GeminiClient.KeyCheckResult r = GeminiClient.verifyKey(key);
            if (r.ok && r.visionModel != null) {
                getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                        .edit().putString(SkyDiveService.KEY_VISION_MODEL, r.visionModel).apply();
            }
            runOnUiThread(() -> {
                keyStatusView.setText((r.ok ? "✅ " : "❌ ") + r.message);
                keyStatusView.setTextColor(r.ok ? 0xFF6EE7B7 : 0xFFFCA5A5);
            });
        }).start();
    }

    private void selectMode(String mode) {
        getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .edit().putString(SkyDiveService.KEY_MODE, mode).apply();
        refreshModeButtons();
    }

    private void refreshModeButtons() {
        String m = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .getString(SkyDiveService.KEY_MODE, "eco");
        boolean eco = !"live".equals(m);
        ecoModeBtn.setBackground(roundBg(eco ? 0xFF059669 : 0xFF1E293B, eco ? 0xFF34D399 : 0xFF334155, 12));
        ecoModeBtn.setTextColor(Color.WHITE);
        liveModeBtn.setBackground(roundBg(!eco ? 0xFFD97706 : 0xFF1E293B, !eco ? 0xFFFBBF24 : 0xFF334155, 12));
        liveModeBtn.setTextColor(Color.WHITE);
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
        boolean overlay = Settings.canDrawOverlays(this);
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean acc = SkyDiveAccessibilityService.getInstance() != null;
        String txt = (overlay ? "✅" : "⚠️") + " Üstte Gösterme (Yüzen Balon): " + (overlay ? "Açık" : "Kapalı (1. butona basın)")
                + "\n" + (mic ? "✅" : "⚠️") + " Mikrofon: " + (mic ? "Açık" : "Kapalı (2. butona basın)")
                + "\n" + (acc ? "✅" : "ℹ️") + " Otomatik Dokunma: " + (acc ? "Açık (Tıklama/Kaydırma yapabilir)" : "Opsiyonel (Sadece ekran görme/konuşma için şart değil)");
        permStatusView.setText(txt);
    }

    private void launchSkyDive() {
        saveKeySilently();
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
                moveTaskToBack(true);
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
        card.setBackground(roundBg(0xFF141C2E, 0xFF24324D, 16));
        return card;
    }

    private TextView makeSectionTitle(String t) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(15.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private Button makeButton(String label, int color) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13.5f);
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
