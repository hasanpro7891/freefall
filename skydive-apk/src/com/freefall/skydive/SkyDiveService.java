package com.freefall.skydive;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class SkyDiveService extends Service {

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String PREFS_NAME = "skydive_prefs";
    public static final String KEY_API = "gemini_api_key";
    public static final String KEY_MODE = "skydive_mode"; // "eco" or "live"
    public static final String KEY_VISION_MODEL = "vision_model";

    private static final String CHANNEL_ID = "skydive_overlay_channel";
    private static final int NOTIF_ID = 4201;

    private Handler mainHandler;
    private HandlerThread captureThread;
    private Handler captureHandler;

    private WindowManager windowManager;
    private WindowManager.LayoutParams overlayParams;
    private LinearLayout rootContainer;
    private TextView compactPill;
    private LinearLayout expandedCard;
    private TextView statusTitle;
    private TextView modeChip;
    private TextView replyText;
    private ScrollView replyScroll;
    private EditText inputBox;
    private Button micActionBtn;
    private boolean isExpanded = true;

    // Screen capture
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth = 1080;
    private int screenHeight = 2400;
    private int screenDensity = 420;
    private volatile Bitmap latestFrameBitmap;
    private long lastFrameHash = 0L;

    // Economic Voice (0-token on-device STT + TTS)
    private SpeechRecognizer speechRecognizer;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private volatile boolean ecoListening = false;
    private volatile boolean ecoBusy = false;
    private final List<String> recentHistory = new ArrayList<>();

    // Live Mode (Gemini Live WebSocket + 16kHz Mic + 24kHz Speaker)
    private GeminiClient.LiveWsSession liveSession;
    private volatile boolean liveActive = false;
    private AudioRecord audioRecord;
    private AudioTrack audioTrack;
    private final StringBuilder liveModelTranscript = new StringBuilder();

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        captureThread = new HandlerThread("skydive-capture");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        updateDisplayMetrics();
        initTts();
    }

    private void updateDisplayMetrics() {
        DisplayMetrics dm = new DisplayMetrics();
        windowManager.getDefaultDisplay().getRealMetrics(dm);
        screenWidth = Math.max(360, dm.widthPixels);
        screenHeight = Math.max(640, dm.heightPixels);
        screenDensity = dm.densityDpi;
    }

    private void initTts() {
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(new Locale("tr", "TR"));
                ttsReady = (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED);
                if (!ttsReady) {
                    tts.setLanguage(Locale.getDefault());
                    ttsReady = true;
                }
            }
        });
    }

    private void speakOut(String text) {
        if (text == null || text.trim().isEmpty() || !ttsReady || tts == null) return;
        tts.speak(text.trim(), TextToSpeech.QUEUE_FLUSH, null, "skydive_utt");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createNotifChannel();
        Notification notif = buildNotification("SkyDive aktif — yüzen asistana dokunun");

        int resCode = intent != null ? intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) : Activity.RESULT_CANCELED;
        Intent resData = intent != null ? intent.getParcelableExtra(EXTRA_RESULT_DATA) : null;
        boolean hasMicPerm = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean hasProj = (resCode == Activity.RESULT_OK && resData != null);

        if (Build.VERSION.SDK_INT >= 29) {
            int fgType = 0;
            if (hasProj) fgType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (Build.VERSION.SDK_INT >= 30 && hasMicPerm) {
                fgType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            if (fgType == 0) {
                Toast.makeText(this, "Mikrofon veya Ekran Paylaşımı izni gerekli!", Toast.LENGTH_LONG).show();
                stopSelf();
                return START_NOT_STICKY;
            }
            startForeground(NOTIF_ID, notif, fgType);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        if (hasProj) {
            setupMediaProjection(resCode, resData);
        }

        if (Settings.canDrawOverlays(this)) {
            if (rootContainer == null) {
                buildFloatingOverlay();
            }
        } else {
            Toast.makeText(this, "Üstte Gösterme izni verin.", Toast.LENGTH_LONG).show();
        }
        return START_STICKY;
    }

    private void setupMediaProjection(int resultCode, Intent resultData) {
        stopProjection();
        try {
            updateDisplayMetrics();
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            mediaProjection = mpm.getMediaProjection(resultCode, resultData);
            if (mediaProjection == null) return;

            // Mandatory on Android 14+ before createVirtualDisplay
            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    stopProjection();
                }
            }, mainHandler);

            // Capture at half resolution to keep RAM and token usage minimal
            int capW = Math.max(360, (screenWidth / 2) & ~1);
            int capH = Math.max(640, (screenHeight / 2) & ~1);
            imageReader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2);
            imageReader.setOnImageAvailableListener(reader -> {
                Image img = null;
                try {
                    img = reader.acquireLatestImage();
                    if (img == null) return;
                    Image.Plane[] planes = img.getPlanes();
                    ByteBuffer buffer = planes[0].getBuffer();
                    int pixelStride = planes[0].getPixelStride();
                    int rowStride = planes[0].getRowStride();
                    int rowPadding = rowStride - pixelStride * capW;
                    Bitmap bmp = Bitmap.createBitmap(
                            capW + rowPadding / pixelStride,
                            capH,
                            Bitmap.Config.ARGB_8888
                    );
                    bmp.copyPixelsFromBuffer(buffer);
                    Bitmap cropped = (bmp.getWidth() == capW)
                            ? bmp
                            : Bitmap.createBitmap(bmp, 0, 0, capW, capH);
                    if (cropped != bmp) bmp.recycle();
                    Bitmap old = latestFrameBitmap;
                    latestFrameBitmap = cropped;
                    if (old != null && old != cropped && !old.isRecycled()) {
                        // Let GC reclaim safely in case encoder thread holds reference
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (img != null) {
                        try {
                            img.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }, captureHandler);

            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "SkyDiveScreen",
                    capW,
                    capH,
                    Math.max(160, screenDensity / 2),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(),
                    null,
                    captureHandler
            );
        } catch (Throwable e) {
            setReplyText("Ekran yakalama başlatılamadı: " + e.getMessage());
        }
    }

    private void stopProjection() {
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (Throwable ignored) {}
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try { imageReader.close(); } catch (Throwable ignored) {}
            imageReader = null;
        }
        if (mediaProjection != null) {
            try { mediaProjection.stop(); } catch (Throwable ignored) {}
            mediaProjection = null;
        }
    }

    // ==================== FLOATING SKYDIVE OVERLAY UI ====================

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable roundBg(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) gd.setStroke(dp(1), strokeColor);
        return gd;
    }

    private void buildFloatingOverlay() {
        rootContainer = new LinearLayout(this);
        rootContainer.setOrientation(LinearLayout.VERTICAL);

        // Compact Draggable Pill ("🎯 SkyDive")
        compactPill = new TextView(this);
        compactPill.setText("🎯 SkyDive");
        compactPill.setTextColor(Color.WHITE);
        compactPill.setTextSize(14f);
        compactPill.setTypeface(Typeface.DEFAULT_BOLD);
        compactPill.setPadding(dp(14), dp(10), dp(14), dp(10));
        compactPill.setBackground(roundBg(0xEE1D4ED8, 0xFF60A5FA, 24));
        compactPill.setVisibility(View.GONE);
        rootContainer.addView(compactPill);

        // Expanded Floating HUD Card
        expandedCard = new LinearLayout(this);
        expandedCard.setOrientation(LinearLayout.VERTICAL);
        expandedCard.setPadding(dp(12), dp(10), dp(12), dp(12));
        expandedCard.setBackground(roundBg(0xF20B0F19, 0xFF253552, 18));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(dp(315), LinearLayout.LayoutParams.WRAP_CONTENT);
        rootContainer.addView(expandedCard, cardLp);

        // Header Bar (Drag handle + Mode toggle + Minimize + Close)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        statusTitle = new TextView(this);
        statusTitle.setText("🟢 SkyDive Hazır");
        statusTitle.setTextColor(Color.WHITE);
        statusTitle.setTextSize(13.5f);
        statusTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(statusTitle, titleLp);

        modeChip = new TextView(this);
        modeChip.setTextSize(11.5f);
        modeChip.setTypeface(Typeface.DEFAULT_BOLD);
        modeChip.setPadding(dp(9), dp(5), dp(9), dp(5));
        modeChip.setOnClickListener(v -> toggleMode());
        header.addView(modeChip);

        TextView minBtn = makeTopIconBtn(" — ");
        minBtn.setOnClickListener(v -> setOverlayExpanded(false));
        header.addView(minBtn);

        TextView closeBtn = makeTopIconBtn(" ✕ ");
        closeBtn.setTextColor(0xFFFCA5A5);
        closeBtn.setOnClickListener(v -> stopSelf());
        header.addView(closeBtn);

        expandedCard.addView(header);

        // Assistant Reply / Caption Box
        replyScroll = new ScrollView(this);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(115));
        scrollLp.topMargin = dp(8);
        replyScroll.setBackground(roundBg(0xFF131B2E, 0xFF1F2D4A, 12));
        replyScroll.setPadding(dp(10), dp(8), dp(10), dp(8));

        replyText = new TextView(this);
        replyText.setText("Konuş butonuna basıp ekranınız hakkında soru sorun veya görev verin.");
        replyText.setTextColor(0xFFE2E8F0);
        replyText.setTextSize(13f);
        replyScroll.addView(replyText);
        expandedCard.addView(replyScroll, scrollLp);

        // Prompt Input + Send + Mic Row
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ctrlLp.topMargin = dp(8);

        inputBox = new EditText(this);
        inputBox.setHint("Yaz veya konuş...");
        inputBox.setHintTextColor(0xFF64748B);
        inputBox.setTextColor(Color.WHITE);
        inputBox.setTextSize(13.5f);
        inputBox.setSingleLine(true);
        inputBox.setInputType(InputType.TYPE_CLASS_TEXT);
        inputBox.setImeOptions(EditorInfo.IME_ACTION_SEND);
        inputBox.setPadding(dp(10), dp(8), dp(10), dp(8));
        inputBox.setBackground(roundBg(0xFF162033, 0xFF2B3B59, 12));
        inputBox.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                setWindowFocusable(true);
                inputBox.post(() -> {
                    inputBox.requestFocus();
                    InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(inputBox, InputMethodManager.SHOW_IMPLICIT);
                });
            }
            return false;
        });
        inputBox.setOnEditorActionListener((v, actionId, event) -> {
            submitTypedPrompt();
            return true;
        });
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        inLp.rightMargin = dp(6);
        controls.addView(inputBox, inLp);

        Button sendBtn = new Button(this);
        sendBtn.setAllCaps(false);
        sendBtn.setText("Sor");
        sendBtn.setTextColor(Color.WHITE);
        sendBtn.setTextSize(12.5f);
        sendBtn.setPadding(dp(10), 0, dp(10), 0);
        sendBtn.setBackground(roundBg(0xFF2563EB, 0, 12));
        sendBtn.setOnClickListener(v -> submitTypedPrompt());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(54), dp(42));
        sendLp.rightMargin = dp(6);
        controls.addView(sendBtn, sendLp);

        micActionBtn = new Button(this);
        micActionBtn.setAllCaps(false);
        micActionBtn.setTextColor(Color.WHITE);
        micActionBtn.setTextSize(12.5f);
        micActionBtn.setPadding(dp(10), 0, dp(10), 0);
        micActionBtn.setOnClickListener(v -> onMicButtonClicked());
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(88), dp(42));
        controls.addView(micActionBtn, micLp);

        expandedCard.addView(controls, ctrlLp);

        int layoutType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        overlayParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                layoutType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        overlayParams.gravity = Gravity.TOP | Gravity.START;
        overlayParams.x = dp(12);
        overlayParams.y = dp(90);

        attachDragListener(header, false);
        attachDragListener(compactPill, true);

        refreshModeUi();
        windowManager.addView(rootContainer, overlayParams);
    }

    private TextView makeTopIconBtn(String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFCBD5E1);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(6), dp(4), dp(6), dp(4));
        return tv;
    }

    private void attachDragListener(View handle, final boolean tapExpands) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            int startX, startY;
            float touchX, touchY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (overlayParams == null) return false;
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = overlayParams.x;
                        startY = overlayParams.y;
                        touchX = event.getRawX();
                        touchY = event.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (event.getRawX() - touchX);
                        int dy = (int) (event.getRawY() - touchY);
                        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true;
                        overlayParams.x = startX + dx;
                        overlayParams.y = startY + dy;
                        try {
                            windowManager.updateViewLayout(rootContainer, overlayParams);
                        } catch (Throwable ignored) {
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved && tapExpands) {
                            setOverlayExpanded(true);
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private void setWindowFocusable(boolean focusable) {
        if (overlayParams == null || rootContainer == null) return;
        if (focusable) {
            overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        } else {
            overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        }
        try {
            windowManager.updateViewLayout(rootContainer, overlayParams);
        } catch (Throwable ignored) {
        }
    }

    private void setOverlayExpanded(boolean expand) {
        isExpanded = expand;
        if (!expand) setWindowFocusable(false);
        compactPill.setVisibility(expand ? View.GONE : View.VISIBLE);
        expandedCard.setVisibility(expand ? View.VISIBLE : View.GONE);
    }

    private String getMode() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_MODE, "eco");
    }

    private String getApiKey() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_API, "").trim();
    }

    private void toggleMode() {
        if (liveActive) stopLiveSession();
        SharedPreferences sp = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        String next = "live".equals(getMode()) ? "eco" : "live";
        sp.edit().putString(KEY_MODE, next).apply();
        refreshModeUi();
    }

    private void refreshModeUi() {
        if (modeChip == null || micActionBtn == null) return;
        boolean isLive = "live".equals(getMode());
        if (isLive) {
            modeChip.setText("🔴 Canlı");
            modeChip.setTextColor(0xFFFECACA);
            modeChip.setBackground(roundBg(0x44EF4444, 0xFFEF4444, 10));
            micActionBtn.setText(liveActive ? "⏹ Durdur" : "🔴 Bağlan");
            micActionBtn.setBackground(roundBg(liveActive ? 0xFFDC2626 : 0xFFD97706, 0, 12));
        } else {
            modeChip.setText("⚡ Ekonomik");
            modeChip.setTextColor(0xFFA7F3D0);
            modeChip.setBackground(roundBg(0x3310B981, 0xFF10B981, 10));
            micActionBtn.setText(ecoListening ? "🛑 Dinliyor" : "🎙️ Konuş");
            micActionBtn.setBackground(roundBg(ecoListening ? 0xFFDC2626 : 0xFF059669, 0, 12));
        }
    }

    private void setStatus(final String s) {
        mainHandler.post(() -> {
            if (statusTitle != null) statusTitle.setText(s);
        });
    }

    private void setReplyText(final String text) {
        mainHandler.post(() -> {
            if (replyText != null) {
                replyText.setText(text);
                replyScroll.post(() -> replyScroll.fullScroll(View.FOCUS_DOWN));
            }
        });
    }

    // ==================== SCREENSHOT ENCODING (LOW-TOKEN JPEG) ====================

    private byte[] grabCleanScreenJpeg(int maxEdge, int quality, boolean hideOverlayBriefly) {
        if (hideOverlayBriefly && rootContainer != null) {
            final CountDownLatch hideLatch = new CountDownLatch(1);
            mainHandler.post(() -> {
                rootContainer.setAlpha(0f);
                hideLatch.countDown();
            });
            try { hideLatch.await(150, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
            try { Thread.sleep(95); } catch (InterruptedException ignored) {}
        }

        Bitmap source = latestFrameBitmap;
        if (source == null) {
            SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
            if (acc != null) {
                source = acc.captureScreenshotSync(1200);
            }
        }

        if (hideOverlayBriefly && rootContainer != null) {
            mainHandler.post(() -> rootContainer.setAlpha(1f));
        }

        if (source == null || source.isRecycled()) return null;
        try {
            int w = source.getWidth();
            int h = source.getHeight();
            float scale = Math.min(1f, (float) maxEdge / Math.max(w, h));
            Bitmap scaled = (scale < 0.99f)
                    ? Bitmap.createScaledBitmap(source, Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true)
                    : source;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, bos);
            if (scaled != source) scaled.recycle();
            return bos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private long computeBitmapHash(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return 0L;
        try {
            Bitmap tiny = Bitmap.createScaledBitmap(bmp, 8, 8, false);
            long hash = 1469598103934665603L;
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int px = tiny.getPixel(x, y);
                    int lum = (((px >> 16) & 0xFF) + ((px >> 8) & 0xFF) + (px & 0xFF)) / 24;
                    hash = (hash ^ lum) * 1099511628211L;
                }
            }
            if (tiny != bmp) tiny.recycle();
            return hash;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    // ==================== ECONOMIC VOICE + MULTI-STEP AGENT ====================

    private void onMicButtonClicked() {
        if ("live".equals(getMode())) {
            if (liveActive) stopLiveSession();
            else startLiveSession();
        } else {
            if (ecoListening) stopEcoListening();
            else startEcoListening();
        }
    }

    private void submitTypedPrompt() {
        if (inputBox == null) return;
        String txt = inputBox.getText().toString().trim();
        inputBox.setText("");
        setWindowFocusable(false);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(inputBox.getWindowToken(), 0);
        if (txt.isEmpty()) return;

        if ("live".equals(getMode()) && liveActive && liveSession != null) {
            byte[] snap = grabCleanScreenJpeg(720, 62, false);
            if (snap != null) liveSession.sendScreenJpeg(snap);
            liveSession.sendTextTurn(txt);
            setReplyText("Siz: " + txt + "\nYanıt bekleniyor...");
        } else {
            runEconomicTask(txt);
        }
    }

    private void startEcoListening() {
        if (ecoBusy) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setReplyText("Mikrofon izni verilmemiş! SkyDive uygulamasından izin verin.");
            return;
        }
        try {
            if (tts != null) tts.stop();
            if (speechRecognizer != null) {
                speechRecognizer.destroy();
            }
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    ecoListening = true;
                    setStatus("🎙️ Dinliyorum...");
                    refreshModeUi();
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {
                    ecoListening = false;
                    refreshModeUi();
                }
                @Override public void onError(int error) {
                    ecoListening = false;
                    setStatus("🟢 SkyDive Hazır");
                    refreshModeUi();
                    setReplyText("Ses algılanamadı (kod " + error + "). Tekrar basın veya yazın.");
                }
                @Override public void onResults(Bundle results) {
                    ecoListening = false;
                    refreshModeUi();
                    ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (matches != null && !matches.isEmpty()) {
                        runEconomicTask(matches.get(0));
                    }
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> p = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (p != null && !p.isEmpty()) {
                        setReplyText("🎙️ " + p.get(0) + "...");
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });

            Intent recIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
            recIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            speechRecognizer.startListening(recIntent);
        } catch (Throwable e) {
            ecoListening = false;
            refreshModeUi();
            setReplyText("Ses tanıma başlatılamadı: " + e.getMessage());
        }
    }

    private void stopEcoListening() {
        ecoListening = false;
        if (speechRecognizer != null) {
            try { speechRecognizer.stopListening(); } catch (Throwable ignored) {}
        }
        refreshModeUi();
    }

    private void runEconomicTask(final String userPrompt) {
        final String apiKey = getApiKey();
        if (apiKey.isEmpty()) {
            setReplyText("⚠️ Gemini API anahtarı girilmemiş! SkyDive uygulamasını açıp anahtarınızı kaydedin.");
            return;
        }
        if (ecoBusy) return;
        ecoBusy = true;
        setStatus("⚡ Ekran inceleniyor...");
        setReplyText("Siz: " + userPrompt + "\n\nEkran analiz ediliyor...");

        final String prefModel = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_VISION_MODEL, "");

        new Thread(() -> {
            List<String> stepNotes = new ArrayList<>(recentHistory);
            try {
                for (int turn = 1; turn <= 5; turn++) {
                    updateDisplayMetrics();
                    byte[] jpeg = grabCleanScreenJpeg(720, 62, true);
                    SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
                    boolean canAct = (acc != null);

                    GeminiClient.AgentStep step = GeminiClient.runEconomicTurn(
                            apiKey, prefModel, userPrompt, stepNotes, jpeg, canAct
                    );

                    if (step.say != null && !step.say.isEmpty()) {
                        setReplyText(step.say);
                        speakOut(step.say);
                    }

                    if ("none".equals(step.act) || step.act.isEmpty()) {
                        recentHistory.add("Soru: " + userPrompt + " -> " + step.say);
                        trimHistory();
                        break;
                    }

                    String execRes = executeActionOnPhone(step.act, step.x, step.y, step.x2, step.y2, step.text);
                    stepNotes.add("Adım " + turn + ": " + step.act + " (" + execRes + ")");
                    if (step.say == null || step.say.isEmpty()) {
                        setReplyText("⚡ İşlem: " + step.act + " -> " + execRes);
                    }

                    if (step.done) {
                        recentHistory.add("Görev: " + userPrompt + " -> " + step.act);
                        trimHistory();
                        break;
                    }
                    Thread.sleep(1100);
                }
                setStatus("🟢 SkyDive Hazır");
            } catch (Exception e) {
                setStatus("⚠️ Hata");
                setReplyText("Hata: " + e.getMessage());
            } finally {
                ecoBusy = false;
            }
        }, "skydive-eco-worker").start();
    }

    private void trimHistory() {
        while (recentHistory.size() > 6) {
            recentHistory.remove(0);
        }
    }

    private String executeActionOnPhone(String act, int nx, int ny, int nx2, int ny2, String text) {
        updateDisplayMetrics();
        if ("open".equals(act)) {
            boolean ok = SkyDiveAccessibilityService.launchAppOrUrl(this, text);
            return ok ? (text + " açıldı") : (text + " bulunamadı");
        }
        SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
        if (acc == null) {
            return "Otomatik dokunma için Erişilebilirlik'ten SkyDive Ekran Kontrolü'nü açın";
        }
        float px1 = (nx / 1000f) * screenWidth;
        float py1 = (ny / 1000f) * screenHeight;
        float px2 = (nx2 / 1000f) * screenWidth;
        float py2 = (ny2 / 1000f) * screenHeight;

        switch (act) {
            case "tap":
            case "click":
                return acc.performTap(px1, py1) ? "dokunuldu" : "dokunma başarısız";
            case "swipe":
            case "scroll":
                return acc.performSwipe(px1, py1, px2, py2, 320L) ? "kaydırıldı" : "kaydırma başarısız";
            case "type":
                return acc.performType(text) ? "yazıldı" : "odaklı yazı kutusu bulunamadı";
            case "back":
            case "home":
            case "recents":
            case "notifications":
                return acc.performGlobalKey(act) ? (act + " basıldı") : "tuş başarısız";
            default:
                return "bilinmeyen işlem";
        }
    }

    // ==================== GEMINI LIVE REAL-TIME STREAMING ====================

    private void startLiveSession() {
        String apiKey = getApiKey();
        if (apiKey.isEmpty()) {
            setReplyText("⚠️ Gemini API anahtarı eksik! Uygulamadan anahtarınızı kaydedin.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setReplyText("⚠️ Canlı ses için Mikrofon izni gerekli!");
            return;
        }
        stopLiveSession();
        liveActive = true;
        liveModelTranscript.setLength(0);
        setStatus("🟡 Canlı bağlanıyor...");
        setReplyText("Gemini Live bağlantısı kuruluyor...");
        refreshModeUi();

        initAudioPlayback24k();

        liveSession = new GeminiClient.LiveWsSession(apiKey, new GeminiClient.LiveListener() {
            @Override
            public void onConnected(String modelName) {
                setStatus("🔴 Canlı (" + modelName + ")");
                setReplyText("🔴 Canlı bağlantı açık! Konuşabilirsiniz — ekranınızı görüyorum.");
                startMicAndScreenPump();
            }

            @Override
            public void onAudioPcm24k(byte[] pcmBytes) {
                AudioTrack track = audioTrack;
                if (track != null && liveActive) {
                    try {
                        track.write(pcmBytes, 0, pcmBytes.length);
                    } catch (Throwable ignored) {
                    }
                }
            }

            @Override
            public void onTranscript(String source, String text) {
                if ("user".equals(source)) {
                    liveModelTranscript.setLength(0);
                    setReplyText("🎙️ Siz: " + text);
                } else {
                    liveModelTranscript.append(text);
                    if (liveModelTranscript.length() > 600) {
                        liveModelTranscript.delete(0, liveModelTranscript.length() - 600);
                    }
                    setReplyText(liveModelTranscript.toString().trim());
                }
            }

            @Override
            public void onInterrupted() {
                liveModelTranscript.setLength(0);
                AudioTrack track = audioTrack;
                if (track != null) {
                    try {
                        track.pause();
                        track.flush();
                        track.play();
                    } catch (Throwable ignored) {
                    }
                }
            }

            @Override
            public void onToolCall(String callId, String name, JSONObject args) {
                String res;
                switch (name) {
                    case "tap_screen":
                        res = executeActionOnPhone("tap", args.optInt("x", 500), args.optInt("y", 500), 0, 0, "");
                        break;
                    case "swipe_screen":
                        res = executeActionOnPhone("swipe",
                                args.optInt("x1", 500), args.optInt("y1", 700),
                                args.optInt("x2", 500), args.optInt("y2", 250), "");
                        break;
                    case "type_text":
                        res = executeActionOnPhone("type", 0, 0, 0, 0, args.optString("text", ""));
                        break;
                    case "press_button":
                        res = executeActionOnPhone(args.optString("button", "back"), 0, 0, 0, 0, "");
                        break;
                    case "open_app":
                        res = executeActionOnPhone("open", 0, 0, 0, 0, args.optString("target", ""));
                        break;
                    default:
                        res = "unknown tool";
                }
                if (liveSession != null) {
                    liveSession.sendToolResult(callId, name, res);
                }
            }

            @Override
            public void onDisconnected(String reason) {
                boolean wasActive = liveActive;
                stopLiveSession();
                if (wasActive) {
                    setStatus("🟢 SkyDive Hazır");
                    setReplyText("Canlı oturum sona erdi: " + reason);
                }
            }
        });
        liveSession.start();
    }

    private void initAudioPlayback24k() {
        int minBuf = AudioTrack.getMinBufferSize(
                24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        audioTrack = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(24000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(Math.max(minBuf * 2, 9600))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        audioTrack.play();
    }

    private void startMicAndScreenPump() {
        // Microphone 16kHz mono stream
        new Thread(() -> {
            int minBuf = AudioRecord.getMinBufferSize(
                    16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            try {
                audioRecord = new AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        16000,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minBuf * 2, 6400)
                );
                int sid = audioRecord.getAudioSessionId();
                if (AcousticEchoCanceler.isAvailable()) {
                    AcousticEchoCanceler aec = AcousticEchoCanceler.create(sid);
                    if (aec != null) aec.setEnabled(true);
                }
                if (NoiseSuppressor.isAvailable()) {
                    NoiseSuppressor ns = NoiseSuppressor.create(sid);
                    if (ns != null) ns.setEnabled(true);
                }
                audioRecord.startRecording();
                byte[] buf = new byte[3200]; // 100ms chunks
                while (liveActive && liveSession != null) {
                    int n = audioRecord.read(buf, 0, buf.length);
                    if (n > 0 && liveSession != null) {
                        liveSession.sendAudio16k(buf, n);
                    }
                }
            } catch (Throwable e) {
                setReplyText("Mikrofon hatası: " + e.getMessage());
            } finally {
                if (audioRecord != null) {
                    try { audioRecord.stop(); audioRecord.release(); } catch (Throwable ignored) {}
                    audioRecord = null;
                }
            }
        }, "skydive-live-mic").start();

        // Change-gated screen frame pump (only sends when screen changes or every 6s heartbeat -> saves tokens!)
        new Thread(() -> {
            long lastSentMs = 0L;
            while (liveActive && liveSession != null) {
                try {
                    Thread.sleep(2200);
                    if (!liveActive || liveSession == null || !liveSession.isReady()) continue;
                    Bitmap cur = latestFrameBitmap;
                    long h = computeBitmapHash(cur);
                    long now = System.currentTimeMillis();
                    if (h != 0L && (h != lastFrameHash || (now - lastSentMs) > 6500L)) {
                        byte[] jpg = grabCleanScreenJpeg(640, 58, false);
                        if (jpg != null && liveSession != null) {
                            liveSession.sendScreenJpeg(jpg);
                            lastFrameHash = h;
                            lastSentMs = now;
                        }
                    }
                } catch (InterruptedException ie) {
                    break;
                } catch (Throwable ignored) {
                }
            }
        }, "skydive-live-screen").start();
    }

    private void stopLiveSession() {
        liveActive = false;
        if (liveSession != null) {
            GeminiClient.LiveWsSession s = liveSession;
            liveSession = null;
            s.stop();
        }
        if (audioTrack != null) {
            try { audioTrack.stop(); audioTrack.release(); } catch (Throwable ignored) {}
            audioTrack = null;
        }
        mainHandler.post(this::refreshModeUi);
    }

    // ==================== SERVICE LIFECYCLE & NOTIFICATION ====================

    private void createNotifChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "SkyDive Yüzen Asistan", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String content) {
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openApp, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("SkyDive AI Aktif")
                .setContentText(content)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        stopLiveSession();
        stopEcoListening();
        stopProjection();
        if (speechRecognizer != null) {
            try { speechRecognizer.destroy(); } catch (Throwable ignored) {}
            speechRecognizer = null;
        }
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {}
            tts = null;
        }
        if (rootContainer != null) {
            try { windowManager.removeView(rootContainer); } catch (Throwable ignored) {}
            rootContainer = null;
        }
        if (captureThread != null) {
            captureThread.quitSafely();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
