package com.freefall.skydive;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.projection.MediaProjectionManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * "17" AI-First Super-Intelligence Control Center & Workspace.
 * Architecture:
 * - WCAG 2.2 AA Dark & Light Theme Design System (DesignTokens)
 * - Responsive Mobile 5-Tab Workspace & Tablet/Landscape Split-View
 * - 3-Step First-Launch Onboarding with Starter Tasks
 * - Multi-Provider Key Management: Google Gemini (AIza...), NVIDIA NIM (nvapi-...),
 *   OpenAI-Compatible (sk-... / Ollama), and Anthropic Claude (sk-ant-...)
 * - Active-by-Default Token-Exhaustion Auto-Best-Model Switcher + Manual Model Picker
 * - In-App AI Workspace with Command Palette, Rationale ("Neden?"), Sources, Next Chips & Feedback
 * - Local RAG Document Ingestion/Search + User-Consented SQLite Memory (Delete & JSON Export)
 * - Tool Registry Permission Boundaries + 8-Case Golden Dataset & Security Eval Runner
 */
public class MainActivity extends Activity {

    private static final int REQ_PERMS = 101;
    private static final int REQ_PROJECTION = 102;
    private static final String[] LIVE_VOICES = {"Fola", "Aoede", "Puck", "Kore", "Charon", "Fenrir"};

    private DesignTokens.Palette pal;
    private int activeTab = 0; // 0=Panel, 1=Asistan, 2=Kaynak, 3=Araçlar, 4=Ayarlar
    private boolean isSplitView = false;

    // Header & Navigation Views
    private TextView networkBadgeView;
    private Button headerModelBtn;
    private final Button[] tabButtons = new Button[5];
    private final LinearLayout[] tabContainers = new LinearLayout[5];

    // Tab 0: Dashboard & Observability
    private TextView permStatusView;
    private TextView observabilityStatsView;

    // Tab 1: In-App AI Assistant Workspace
    private EditText chatInputBox;
    private Button chatSendOrStopBtn;
    private TextView chatLoadingBanner;
    private TextView chatAnswerView;
    private TextView chatRationaleView;
    private boolean showChatRationale = false;
    private LinearLayout suggestionChipsRow;
    private TextView sessionHistoryView;
    private volatile boolean workspaceBusy = false;
    private volatile boolean workspaceCancel = false;
    private volatile String lastWorkspacePrompt = "";
    private volatile String lastWorkspaceAnswer = "";
    private volatile long lastWorkspaceMsgId = -1L;

    // Tab 2: Local RAG & Persistent Memory
    private EditText ragTitleInput;
    private EditText ragContentInput;
    private LinearLayout ragDocsListLayout;
    private EditText manualMemoryInput;
    private LinearLayout memoriesListLayout;
    private EditText personaBox;

    // Tab 3: 7 Installed Skill Packs, Tool Registry, Audit Logs & Golden Eval
    private TextView rtkGainBannerView;
    private LinearLayout skillPacksToggleLayout;
    private TextView evalReportView;
    private LinearLayout toolsToggleLayout;
    private TextView auditTraceView;

    // Tab 4: Multi-Provider Settings & OmniRoute Gateway
    private Button autoFailoverBtn;
    private EditText geminiKeyBox;
    private TextView geminiStatusView;
    private EditText nvidiaKeyBox;
    private TextView nvidiaStatusView;
    private EditText omniRouteUrlBox;
    private EditText omniRouteKeyBox;
    private TextView omniRouteStatusView;
    private Button omniRouteToggleBtn;
    private EditText openaiKeyBox;
    private EditText openaiBaseBox;
    private EditText anthropicKeyBox;
    private Button ultraModeBtn;
    private Button fastModeBtn;
    private Button liveModeBtn;
    private Button ecoModeBtn;
    private Button voicePickerBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pal = DesignTokens.palette(this);
        getWindow().setStatusBarColor(pal.bgCanvas);
        getWindow().setNavigationBarColor(pal.bgCanvas);

        isSplitView = getResources().getConfiguration().screenWidthDp >= 640;

        ScrollView rootScroll = new ScrollView(this);
        rootScroll.setBackgroundColor(pal.bgCanvas);
        rootScroll.setFillViewport(true);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(DesignTokens.SPACE_LG);
        outer.setPadding(pad, dp(18), pad, dp(28));
        rootScroll.addView(outer);

        // 1. Top Brand Header + Network Offline/Online Pill + Model Switcher + UI/UX Pro Max Theme Cycler
        outer.addView(buildTopHeader());

        // 2. First-Launch 3-Step Onboarding Card (if not dismissed yet)
        if (!DesignTokens.isOnboardingDone(this)) {
            outer.addView(buildOnboardingCard(), topMarginLp(10));
        }

        // 3. Accessible Navigation Tab Bar
        outer.addView(buildTabNavigationRow(), topMarginLp(12));

        // 4. Build All 5 Domain Views
        tabContainers[0] = buildDashboardTab();
        tabContainers[1] = buildWorkspaceTab();
        tabContainers[2] = buildRagAndMemoryTab();
        tabContainers[3] = buildToolsAndEvalTab();
        tabContainers[4] = buildSettingsTab();

