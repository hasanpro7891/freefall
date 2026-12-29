package com.freefall.skydive;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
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
import android.media.audiofx.AutomaticGainControl;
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
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * SkyDive AI Ultra v2.0 Foreground Overlay & Autonomous Cognitive Agent Service.
 * Features:
 * - High-definition 1080p MediaProjection screen capture with live Portrait/Landscape sync
 * - Ghost Touch-Passthrough during captures & UI actions (never taps or blocks its own HUD!)
 * - 12-Step Self-Verifying Plan-Act-Observe-Reflect Loop with dHash & UI-tree diffing
 * - High-res 3x Region Zoom Magnifier for microscopic text/math/charts
 * - Quick Smart Chips (Solve, Summarize+Search, Draft Reply, Thought Preview, Copy, Reset)
 * - Gemini Live 1 Pro Full-Audio + Vision + Set-of-Mark UI Tools
 */
public class SkyDiveService extends Service {

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String ACTION_SHOW_HUD = "com.freefall.skydive.ACTION_SHOW_HUD";
    public static final String ACTION_STOP_SERVICE = "com.freefall.skydive.ACTION_STOP_SERVICE";
    public static final String PREFS_NAME = CognitiveMemory.PREFS_NAME;
    public static final String KEY_API = "gemini_api_key";
    public static final String KEY_MODE = "skydive_mode"; // "ultra", "fast", "live", "eco"
    public static final String KEY_VISION_MODEL = "vision_model";

    private static final String CHANNEL_ID = "skydive_ultra_overlay_channel";
    private static final int NOTIF_ID = 4202;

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
    private TextView muteBtn;
    private TextView thoughtBox;
    private boolean showThoughts = false;
    private TextView replyText;
    private ScrollView replyScroll;
    private EditText inputBox;
    private Button sendOrStopBtn;
    private Button micActionBtn;
    private boolean isExpanded = true;
    private volatile String lastDisplayAnswer = "";
    private volatile String lastRationaleText = "";
    private volatile long lastPersistedMessageId = -1L;

    // High-res 1080p Screen Capture
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth = 1080;
    private int screenHeight = 2400;
    private int screenDensity = 420;
    private int captureW = 1080;
    private int captureH = 2400;
    private volatile Bitmap latestFrameBitmap;
    private long lastLiveFrameHash = 0L;

    // On-device SpeechRecognizer + Chunked Turkish TTS
    private SpeechRecognizer speechRecognizer;
    private TextToSpeech tts;
    private volatile boolean ttsReady = false;
    private volatile boolean ttsSpeaking = false;
    private volatile String lastTtsUtteranceId = "";
    private volatile boolean sttListening = false;
    private volatile boolean persistentConnected = false;
    private volatile int sttErrorStreak = 0;
    private volatile boolean agentBusy = false;
    private volatile boolean taskCancelRequested = false;