        if (isSplitView) {
            // Desktop / Tablet Split-View: Left column shows active management tab, Right column keeps AI Workspace open!
            LinearLayout splitRow = new LinearLayout(this);
            splitRow.setOrientation(LinearLayout.HORIZONTAL);

            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.addView(tabContainers[0]);
            leftCol.addView(tabContainers[2]);
            leftCol.addView(tabContainers[3]);
            leftCol.addView(tabContainers[4]);

            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f);
            leftLp.rightMargin = dp(12);
            splitRow.addView(leftCol, leftLp);

            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.95f);
            splitRow.addView(tabContainers[1], rightLp);

            outer.addView(splitRow, topMarginLp(12));
        } else {
            for (LinearLayout tc : tabContainers) {
                outer.addView(tc, topMarginLp(12));
            }
        }

        setContentView(rootScroll);
        ensureDefaultConfig();
        selectTab(0);
        refreshAllDynamicViews();
        requestAudioAndNotifPerms();
        autoDiscoverModelsSilently();
    }

    // ==================== HEADER, ONBOARDING & NAVIGATION ====================

    private LinearLayout buildTopHeader() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        // Geometric "17" Brand Emblem + Title
        TextView logoBadge = new TextView(this);
        logoBadge.setText("17");
        logoBadge.setTextColor(Color.WHITE);
        logoBadge.setTextSize(18f);
        logoBadge.setTypeface(Typeface.DEFAULT_BOLD);
        logoBadge.setGravity(Gravity.CENTER);
        logoBadge.setPadding(dp(12), dp(6), dp(12), dp(6));
        logoBadge.setBackground(DesignTokens.surfaceDrawable(this, pal.accentPrimary, pal.borderFocus, DesignTokens.RADIUS_MD));
        topRow.addView(logoBadge);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(10), 0, dp(6), 0);

        TextView title = new TextView(this);
        title.setText("17 — AI-First Süper Zeka");
        title.setTextColor(pal.textPrimary);
        title.setTextSize(18.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Gemini 4 · NVIDIA NIM · OmniRoute · RTK · 7 Repo Kurulu");
        sub.setTextColor(pal.textMuted);
        sub.setTextSize(11.5f);
        titleCol.addView(sub);

        topRow.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button themeBtn = DesignTokens.createPrimaryButton(
                this,
                "🎨 Tema",
                pal.chipFill,
                "UI/UX Pro Max tema paletini değiştir: " + DesignTokens.getThemePresetName(this)
        );
        themeBtn.setTextColor(pal.textPrimary);
        themeBtn.setMinimumHeight(dp(42));
        themeBtn.setOnClickListener(v -> {
            saveProviderInputsSilently();
            DesignTokens.cycleThemePreset(this);
            Toast.makeText(this, "UI/UX Pro Max Tema: " + DesignTokens.getThemePresetName(this), Toast.LENGTH_SHORT).show();
            recreate();
        });
        topRow.addView(themeBtn);
        box.addView(topRow);

        // Status Strip: Network State + Quick 1-Tap Active Model & Failover Switcher
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        networkBadgeView = new TextView(this);
        networkBadgeView.setTextSize(11.5f);
        networkBadgeView.setTypeface(Typeface.DEFAULT_BOLD);
        networkBadgeView.setPadding(dp(10), dp(7), dp(10), dp(7));
        statusRow.addView(networkBadgeView);

        headerModelBtn = new Button(this);
        headerModelBtn.setAllCaps(false);
        headerModelBtn.setTextSize(11.5f);
        headerModelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        headerModelBtn.setTextColor(pal.textPrimary);
        headerModelBtn.setMinimumHeight(dp(40));
        headerModelBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        headerModelBtn.setBackground(DesignTokens.surfaceDrawable(this, pal.bgElevated, pal.borderFocus, DesignTokens.RADIUS_SM));
        headerModelBtn.setContentDescription("Aktif modeli değiştir veya kota durumunu gör");
        headerModelBtn.setOnClickListener(v -> showUnifiedModelSwitcherDialog());
        LinearLayout.LayoutParams hmLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        hmLp.leftMargin = dp(6);
        statusRow.addView(headerModelBtn, hmLp);

        box.addView(statusRow, topMarginLp(8));
        return box;
    }

    private LinearLayout buildOnboardingCard() {
        final LinearLayout card = DesignTokens.createCard(this, pal);
        card.setBackground(DesignTokens.surfaceDrawable(this, pal.bgElevated, pal.borderFocus, DesignTokens.RADIUS_LG));

        card.addView(DesignTokens.createHeading(this, pal, "✨ 3 Adımda 17 Başlangıç Rehberi"));
        TextView steps = DesignTokens.createBody(this, pal,
                "1) Ayarlar sekmesinden Gemini (AIza...) veya NVIDIA NIM (nvapi-...) anahtarınızı girin — birinin token/kotası biterse 17 otomatik en iyi aktif modele geçer.\n"
                + "2) Kaynak sekmesinden not/belge ekleyerek halüsinasyonsuz RAG yanıtları alın.\n"
                + "3) Aşağıdaki hızlı görevlerden birini deneyin veya Yüzen Asistanı başlatın.");
        steps.setPadding(0, dp(6), 0, dp(8));
        card.addView(steps);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        Button tryCalc = DesignTokens.createPrimaryButton(this, "⚡ Örnek: Kredi Maliyeti", pal.accentPrimary, "Örnek kredi taksit hesabı çalıştır");
        tryCalc.setOnClickListener(v -> {
            selectTab(1);
            chatInputBox.setText("50000 TL kredi %4.25 aylık faiz 12 ay taksit toplam faiz maliyeti ve onay engeli nedir?");
            runWorkspaceTurn();
        });
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = dp(6);
        row.addView(tryCalc, lp1);

        Button dismiss = DesignTokens.createPrimaryButton(this, "✓ Rehberi Kapat", pal.accentSuccess, "Başlangıç rehberini kapat");
        dismiss.setOnClickListener(v -> {
            DesignTokens.markOnboardingDone(this);
            card.setVisibility(View.GONE);
        });
        row.addView(dismiss, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        card.addView(row);
        return card;
    }

    private HorizontalScrollView buildTabNavigationRow() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        String[] labels = {"🏠 Panel", "🧠 Asistan", "📚 Kaynak & Bellek", "🛠️ Araç & Eval", "⚙️ Ayarlar"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setText(labels[i]);
            b.setTextSize(12.5f);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setMinimumHeight(dp(48)); // WCAG 2.2 AA touch target
            b.setPadding(dp(14), dp(10), dp(14), dp(10));
            b.setContentDescription(labels[i] + " sekmesi");
            b.setOnClickListener(v -> selectTab(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            row.addView(b, lp);
            tabButtons[i] = b;
        }
        hsv.addView(row);
        return hsv;
    }

    private void selectTab(int index) {
        activeTab = index;
        for (int i = 0; i < tabButtons.length; i++) {
            boolean selected = (i == index) || (isSplitView && i == 1);
            tabButtons[i].setTextColor(selected ? Color.WHITE : pal.textPrimary);
            tabButtons[i].setBackground(DesignTokens.surfaceDrawable(
                    this,
                    selected ? pal.accentPrimary : pal.bgSurface,
                    selected ? pal.borderFocus : pal.borderSubtle,
                    DesignTokens.RADIUS_MD
            ));
        }
        if (isSplitView) {
            int leftActive = (index == 1) ? 0 : index;
            tabContainers[0].setVisibility(leftActive == 0 ? View.VISIBLE : View.GONE);
            tabContainers[1].setVisibility(View.VISIBLE);
            tabContainers[2].setVisibility(leftActive == 2 ? View.VISIBLE : View.GONE);
            tabContainers[3].setVisibility(leftActive == 3 ? View.VISIBLE : View.GONE);
            tabContainers[4].setVisibility(leftActive == 4 ? View.VISIBLE : View.GONE);
        } else {
            for (int i = 0; i < tabContainers.length; i++) {
                tabContainers[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
            }
        }
        refreshAllDynamicViews();
    }

    // ==================== TAB 0: DASHBOARD, LAUNCHER & OBSERVABILITY ====================

    private LinearLayout buildDashboardTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // Primary Launch Card
        LinearLayout hero = DesignTokens.createCard(this, pal);
        hero.addView(DesignTokens.createHeading(this, pal, "🚀 17 Yüzen Ekran & Ses Asistanı"));
        TextView desc = DesignTokens.createBody(this, pal,
                "1080p ekran ve Set-of-Mark (#ID) UI ağacını okur, diğer uygulamaların üzerinde alt panel olarak çalışır, bozuk ses komutlarını onarır ve kota bitiminde en iyi aktif modele otomatik geçer.");
        desc.setPadding(0, dp(6), 0, dp(10));
        hero.addView(desc);

        Button launchBtn = DesignTokens.createPrimaryButton(
                this,
                "🚀 17 Yüzen Asistanı Başlat (1080p HD + Oto Model)",
                pal.accentSuccess,
                "17 yüzen ekran asistanını başlat"
        );
        launchBtn.setTextSize(14.5f);
        launchBtn.setMinimumHeight(dp(54));
        launchBtn.setOnClickListener(v -> launchFloatingAssistant());
        hero.addView(launchBtn);

        LinearLayout secRow = new LinearLayout(this);
        secRow.setOrientation(LinearLayout.HORIZONTAL);

        Button openWorkspaceBtn = DesignTokens.createPrimaryButton(
                this, "💬 Uygulama İçi Asistan", pal.accentPrimary, "Uygulama içi AI çalışma alanını aç");
        openWorkspaceBtn.setOnClickListener(v -> selectTab(1));
        LinearLayout.LayoutParams s1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        s1.rightMargin = dp(6);
        secRow.addView(openWorkspaceBtn, s1);

        Button stopBtn = DesignTokens.createPrimaryButton(
                this, "⏹ Servisi Durdur", pal.accentDanger, "17 arka plan servisini durdur");
        stopBtn.setOnClickListener(v -> {
            stopService(new Intent(this, SkyDiveService.class));
            Toast.makeText(this, "17 yüzen servisi durduruldu.", Toast.LENGTH_SHORT).show();
        });
        secRow.addView(stopBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        hero.addView(secRow, topMarginLp(8));
        col.addView(hero);

        // Permissions & Set-of-Mark Readiness Card
        LinearLayout permCard = DesignTokens.createCard(this, pal);
        permCard.addView(DesignTokens.createHeading(this, pal, "🛡️ Cihaz İzinleri & Ekran Kontrol Hazırlığı"));

        permStatusView = DesignTokens.createBody(this, pal, "");
        permStatusView.setPadding(0, dp(8), 0, dp(8));
        permCard.addView(permStatusView);

        Button accBtn = DesignTokens.createPrimaryButton(
                this, "1) Erişilebilirlik: '17 Ekran Zekası'nı Aç", pal.accentPrimary, "Erişilebilirlik ayarlarını aç");
        accBtn.setOnClickListener(v -> {
            Toast.makeText(this, "İndirilen Uygulamalar -> '17 Ekran Zekası & Otonom Kontrol' servisini AÇIN", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });
        permCard.addView(accBtn);

        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);

        Button ovBtn = DesignTokens.createPrimaryButton(this, "2) Üstte Göster İzni", pal.chipFill, "Üstte gösterme izni ayarlarını aç");
        ovBtn.setTextColor(pal.textPrimary);
        ovBtn.setOnClickListener(v -> startActivity(new Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));
        LinearLayout.LayoutParams pr1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        pr1.rightMargin = dp(6);
        pRow.addView(ovBtn, pr1);

        Button micBtn = DesignTokens.createPrimaryButton(this, "3) Mikrofon İzni", pal.chipFill, "Mikrofon ve bildirim izni iste");
        micBtn.setTextColor(pal.textPrimary);
        micBtn.setOnClickListener(v -> requestAudioAndNotifPerms());
        pRow.addView(micBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        permCard.addView(pRow, topMarginLp(6));
        col.addView(permCard, topMarginLp(12));

        // Observability, Latency, Token & Feedback Metrics Card
        LinearLayout obsCard = DesignTokens.createCard(this, pal);
        obsCard.addView(DesignTokens.createHeading(this, pal, "📊 Gözlemlenebilirlik, Gecikme & Kalite Metrikleri"));
        observabilityStatsView = DesignTokens.createBody(this, pal, "");
        observabilityStatsView.setPadding(0, dp(8), 0, 0);
        obsCard.addView(observabilityStatsView);
        col.addView(obsCard, topMarginLp(12));

        return col;
    }

    // ==================== TAB 1: IN-APP AI WORKSPACE & COMMAND PALETTE ====================

    private LinearLayout buildWorkspaceTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout wsCard = DesignTokens.createCard(this, pal);

        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView hTitle = DesignTokens.createHeading(this, pal, "🧠 17 Çalışma Alanı");
        headRow.addView(hTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button cmdPaletteBtn = DesignTokens.createPrimaryButton(
                this, "⌘ Komut Paleti", pal.chipFill, "Hızlı AI komut paletini aç");
        cmdPaletteBtn.setTextColor(pal.textPrimary);
        cmdPaletteBtn.setMinimumHeight(dp(40));
        cmdPaletteBtn.setOnClickListener(v -> showCommandPaletteDialog());
        headRow.addView(cmdPaletteBtn);
        wsCard.addView(headRow);

        // Input Row
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);

        chatInputBox = makeStyledInput("Sorunuzu, hesabınızı veya görevinizi yazın...", false);
        chatInputBox.setImeOptions(EditorInfo.IME_ACTION_SEND);
        chatInputBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                runWorkspaceTurn();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        inLp.rightMargin = dp(6);
        inputRow.addView(chatInputBox, inLp);

        chatSendOrStopBtn = DesignTokens.createPrimaryButton(this, "Gönder", pal.accentPrimary, "İstemi gönder veya durdur");
        chatSendOrStopBtn.setOnClickListener(v -> {
            if (workspaceBusy) {
                workspaceCancel = true;
                workspaceBusy = false;
                chatLoadingBanner.setVisibility(View.GONE);
                chatSendOrStopBtn.setText("Gönder");
                chatSendOrStopBtn.setBackground(DesignTokens.surfaceDrawable(this, pal.accentPrimary, 0, DesignTokens.RADIUS_MD));
            } else {
                runWorkspaceTurn();
            }
        });
        inputRow.addView(chatSendOrStopBtn);
        wsCard.addView(inputRow, topMarginLp(10));

        // Skeleton / Progressive Step Loading Banner
        chatLoadingBanner = DesignTokens.createStatusBanner(
                this, pal, "⏳ 17 niyet onarımı → yerel RAG & hesaplayıcı → aktif en iyi model doğrulaması çalışıyor...", pal.borderFocus);
        chatLoadingBanner.setVisibility(View.GONE);
        wsCard.addView(chatLoadingBanner, topMarginLp(8));

        // Answer Surface (with Empty-State Guidance)
        chatAnswerView = DesignTokens.createBody(this, pal,
                "Henüz bu oturumda soru sorulmadı.\n"
                + "• Bozuk/eksik yazsanız bile 17 niyetinizi otomatik onarır.\n"
                + "• Doğrulanmamış her tahmin **VARSAYIMIM BU:** etiketiyle ayrılır.\n"
                + "• Başlamak için yukarıya yazın veya '⌘ Komut Paleti'ne dokunun.");
        chatAnswerView.setTextColor(pal.textPrimary);
        chatAnswerView.setPadding(dp(12), dp(12), dp(12), dp(12));
        chatAnswerView.setBackground(DesignTokens.surfaceDrawable(this, pal.bgInput, pal.borderSubtle, DesignTokens.RADIUS_MD));
        wsCard.addView(chatAnswerView, topMarginLp(10));

        // Collapsible "Neden bu yanıtı verdim?" Rationale & Sources Card
        chatRationaleView = DesignTokens.createStatusBanner(this, pal, "", pal.borderFocus);
        chatRationaleView.setVisibility(View.GONE);
        wsCard.addView(chatRationaleView, topMarginLp(8));

        // Next-Step Suggestion Chips
        HorizontalScrollView sugScroll = new HorizontalScrollView(this);
        sugScroll.setHorizontalScrollBarEnabled(false);
        suggestionChipsRow = new LinearLayout(this);
        suggestionChipsRow.setOrientation(LinearLayout.HORIZONTAL);
        sugScroll.addView(suggestionChipsRow);
        wsCard.addView(sugScroll, topMarginLp(8));

        // Action Bar: Rationale, Feedback (+1 / -1), Retry, Copy, Share
        HorizontalScrollView actScroll = new HorizontalScrollView(this);
        actScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);

        actRow.addView(makeActionChip("❓ Neden & Kaynak", () -> {
            showChatRationale = !showChatRationale;
            chatRationaleView.setVisibility(
                    showChatRationale && chatRationaleView.getText().length() > 0 ? View.VISIBLE : View.GONE);
        }));
        actRow.addView(makeActionChip("👍 Faydalı", () -> {
            DatabaseHelper.getInstance(this).recordFeedback(lastWorkspaceMsgId, 1, "Çalışma alanı olumlu", "");
            Toast.makeText(this, "Olumlu geri bildirim kaydedildi.", Toast.LENGTH_SHORT).show();
            refreshAllDynamicViews();
        }));
        actRow.addView(makeActionChip("👎 Düzelt & Öğret", this::showNegativeFeedbackDialog));
        actRow.addView(makeActionChip("🔄 Yeniden Dene", () -> {
            if (!lastWorkspacePrompt.isEmpty() && !workspaceBusy) {
                chatInputBox.setText(lastWorkspacePrompt);
                runWorkspaceTurn();
            }
        }));
        actRow.addView(makeActionChip("📋 Kopyala", () -> {
            if (!lastWorkspaceAnswer.isEmpty()) {
                SkyDiveAccessibilityService.copyToClipboard(this, lastWorkspaceAnswer);
                Toast.makeText(this, "Yanıt panoya kopyalandı.", Toast.LENGTH_SHORT).show();
            }
        }));
        actRow.addView(makeActionChip("📤 Paylaş", () -> {
            if (!lastWorkspaceAnswer.isEmpty()) {
                Intent s = new Intent(Intent.ACTION_SEND);
                s.setType("text/plain");
                s.putExtra(Intent.EXTRA_TEXT, lastWorkspaceAnswer);
                startActivity(Intent.createChooser(s, "17 Yanıtını Paylaş"));
            }
        }));

        actScroll.addView(actRow);
        wsCard.addView(actScroll, topMarginLp(8));
        col.addView(wsCard);

        // SQLite Session History Card
        LinearLayout histCard = DesignTokens.createCard(this, pal);
        LinearLayout hBar = new LinearLayout(this);
        hBar.setOrientation(LinearLayout.HORIZONTAL);
        hBar.setGravity(Gravity.CENTER_VERTICAL);
        hBar.addView(DesignTokens.createHeading(this, pal, "🕓 Oturum Geçmişi (SQLite)"),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button newSessBtn = makeActionChip("➕ Yeni Oturum", () -> {
            DatabaseHelper.getInstance(this).createNewSession("Yeni Çalışma Oturumu");
            CognitiveMemory.clearSessionTurns();
            chatAnswerView.setText("Yeni oturum açıldı. Kalıcı bellek ve RAG dokümanlarınız aktif.");
            refreshAllDynamicViews();
        });
        hBar.addView(newSessBtn);
        histCard.addView(hBar);

        sessionHistoryView = DesignTokens.createBody(this, pal, "");
        sessionHistoryView.setPadding(0, dp(8), 0, 0);
        histCard.addView(sessionHistoryView);
        col.addView(histCard, topMarginLp(12));

        return col;
    }

    private void runWorkspaceTurn() {
        saveProviderInputsSilently();
        final String prompt = chatInputBox.getText().toString().trim();
        if (prompt.isEmpty()) {
            Toast.makeText(this, "Lütfen bir soru veya görev yazın.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!isNetworkOnline()) {
            // Offline graceful degradation: still search local RAG & deterministic math!
            List<RagEngine.RetrievedChunk> localHits = RagEngine.retrieveTopK(this, prompt, 3);
            String mathVal = ToolRegistry.evaluateMathExpression(prompt);
            StringBuilder off = new StringBuilder("📴 **Çevrimdışı Mod:** İnternet bağlantısı yok; bulut modelleri yerine yerel RAG ve deterministik hesaplayıcı çalıştırıldı.\n");
            if (!mathVal.isEmpty()) {
                off.append("\n• Kesin Hesap Sonucu: **").append(mathVal).append("**\n");
            }
            if (!localHits.isEmpty()) {
                off.append("\n• Eşleşen Yerel RAG Kaynakları:\n");
                for (RagEngine.RetrievedChunk rc : localHits) {
                    off.append(rc.citationLabel()).append(": ").append(rc.text).append("\n\n");
                }
            } else if (mathVal.isEmpty()) {
                off.append("\n• Yerel RAG veritabanında eşleşen kaynak bulunamadı. İnternet bağlantınızı açıp tekrar deneyin.");
            }
            lastWorkspaceAnswer = off.toString().trim();
            chatAnswerView.setText(lastWorkspaceAnswer);
            return;
        }
        if (!AiOrchestrator.hasAnyConfiguredKey(this)) {
            selectTab(4);
            Toast.makeText(this, "Önce Ayarlar sekmesinden Gemini (AIza...) veya NVIDIA (nvapi-...) anahtarınızı girin.", Toast.LENGTH_LONG).show();
            return;
        }

        lastWorkspacePrompt = prompt;
        chatInputBox.setText("");
        workspaceBusy = true;
        workspaceCancel = false;
        chatLoadingBanner.setVisibility(View.VISIBLE);
        chatSendOrStopBtn.setText("⏹ Durdur");
        chatSendOrStopBtn.setBackground(DesignTokens.surfaceDrawable(this, pal.accentDanger, 0, DesignTokens.RADIUS_MD));

        final String mode = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .getString(SkyDiveService.KEY_MODE, "fast");
        final long sessionId = DatabaseHelper.getInstance(this).getActiveSessionId();

        new Thread(() -> {
            try {
                SkyDiveAccessibilityService acc = SkyDiveAccessibilityService.getInstance();
                ScreenPerception.UiSnapshot snap = acc != null ? acc.captureUiSnapshot(1080, 2400) : null;
                AiOrchestrator.OrchestratorResult res = AiOrchestrator.orchestrateTurn(
                        MainActivity.this,
                        sessionId,
                        "live".equals(mode) ? "fast" : mode,
                        prompt,
                        new ArrayList<>(),
                        "",
                        snap,
                        null,
                        null,
                        false,
                        true
                );
                if (workspaceCancel) return;
                CognitiveMemory.addTurn("user", prompt);
                CognitiveMemory.addTurn("model", res.step.display);

                runOnUiThread(() -> {
                    lastWorkspaceMsgId = res.persistedMessageId;
                    StringBuilder out = new StringBuilder(res.step.display);
                    if (!res.step.sources.isEmpty()) {
                        out.append("\n\n📚 Doğrulanan Kaynaklar:\n");
                        for (String s : res.step.sources) {
                            out.append("• ").append(s).append("\n");
                        }
                    }
                    lastWorkspaceAnswer = out.toString().trim();
                    chatAnswerView.setText(lastWorkspaceAnswer);
                    chatRationaleView.setText("🔎 Neden bu yanıt?\n" + res.rationale);
                    chatRationaleView.setVisibility(
                            (showChatRationale || !res.failoverNotice.isEmpty()) ? View.VISIBLE : View.GONE);
                    renderSuggestionChips(res.nextSuggestions);
                    refreshAllDynamicViews();
                });
            } catch (Exception e) {
                if (!workspaceCancel) {
                    runOnUiThread(() -> chatAnswerView.setText(
                            "❌ Model yanıtı alınamadı: " + e.getMessage()
                            + "\n\nÇözüm: Üstteki model çipine dokunarak başka bir aktif sağlayıcı/model seçin veya Ayarlar'dan API anahtarınızı doğrulayın."));
                }
            } finally {
                workspaceBusy = false;
                runOnUiThread(() -> {
                    chatLoadingBanner.setVisibility(View.GONE);
                    chatSendOrStopBtn.setText("Gönder");
                    chatSendOrStopBtn.setBackground(DesignTokens.surfaceDrawable(
                            MainActivity.this, pal.accentPrimary, 0, DesignTokens.RADIUS_MD));
                });
            }
        }, "seventeen-workspace-turn").start();
    }

    private void renderSuggestionChips(List<String> suggestions) {
        suggestionChipsRow.removeAllViews();
        if (suggestions == null) return;
        for (final String sug : suggestions) {
            Button chip = makeActionChip("✨ " + sug, () -> {
                chatInputBox.setText(sug);
                runWorkspaceTurn();
            });
            suggestionChipsRow.addView(chip);
        }
    }

    private void showCommandPaletteDialog() {
        final String[] cmds = {
                "💰 Kredi / Taksit Toplam Faiz Maliyeti Hesapla",
                "📚 Yerel RAG Kaynaklarından 17 Kurallarını Sorgula",
                "🎭 Yüz Kimliği Korumalı (Feature Locking) Görsel İstem Hazırla",
                "📅 Android Takvim Etkinliği Taslağı Oluştur",
                "✉️ E-Posta Taslağı Oluştur (Onaylı)",
                "🧪 Altın Veri Seti & Güvenlik Eval Çalıştır (8 Test)",
                "🔄 Aktif Modeli / Sağlayıcıyı Değiştir"
        };
        new AlertDialog.Builder(this)
                .setTitle("⌘ 17 Komut Paleti")
                .setItems(cmds, (d, w) -> {
                    switch (w) {
                        case 0:
                            chatInputBox.setText("100000 TL kredi %3.99 aylık faiz 18 ay taksit toplam faiz maliyeti ve onay şartları nedir?");
                            runWorkspaceTurn();
                            break;
                        case 1:
                            chatInputBox.setText("Yerel RAG kaynaklarına göre 17 sisteminin görsel kimlik koruma ve varsayım etiketi kuralları nelerdir?");
                            runWorkspaceTurn();
                            break;
                        case 2:
                            chatInputBox.setText("Referans yüz fotoğrafındaki göz, burun, çene ve özgün asimetriyi Feature Locking ile %100 sabit tutup sadece kıyafeti koyu lacivert takım elbise ve arka planı İstanbul Boğazı gün batımı yapan üretim istemini hazırla.");
                            runWorkspaceTurn();
                            break;
                        case 3:
                            ToolRegistry.openCalendarDraft(this, "17 Planlama Toplantısı", "17 AI-First Çalışma Oturumu", 0L);
                            break;
                        case 4:
                            ToolRegistry.openEmailDraft(this, "", "17 Özeti", lastWorkspaceAnswer);
                            break;
                        case 5:
                            selectTab(3);
                            executeGoldenEvalSuite();
                            break;
                        case 6:
                            showUnifiedModelSwitcherDialog();
                            break;
                    }
                })
                .show();
    }

    private void showNegativeFeedbackDialog() {
        final EditText ruleInput = makeStyledInput("Örn: Yanıtın ilk satırında sadece net rakamı ve resmi kaynağı yaz.", true);
        new AlertDialog.Builder(this)
                .setTitle("👎 17'ye Kalıcı Kural Öğret")
                .setMessage("Bu yanıtta ne eksikti? Yazdığınız kural SQLite kalıcı belleğine kaydedilir ve sonraki tüm yanıtlarda uygulanır:")
                .setView(ruleInput)
                .setPositiveButton("Kaydet & Öğret", (d, w) -> {
                    String rule = ruleInput.getText().toString().trim();
                    DatabaseHelper.getInstance(this).recordFeedback(lastWorkspaceMsgId, -1, rule, rule);
                    Toast.makeText(this, "Yeni kural kalıcı belleğe eklendi!", Toast.LENGTH_SHORT).show();
                    refreshAllDynamicViews();
                })
                .setNegativeButton("İptal", null)
                .show();
    }

    // ==================== TAB 2: LOCAL RAG & PERSISTENT MEMORY ====================

    private LinearLayout buildRagAndMemoryTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // 1. RAG Document Ingestion & Indexed Sources Card
        LinearLayout ragCard = DesignTokens.createCard(this, pal);
        ragCard.addView(DesignTokens.createHeading(this, pal, "📚 Yerel RAG Bilgi Bankası (Kaynak Gösterimli)"));
        TextView ragDesc = DesignTokens.createBody(this, pal,
                "Eklediğiniz notlar, kurallar ve dokümanlar cihaz içi SQLite veritabanında örtüşmeli parçalara (chunk) ayrılır ve BM25/TF-IDF hibrit arama ile kaynak etiketli yanıt üretir.");
        ragDesc.setPadding(0, dp(4), 0, dp(8));
        ragCard.addView(ragDesc);

        ragTitleInput = makeStyledInput("Kaynak Başlığı (Örn: Proje Kuralları veya Fiyat Notu)", false);
        ragCard.addView(ragTitleInput);

        ragContentInput = makeStyledInput("Doküman metnini buraya yapıştırın...", true);
        ragCard.addView(ragContentInput, topMarginLp(6));

        Button addRagBtn = DesignTokens.createPrimaryButton(
                this, "📥 Parçala & RAG Veritabanına Kaydet", pal.accentPrimary, "Dokümanı RAG veritabanına ekle");
        addRagBtn.setOnClickListener(v -> {
            String t = ragTitleInput.getText().toString().trim();
            String c = ragContentInput.getText().toString().trim();
            if (c.length() < 10) {
                Toast.makeText(this, "En az 10 karakterlik doküman içeriği girin.", Toast.LENGTH_SHORT).show();
                return;
            }
            RagEngine.addDocument(this, t.isEmpty() ? "Kullanıcı Belgesi" : t, "user_doc", c);
            ragTitleInput.setText("");
            ragContentInput.setText("");
            Toast.makeText(this, "Kaynak parçalandı ve RAG indeksine eklendi!", Toast.LENGTH_SHORT).show();
            refreshAllDynamicViews();
        });
        ragCard.addView(addRagBtn, topMarginLp(8));

        ragDocsListLayout = new LinearLayout(this);
        ragDocsListLayout.setOrientation(LinearLayout.VERTICAL);
        ragCard.addView(ragDocsListLayout, topMarginLp(10));
        col.addView(ragCard);

        // 2. Persistent Memory (Consent, Add, Delete, JSON Export)
        LinearLayout memCard = DesignTokens.createCard(this, pal);
        memCard.addView(DesignTokens.createHeading(this, pal, "🧬 Kalıcı Bellek (Onay, Silme & JSON Dışa Aktarma)"));
        TextView memDesc = DesignTokens.createBody(this, pal,
                "Sohbet içi geçici bağlam oturum sıfırlanınca silinir; buradaki onaylı SQLite bellek kayıtları ise siz silene kadar kalıcıdır ve dış servise izinsiz gönderilmez.");
        memDesc.setPadding(0, dp(4), 0, dp(8));
        memCard.addView(memDesc);

        LinearLayout addMemRow = new LinearLayout(this);
        addMemRow.setOrientation(LinearLayout.HORIZONTAL);
        manualMemoryInput = makeStyledInput("Kalıcı bilgi ekle (Örn: Kodlarda Python 3.12 ve tip kontrolü kullan)", false);
        LinearLayout.LayoutParams mmLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        mmLp.rightMargin = dp(6);
        addMemRow.addView(manualMemoryInput, mmLp);

        Button saveMemBtn = DesignTokens.createPrimaryButton(this, "➕ Ekle", pal.accentSuccess, "Kalıcı belleğe ekle");
        saveMemBtn.setOnClickListener(v -> {
            String f = manualMemoryInput.getText().toString().trim();
            if (f.length() >= 3) {
                DatabaseHelper.getInstance(this).upsertMemory("user_pref", f, true, "manual");
                CognitiveMemory.saveFact(this, f);
                manualMemoryInput.setText("");
                refreshAllDynamicViews();
            }
        });
        addMemRow.addView(saveMemBtn);
        memCard.addView(addMemRow);

        memoriesListLayout = new LinearLayout(this);
        memoriesListLayout.setOrientation(LinearLayout.VERTICAL);
        memCard.addView(memoriesListLayout, topMarginLp(8));

        LinearLayout memActions = new LinearLayout(this);
        memActions.setOrientation(LinearLayout.HORIZONTAL);

        Button exportMemBtn = DesignTokens.createPrimaryButton(
                this, "📤 Belleği JSON Dışa Aktar", pal.chipFill, "Kalıcı belleği JSON olarak dışa aktar");
        exportMemBtn.setTextColor(pal.textPrimary);
        exportMemBtn.setOnClickListener(v -> {
            String json = DatabaseHelper.getInstance(this).exportMemoriesAndFeedbackJson();
            SkyDiveAccessibilityService.copyToClipboard(this, json);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/json");
            share.putExtra(Intent.EXTRA_TEXT, json);
            startActivity(Intent.createChooser(share, "17 Belleğini Dışa Aktar"));
        });
        LinearLayout.LayoutParams ma1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ma1.rightMargin = dp(6);
        memActions.addView(exportMemBtn, ma1);

        Button clearAllMemBtn = DesignTokens.createPrimaryButton(
                this, "🗑️ Tümünü Sil (Onaylı)", pal.accentDanger, "Tüm kalıcı belleği sil");
        clearAllMemBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Kalıcı Belleği Sil")
                .setMessage("Tüm öğrenilmiş tercihler ve geri bildirim kuralları kalıcı olarak silinecek. Onaylıyor musunuz?")
                .setPositiveButton("Evet, Sil", (d, w) -> {
                    DatabaseHelper.getInstance(this).clearAllMemories();
                    CognitiveMemory.clearFacts(this);
                    refreshAllDynamicViews();
                })
                .setNegativeButton("Vazgeç", null)
                .show());
        memActions.addView(clearAllMemBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        memCard.addView(memActions, topMarginLp(8));
        col.addView(memCard, topMarginLp(12));

        // 3. Profile & Extra Custom Directive on top of 17 Master Constitution
        LinearLayout profCard = DesignTokens.createCard(this, pal);
        profCard.addView(DesignTokens.createHeading(this, pal, "👤 Profil & 17 Çekirdek Anayasası Ek Talimatı"));
        TextView constNote = DesignTokens.createBody(this, pal,
                "✅ Aktif Çekirdek Anayasa: Radikal Dürüstlük & Hap Bilgi, Bozuk Ses Onarımı, Zorunlu Araştırma & Tarih, **VARSAYIMIM BU:** Etiketi, Kredi/Faiz Netliği, Yüz Kimliği Koruma (Identity Preservation) ve Yanıt Sonu Gelişim Notu.");
        constNote.setPadding(0, dp(4), 0, dp(8));
        profCard.addView(constNote);

        personaBox = makeStyledInput("Çekirdek Anayasaya ek kişisel talimatınız...", true);
        personaBox.setText(CognitiveMemory.getCustomPersona(this));
        profCard.addView(personaBox);

        Button saveProfBtn = DesignTokens.createPrimaryButton(
                this, "💾 Ek Talimatı Kaydet", pal.accentPrimary, "Ek profil talimatını kaydet");
        saveProfBtn.setOnClickListener(v -> {
            CognitiveMemory.setCustomPersona(this, personaBox.getText().toString());
            Toast.makeText(this, "Ek profil talimatı kaydedildi.", Toast.LENGTH_SHORT).show();
        });
        profCard.addView(saveProfBtn, topMarginLp(8));
        col.addView(profCard, topMarginLp(12));

        return col;
    }

    // ==================== TAB 3: 7 INSTALLED SKILL REPOS, TOOL REGISTRY & GOLDEN EVAL ====================

    private LinearLayout buildToolsAndEvalTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // 0. 7 Installed Repo Skill Packs Manager Card (RTK, Caveman, Superpowers, Karpathy, Ponytail, UI/UX Pro Max, OmniRoute)
        LinearLayout skillsCard = DesignTokens.createCard(this, pal);
        skillsCard.addView(DesignTokens.createHeading(this, pal, "🧩 Kurulu 7 Süper Yetenek Paketi (Aktif Motorlar)"));
        rtkGainBannerView = DesignTokens.createStatusBanner(this, pal, SkillPackRegistry.getRtkGainSummary(this), pal.borderFocus);
        skillsCard.addView(rtkGainBannerView, topMarginLp(8));

        skillPacksToggleLayout = new LinearLayout(this);
        skillPacksToggleLayout.setOrientation(LinearLayout.VERTICAL);
        skillsCard.addView(skillPacksToggleLayout, topMarginLp(8));
        col.addView(skillsCard);

        // 1. Automated 10-Case Golden Eval Runner Card
        LinearLayout evalCard = DesignTokens.createCard(this, pal);
        evalCard.addView(DesignTokens.createHeading(this, pal, "🧪 10'lu Altın Veri Seti, 7 Repo & Güvenlik Eval Sistemi"));
        TextView ed = DesignTokens.createBody(this, pal,
                "Prompt injection kalkanı, PII maskeleme (Gemini + NVIDIA + OmniRoute + IBAN + TC), bozuk ses onarımı, yerel RAG kaynak erişimi, kredi faiz hesabı, onay kapısı, RTK sıkıştırma, 7 yetenek paketi ve kota bitimi otomatik model geçişini tek tıkla doğrular.");
        ed.setPadding(0, dp(4), 0, dp(8));
        evalCard.addView(ed);

        Button runEvalBtn = DesignTokens.createPrimaryButton(
                this, "▶️ 10'lu Altın Eval Testini Çalıştır", pal.accentSuccess, "Altın veri seti değerlendirme testlerini çalıştır");
        runEvalBtn.setOnClickListener(v -> executeGoldenEvalSuite());
        evalCard.addView(runEvalBtn);

        evalReportView = DesignTokens.createStatusBanner(
                this, pal, "Henüz bu oturumda Eval çalıştırılmadı. Doğrulamak için yukarıdaki butona dokunun.", pal.borderSubtle);
        evalCard.addView(evalReportView, topMarginLp(8));
        col.addView(evalCard, topMarginLp(12));

        // 2. Tool Registry & Permission Boundaries
        LinearLayout toolsCard = DesignTokens.createCard(this, pal);
        toolsCard.addView(DesignTokens.createHeading(this, pal, "🛠️ Araç Kayıt Defteri (Tool Registry & Yetki Sınırları)"));
        toolsToggleLayout = new LinearLayout(this);
        toolsToggleLayout.setOrientation(LinearLayout.VERTICAL);
        toolsCard.addView(toolsToggleLayout, topMarginLp(8));
        col.addView(toolsCard, topMarginLp(12));

        // 3. PII-Masked Audit & Tool Trace Log
        LinearLayout auditCard = DesignTokens.createCard(this, pal);
        auditCard.addView(DesignTokens.createHeading(this, pal, "🛡️ PII Maskeli Denetim (Audit) & Araç İzleri"));
        auditTraceView = DesignTokens.createBody(this, pal, "");
        auditTraceView.setPadding(0, dp(8), 0, 0);
        auditCard.addView(auditTraceView);
        col.addView(auditCard, topMarginLp(12));

        return col;
    }

    private void executeGoldenEvalSuite() {
        evalReportView.setText("⏳ Altın veri seti, 7 yetenek motoru ve güvenlik testleri çalıştırılıyor...");
        new Thread(() -> {
            final EvalRunner.SuiteReport rep = EvalRunner.runGoldenSuite(MainActivity.this);
            runOnUiThread(() -> {
                evalReportView.setText(rep.formattedSummary);
                evalReportView.setBackground(DesignTokens.surfaceDrawable(
                        MainActivity.this,
                        pal.bgElevated,
                        rep.passedCount == rep.totalCount ? pal.accentSuccess : pal.accentWarning,
                        DesignTokens.RADIUS_MD
                ));
                refreshAllDynamicViews();
            });
        }).start();
    }

    // ==================== TAB 4: MULTI-PROVIDER SETTINGS (GEMINI + NVIDIA NIM + OMNIROUTE + FAILOVER) ====================

    private LinearLayout buildSettingsTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        SharedPreferences sp = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE);

        // 1. Auto-Switch to Best Available Model Card
        LinearLayout routerCard = DesignTokens.createCard(this, pal);
        routerCard.addView(DesignTokens.createHeading(this, pal, "⚡ Otomatik En İyi Model & Kota Yedekleme Yönlendiricisi"));
        TextView rDesc = DesignTokens.createBody(this, pal,
                "Aktifken tüm tanımlı sağlayıcılarınızı (Google Gemini, NVIDIA NIM, OmniRoute Gateway, OpenAI, Claude) zeka puanına göre sıralar. Seçili modelin token/kotası biterse (HTTP 429/402/503) işlemi kesmeden sıradaki en güçlü aktif modele geçer.");
        rDesc.setPadding(0, dp(4), 0, dp(8));
        routerCard.addView(rDesc);

        autoFailoverBtn = DesignTokens.createPrimaryButton(this, "", pal.accentSuccess, "Otomatik en iyi modele geçiş modunu değiştir");
        autoFailoverBtn.setOnClickListener(v -> {
            boolean next = !AiOrchestrator.isAutoBestModelEnabled(this);
            AiOrchestrator.setAutoBestModelEnabled(this, next);
            if (next) AiOrchestrator.setPinnedRoute(this, "");
            refreshAllDynamicViews();
        });
        routerCard.addView(autoFailoverBtn);

        Button pickModelBtn = DesignTokens.createPrimaryButton(
                this, "🔄 Aktif Modelleri Gör / Manuel Model Seç", pal.chipFill, "Model seçim penceresini aç");
        pickModelBtn.setTextColor(pal.textPrimary);
        pickModelBtn.setOnClickListener(v -> showUnifiedModelSwitcherDialog());
        routerCard.addView(pickModelBtn, topMarginLp(6));
        col.addView(routerCard);

        // 2. Google Gemini API Key Card
        LinearLayout gemCard = DesignTokens.createCard(this, pal);
        gemCard.addView(DesignTokens.createHeading(this, pal, "1) Google Gemini API Anahtarı (AIza...)"));
        geminiKeyBox = makeStyledInput("AIzaSy... Gemini anahtarınızı yapıştırın", false);
        geminiKeyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        geminiKeyBox.setText(sp.getString(SkyDiveService.KEY_API, ""));
        gemCard.addView(geminiKeyBox, topMarginLp(6));

        Button verifyGemBtn = DesignTokens.createPrimaryButton(
                this, "🔑 Gemini Anahtarını Kaydet & Modelleri Keşfet", pal.accentPrimary, "Gemini API anahtarını doğrula");
        verifyGemBtn.setOnClickListener(v -> verifyGeminiOrAutoDetectKey());
        gemCard.addView(verifyGemBtn, topMarginLp(8));

        geminiStatusView = DesignTokens.createBody(this, pal,
                geminiKeyBox.getText().length() > 10 ? "✓ Anahtar kayıtlı." : "Google AI Studio (aistudio.google.com) anahtarı.");
        geminiStatusView.setPadding(0, dp(6), 0, 0);
        gemCard.addView(geminiStatusView);
        col.addView(gemCard, topMarginLp(12));

        // 3. NVIDIA NIM API Key Card (nvapi-...)
        LinearLayout nvCard = DesignTokens.createCard(this, pal);
        nvCard.addView(DesignTokens.createHeading(this, pal, "2) NVIDIA NIM API Anahtarı (nvapi-...)"));
        TextView nvInfo = DesignTokens.createBody(this, pal,
                "build.nvidia.com üzerindeki Nemotron 3.5 Super VL 120B, Qwen 3.5 VL 397B, Kimi K2.5, Llama 3.2 90B Vision ve DeepSeek-R1 modellerini doğrudan çalıştırır.");
        nvInfo.setPadding(0, dp(4), 0, dp(6));
        nvCard.addView(nvInfo);

        nvidiaKeyBox = makeStyledInput("nvapi-... NVIDIA API anahtarınızı yapıştırın", false);
        nvidiaKeyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        nvidiaKeyBox.setText(sp.getString(AiOrchestrator.KEY_NVIDIA_API, ""));
        nvCard.addView(nvidiaKeyBox);

        Button verifyNvBtn = DesignTokens.createPrimaryButton(
                this, "🟢 NVIDIA Anahtarını Kaydet & NIM Modellerini Keşfet", pal.accentSuccess, "NVIDIA NIM API anahtarını doğrula");
        verifyNvBtn.setOnClickListener(v -> saveAndVerifyNvidiaKey());
        nvCard.addView(verifyNvBtn, topMarginLp(8));

        nvidiaStatusView = DesignTokens.createBody(this, pal,
                nvidiaKeyBox.getText().length() > 10 ? "✓ NVIDIA anahtarı kayıtlı." : "build.nvidia.com ücretsiz/ücretli nvapi- anahtarı.");
        nvidiaStatusView.setPadding(0, dp(6), 0, 0);
        nvCard.addView(nvidiaStatusView);
        col.addView(nvCard, topMarginLp(12));

        // 4. OmniRoute Universal AI Gateway Card (cheaper-inference/OmniRoute)
        LinearLayout omniCard = DesignTokens.createCard(this, pal);
        omniCard.addView(DesignTokens.createHeading(this, pal, "3) 🌐 OmniRoute Evrensel AI Gateway (cheaper-inference/OmniRoute)"));
        TextView omniInfo = DesignTokens.createBody(this, pal,
                "Tek OpenAI-uyumlu uç noktadan (/v1/models & /v1/chat/completions) 300+ ücretsiz ve frontier kombo modele (omniroute/auto, claude-sonnet-4-5, gemini-2.5-pro, deepseek-r1) kota duyarlı yönlendirme sağlar.");
        omniInfo.setPadding(0, dp(4), 0, dp(6));
        omniCard.addView(omniInfo);

        omniRouteUrlBox = makeStyledInput("OmniRoute Base URL (Varsayılan: http://127.0.0.1:20128/v1)", false);
        omniRouteUrlBox.setText(sp.getString(AiOrchestrator.KEY_OMNIROUTE_URL, AiOrchestrator.DEFAULT_OMNIROUTE_BASE_URL));
        omniCard.addView(omniRouteUrlBox);

        omniRouteKeyBox = makeStyledInput("OmniRoute API Anahtarı (sk_omni_... veya yerel ağ için boş)", false);
        omniRouteKeyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        omniRouteKeyBox.setText(sp.getString(AiOrchestrator.KEY_OMNIROUTE_API, ""));
        omniCard.addView(omniRouteKeyBox, topMarginLp(6));

        LinearLayout omniBtnRow = new LinearLayout(this);
        omniBtnRow.setOrientation(LinearLayout.HORIZONTAL);

        omniRouteToggleBtn = DesignTokens.createPrimaryButton(this, "", pal.chipFill, "OmniRoute yerel/uzak yönlendiriciyi etkinleştir");
        omniRouteToggleBtn.setOnClickListener(v -> {
            boolean cur = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                    .getBoolean(AiOrchestrator.KEY_OMNIROUTE_ENABLED, false);
            getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                    .edit().putBoolean(AiOrchestrator.KEY_OMNIROUTE_ENABLED, !cur).apply();
            saveProviderInputsSilently();
            refreshAllDynamicViews();
        });
        LinearLayout.LayoutParams ob1 = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ob1.rightMargin = dp(6);
        omniBtnRow.addView(omniRouteToggleBtn, ob1);

        Button verifyOmniBtn = DesignTokens.createPrimaryButton(
                this, "🌐 Kaydet & Test Et", pal.accentPrimary, "OmniRoute Gateway bağlantısını doğrula");
        verifyOmniBtn.setOnClickListener(v -> saveAndVerifyOmniRoute());
        omniBtnRow.addView(verifyOmniBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        omniCard.addView(omniBtnRow, topMarginLp(8));

        omniRouteStatusView = DesignTokens.createBody(this, pal, "Yerel (Termux/PC LAN :20128) veya bulut OmniRoute sunucunuzu bağlayın.");
        omniRouteStatusView.setPadding(0, dp(6), 0, 0);
        omniCard.addView(omniRouteStatusView);
        col.addView(omniCard, topMarginLp(12));

        // 5. Optional OpenAI-Compatible / Local Ollama & Anthropic Claude Card
        LinearLayout extCard = DesignTokens.createCard(this, pal);
        extCard.addView(DesignTokens.createHeading(this, pal, "4) Ek Sağlayıcılar (OpenAI / Yerel Ollama / Anthropic)"));

        openaiKeyBox = makeStyledInput("OpenAI / OpenRouter / Yerel Anahtar (sk-...)", false);
        openaiKeyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        openaiKeyBox.setText(sp.getString(AiOrchestrator.KEY_OPENAI_API, ""));
        extCard.addView(openaiKeyBox, topMarginLp(6));

        openaiBaseBox = makeStyledInput("OpenAI Uyumlu Base URL (Varsayılan: https://api.openai.com/v1)", false);
        openaiBaseBox.setText(sp.getString(AiOrchestrator.KEY_OPENAI_BASE, AiOrchestrator.DEFAULT_OPENAI_BASE_URL));
        extCard.addView(openaiBaseBox, topMarginLp(6));

        anthropicKeyBox = makeStyledInput("Anthropic Claude Anahtarı (sk-ant-...)", false);
        anthropicKeyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        anthropicKeyBox.setText(sp.getString(AiOrchestrator.KEY_ANTHROPIC_API, ""));
        extCard.addView(anthropicKeyBox, topMarginLp(6));

        Button saveExtBtn = DesignTokens.createPrimaryButton(
                this, "💾 Ek Sağlayıcıları Kaydet", pal.chipFill, "Ek model sağlayıcılarını kaydet");
        saveExtBtn.setTextColor(pal.textPrimary);
        saveExtBtn.setOnClickListener(v -> {
            saveProviderInputsSilently();
            AiOrchestrator.clearAllRouteCooldowns();
            refreshAllDynamicViews();
            Toast.makeText(this, "Sağlayıcı anahtarları kaydedildi ve yönlendiriciye eklendi!", Toast.LENGTH_SHORT).show();
        });
        extCard.addView(saveExtBtn, topMarginLp(8));
        col.addView(extCard, topMarginLp(12));

        // 6. Intelligence Mode & Voice Selector Card
        LinearLayout modeCard = DesignTokens.createCard(this, pal);
        modeCard.addView(DesignTokens.createHeading(this, pal, "5) Çalışma Modu & Ses Tonu"));

        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        ultraModeBtn = makeModeTile("🧠 Ultra Zeka\n(Derin Muhakeme)", () -> selectMode("ultra"));
        LinearLayout.LayoutParams m1 = new LinearLayout.LayoutParams(0, dp(56), 1f);
        m1.rightMargin = dp(6);
        r1.addView(ultraModeBtn, m1);

        fastModeBtn = makeModeTile("⚡ Turbo Hız\n(Varsayılan)", () -> selectMode("fast"));
        r1.addView(fastModeBtn, new LinearLayout.LayoutParams(0, dp(56), 1f));
        modeCard.addView(r1, topMarginLp(8));

        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        liveModeBtn = makeModeTile("🔴 Canlı Ses Pro\n(Gemini Live 1)", () -> selectMode("live"));
        LinearLayout.LayoutParams m3 = new LinearLayout.LayoutParams(0, dp(56), 1f);
        m3.rightMargin = dp(6);
        r2.addView(liveModeBtn, m3);

        ecoModeBtn = makeModeTile("🪙 Ekonomik\n(Minimum Token)", () -> selectMode("eco"));
        r2.addView(ecoModeBtn, new LinearLayout.LayoutParams(0, dp(56), 1f));
        modeCard.addView(r2, topMarginLp(6));

        voicePickerBtn = DesignTokens.createPrimaryButton(this, "", pal.chipFill, "Canlı ses tonunu değiştir");
        voicePickerBtn.setTextColor(pal.textPrimary);
        voicePickerBtn.setOnClickListener(v -> cycleLiveVoice());
        modeCard.addView(voicePickerBtn, topMarginLp(8));
        col.addView(modeCard, topMarginLp(12));

        return col;
    }

    // ==================== PROVIDER VERIFICATION & UNIFIED MODEL SWITCHER ====================

    private void saveProviderInputsSilently() {
        SharedPreferences.Editor ed = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE).edit();
        if (geminiKeyBox != null) {
            String gk = geminiKeyBox.getText().toString().trim();
            if (gk.startsWith("nvapi-")) {
                ed.putString(AiOrchestrator.KEY_NVIDIA_API, gk);
                if (nvidiaKeyBox != null && nvidiaKeyBox.getText().toString().trim().isEmpty()) {
                    nvidiaKeyBox.setText(gk);
                }
            } else if (gk.startsWith("sk_omni_") || gk.startsWith("omni_")) {
                ed.putString(AiOrchestrator.KEY_OMNIROUTE_API, gk);
                ed.putBoolean(AiOrchestrator.KEY_OMNIROUTE_ENABLED, true);
                if (omniRouteKeyBox != null && omniRouteKeyBox.getText().toString().trim().isEmpty()) {
                    omniRouteKeyBox.setText(gk);
                }
            } else {
                ed.putString(SkyDiveService.KEY_API, gk);
            }
        }
        if (nvidiaKeyBox != null) {
            String nk = nvidiaKeyBox.getText().toString().trim();
            if (!nk.isEmpty()) ed.putString(AiOrchestrator.KEY_NVIDIA_API, nk);
        }
        if (omniRouteUrlBox != null) {
            String ou = omniRouteUrlBox.getText().toString().trim();
            ed.putString(AiOrchestrator.KEY_OMNIROUTE_URL, ou.isEmpty() ? AiOrchestrator.DEFAULT_OMNIROUTE_BASE_URL : ou);
        }
        if (omniRouteKeyBox != null) {
            String ok = omniRouteKeyBox.getText().toString().trim();
            ed.putString(AiOrchestrator.KEY_OMNIROUTE_API, ok);
            if (!ok.isEmpty()) ed.putBoolean(AiOrchestrator.KEY_OMNIROUTE_ENABLED, true);
        }
        if (openaiKeyBox != null) {
            ed.putString(AiOrchestrator.KEY_OPENAI_API, openaiKeyBox.getText().toString().trim());
        }
        if (openaiBaseBox != null) {
            String bu = openaiBaseBox.getText().toString().trim();
            ed.putString(AiOrchestrator.KEY_OPENAI_BASE, bu.isEmpty() ? AiOrchestrator.DEFAULT_OPENAI_BASE_URL : bu);
        }
        if (anthropicKeyBox != null) {
            ed.putString(AiOrchestrator.KEY_ANTHROPIC_API, anthropicKeyBox.getText().toString().trim());
        }
        ed.apply();
    }

    private void saveAndVerifyOmniRoute() {
        getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .edit().putBoolean(AiOrchestrator.KEY_OMNIROUTE_ENABLED, true).apply();
        saveProviderInputsSilently();
        final String url = AiOrchestrator.getOmniRouteBaseUrl(this);
        final String key = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .getString(AiOrchestrator.KEY_OMNIROUTE_API, "").trim();
        omniRouteStatusView.setText("⏳ OmniRoute Gateway (" + url + "/models) sorgulanıyor...");
        new Thread(() -> {
            final AiOrchestrator.NvidiaVerifyResult r = AiOrchestrator.verifyOmniRouteGateway(MainActivity.this, url, key);
            runOnUiThread(() -> {
                omniRouteStatusView.setText((r.ok ? "✅ " : "⚠️ ") + r.message);
                omniRouteStatusView.setTextColor(r.ok ? pal.accentSuccess : pal.accentWarning);
                refreshAllDynamicViews();
            });
        }).start();
    }

    private void verifyGeminiOrAutoDetectKey() {
        saveProviderInputsSilently();
        final String key = geminiKeyBox.getText().toString().trim();
        if (key.isEmpty()) {
            geminiStatusView.setText("⚠️ Lütfen AIza... (Gemini) veya nvapi-... (NVIDIA) anahtarınızı girin.");
            return;
        }
        if (key.startsWith("nvapi-")) {
            saveAndVerifyNvidiaKey();
            return;
        }
        if (key.startsWith("sk_omni_") || key.startsWith("omni_")) {
            saveAndVerifyOmniRoute();
            return;
        }
        geminiStatusView.setText("⏳ Google sunucularından aktif Gemini 4 & Live modelleri doğrulanıyor...");
        new Thread(() -> {
            final GeminiClient.KeyCheckResult r = GeminiClient.verifyKey(key);
            if (r.ok) {
                CognitiveMemory.saveDiscoveredModels(MainActivity.this, r.allVisionModels);
                AiOrchestrator.clearRouteCooldownsForProvider("gemini");
            }
            runOnUiThread(() -> {
                geminiStatusView.setText((r.ok ? "✅ " : "❌ ") + r.message);
                geminiStatusView.setTextColor(r.ok ? pal.accentSuccess : pal.accentDanger);
                refreshAllDynamicViews();
            });
        }).start();
    }

    private void saveAndVerifyNvidiaKey() {
        saveProviderInputsSilently();
        final String nvKey = AiOrchestrator.getEffectiveKey(this, "nvidia");
        if (nvKey.isEmpty()) {
            nvidiaStatusView.setText("⚠️ Lütfen nvapi-... ile başlayan NVIDIA NIM anahtarınızı yapıştırın.");
            return;
        }
        nvidiaStatusView.setText("⏳ NVIDIA NIM (integrate.api.nvidia.com) modelleri sorgulanıyor...");
        new Thread(() -> {
            final AiOrchestrator.NvidiaVerifyResult r = AiOrchestrator.verifyNvidiaKey(MainActivity.this, nvKey);
            runOnUiThread(() -> {
                nvidiaStatusView.setText((r.ok ? "✅ " : "❌ ") + r.message);
                nvidiaStatusView.setTextColor(r.ok ? pal.accentSuccess : pal.accentDanger);
                refreshAllDynamicViews();
            });
        }).start();
    }

    private void autoDiscoverModelsSilently() {
        final String gemKey = AiOrchestrator.getEffectiveKey(this, "gemini");
        if (gemKey.length() > 15 && CognitiveMemory.getDiscoveredModels(this).isEmpty()) {
            new Thread(() -> {
                GeminiClient.KeyCheckResult r = GeminiClient.verifyKey(gemKey);
                if (r.ok) {
                    CognitiveMemory.saveDiscoveredModels(MainActivity.this, r.allVisionModels);
                    runOnUiThread(this::refreshAllDynamicViews);
                }
            }).start();
        }
        final String nvKey = AiOrchestrator.getEffectiveKey(this, "nvidia");
        if (nvKey.length() > 15) {
            new Thread(() -> {
                AiOrchestrator.NvidiaVerifyResult r = AiOrchestrator.verifyNvidiaKey(MainActivity.this, nvKey);
                if (r.ok) {
                    runOnUiThread(this::refreshAllDynamicViews);
                }
            }).start();
        }
    }

    private void showUnifiedModelSwitcherDialog() {
        saveProviderInputsSilently();
        final List<AiOrchestrator.ModelRoute> routes = AiOrchestrator.listAllConfiguredRoutes(this);
        if (routes.isEmpty()) {
            selectTab(4);
            Toast.makeText(this, "Önce Gemini (AIza...) veya NVIDIA (nvapi-...) API anahtarınızı kaydedin.", Toast.LENGTH_LONG).show();
            return;
        }
        List<String> labels = new ArrayList<>();
        labels.add("⚡ Otomatik En İyi Aktif Model (Token Bitince Anında Geçiş — Önerilen)");
        labels.add("🔄 Tüm Kota / Devre Kesici Beklemelerini Sıfırla");
        for (AiOrchestrator.ModelRoute mr : routes) {
            labels.add(AiOrchestrator.getRouteStatusLabel(mr.routeKey())
                    + " · " + mr.displayBadge()
                    + (mr.supportsVision ? " [Görsel+Metin]" : " [UI-Ağacı+Muhakeme]"));
        }

        new AlertDialog.Builder(this)
                .setTitle("🔄 17 Aktif Model & Kota Yönlendiricisi")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        AiOrchestrator.setPinnedRoute(this, "");
                        AiOrchestrator.setAutoBestModelEnabled(this, true);
                        Toast.makeText(this, "Otomatik En İyi Aktif Model modu etkin!", Toast.LENGTH_SHORT).show();
                    } else if (which == 1) {
                        AiOrchestrator.clearAllRouteCooldowns();
                        Toast.makeText(this, "Tüm model kota sayaçları sıfırlandı.", Toast.LENGTH_SHORT).show();
                    } else {
                        AiOrchestrator.ModelRoute chosen = routes.get(which - 2);
                        AiOrchestrator.setPinnedRoute(this, chosen.routeKey());
                        Toast.makeText(this, "Seçildi: " + chosen.displayBadge(), Toast.LENGTH_SHORT).show();
                    }
                    refreshAllDynamicViews();
                })
                .show();
    }

    // ==================== DYNAMIC VIEW REFRESHERS ====================

    @Override
    protected void onResume() {
        super.onResume();
        refreshAllDynamicViews();
    }

    private void refreshAllDynamicViews() {
        // 1. Network badge
        boolean online = isNetworkOnline();
        if (networkBadgeView != null) {
            networkBadgeView.setText(online ? "🌐 Çevrimiçi" : "📴 Çevrimdışı (RAG)");
            networkBadgeView.setTextColor(Color.WHITE);
            networkBadgeView.setBackground(DesignTokens.surfaceDrawable(
                    this, online ? pal.accentSuccess : pal.accentWarning, 0, DesignTokens.RADIUS_SM));
        }

        // 2. Active Model Summary in Header & Auto-Failover Button
        if (headerModelBtn != null) {
            headerModelBtn.setText("🔄 " + AiOrchestrator.getActiveRouteSummary(this));
        }
        if (autoFailoverBtn != null) {
            boolean autoOn = AiOrchestrator.isAutoBestModelEnabled(this);
            autoFailoverBtn.setText(autoOn
                    ? "✅ Kota Bitince En İyi Aktif Modele Otomatik Geç: AÇIK"
                    : "⚠️ Otomatik Model Geçişi: KAPALI (Dokunarak Açın)");
            autoFailoverBtn.setBackground(DesignTokens.surfaceDrawable(
                    this, autoOn ? pal.accentSuccess : pal.accentWarning, 0, DesignTokens.RADIUS_MD));
        }
        if (omniRouteToggleBtn != null) {
            boolean omOn = !AiOrchestrator.getEffectiveKey(this, "omniroute").isEmpty();
            omniRouteToggleBtn.setText(omOn ? "🟢 OmniRoute: AKTİF" : "⚪ OmniRoute: KAPALI");
            omniRouteToggleBtn.setTextColor(omOn ? Color.WHITE : pal.textPrimary);
            omniRouteToggleBtn.setBackground(DesignTokens.surfaceDrawable(
                    this, omOn ? pal.accentSuccess : pal.chipFill, 0, DesignTokens.RADIUS_MD));
        }
        if (rtkGainBannerView != null) {
            rtkGainBannerView.setText(SkillPackRegistry.getRtkGainSummary(this)
                    + "  |  " + SkillPackRegistry.getActiveSkillsShortSummary(this));
        }

        // 3. Permissions & Observability Metrics
        refreshPermissionStatus();
        refreshObservabilityCard();

        // 4. Session History, RAG Documents, Memories, 7 Skills, Tools & Audit Logs
        refreshSessionHistory();
        refreshRagDocumentsList();
        refreshMemoriesList();
        refreshToolsAndAuditViews();
        refreshModeButtons();
    }

    private boolean isNetworkOnline() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
        } catch (Throwable ignored) {
            return true;
        }
    }

    private void refreshPermissionStatus() {
        if (permStatusView == null) return;
        boolean acc = SkyDiveAccessibilityService.getInstance() != null;
        boolean overlay = Settings.canDrawOverlays(this);
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean keyOk = AiOrchestrator.hasAnyConfiguredKey(this);

        String txt = (keyOk ? "✅" : "⚠️") + " Çoklu Model & OmniRoute: "
                + (keyOk ? ("Hazır (" + AiOrchestrator.listAllConfiguredRoutes(this).size() + " model rotası aktif)")
                         : "Eksik — Ayarlar sekmesinden Gemini, NVIDIA NIM veya OmniRoute açın")
                + "\n" + (acc ? "✅" : "⭐") + " Erişilebilirlik Set-of-Mark (#ID): "
                + (acc ? "AÇIK (Milimetrik okuma & otonom kontrol hazır)" : "KAPALI — Otonom tıklama/yazma için 1. butondan açın")
                + "\n" + (overlay ? "✅" : "⚠️") + " Yüzen Alt Panel (Overlay): " + (overlay ? "Açık" : "Kapalı (2. butondan açın)")
                + "\n" + (mic ? "✅" : "⚠️") + " Mikrofon: " + (mic ? "Açık" : "Kapalı (3. butondan açın)");
        permStatusView.setText(txt);
    }

    private void refreshObservabilityCard() {
        if (observabilityStatsView == null) return;
        DatabaseHelper.ObservabilityStats st = DatabaseHelper.getInstance(this).getObservabilityStats();
        String metrics = "• Toplam AI Yanıtı: " + st.totalMessages
                + "  |  Ort. Gecikme: " + st.avgLatencyMs + " ms"
                + "\n• Tahmini Token Kullanımı: ~" + st.totalTokensEst + " token"
                + "  |  Araç Çağrısı: " + st.totalToolCalls
                + "\n• " + SkillPackRegistry.getRtkGainSummary(this)
                + "\n• Kurulu 7 Repo Motoru: " + SkillPackRegistry.getActiveSkillsShortSummary(this)
                + "  |  Tema: " + DesignTokens.getThemePresetName(this)
                + "\n• Yerel RAG Kaynağı: " + st.ragDocCount + " belge"
                + "  |  Onaylı Kalıcı Bellek: " + st.memoryCount + " kayıt"
                + "\n• Kullanıcı Memnuniyeti: 👍 " + st.positiveFeedback + "  /  👎 " + st.negativeFeedback
                + "  |  Guardrail Koruması: " + st.guardrailBlocks + " olay";
        observabilityStatsView.setText(metrics);
    }

    private void refreshSessionHistory() {
        if (sessionHistoryView == null) return;
        DatabaseHelper db = DatabaseHelper.getInstance(this);
        List<DatabaseHelper.MessageRow> msgs = db.getRecentMessages(db.getActiveSessionId(), 6);
        if (msgs.isEmpty()) {
            sessionHistoryView.setText("Bu oturumda henüz kayıtlı mesaj yok.");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (DatabaseHelper.MessageRow m : msgs) {
            String who = "model".equals(m.role) ? ("17 [" + m.modelUsed + "]") : "Siz";
            String shortTxt = m.content.length() > 140 ? m.content.substring(0, 140) + "…" : m.content;
            sb.append("• ").append(who).append(": ").append(shortTxt.replace('\n', ' ')).append("\n");
        }
        sessionHistoryView.setText(sb.toString().trim());
    }

    private void refreshRagDocumentsList() {
        if (ragDocsListLayout == null) return;
        ragDocsListLayout.removeAllViews();
        List<RagEngine.DocumentInfo> docs = RagEngine.listDocuments(this);
        if (docs.isEmpty()) {
            ragDocsListLayout.addView(DesignTokens.createBody(
                    this, pal, "Henüz RAG dokümanı yok. Yukarıdan ilk belgenizi ekleyin."));
            return;
        }
        for (final RagEngine.DocumentInfo d : docs) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setBackground(DesignTokens.surfaceDrawable(this, pal.bgElevated, pal.borderSubtle, DesignTokens.RADIUS_SM));

            TextView info = DesignTokens.createBody(
                    this, pal, "📄 #" + d.id + " " + d.title + " (" + d.charLength + " kr · " + d.sourceType + ")");
            info.setTextColor(pal.textPrimary);
            row.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button del = makeActionChip("Sil", () -> {
                RagEngine.deleteDocument(this, d.id);
                refreshAllDynamicViews();
            });
            row.addView(del);
            ragDocsListLayout.addView(row, topMarginLp(6));
        }
    }

    private void refreshMemoriesList() {
        if (memoriesListLayout == null) return;
        memoriesListLayout.removeAllViews();
        List<DatabaseHelper.MemoryRow> mems = DatabaseHelper.getInstance(this).listMemories(false);
        if (mems.isEmpty()) {
            memoriesListLayout.addView(DesignTokens.createBody(
                    this, pal, "Kalıcı bellekte henüz kayıt yok. Konuşmalarınızdan veya yukarıdaki kutudan eklenir."));
            return;
        }
        int showCount = Math.min(mems.size(), 10);
        for (int i = 0; i < showCount; i++) {
            final DatabaseHelper.MemoryRow m = mems.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(6), dp(10), dp(6));
            row.setBackground(DesignTokens.surfaceDrawable(this, pal.bgElevated, pal.borderSubtle, DesignTokens.RADIUS_SM));

            TextView tv = DesignTokens.createBody(this, pal, "🧠 [" + m.category + "] " + m.fact);
            tv.setTextColor(pal.textPrimary);
            row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button del = makeActionChip("✕", () -> {
                DatabaseHelper.getInstance(this).deleteMemory(m.id);
                refreshAllDynamicViews();
            });
            row.addView(del);
            memoriesListLayout.addView(row, topMarginLp(5));
        }
    }

    private void refreshToolsAndAuditViews() {
        if (skillPacksToggleLayout != null) {
            skillPacksToggleLayout.removeAllViews();
            for (final SkillPackRegistry.SkillPack pack : SkillPackRegistry.listAllPacks()) {
                final boolean enabled = SkillPackRegistry.isSkillEnabled(this, pack.id);
                String badgeText;
                if ("caveman".equals(pack.id)) {
                    badgeText = SkillPackRegistry.getCavemanLevel(this).toUpperCase();
                } else if ("ponytail".equals(pack.id)) {
                    badgeText = SkillPackRegistry.getPonytailLevel(this).toUpperCase();
                } else {
                    badgeText = enabled ? "AKTİF" : "KAPALI";
                }

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(DesignTokens.surfaceDrawable(this, pal.bgElevated, pal.borderSubtle, DesignTokens.RADIUS_SM));

                TextView label = DesignTokens.createBody(this, pal,
                        pack.titleTr + " [" + pack.repoSlug + "]\n" + pack.summaryTr);
                label.setTextColor(pal.textPrimary);
                row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                Button toggle = DesignTokens.createPrimaryButton(
                        this,
                        badgeText,
                        enabled ? pal.accentSuccess : pal.chipFill,
                        pack.titleTr + " durumunu değiştir"
                );
                if (!enabled) toggle.setTextColor(pal.textPrimary);
                toggle.setMinimumHeight(dp(40));
                toggle.setOnClickListener(v -> {
                    if ("caveman".equals(pack.id)) {
                        SkillPackRegistry.cycleCavemanLevel(this);
                    } else if ("ponytail".equals(pack.id)) {
                        String cur = SkillPackRegistry.getPonytailLevel(this);
                        String next = "off".equals(cur) ? "full" : ("full".equals(cur) ? "ultra" : "off");
                        SkillPackRegistry.setPonytailLevel(this, next);
                    } else {
                        SkillPackRegistry.setSkillEnabled(this, pack.id, !enabled);
                    }
                    refreshAllDynamicViews();
                });
                row.addView(toggle);
                skillPacksToggleLayout.addView(row, topMarginLp(6));
            }
        }

        if (toolsToggleLayout != null) {
            toolsToggleLayout.removeAllViews();
            for (final ToolRegistry.ToolSpec spec : ToolRegistry.listAllTools()) {
                final boolean enabled = ToolRegistry.isToolEnabled(this, spec.name);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(DesignTokens.surfaceDrawable(this, pal.bgElevated, pal.borderSubtle, DesignTokens.RADIUS_SM));

                TextView label = DesignTokens.createBody(this, pal,
                        spec.titleTr + " [" + spec.risk.name() + " · " + spec.timeoutMs + "ms]\n" + spec.description);
                label.setTextColor(pal.textPrimary);
                row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                Button toggle = DesignTokens.createPrimaryButton(
                        this,
                        enabled ? "AÇIK" : "KAPALI",
                        enabled ? pal.accentSuccess : pal.chipFill,
                        spec.titleTr + " yetkisini değiştir"
                );
                if (!enabled) toggle.setTextColor(pal.textPrimary);
                toggle.setMinimumHeight(dp(40));
                toggle.setOnClickListener(v -> {
                    ToolRegistry.setToolEnabled(this, spec.name, !enabled);
                    refreshAllDynamicViews();
                });
                row.addView(toggle);
                toolsToggleLayout.addView(row, topMarginLp(6));
            }
        }
        if (auditTraceView != null) {
            List<String> logs = DatabaseHelper.getInstance(this).getRecentAuditAndToolTraces(10);
            auditTraceView.setText(logs.isEmpty()
                    ? "Henüz araç çağrısı veya güvenlik denetim kaydı oluşmadı."
                    : String.join("\n", logs));
        }
    }

    private void ensureDefaultConfig() {
        SharedPreferences sp = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE);
        if (!sp.contains("upgraded_v5_turbo_connect")) {
            sp.edit()
                    .putString(SkyDiveService.KEY_MODE, "fast")
                    .putBoolean(AiOrchestrator.KEY_AUTO_BEST_MODEL, true)
                    .putBoolean("upgraded_v3_17_defaults", true)
                    .putBoolean("upgraded_v5_turbo_connect", true)
                    .apply();
        }
    }

    private void selectMode(String mode) {
        getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .edit().putString(SkyDiveService.KEY_MODE, mode).apply();
        refreshModeButtons();
    }

    private void refreshModeButtons() {
        if (ultraModeBtn == null) return;
        String m = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                .getString(SkyDiveService.KEY_MODE, "fast");
        styleModeTile(ultraModeBtn, "ultra".equals(m), pal.accentPrimary);
        styleModeTile(fastModeBtn, "fast".equals(m), pal.accentWarning);
        styleModeTile(liveModeBtn, "live".equals(m), pal.accentDanger);
        styleModeTile(ecoModeBtn, "eco".equals(m), pal.accentSuccess);

        if (voicePickerBtn != null) {
            String voice = getSharedPreferences(SkyDiveService.PREFS_NAME, MODE_PRIVATE)
                    .getString(CognitiveMemory.KEY_VOICE_NAME, "Fola");
            voicePickerBtn.setText("🗣️ Canlı Ses Tonu: " + voice + " (Değiştirmek için dokunun)");
        }
    }

    private void styleModeTile(Button b, boolean active, int activeFill) {
        b.setBackground(DesignTokens.surfaceDrawable(
                this, active ? activeFill : pal.bgElevated, active ? pal.borderFocus : pal.borderSubtle, DesignTokens.RADIUS_MD));
        b.setTextColor(active ? Color.WHITE : pal.textPrimary);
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
        refreshModeButtons();
    }

    // ==================== LAUNCH FLOATING 17 OVERLAY SERVICE ====================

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

    private void launchFloatingAssistant() {
        saveProviderInputsSilently();
        if (!AiOrchestrator.hasAnyConfiguredKey(this)) {
            selectTab(4);
            Toast.makeText(this, "Önce Gemini (AIza...) veya NVIDIA NIM (nvapi-...) anahtarınızı girin!", Toast.LENGTH_LONG).show();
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
                headerModelBtn.postDelayed(() -> moveTaskToBack(true), 380L);
            } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                // Still launch floating HUD with microphone + Accessibility UI tree even if screen share was cancelled
                startForegroundService(new Intent(this, SkyDiveService.class));
                Toast.makeText(this, "17 yüzen pencere başlatıldı (ekran görüntüsü Erişilebilirlik üzerinden okunur).", Toast.LENGTH_LONG).show();
                headerModelBtn.postDelayed(() -> moveTaskToBack(true), 380L);
            } else {
                Toast.makeText(this, "Ekran paylaşımı iptal edildi. Uygulama içi 'Asistan' sekmesini kullanmaya devam edebilirsiniz.", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ==================== SMALL ACCESSIBLE UI HELPERS ====================

    private int dp(int v) {
        return DesignTokens.dp(this, v);
    }

    private EditText makeStyledInput(String hint, boolean multiline) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setContentDescription(hint);
        et.setHintTextColor(pal.textMuted);
        et.setTextColor(pal.textPrimary);
        et.setTextSize(13.5f);
        if (multiline) {
            et.setMinLines(2);
            et.setMaxLines(5);
            et.setGravity(Gravity.TOP | Gravity.START);
        } else {
            et.setSingleLine(true);
        }
        et.setPadding(dp(12), dp(11), dp(12), dp(11));
        et.setBackground(DesignTokens.surfaceDrawable(this, pal.bgInput, pal.borderSubtle, DesignTokens.RADIUS_MD));
        return et;
    }

    private Button makeActionChip(String label, Runnable onClick) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setContentDescription(label);
        b.setTextColor(pal.textPrimary);
        b.setTextSize(11.8f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinimumHeight(dp(42));
        b.setPadding(dp(11), dp(6), dp(11), dp(6));
        b.setBackground(DesignTokens.surfaceDrawable(this, pal.chipFill, pal.borderSubtle, DesignTokens.RADIUS_SM));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private Button makeModeTile(String label, Runnable onClick) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setContentDescription(label);
        b.setTextSize(12f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private LinearLayout.LayoutParams topMarginLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }
}