    // Gemini Live 1 Real-Time Session
    private GeminiClient.LiveWsSession liveSession;
    private volatile boolean liveActive = false;
    private volatile boolean livePumpsRunning = false;
    private AudioRecord audioRecord;
    private AudioTrack audioTrack;
    private AcousticEchoCanceler echoCanceler;
    private NoiseSuppressor noiseSuppressor;
    private AutomaticGainControl gainControl;
    private final StringBuilder liveModelTranscript = new StringBuilder();
    private volatile ScreenPerception.UiSnapshot latestLiveUiSnapshot;

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        captureThread = new HandlerThread("skydive-hd-capture");
        captureThread.start();
        captureHandler = new Handler(captureThread.getLooper());
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        updateDisplayMetrics();
        initTts();
    }

    @SuppressWarnings("deprecation")
    private void updateDisplayMetrics() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                Rect b = windowManager.getMaximumWindowMetrics().getBounds();
                screenWidth = Math.max(360, b.width());
                screenHeight = Math.max(640, b.height());
                screenDensity = getResources().getConfiguration().densityDpi;
            } else {
                DisplayMetrics dm = new DisplayMetrics();
                windowManager.getDefaultDisplay().getRealMetrics(dm);
                screenWidth = Math.max(360, dm.widthPixels);
                screenHeight = Math.max(640, dm.heightPixels);
                screenDensity = dm.densityDpi;
            }
        } catch (Throwable ignored) {
        }
    }

    private void initTts() {
        try {
            tts = new TextToSpeech(this, status -> {
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    int r = tts.setLanguage(Locale.forLanguageTag("tr-TR"));
                    ttsReady = (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED);
                    if (!ttsReady) {
                        tts.setLanguage(Locale.getDefault());
                        ttsReady = true;
                    }
                    tts.setSpeechRate(1.12f);
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String utteranceId) {
                            ttsSpeaking = true;
                        }
                        @Override public void onDone(String utteranceId) {
                            if (utteranceId == null || utteranceId.equals(lastTtsUtteranceId)) {
                                ttsSpeaking = false;
                                resumeListeningIfConnected(220);
                            }
                        }
                        @Override @Deprecated public void onError(String utteranceId) {
                            ttsSpeaking = false;
                            resumeListeningIfConnected(250);
                        }
                        @Override public void onError(String utteranceId, int errorCode) {
                            ttsSpeaking = false;
                            resumeListeningIfConnected(250);
                        }
                    });
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private boolean isTtsMuted() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(CognitiveMemory.KEY_TTS_MUTED, false);
    }

    private void toggleTtsMute() {
        boolean next = !isTtsMuted();
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putBoolean(CognitiveMemory.KEY_TTS_MUTED, next).apply();
        if (next && tts != null) {
            try { tts.stop(); } catch (Throwable ignored) {}
            ttsSpeaking = false;
            resumeListeningIfConnected(180);
        }
        refreshModeUi();
    }

    private void speakOut(String rawText) {
        if (isTtsMuted() || rawText == null || !ttsReady || tts == null) return;
        String withoutFooter = MasterPromptConstitution.stripFooterForVoice(rawText);
        String clean = GeminiClient.stripMarkdownForSpeech(withoutFooter, 900);
        if (clean.isEmpty()) return;
        try {
            // Pause STT while speaking so the mic does not hear its own TTS voice
            if (sttListening) {
                sttListening = false;
                mainHandler.post(() -> {
                    if (speechRecognizer != null) {
                        try { speechRecognizer.cancel(); } catch (Throwable ignored) {}
                    }
                });
            }
            List<String> chunks = splitIntoSpeechChunks(clean, 340);
            if (chunks.isEmpty()) return;
            ttsSpeaking = true;
            long batch = System.currentTimeMillis();
            for (int i = 0; i < chunks.size(); i++) {
                String uid = "seventeen_" + batch + "_" + i;
                if (i == chunks.size() - 1) lastTtsUtteranceId = uid;
                int queueMode = (i == 0) ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
                tts.speak(chunks.get(i), queueMode, null, uid);
            }
        } catch (Throwable ignored) {
            ttsSpeaking = false;
        }
    }

    private static List<String> splitIntoSpeechChunks(String text, int maxChunk) {
        List<String> list = new ArrayList<>();
        String rem = text.trim();
        while (rem.length() > maxChunk) {
            int split = -1;
            for (char sep : new char[]{'.', '!', '?', ';', ','}) {
                int idx = rem.lastIndexOf(sep, maxChunk);
                if (idx > maxChunk / 3) {
                    split = idx + 1;
                    break;
                }
            }
            if (split <= 0) {
                int sp = rem.lastIndexOf(' ', maxChunk);
                split = sp > 40 ? sp : maxChunk;
            }
            list.add(rem.substring(0, split).trim());
            rem = rem.substring(split).trim();
        }
        if (!rem.isEmpty()) list.add(rem);
        return list;
    }

    @SuppressWarnings("deprecation")
    private static Intent extractProjectionData(Intent intent) {
        if (intent == null) return null;
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent.class);
        }
        return intent.getParcelableExtra(EXTRA_RESULT_DATA);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP_SERVICE.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_SHOW_HUD.equals(action)) {
            if (rootContainer != null) {
                setOverlayExpanded(true);
            }
            return START_STICKY;
        }

        createNotifChannel();
        Notification notif = buildNotification("17 AI-First Asistan aktif — yüzen panele dokunun");

        int resCode = intent != null ? intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) : Activity.RESULT_CANCELED;
        Intent resData = extractProjectionData(intent);
        boolean hasMicPerm = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean hasProj = (resCode == Activity.RESULT_OK && resData != null);

        if (Build.VERSION.SDK_INT >= 29) {
            int fgType = 0;
            if (hasProj || mediaProjection != null) {
                fgType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            }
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
            } else {
                refreshModeUi();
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

            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    stopProjection();
                }
            }, mainHandler);

            rebuildImageReaderAndDisplay(true);
        } catch (Throwable e) {
            setReplyText("Ekran yakalama başlatılamadı: " + e.getMessage());
        }
    }

    private synchronized void rebuildImageReaderAndDisplay(boolean initial) {
        if (mediaProjection == null) return;
        int shortSide = Math.min(screenWidth, screenHeight);
        float ratio = Math.min(1f, 1080f / (float) shortSide);
        int newW = Math.max(480, Math.round(screenWidth * ratio) & ~1);
        int newH = Math.max(480, Math.round(screenHeight * ratio) & ~1);
        int newDpi = Math.max(200, Math.round(screenDensity * ratio));

        if (!initial && virtualDisplay != null && imageReader != null
                && newW == captureW && newH == captureH) {
            return;
        }
        captureW = newW;
        captureH = newH;

        ImageReader oldReader = imageReader;
        ImageReader newReader = ImageReader.newInstance(captureW, captureH, PixelFormat.RGBA_8888, 2);
        newReader.setOnImageAvailableListener(reader -> {
            Image img = null;
            try {
                img = reader.acquireLatestImage();
                if (img == null) return;
                int imgW = img.getWidth();
                int imgH = img.getHeight();
                Image.Plane[] planes = img.getPlanes();
                ByteBuffer buffer = planes[0].getBuffer();
                int pixelStride = planes[0].getPixelStride();
                int rowStride = planes[0].getRowStride();
                int rowPadding = rowStride - pixelStride * imgW;
                Bitmap bmp = Bitmap.createBitmap(
                        imgW + Math.max(0, rowPadding / pixelStride),
                        imgH,
                        Bitmap.Config.ARGB_8888
                );
                bmp.copyPixelsFromBuffer(buffer);
                Bitmap cropped = (bmp.getWidth() == imgW)
                        ? bmp
                        : Bitmap.createBitmap(bmp, 0, 0, imgW, imgH);
                if (cropped != bmp) bmp.recycle();
                latestFrameBitmap = cropped;
            } catch (Throwable ignored) {
            } finally {
                if (img != null) {
                    try { img.close(); } catch (Throwable ignored) {}
                }
            }
        }, captureHandler);

        imageReader = newReader;
        if (virtualDisplay == null) {
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "SkyDiveUltraHD",
                    captureW,
                    captureH,
                    newDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    newReader.getSurface(),
                    null,
                    captureHandler
            );
        } else {
            virtualDisplay.resize(captureW, captureH, newDpi);
            virtualDisplay.setSurface(newReader.getSurface());
        }
        if (oldReader != null) {
            try { oldReader.close(); } catch (Throwable ignored) {}
        }
    }

    private void ensureProjectionOrientationMatchesDisplay() {
        if (mediaProjection == null || virtualDisplay == null) return;
        boolean screenLandscape = screenWidth > screenHeight;
        boolean capLandscape = captureW > captureH;
        if (screenLandscape != capLandscape) {
            try {
                rebuildImageReaderAndDisplay(false);
                Thread.sleep(130);
            } catch (Throwable ignored) {
            }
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

    // ==================== SKYDIVE ULTRA v2 FLOATING HUD ====================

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
        final DesignTokens.Palette pal = DesignTokens.palette(this);

        rootContainer = new LinearLayout(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event != null && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == KeyEvent.ACTION_UP) {
                        releaseInputFocus();
                    }
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }

            @Override
            public boolean onTouchEvent(MotionEvent event) {
                if (event != null && event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                    releaseInputFocus();
                    return true;
                }
                return super.onTouchEvent(event);
            }
        };
        rootContainer.setOrientation(LinearLayout.VERTICAL);

        // 1. Compact Edge-Snapping Pill ("🟢 17")
        compactPill = new TextView(this);
        compactPill.setText("🟢 17");
        compactPill.setContentDescription("17 yüzen asistanını genişlet");
        compactPill.setTextColor(Color.WHITE);
        compactPill.setTextSize(14f);
        compactPill.setTypeface(Typeface.DEFAULT_BOLD);
        compactPill.setMinimumHeight(dp(44));
        compactPill.setGravity(Gravity.CENTER);
        compactPill.setPadding(dp(16), dp(10), dp(16), dp(10));
        compactPill.setBackground(roundBg(pal.accentPrimary, pal.borderFocus, 24));
        compactPill.setVisibility(View.GONE);
        rootContainer.addView(compactPill);

        // 2. Expanded "17" Mobile Bottom-Sheet / Draggable HUD Card
        expandedCard = new LinearLayout(this);
        expandedCard.setOrientation(LinearLayout.VERTICAL);
        expandedCard.setPadding(dp(12), dp(10), dp(12), dp(12));
        expandedCard.setBackground(roundBg(pal.bgSurface, pal.borderSubtle, 18));
        int cardWidthPx = Math.min(dp(348), Math.max(dp(290), screenWidth - dp(16)));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                cardWidthPx, LinearLayout.LayoutParams.WRAP_CONTENT);
        rootContainer.addView(expandedCard, cardLp);

        // Drag Handle Pill Indicator (Bottom-Sheet Affordance)
        View handleBar = new View(this);
        handleBar.setBackground(roundBg(pal.borderSubtle, 0, 4));
        LinearLayout.LayoutParams hbLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        hbLp.gravity = Gravity.CENTER_HORIZONTAL;
        hbLp.bottomMargin = dp(6);
        expandedCard.addView(handleBar, hbLp);

        // Header Row (Drag Handle + 17 Status + Mode Cycle + Mute + Minimize + Close)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        statusTitle = new TextView(this);
        statusTitle.setText("🟢 17 Hazır");
        statusTitle.setTextColor(pal.textPrimary);
        statusTitle.setTextSize(13.5f);
        statusTitle.setSingleLine(true);
        statusTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(statusTitle, titleLp);

        modeChip = new TextView(this);
        modeChip.setTextSize(11f);
        modeChip.setTypeface(Typeface.DEFAULT_BOLD);
        modeChip.setPadding(dp(9), dp(5), dp(9), dp(5));
        modeChip.setContentDescription("Çalışma modunu değiştir");
        modeChip.setOnClickListener(v -> cycleIntelligenceMode());
        header.addView(modeChip);

        muteBtn = makeTopIconBtn(" 🔊 ", pal, "Sesli yanıtı aç veya kapat");
        muteBtn.setOnClickListener(v -> toggleTtsMute());
        header.addView(muteBtn);

        TextView minBtn = makeTopIconBtn(" — ", pal, "Paneli küçült");
        minBtn.setOnClickListener(v -> setOverlayExpanded(false));
        header.addView(minBtn);

        TextView closeBtn = makeTopIconBtn(" ✕ ", pal, "17 servisini kapat");
        closeBtn.setTextColor(pal.accentDanger);
        closeBtn.setOnClickListener(v -> stopSelf());
        header.addView(closeBtn);

        expandedCard.addView(header);

        // Quick AI-First Action Chips Bar (Solve, Research, Reply, Model Switcher, Rationale, Feedback, Copy, Share)
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams chipScrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chipScrollLp.topMargin = dp(7);

        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);

        chipRow.addView(makeQuickChip("🔍 Çöz", pal, () -> triggerQuickPrompt(
                "Ekrandaki soruyu, sınav/matematik problemini, kod hatasını veya karmaşık içeriği tüm detaylarıyla analiz et, doğrula ve hap bilgi formatında kesin çözümü ver.")));
        chipRow.addView(makeQuickChip("📝 Özet+Ara", pal, () -> triggerQuickPrompt(
                "Ekrandaki içeriği eksiksiz özetle. Fiyat, ürün, etkinlik veya iddia varsa güncel kaynaklarla doğrula ve tarih belirt.")));
        chipRow.addView(makeQuickChip("✍️ Yanıtla", pal, () -> triggerQuickPrompt(
                "Ekrandaki mesaja veya e-postaya bağlama en uygun, net Türkçe yanıtı hazırla ve act=\"clipboard_set\" ile panoya kopyala.")));
        chipRow.addView(makeQuickChip("🔄 Model", pal, () -> {
            String msg = AiOrchestrator.cycleNextActiveRoute(this);
            setThoughtText(msg);
            if (thoughtBox != null) thoughtBox.setVisibility(View.VISIBLE);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        }));
        chipRow.addView(makeQuickChip("🪨 Caveman", pal, () -> {
            String msg = SkillPackRegistry.cycleCavemanLevel(this);
            setThoughtText(msg + " · " + SkillPackRegistry.getRtkGainSummary(this));
            if (thoughtBox != null) thoughtBox.setVisibility(View.VISIBLE);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        }));
        chipRow.addView(makeQuickChip("❓ Neden?", pal, () -> {
            showThoughts = !showThoughts;
            if (thoughtBox != null) {
                if (showThoughts && thoughtBox.getText().length() == 0 && !lastRationaleText.isEmpty()) {
                    thoughtBox.setText(lastRationaleText);
                }
                thoughtBox.setVisibility(showThoughts && thoughtBox.getText().length() > 0 ? View.VISIBLE : View.GONE);
            }
            Toast.makeText(this, showThoughts ? "Yanıt gerekçesi & kaynaklar açık" : "Gerekçe gizlendi", Toast.LENGTH_SHORT).show();
        }));
        chipRow.addView(makeQuickChip("👍", pal, () -> {
            DatabaseHelper.getInstance(this).recordFeedback(lastPersistedMessageId, 1, "HUD olumlu geri bildirim", "");
            Toast.makeText(this, "Olumlu geri bildirim kaydedildi", Toast.LENGTH_SHORT).show();
        }));
        chipRow.addView(makeQuickChip("👎", pal, () -> {
            DatabaseHelper.getInstance(this).recordFeedback(lastPersistedMessageId, -1,
                    "HUD olumsuz geri bildirim", "Kullanıcı daha kısa, kaynaklı ve kesin yanıt istedi.");
            Toast.makeText(this, "Geri bildirim öğrenildi — sonraki yanıt daha kesin olacak", Toast.LENGTH_SHORT).show();
        }));
        chipRow.addView(makeQuickChip("📋 Kopyala", pal, () -> {
            if (!lastDisplayAnswer.isEmpty()) {
                SkyDiveAccessibilityService.copyToClipboard(this, lastDisplayAnswer);
                Toast.makeText(this, "Yanıt panoya kopyalandı", Toast.LENGTH_SHORT).show();
            }
        }));
        chipRow.addView(makeQuickChip("📤 Paylaş", pal, () -> {
            if (!lastDisplayAnswer.isEmpty()) {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, lastDisplayAnswer);
                Intent chooser = Intent.createChooser(send, "17 Yanıtını Paylaş");
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(chooser);
            }
        }));
        chipRow.addView(makeQuickChip("🧹 Temizle", pal, () -> {
            CognitiveMemory.clearSessionTurns();
            DatabaseHelper.getInstance(this).createNewSession("HUD Yeni Oturum");
            setThoughtText("");
            setReplyText("Yeni oturum başlatıldı. Kalıcı belleğiniz ve RAG kaynaklarınız korundu.");
        }));

        chipScroll.addView(chipRow);
        expandedCard.addView(chipScroll, chipScrollLp);

        // Collapsible Rationale ("Neden bu yanıtı verdim?"), Failover Notice & Multi-Step Plan Box
        thoughtBox = new TextView(this);
        thoughtBox.setTextColor(pal.textSecondary);
        thoughtBox.setTextSize(11.5f);
        thoughtBox.setPadding(dp(9), dp(6), dp(9), dp(6));
        thoughtBox.setBackground(roundBg(pal.bgElevated, pal.borderFocus, 10));
        thoughtBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams thLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        thLp.topMargin = dp(6);
        expandedCard.addView(thoughtBox, thLp);

        // Rich Answer Scroll Area
        replyScroll = new ScrollView(this);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(156));
        scrollLp.topMargin = dp(7);
        replyScroll.setBackground(roundBg(pal.bgInput, pal.borderSubtle, 12));
        replyScroll.setPadding(dp(10), dp(8), dp(10), dp(8));

        replyText = new TextView(this);
        replyText.setText("17 hazır (" + AiOrchestrator.getActiveRouteSummary(this) + ").\n• Konuşarak veya yazarak ekranı çözdürebilir, yerel RAG/web kaynaklarıyla araştırtabilir veya telefonu otomatik yönetebilirsiniz.");
        replyText.setTextColor(pal.textPrimary);
        replyText.setTextSize(13f);
        replyText.setLineSpacing(dp(2), 1.05f);
        replyScroll.addView(replyText);
        expandedCard.addView(replyScroll, scrollLp);

        // Input + Send/Stop + Mic Controls Row (>=44dp touch targets)
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ctrlLp.topMargin = dp(8);

        inputBox = new EditText(this);
        inputBox.setHint("Sor, çözdür veya görev ver...");
        inputBox.setContentDescription("17 görev veya soru giriş kutusu");
        inputBox.setHintTextColor(pal.textMuted);
        inputBox.setTextColor(pal.textPrimary);
        inputBox.setTextSize(13f);
        inputBox.setSingleLine(true);
        inputBox.setInputType(InputType.TYPE_CLASS_TEXT);
        inputBox.setImeOptions(EditorInfo.IME_ACTION_SEND);
        inputBox.setPadding(dp(10), dp(8), dp(10), dp(8));
        inputBox.setBackground(roundBg(pal.bgInput, pal.borderSubtle, 12));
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
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        inLp.rightMargin = dp(5);
        controls.addView(inputBox, inLp);

        sendOrStopBtn = new Button(this);
        sendOrStopBtn.setAllCaps(false);
        sendOrStopBtn.setText("Sor");
        sendOrStopBtn.setContentDescription("Soruyu gönder veya işlemi durdur");
        sendOrStopBtn.setTextColor(Color.WHITE);
        sendOrStopBtn.setTextSize(12f);
        sendOrStopBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sendOrStopBtn.setPadding(dp(8), 0, dp(8), 0);
        sendOrStopBtn.setBackground(roundBg(pal.accentPrimary, 0, 12));
        sendOrStopBtn.setOnClickListener(v -> {
            if (agentBusy) {
                cancelActiveTask();
            } else {
                submitTypedPrompt();
            }
        });
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(dp(58), dp(44));
        sendLp.rightMargin = dp(5);
        controls.addView(sendOrStopBtn, sendLp);

        micActionBtn = new Button(this);
        micActionBtn.setAllCaps(false);
        micActionBtn.setContentDescription("Sesli komut ver");
        micActionBtn.setTextColor(Color.WHITE);
        micActionBtn.setTextSize(12f);
        micActionBtn.setTypeface(Typeface.DEFAULT_BOLD);
        micActionBtn.setPadding(dp(8), 0, dp(8), 0);
        micActionBtn.setOnClickListener(v -> onMicButtonClicked());
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(88), dp(44));
        controls.addView(micActionBtn, micLp);

        expandedCard.addView(controls, ctrlLp);

        overlayParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        overlayParams.gravity = Gravity.TOP | Gravity.START;
        // Responsive initial placement: bottom-sheet ergonomics on mobile portrait, split corner on landscape/tablet
        boolean isLandscapeOrTablet = screenWidth > screenHeight || screenWidth >= dp(600);
        overlayParams.x = isLandscapeOrTablet ? Math.max(dp(12), screenWidth - cardWidthPx - dp(14)) : dp(8);
        overlayParams.y = isLandscapeOrTablet ? dp(64) : Math.max(dp(72), screenHeight - dp(395));

        attachDragListener(header, false);
        attachDragListener(handleBar, false);
        attachDragListener(compactPill, true);

        refreshModeUi();
        windowManager.addView(rootContainer, overlayParams);
    }

    private TextView makeQuickChip(String label, DesignTokens.Palette pal, Runnable action) {
        TextView chip = new TextView(this);
        chip.setText(label);
        chip.setContentDescription(label);
        chip.setTextColor(pal.textPrimary);
        chip.setTextSize(11.5f);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setMinimumHeight(dp(36));
        chip.setPadding(dp(10), dp(6), dp(10), dp(6));
        chip.setBackground(roundBg(pal.chipFill, pal.borderSubtle, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(5);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> action.run());
        return chip;
    }

    private TextView makeTopIconBtn(String label, DesignTokens.Palette pal, String a11y) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setContentDescription(a11y);
        tv.setTextColor(pal.textSecondary);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setMinimumWidth(dp(34));
        tv.setMinimumHeight(dp(38));
        tv.setPadding(dp(5), dp(4), dp(5), dp(4));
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
                        if (Math.abs(dx) > 9 || Math.abs(dy) > 9) moved = true;
                        updateDisplayMetrics();
                        overlayParams.x = Math.max(0, Math.min(screenWidth - dp(70), startX + dx));
                        overlayParams.y = Math.max(dp(24), Math.min(screenHeight - dp(80), startY + dy));
                        try {
                            windowManager.updateViewLayout(rootContainer, overlayParams);
                        } catch (Throwable ignored) {
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved && tapExpands) {
                            setOverlayExpanded(true);
                        } else if (moved && !isExpanded) {
                            // Snap compact pill cleanly to nearest screen edge
                            updateDisplayMetrics();
                            int mid = screenWidth / 2;
                            overlayParams.x = (overlayParams.x + dp(45) < mid) ? dp(8) : (screenWidth - dp(112));
                            try {
                                windowManager.updateViewLayout(rootContainer, overlayParams);
                            } catch (Throwable ignored) {
                            }
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private void releaseInputFocus() {
        if (inputBox != null) {
            inputBox.clearFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(inputBox.getWindowToken(), 0);
        }
        setWindowFocusable(false);
    }

    private void setWindowFocusable(boolean focusable) {
        if (overlayParams == null || rootContainer == null) return;
        if (focusable) {
            overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            overlayParams.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        } else {
            overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        }
        try {
            windowManager.updateViewLayout(rootContainer, overlayParams);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Ghost Touch-Passthrough: makes the floating HUD invisible AND non-touchable
     * so screenshots are 100% clean AND dispatched gestures never hit our own window!
     */
    private void setOverlayGhostPassthroughSync(final boolean ghost) {
        if (rootContainer == null || overlayParams == null) return;
        final CountDownLatch latch = new CountDownLatch(1);
        mainHandler.post(() -> {
            try {
                if (ghost) {
                    rootContainer.setAlpha(0f);
                    overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                    overlayParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
                } else {
                    rootContainer.setAlpha(1f);
                    overlayParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                }
                windowManager.updateViewLayout(rootContainer, overlayParams);
            } catch (Throwable ignored) {
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(180, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
        if (ghost) {
            try { Thread.sleep(45); } catch (InterruptedException ignored) {}
        }
    }

    private void setOverlayExpanded(boolean expand) {
        isExpanded = expand;
        if (!expand) releaseInputFocus();
        if (compactPill != null) compactPill.setVisibility(expand ? View.GONE : View.VISIBLE);
        if (expandedCard != null) expandedCard.setVisibility(expand ? View.VISIBLE : View.GONE);
    }

    private String getMode() {
        String m = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_MODE, "fast");
        if (m == null || m.isEmpty()) return "fast";
        return m;
    }

    private String getApiKey() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_API, "").trim();
    }

    private void cycleIntelligenceMode() {
        boolean wasConnected = persistentConnected;
        if (liveActive) stopLiveSession();
        String cur = getMode();
        String next;
        switch (cur) {
            case "ultra": next = "fast"; break;
            case "fast":  next = "live"; break;
            case "live":  next = "eco";  break;
            default:      next = "ultra"; break;
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_MODE, next).apply();
        if (wasConnected) {
            // Keep the user's connection open across mode switches.
            if ("live".equals(next) && !AiOrchestrator.getEffectiveKey(this, "gemini").isEmpty()) {
                sttListening = false;
                mainHandler.post(() -> {
                    if (speechRecognizer != null) {
                        try { speechRecognizer.cancel(); } catch (Throwable ignored) {}
                    }
                    startLiveSession();
                });
            } else {
                resumeListeningIfConnected(250);
            }
        }
        refreshModeUi();
    }

    private void refreshModeUi() {
        mainHandler.post(() -> {
            if (modeChip == null || micActionBtn == null || sendOrStopBtn == null) return;
            String mode = getMode();
            if (muteBtn != null) {
                muteBtn.setText(isTtsMuted() ? " 🔇 " : " 🔊 ");
            }
            if (agentBusy) {
                sendOrStopBtn.setText("⏹ Dur");
                sendOrStopBtn.setBackground(roundBg(0xFFDC2626, 0, 12));
            } else {
                sendOrStopBtn.setText("Sor");
                sendOrStopBtn.setBackground(roundBg(0xFF2563EB, 0, 12));
            }

            boolean connected = persistentConnected || liveActive;
            int idleColor;
            if ("live".equals(mode)) {
                modeChip.setText("🔴 Canlı");
                modeChip.setTextColor(0xFFFECACA);
                modeChip.setBackground(roundBg(0x44EF4444, 0xFFEF4444, 10));
                idleColor = 0xFFD97706;
            } else if ("fast".equals(mode)) {
                modeChip.setText("⚡ Hızlı");
                modeChip.setTextColor(0xFFFDE68A);
                modeChip.setBackground(roundBg(0x33F59E0B, 0xFFF59E0B, 10));
                idleColor = 0xFF059669;
            } else if ("eco".equals(mode)) {
                modeChip.setText("🪙 Eko");
                modeChip.setTextColor(0xFFA7F3D0);
                modeChip.setBackground(roundBg(0x3310B981, 0xFF10B981, 10));
                idleColor = 0xFF059669;
            } else {
                modeChip.setText("🧠 Ultra");
                modeChip.setTextColor(0xFFDDD6FE);
                modeChip.setBackground(roundBg(0x447C3AED, 0xFF8B5CF6, 10));
                idleColor = 0xFF7C3AED;
            }
            micActionBtn.setText(connected ? "⏹ Kapat" : "🟢 Bağlan");
            micActionBtn.setBackground(roundBg(connected ? 0xFFDC2626 : idleColor, 0, 12));
        });
    }

    private void setStatus(final String title, final String pillBadge) {
        mainHandler.post(() -> {
            if (statusTitle != null) statusTitle.setText(title);
            if (compactPill != null && pillBadge != null) compactPill.setText(pillBadge);
        });
    }

    private void setThoughtText(final String text) {
        mainHandler.post(() -> {
            if (thoughtBox == null) return;
            String t = text != null ? text.trim() : "";
            thoughtBox.setText(t);
            thoughtBox.setVisibility((!t.isEmpty() && (showThoughts || agentBusy)) ? View.VISIBLE : View.GONE);
        });
    }

    private void setReplyText(final String text) {
        lastDisplayAnswer = text != null ? text : "";
        mainHandler.post(() -> {
            if (replyText != null) {
                replyText.setText(lastDisplayAnswer);
                replyScroll.post(() -> replyScroll.fullScroll(View.FOCUS_DOWN));
            }
        });
    }

    // ==================== CAPTURE & PERCEPTION HELPERS ====================

    private static class PerceivedState {
        Bitmap rawBitmap;
        ScreenPerception.UiSnapshot uiSnapshot;
        byte[] annotatedJpeg;
        long frameHash;
    }

    private PerceivedState capturePerceivedState(String mode, boolean ghostOverlay) {
        PerceivedState state = new PerceivedState();
        if (ghostOverlay) {
            setOverlayGhostPassthroughSync(true);
        }
        try {
            updateDisplayMetrics();
            ensureProjectionOrientationMatchesDisplay();
            SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
            if (acc != null) {
                state.uiSnapshot = acc.captureUiSnapshot(screenWidth, screenHeight);
                latestLiveUiSnapshot = state.uiSnapshot;
            } else {
                ScreenPerception.UiSnapshot empty = new ScreenPerception.UiSnapshot();
                empty.screenWidth = screenWidth;
                empty.screenHeight = screenHeight;
                state.uiSnapshot = empty;
            }

            Bitmap bmp = latestFrameBitmap;
            if ((bmp == null || bmp.isRecycled()) && acc != null) {
                bmp = acc.captureScreenshotSync(1300);
            }
            state.rawBitmap = bmp;
            state.frameHash = ScreenPerception.computePerceptualHash(bmp);

            int maxEdge = "eco".equals(mode) ? 768 : ("fast".equals(mode) ? 896 : 1280);
            int quality = "eco".equals(mode) ? 66 : ("fast".equals(mode) ? 72 : 82);
            boolean drawSom = CognitiveMemory.isSomOverlayEnabled(this);

            state.annotatedJpeg = ScreenPerception.encodeAnnotatedJpeg(
                    bmp, state.uiSnapshot, maxEdge, quality, drawSom
            );
            return state;
        } finally {
            if (ghostOverlay) {
                setOverlayGhostPassthroughSync(false);
            }
        }
    }

    // ==================== VOICE INPUT & COGNITIVE 12-STEP AGENT LOOP ====================

    private void cancelActiveTask() {
        taskCancelRequested = true;
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) {}
        }
        setStatus("🟢 17 Hazır", "🟢 17");
        refreshModeUi();
    }

    private void triggerQuickPrompt(String prompt) {
        if (agentBusy) {
            Toast.makeText(this, "Önce mevcut işlemi durdurun (⏹ Dur).", Toast.LENGTH_SHORT).show();
            return;
        }
        if ("live".equals(getMode()) && liveActive && liveSession != null) {
            PerceivedState ps = capturePerceivedState("fast", false);
            if (ps.annotatedJpeg != null) liveSession.sendScreenJpeg(ps.annotatedJpeg);
            liveSession.sendTextTurn(prompt);
            setReplyText("⚡ İstek canlı oturuma iletildi...");
        } else {
            runCognitiveTask(prompt);
        }
    }

    private void onMicButtonClicked() {
        if (persistentConnected || liveActive || sttListening) disconnectPersistent();
        else connectPersistent();
    }

    /** 🟢 Bağlan: stays connected (live WS or continuous STT loop) until the user taps ⏹ Kapat. */
    private void connectPersistent() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setReplyText("⚠️ Mikrofon izni verilmemiş! 17 uygulamasından izin verin.");
            return;
        }
        persistentConnected = true;
        sttErrorStreak = 0;
        setStatus("🎙️ Bağlı · Dinliyor...", "🎙️ 17");
        setReplyText("🟢 Bağlandı. İstediğiniz kadar konuşun — siz ⏹ Kapat'a basana kadar kapanmaz.");
        if ("live".equals(getMode()) && !AiOrchestrator.getEffectiveKey(this, "gemini").isEmpty()) {
            startLiveSession();
        } else {
            resumeListeningIfConnected(60);
        }
        refreshModeUi();
    }

    private void disconnectPersistent() {
        persistentConnected = false;
        if (liveActive) stopLiveSession();
        sttListening = false;
        mainHandler.post(() -> {
            if (speechRecognizer != null) {
                try { speechRecognizer.cancel(); } catch (Throwable ignored) {}
                try { speechRecognizer.destroy(); } catch (Throwable ignored) {}
                speechRecognizer = null;
            }
            if (tts != null) {
                try { tts.stop(); } catch (Throwable ignored) {}
            }
            ttsSpeaking = false;
            setStatus("🟢 17 Hazır", "🟢 17");
            refreshModeUi();
        });
    }

    /** Re-arms the microphone if the user is still connected and nothing else is talking/working. */
    private void resumeListeningIfConnected(long delayMs) {
        mainHandler.postDelayed(() -> {
            if (persistentConnected && !agentBusy && !ttsSpeaking && !sttListening && !liveActive) {
                startSttListening();
            }
        }, delayMs);
    }

    private static boolean isVoiceDisconnectCommand(String raw) {
        String n = SkyDiveAccessibilityService.normalizeTurkish(raw == null ? "" : raw).trim();
        return n.equals("baglantiyi kes") || n.equals("baglantiyi kapat") || n.equals("dinlemeyi kapat")
                || n.equals("dinlemeyi durdur") || n.equals("dinlemeyi birak");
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
            PerceivedState ps = capturePerceivedState("fast", false);
            if (ps.annotatedJpeg != null) liveSession.sendScreenJpeg(ps.annotatedJpeg);
            liveSession.sendTextTurn(txt);
            setReplyText("Siz: " + txt + "\n\nCanlı yanıt bekleniyor...");
        } else {
            runCognitiveTask(txt);
        }
    }

    private void startSttListening() {
        if (agentBusy && !persistentConnected) {
            cancelActiveTask();
        }
        if (agentBusy || ttsSpeaking) return; // will be re-armed after task/TTS completes
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setReplyText("⚠️ Mikrofon izni verilmemiş! 17 uygulamasından izin verin.");
            persistentConnected = false;
            refreshModeUi();
            return;
        }
        sttListening = true;
        mainHandler.post(() -> {
            try {
                if (speechRecognizer != null) {
                    try { speechRecognizer.destroy(); } catch (Throwable ignored) {}
                    speechRecognizer = null;
                }
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(SkyDiveService.this);
                speechRecognizer.setRecognitionListener(new RecognitionListener() {
                    @Override
                    public void onReadyForSpeech(Bundle params) {
                        sttListening = true;
                        setStatus(persistentConnected ? "🎙️ Bağlı · Dinliyor..." : "🎙️ Dinliyorum...", "🎙️ 17");
                        refreshModeUi();
                    }

                    @Override public void onBeginningOfSpeech() {}
                    @Override public void onRmsChanged(float rmsdB) {}
                    @Override public void onBufferReceived(byte[] buffer) {}

                    @Override
                    public void onEndOfSpeech() {
                        if (!persistentConnected) {
                            sttListening = false;
                            refreshModeUi();
                        }
                    }

                    @Override
                    public void onError(int error) {
                        sttListening = false;
                        if (persistentConnected && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                            // Never close on silence/no-match/busy — silently re-arm.
                            boolean net = error == SpeechRecognizer.ERROR_NETWORK
                                    || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
                                    || error == SpeechRecognizer.ERROR_SERVER;
                            if (net || error == SpeechRecognizer.ERROR_CLIENT) sttErrorStreak++;
                            else sttErrorStreak = 0;
                            if (net && sttErrorStreak >= 2) {
                                setReplyText(humanizeSpeechError(error) + " (bağlantı açık, tekrar deniyorum)");
                            }
                            long delay = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ? 400L
                                    : (net ? Math.min(3000L, 700L * sttErrorStreak) : 150L);
                            resumeListeningIfConnected(delay);
                            return;
                        }
                        if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) persistentConnected = false;
                        setStatus("🟢 17 Hazır", "🟢 17");
                        refreshModeUi();
                        setReplyText(humanizeSpeechError(error));
                    }

                    @Override
                    public void onResults(Bundle results) {
                        sttListening = false;
                        sttErrorStreak = 0;
                        ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        String heard = (matches != null && !matches.isEmpty() && matches.get(0) != null)
                                ? matches.get(0).trim() : "";
                        if (persistentConnected && isVoiceDisconnectCommand(heard)) {
                            disconnectPersistent();
                            return;
                        }
                        refreshModeUi();
                        if (!heard.isEmpty()) {
                            runCognitiveTask(heard);
                        }
                        resumeListeningIfConnected(250); // no-op while busy; finally{} re-arms after task
                    }

                    @Override
                    public void onPartialResults(Bundle partialResults) {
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
                recIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                // Allow long sentences / natural pauses without cutting the user off.
                recIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
                recIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L);
                speechRecognizer.startListening(recIntent);
            } catch (Throwable e) {
                sttListening = false;
                if (persistentConnected) {
                    sttErrorStreak++;
                    if (sttErrorStreak < 6) {
                        resumeListeningIfConnected(800L);
                        return;
                    }
                    persistentConnected = false;
                }
                refreshModeUi();
                setReplyText("Ses tanıma başlatılamadı: " + e.getMessage());
            }
        });
    }

    private static String humanizeSpeechError(int code) {
        switch (code) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "🎙️ Konuşma duyulamadı. Mikrofon butonuna basıp tekrar söyleyin veya kutuya yazın.";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
                return "🌐 Ses tanıma için internet bağlantısını kontrol edin.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "⏳ Ses motoru meşguldü, tekrar dokunun.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "⚠️ Mikrofon izni eksik.";
            default:
                return "Ses algılanamadı (kod " + code + "). Tekrar deneyin veya yazın.";
        }
    }

    private void stopSttListening() {
        sttListening = false;
        mainHandler.post(() -> {
            if (speechRecognizer != null) {
                try { speechRecognizer.stopListening(); } catch (Throwable ignored) {}
            }
            refreshModeUi();
        });
    }

    private void runCognitiveTask(final String userPrompt) {
        if (!AiOrchestrator.hasAnyConfiguredKey(this)) {
            setReplyText("⚠️ API anahtarı bulunamadı! 17 uygulamasının Ayarlar sekmesinden Gemini (AIza...) veya NVIDIA NIM (nvapi-...) anahtarınızı kaydedin.");
            return;
        }
        if (agentBusy) return;
        agentBusy = true;
        taskCancelRequested = false;

        final String mode = !"live".equals(getMode()) ? getMode() : "ultra";

        setStatus("🔵 17 Analiz Ediyor...", "🔵 17");
        setThoughtText("🧠 Ekran, UI Ağacı, yerel RAG ve en iyi aktif model (" + AiOrchestrator.getActiveRouteSummary(this) + ") çalıştırılıyor...");
        setReplyText("🗣️ Siz: " + userPrompt + "\n\n⏳ 17 analiz ediyor...");
        refreshModeUi();

        new Thread(() -> {
            List<String> taskSteps = new ArrayList<>();
            byte[] pendingZoomCrop = null;
            long prevFrameHash = 0L;
            long prevTreeSig = 0L;
            String prevActionSummary = "";
            int stuckCounter = 0;
            String finalAnswerForMemory = "";

            try {
                long sessionId = DatabaseHelper.getInstance(SkyDiveService.this).getActiveSessionId();

                GeminiClient.AgentStep reflex = AiOrchestrator.tryInstantReflexStep(userPrompt);
                if (reflex != null && ("open".equals(reflex.act) || SkyDiveAccessibilityService.getInstance() != null)) {
                    SkyDiveAccessibilityService racc = SkyDiveAccessibilityService.getInstance();
                    ScreenPerception.UiSnapshot rsnap = racc != null ? racc.captureUiSnapshot(screenWidth, screenHeight) : null;
                    long rStart = System.currentTimeMillis();
                    String rRes = executePrecisionAction(rsnap, reflex);
                    DatabaseHelper.getInstance(SkyDiveService.this).logToolCall(
                            sessionId, "reflex:" + reflex.act, reflex.text, rRes, "OK",
                            System.currentTimeMillis() - rStart);
                    if (!rRes.endsWith("bulunamadı") && !rRes.endsWith("başarısız")) {
                        finalAnswerForMemory = "⚡ " + reflex.display + " → " + rRes;
                        setReplyText("🗣️ Siz: " + userPrompt + "\n\n" + finalAnswerForMemory);
                        speakOut(reflex.say);
                        CognitiveMemory.addTurn("user", userPrompt);
                        CognitiveMemory.addTurn("model", finalAnswerForMemory);
                        setStatus("🟢 17 Hazır", "🟢 17");
                        return;
                    }
                }

                for (int stepIdx = 1; stepIdx <= 12; stepIdx++) {
                    if (taskCancelRequested) break;

                    PerceivedState ps = capturePerceivedState(mode, true);
                    if (taskCancelRequested) break;

                    String verificationNote = "";
                    if (stepIdx > 1 && pendingZoomCrop == null && !prevActionSummary.isEmpty()) {
                        int ham = ScreenPerception.hammingDistance(prevFrameHash, ps.frameHash);
                        boolean treeChanged = (ps.uiSnapshot != null && ps.uiSnapshot.treeSignature != prevTreeSig);
                        if (ham <= 2 && !treeChanged) {
                            stuckCounter++;
                            verificationNote = "[SİSTEM DOĞRULAMASI — UYARI: Önceki işlem (" + prevActionSummary
                                    + ") sonrasında ekran ve UI ağacı DEĞİŞMEDİ (Takılma #" + stuckCounter
                                    + ")! Aynı #ID veya koordinata tekrar basma; klavye açıksa gizle (back/ime_enter), ekranı kaydır (swipe) veya farklı bir eleman kullan!]";
                        } else {
                            stuckCounter = 0;
                            verificationNote = "[SİSTEM DOĞRULAMASI: Önceki işlem (" + prevActionSummary
                                    + ") ekranı başarıyla güncelledi. Şu anki uygulama: "
                                    + (ps.uiSnapshot != null ? ps.uiSnapshot.foregroundAppName : "") + "]";
                        }
                    }

                    boolean canControl = (SkyDiveAccessibilityService.getInstance() != null)
                            && ToolRegistry.isToolEnabled(SkyDiveService.this, "screen_act");
                    setStatus("🧠 17 · Adım " + stepIdx, "🧠 17");

                    AiOrchestrator.OrchestratorResult orch = AiOrchestrator.orchestrateTurn(
                            SkyDiveService.this,
                            sessionId,
                            mode,
                            userPrompt,
                            taskSteps,
                            verificationNote,
                            ps.uiSnapshot,
                            ps.annotatedJpeg,
                            pendingZoomCrop,
                            canControl,
                            true
                    );
                    pendingZoomCrop = null;

                    if (taskCancelRequested) break;

                    GeminiClient.AgentStep step = orch.step;
                    lastPersistedMessageId = orch.persistedMessageId;
                    lastRationaleText = orch.rationale;

                    // Show rationale, failover notice & multi-step plan summary
                    StringBuilder th = new StringBuilder();
                    th.append(orch.rationale);
                    if (!step.plan.isEmpty()) {
                        th.append("\n📋 Plan: ").append(step.plan);
                    }
                    setThoughtText(th.toString());
                    if (!orch.failoverNotice.isEmpty()) {
                        mainHandler.post(() -> {
                            if (thoughtBox != null) thoughtBox.setVisibility(View.VISIBLE);
                        });
                    }

                    // Build rich HUD display output with verified Web & RAG citations
                    StringBuilder disp = new StringBuilder();
                    if (!step.display.isEmpty()) {
                        disp.append(step.display);
                    } else if (!step.say.isEmpty()) {
                        disp.append(step.say);
                    }
                    if (!step.sources.isEmpty()) {
                        disp.append("\n\n📚 Doğrulanan Kaynaklar:\n");
                        for (String src : step.sources) {
                            disp.append("• ").append(src).append("\n");
                        }
                    }

                    if (disp.length() > 0) {
                        finalAnswerForMemory = disp.toString().trim();
                        setReplyText(finalAnswerForMemory);
                    }

                    // Handle 3x High-Res Zoom Magnifier immediately without touching the phone
                    if ("zoom".equals(step.act) || "inspect_region".equals(step.act)) {
                        if (ps.rawBitmap != null) {
                            pendingZoomCrop = ScreenPerception.cropMagnifiedRegionJpeg(
                                    ps.rawBitmap, step.x, step.y, step.x2, step.y2
                            );
                            taskSteps.add("Adım " + stepIdx + ": Bölge (" + step.x + "," + step.y + ")-(" + step.x2 + "," + step.y2 + ") 3x büyütüldü.");
                            continue;
                        }
                    }

                    // Terminal Q&A or Safety Gate Confirmation
                    if ("none".equals(step.act) || "confirm".equals(step.act) || step.act.isEmpty()) {
                        if (!step.say.isEmpty()) {
                            speakOut(step.say);
                        } else if (!step.display.isEmpty()) {
                            speakOut(step.display);
                        }
                        break;
                    }

                    // Speak brief progress note if model emitted one
                    if (!step.say.isEmpty() && (step.done || stepIdx == 1)) {
                        speakOut(step.say);
                    }

                    // Execute UI action with Ghost Touch-Passthrough so we NEVER tap our own overlay!
                    setStatus("🟠 17 Uyguluyor: " + step.act, "🟠 17");
                    prevFrameHash = ps.frameHash;
                    prevTreeSig = ps.uiSnapshot != null ? ps.uiSnapshot.treeSignature : 0L;

                    long actStart = System.currentTimeMillis();
                    String execResult = executePrecisionAction(ps.uiSnapshot, step);
                    DatabaseHelper.getInstance(SkyDiveService.this).logToolCall(
                            sessionId, "screen_act:" + step.act, step.text, execResult, "OK",
                            System.currentTimeMillis() - actStart);

                    prevActionSummary = step.act
                            + (step.targetId > 0 ? " #" + step.targetId : "")
                            + (!step.text.isEmpty() ? " \"" + step.text + "\"" : "")
                            + " -> " + execResult;
                    taskSteps.add("Adım " + stepIdx + ": " + prevActionSummary);

                    if (disp.length() == 0) {
                        setReplyText("⚡ " + prevActionSummary);
                    }

                    if (step.done) {
                        break;
                    }

                    waitForUiTransition(prevTreeSig, "open".equals(step.act) ? 1400L : 900L);
                }

                if (!taskCancelRequested) {
                    CognitiveMemory.addTurn("user", userPrompt);
                    if (!finalAnswerForMemory.isEmpty()) {
                        CognitiveMemory.addTurn("model", finalAnswerForMemory);
                    } else if (!taskSteps.isEmpty()) {
                        CognitiveMemory.addTurn("model", "Tamamlanan adımlar: " + taskSteps.get(taskSteps.size() - 1));
                    }
                    setStatus("🟢 17 Hazır", "🟢 17");
                }
            } catch (Exception e) {
                if (!taskCancelRequested) {
                    setStatus("⚠️ 17 Bağlantı/Model Uyarısı", "⚠️ 17");
                    setReplyText("❌ İşlem tamamlanamadı: " + e.getMessage()
                            + "\n• Çözüm: Üstteki '🔄 Model' çipine dokunarak başka bir aktif modele geçin veya Ayarlar'dan API anahtarınızı/internetinizi kontrol edin.");
                }
            } finally {
                agentBusy = false;
                if (!showThoughts) {
                    mainHandler.post(() -> {
                        if (thoughtBox != null) thoughtBox.setVisibility(View.GONE);
                    });
                }
                refreshModeUi();
                resumeListeningIfConnected(350);
            }
        }, "seventeen-ai-orchestrator").start();
    }

    private void waitForUiTransition(long oldTreeSig, long maxWaitMs) {
        long start = System.currentTimeMillis();
        try {
            Thread.sleep(180);
            SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
            while (!taskCancelRequested && (System.currentTimeMillis() - start) < maxWaitMs) {
                if (acc != null) {
                    ScreenPerception.UiSnapshot cur = acc.captureUiSnapshot(screenWidth, screenHeight);
                    if (cur.treeSignature != oldTreeSig) {
                        // Give animations 120ms to finish settling after tree change
                        Thread.sleep(120);
                        return;
                    }
                }
                Thread.sleep(120);
            }
        } catch (InterruptedException ignored) {
        }
    }

    private String executePrecisionAction(ScreenPerception.UiSnapshot snap, GeminiClient.AgentStep step) {
        updateDisplayMetrics();
        String act = step.act;

        if ("open".equals(act)) {
            if (!ToolRegistry.isToolEnabled(this, "app_launcher")) {
                return "Uygulama açma aracı Araçlar sekmesinden kapatılmış";
            }
            boolean ok = SkyDiveAccessibilityService.launchAppOrUrl(this, step.text);
            return ok ? (step.text + " açıldı") : (step.text + " bulunamadı");
        }
        if ("clipboard_set".equals(act)) {
            if (!ToolRegistry.isToolEnabled(this, "clipboard_tool")) {
                return "Pano aracı Araçlar sekmesinden kapatılmış";
            }
            boolean ok = SkyDiveAccessibilityService.copyToClipboard(this, step.text);
            return ok ? "panoya kopyalandı" : "pano hatası";
        }
        if ("wait".equals(act)) {
            try { Thread.sleep(1800); } catch (InterruptedException ignored) {}
            return "beklendi";
        }

        if (!ToolRegistry.isToolEnabled(this, "screen_act")) {
            return "Otonom ekran kontrolü yetkisi Araçlar sekmesinden kapatılmış";
        }

        SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
        if (acc == null) {
            return "Otomatik kontrol için Erişilebilirlik'ten '17 Ekran Zekası & Otonom Kontrol' servisini açın";
        }

        float px1 = (step.x / 1000f) * screenWidth;
        float py1 = (step.y / 1000f) * screenHeight;
        float px2 = (step.x2 / 1000f) * screenWidth;
        float py2 = (step.y2 / 1000f) * screenHeight;

        if (snap != null && step.targetId > 0) {
            ScreenPerception.UiElement targetEl = snap.findById(step.targetId);
            if (targetEl != null) {
                px1 = targetEl.boundsPx.exactCenterX();
                py1 = targetEl.boundsPx.exactCenterY();
            }
        }

        // Hide and make overlay touch-passthrough during gesture dispatch!
        setOverlayGhostPassthroughSync(true);
        try {
            switch (act) {
                case "tap":
                case "click":
                    return acc.performTapElementOrCoord(snap, step.targetId, px1, py1)
                            ? ("dokunuldu" + (step.targetId > 0 ? " (#" + step.targetId + ")" : ""))
                            : "dokunma başarısız";
                case "long_press":
                    return acc.performLongPress(px1, py1) ? "uzun basıldı" : "uzun basma başarısız";
                case "double_tap":
                    return acc.performDoubleTap(px1, py1) ? "çift dokunuldu" : "çift dokunma başarısız";
                case "swipe":
                case "scroll":
                case "scroll_down":
                case "scroll_up":
                    if ("scroll_down".equals(act)) {
                        px1 = screenWidth * 0.5f; py1 = screenHeight * 0.75f;
                        px2 = screenWidth * 0.5f; py2 = screenHeight * 0.24f;
                    } else if ("scroll_up".equals(act)) {
                        px1 = screenWidth * 0.5f; py1 = screenHeight * 0.28f;
                        px2 = screenWidth * 0.5f; py2 = screenHeight * 0.78f;
                    }
                    return acc.performSwipe(px1, py1, px2, py2, 210L, screenWidth, screenHeight)
                            ? "kaydırıldı" : "kaydırma başarısız";
                case "type":
                    return acc.performSmartType(this, snap, step.targetId, step.text, step.clearFirst, step.pressEnter)
                            ? "yazıldı" : "yazı kutusu bulunamadı";
                case "back":
                case "home":
                case "recents":
                case "notifications":
                case "quick_settings":
                case "ime_enter":
                    return acc.performGlobalKey(act) ? (act + " uygulandı") : (act + " başarısız");
                default:
                    return "bilinmeyen işlem: " + act;
            }
        } finally {
            setOverlayGhostPassthroughSync(false);
        }
    }

    // ==================== GEMINI LIVE 1 PRO REAL-TIME STREAMING ====================

    private void startLiveSession() {
        String apiKey = AiOrchestrator.getEffectiveKey(this, "gemini");
        if (apiKey.isEmpty() && persistentConnected) {
            resumeListeningIfConnected(100);
            return;
        }
        if (apiKey.isEmpty()) {
            setReplyText("ℹ️ Canlı çift yönlü WebSocket ses akışı Gemini Live anahtarı (AIza...) gerektirir.\n• NVIDIA NIM (nvapi-...) anahtarınızla sesli konuşmak için üstteki mod çipine dokunup 🧠 Ultra veya ⚡ Hızlı moduna geçin ve 🎙️ Konuş butonunu kullanın.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setReplyText("⚠️ Canlı ses için Mikrofon izni gerekli!");
            return;
        }
        stopLiveSession();
        liveActive = true;
        liveModelTranscript.setLength(0);
        setStatus("🟡 17 Canlı bağlanıyor...", "🟡 17");
        setReplyText("17 Canlı Ses Pro (Gemini Live 1) bağlantısı kuruluyor...");
        refreshModeUi();

        initAudioPlayback24k();

        String voice = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(CognitiveMemory.KEY_VOICE_NAME, "Fola");
        String sysContext = MasterPromptConstitution.CORE_CONSTITUTION_PROMPT + "\n"
                + SkillPackRegistry.buildActiveSkillsSystemBlock(this, "") + "\n"
                + CognitiveMemory.buildSystemContextBlock(this);

        liveSession = new GeminiClient.LiveWsSession(apiKey, voice, sysContext, new GeminiClient.LiveListener() {
            @Override
            public void onConnected(String modelName) {
                setStatus("🔴 17 Canlı (" + modelName + ")", "🔴 17");
                setReplyText("🔴 17 Canlı Ses Pro aktif! Doğrudan konuşabilirsiniz — ekranınızı, UI ağacınızı ve Google Arama'yı gerçek zamanlı kullanıyorum.");
                startMicAndScreenPump();
            }

            @Override
            public void onAudioPcm24k(byte[] pcmBytes) {
                if (isTtsMuted()) return;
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
                    if (liveModelTranscript.length() > 1100) {
                        liveModelTranscript.delete(0, liveModelTranscript.length() - 1100);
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
                String res = handleLiveToolCall(name, args);
                GeminiClient.LiveWsSession sess = liveSession;
                if (sess != null) {
                    sess.sendToolResult(callId, name, res);
                }
            }

            @Override
            public void onDisconnected(String reason) {
                boolean wasActive = liveActive;
                stopLiveSession();
                if (persistentConnected) {
                    setReplyText("ℹ️ Canlı model yanıt vermedi (" + reason + ") → sürekli dinlemeye geçildi. Bağlantı açık, konuşmaya devam edin.");
                    resumeListeningIfConnected(300);
                    return;
                }
                if (wasActive) {
                    setStatus("🟢 17 Hazır", "🟢 17");
                    setReplyText("Canlı oturum kapandı: " + reason);
                }
            }
        });
        liveSession.start();
    }

    private String handleLiveToolCall(String name, JSONObject args) {
        updateDisplayMetrics();
        SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
        ScreenPerception.UiSnapshot snap = (acc != null)
                ? acc.captureUiSnapshot(screenWidth, screenHeight)
                : latestLiveUiSnapshot;
        latestLiveUiSnapshot = snap;

        GeminiClient.AgentStep step = new GeminiClient.AgentStep();
        switch (name) {
            case "get_screen_elements":
                return snap != null ? snap.toPromptTable() : "Erişilebilirlik servisi kapalı; ekran görüntüsündeki 0..1000 koordinatlarını kullan.";
            case "tap_element":
                step.act = "tap";
                step.targetId = args.optInt("target_id", 0);
                return executePrecisionAction(snap, step);
            case "tap_screen":
                step.act = "tap";
                step.x = args.optInt("x", 500);
                step.y = args.optInt("y", 500);
                return executePrecisionAction(snap, step);
            case "long_press_screen":
                step.act = "long_press";
                step.x = args.optInt("x", 500);
                step.y = args.optInt("y", 500);
                return executePrecisionAction(snap, step);
            case "swipe_screen":
                step.act = "swipe";
                step.x = args.optInt("x1", 500);
                step.y = args.optInt("y1", 720);
                step.x2 = args.optInt("x2", 500);
                step.y2 = args.optInt("y2", 240);
                return executePrecisionAction(snap, step);
            case "type_text":
                step.act = "type";
                step.targetId = args.optInt("target_id", 0);
                step.text = args.optString("text", "");
                step.pressEnter = args.optBoolean("press_enter", false);
                return executePrecisionAction(snap, step);
            case "press_button":
                step.act = args.optString("button", "back");
                return executePrecisionAction(snap, step);
            case "open_app":
                step.act = "open";
                step.text = args.optString("target", "");
                return executePrecisionAction(snap, step);
            case "copy_to_clipboard":
                step.act = "clipboard_set";
                step.text = args.optString("text", "");
                return executePrecisionAction(snap, step);
            case "save_memory":
                String fact = args.optString("fact", "");
                CognitiveMemory.saveFact(this, fact);
                return "Hafızaya kaydedildi: " + fact;
            default:
                return "Bilinmeyen araç: " + name;
        }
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
                .setBufferSizeInBytes(Math.max(minBuf * 4, 19200))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        audioTrack.play();
    }

    private synchronized void startMicAndScreenPump() {
        if (livePumpsRunning) return;
        livePumpsRunning = true;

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
                try {
                    if (AcousticEchoCanceler.isAvailable()) {
                        echoCanceler = AcousticEchoCanceler.create(sid);
                        if (echoCanceler != null) echoCanceler.setEnabled(true);
                    }
                } catch (Throwable ignored) {}
                try {
                    if (NoiseSuppressor.isAvailable()) {
                        noiseSuppressor = NoiseSuppressor.create(sid);
                        if (noiseSuppressor != null) noiseSuppressor.setEnabled(true);
                    }
                } catch (Throwable ignored) {}
                try {
                    if (AutomaticGainControl.isAvailable()) {
                        gainControl = AutomaticGainControl.create(sid);
                        if (gainControl != null) gainControl.setEnabled(true);
                    }
                } catch (Throwable ignored) {}

                audioRecord.startRecording();
                byte[] buf = new byte[3200]; // 100ms 16kHz 16-bit mono PCM
                while (liveActive && liveSession != null) {
                    int n = audioRecord.read(buf, 0, buf.length);
                    GeminiClient.LiveWsSession sess = liveSession;
                    if (n > 0 && sess != null) {
                        sess.sendAudio16k(buf, n);
                    }
                }
            } catch (Throwable e) {
                setReplyText("Mikrofon hatası: " + e.getMessage());
            } finally {
                livePumpsRunning = false;
                releaseAudioEffects();
                if (audioRecord != null) {
                    try { audioRecord.stop(); audioRecord.release(); } catch (Throwable ignored) {}
                    audioRecord = null;
                }
            }
        }, "skydive-live-mic").start();

        // Smart change-gated HD screen pump for Gemini Live (< 45 KB frames, sharp readability)
        new Thread(() -> {
            long lastSentMs = 0L;
            while (liveActive && liveSession != null) {
                try {
                    Thread.sleep(1800);
                    GeminiClient.LiveWsSession sess = liveSession;
                    if (!liveActive || sess == null || !sess.isReady()) continue;
                    updateDisplayMetrics();
                    ensureProjectionOrientationMatchesDisplay();
                    Bitmap cur = latestFrameBitmap;
                    long h = ScreenPerception.computePerceptualHash(cur);
                    long now = System.currentTimeMillis();
                    if (cur != null && (ScreenPerception.hammingDistance(h, lastLiveFrameHash) >= 2
                            || (now - lastSentMs) > 6000L)) {
                        SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
                        ScreenPerception.UiSnapshot snap = acc != null
                                ? acc.captureUiSnapshot(screenWidth, screenHeight) : null;
                        latestLiveUiSnapshot = snap;
                        byte[] jpg = ScreenPerception.encodeAnnotatedJpeg(cur, snap, 880, 68, snap != null);
                        if (jpg != null && liveSession != null) {
                            liveSession.sendScreenJpeg(jpg);
                            lastLiveFrameHash = h;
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

    private void releaseAudioEffects() {
        if (echoCanceler != null) {
            try { echoCanceler.release(); } catch (Throwable ignored) {}
            echoCanceler = null;
        }
        if (noiseSuppressor != null) {
            try { noiseSuppressor.release(); } catch (Throwable ignored) {}
            noiseSuppressor = null;
        }
        if (gainControl != null) {
            try { gainControl.release(); } catch (Throwable ignored) {}
            gainControl = null;
        }
    }

    private void stopLiveSession() {
        liveActive = false;
        livePumpsRunning = false;
        if (liveSession != null) {
            GeminiClient.LiveWsSession s = liveSession;
            liveSession = null;
            s.stop();
        }
        if (audioTrack != null) {
            try { audioTrack.stop(); audioTrack.release(); } catch (Throwable ignored) {}
            audioTrack = null;
        }
        refreshModeUi();
    }

    // ==================== LIFECYCLE & NOTIFICATION ====================

    private void createNotifChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "17 AI-First Asistan", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification(String content) {
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openApp, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent showHud = new Intent(this, SkyDiveService.class).setAction(ACTION_SHOW_HUD);
        PendingIntent showPi = PendingIntent.getService(
                this, 1, showHud, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopSvc = new Intent(this, SkyDiveService.class).setAction(ACTION_STOP_SERVICE);
        PendingIntent stopPi = PendingIntent.getService(
                this, 2, stopSvc, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("17 — AI-First Süper Zeka")
                .setContentText(content)
                .setContentIntent(pi)
                .addAction(0, "Göster", showPi)
                .addAction(0, "Durdur", stopPi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        persistentConnected = false;
        ttsSpeaking = false;
        taskCancelRequested = true;
        stopLiveSession();
        stopSttListening();
        stopProjection();
        if (speechRecognizer != null) {
            mainHandler.post(() -> {
                try {
                    if (speechRecognizer != null) {
                        speechRecognizer.destroy();
                        speechRecognizer = null;
                    }
                } catch (Throwable ignored) {}
            });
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
