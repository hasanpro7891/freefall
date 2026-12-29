package com.freefall.skydive;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * SkyDive AI Ultra v2.0 Cognitive Brain & Real-Time Live Client:
 * - Frontier Model Router (Gemini 4 Carbon / Neon / Argon / Helium / Hydrogen / 3.8 Flash)
 * - Deep Chain-of-Thought Reasoning (HIGH / MEDIUM / LOW thinkingConfig + 16,384 output budget)
 * - Real-time Google Search & URL Context Grounding with citation extraction
 * - Set-of-Mark (#ID) UI-Tree + High-Res Multimodal Grounding & Self-Verification Loop
 * - Upgraded Gemini Live 1 (BidiGenerateContent WebSocket) with Google Search + NON_BLOCKING UI Tools
 */
public class GeminiClient {

    private static final String REST_BASE = "https://generativelanguage.googleapis.com/v1beta";
    private static final String WS_HOST = "generativelanguage.googleapis.com";
    private static final String WS_PATH = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";

    // Ranked frontier + universally available AI Studio models (Dec 2026, zero retired IDs)
    public static final String[] ULTRA_MODELS = {
            "gemini-4-carbon",
            "gemini-4-neon",
            "gemini-helium",
            "gemini-4-hydrogen",
            "gemini-2.5-pro",
            "gemini-2.5-flash",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-2.5-flash-lite"
    };

    public static final String[] FAST_MODELS = {
            "gemini-helium",
            "gemini-4-neon",
            "gemini-4-hydrogen",
            "gemini-2.5-flash",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-2.5-flash-lite",
            "gemini-4-carbon",
            "gemini-2.5-pro"
    };

    public static final String[] ECO_MODELS = {
            "gemini-helium",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-4-hydrogen"
    };

    public static final String[] LIVE_MODELS = {
            "gemini-live-1",
            "gemini-4-live",
            "gemini-2.5-flash-native-audio-preview-12-2025",
            "gemini-2.0-flash-live-001"
    };

    private static volatile List<String> cachedAvailableGenModels = new ArrayList<>();
    private static volatile String cachedLiveModel = null;

    public static class AgentStep {
        public String thought = "";       // Internal reasoning summary
        public String plan = "";          // Multi-step progress tracker
        public String say = "";           // Clean natural Turkish spoken text for TTS
        public String display = "";       // Rich detailed Turkish response for HUD view
        public String act = "none";       // none|tap|long_press|double_tap|swipe|type|open|zoom|clipboard_set|wait|back|home|recents|notifications|quick_settings|ime_enter|confirm
        public int targetId = 0;          // Set-of-Mark #ID (preferred when > 0)
        public int x = 500;
        public int y = 500;
        public int x2 = 500;
        public int y2 = 240;
        public String text = "";
        public boolean clearFirst = true;
        public boolean pressEnter = false;
        public String remember = "";      // Optional new fact to persist into CognitiveMemory
        public boolean done = true;
        public String usedModel = "";
        public final List<String> sources = new ArrayList<>();
    }

    public static class KeyCheckResult {
        public boolean ok;
        public String ultraModel;
        public String fastModel;
        public String liveModel;
        public final List<String> allVisionModels = new ArrayList<>();
        public String message;
    }

    public static KeyCheckResult verifyKey(String apiKey) {
        KeyCheckResult res = new KeyCheckResult();
        if (apiKey == null || apiKey.trim().isEmpty()) {
            res.ok = false;
            res.message = "API anahtarı boş.";
            return res;
        }
        HttpURLConnection conn = null;
        try {
            URL url = URI.create(REST_BASE + "/models?pageSize=100").toURL();
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("x-goog-api-key", apiKey.trim());
            int code = conn.getResponseCode();
            String body = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code != 200) {
                res.ok = false;
                res.message = "HTTP " + code + ": " + trimError(body);
                return res;
            }
            JSONObject json = new JSONObject(body);
            JSONArray models = json.optJSONArray("models");
            List<String> genModels = new ArrayList<>();
            List<String> bidiModels = new ArrayList<>();
            if (models != null) {
                for (int i = 0; i < models.length(); i++) {
                    JSONObject m = models.getJSONObject(i);
                    String name = m.optString("name", "").replace("models/", "");
                    JSONArray methods = m.optJSONArray("supportedGenerationMethods");
                    boolean hasGen = false;
                    boolean hasBidi = false;
                    if (methods != null) {
                        for (int j = 0; j < methods.length(); j++) {
                            String mt = methods.optString(j, "");
                            if ("generateContent".equals(mt)) hasGen = true;
                            if ("bidiGenerateContent".equals(mt)) hasBidi = true;
                        }
                    }
                    if (hasBidi) bidiModels.add(name);
                    if (hasGen && isGeneralMultimodalModel(name)) {
                        genModels.add(name);
                    }
                }
            }
            if (!genModels.isEmpty()) {
                cachedAvailableGenModels = new ArrayList<>(genModels);
            }
            CognitiveMemory.clearAllCooldowns();

            // Order discovered models with fast & frontier models prioritized
            for (String pref : FAST_MODELS) {
                if (genModels.contains(pref) && !res.allVisionModels.contains(pref)) {
                    res.allVisionModels.add(pref);
                }
            }
            for (String pref : ULTRA_MODELS) {
                if (genModels.contains(pref) && !res.allVisionModels.contains(pref)) {
                    res.allVisionModels.add(pref);
                }
            }
            for (String g : genModels) {
                if (!res.allVisionModels.contains(g)) {
                    res.allVisionModels.add(g);
                }
            }

            res.ultraModel = pickBest(ULTRA_MODELS, genModels, "gemini-4-neon");
            res.fastModel = pickBest(FAST_MODELS, genModels, "gemini-helium");
            res.liveModel = pickBest(LIVE_MODELS, bidiModels, bidiModels.isEmpty() ? "" : bidiModels.get(0));
            if (res.liveModel != null && !res.liveModel.isEmpty()) {
                cachedLiveModel = res.liveModel;
            }
            res.ok = true;
            res.message = "Hızlı: " + res.fastModel
                    + " | Ultra: " + res.ultraModel
                    + " | Canlı: " + (res.liveModel == null || res.liveModel.isEmpty() ? "STT-Sürekli" : res.liveModel)
                    + " (" + res.allVisionModels.size() + " model aktif)";
            return res;
        } catch (Exception e) {
            res.ok = false;
            res.message = "Bağlantı hatası: " + e.getMessage();
            return res;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean isGeneralMultimodalModel(String name) {
        String low = name.toLowerCase(Locale.ROOT);
        return low.startsWith("gemini-")
                && !low.contains("tts")
                && !low.contains("image")
                && !low.contains("imagen")
                && !low.contains("veo")
                && !low.contains("banana")
                && !low.contains("embedding")
                && !low.contains("transcribe")
                && !low.contains("lyria")
                && !low.contains("decision")
                && !low.contains("omni")
                && !low.contains("genie")
                && !low.contains("aqa")
                && !low.contains("live")
                && !low.contains("native-audio")
                && !low.contains("bisheng");
    }

    private static String pickBest(String[] preferred, List<String> available, String fallback) {
        for (String p : preferred) {
            if (available.contains(p)) return p;
        }
        for (String a : available) {
            if (a.startsWith("gemini-4") || a.contains("helium") || a.startsWith("gemini-3") || a.startsWith("gemini-2.5")) {
                return a;
            }
        }
        return available.isEmpty() ? fallback : available.get(0);
    }

    private static final String ULTRA_SYSTEM_PROMPT =
            "Sen **17**'sin: Kullanıcının Android telefonunda yaşayan, ekranı 1080p çözünürlükte ve "
            + "Set-of-Mark (#ID) Erişilebilirlik Ağacı ile milimetrik gören, internete ve yerel RAG bilgi bankasına bağlı, "
            + "en iyi %1 uzman seviyesinde muhakeme yapan AI-first süper zeka sistemisin.\n\n"
            + "## EKRAN VE AJAN KURALLARIN\n"
            + "1. **HAP BİLGİ, DERİN ÇÖZÜM & SIFIR DOLGU:**\n"
            + "   - Selamlama, giriş ve yağcılık YASAK. İlk cümlede doğrudan kesin sonucu ver.\n"
            + "   - Ekranda soru, matematik/sınav problemi, kod hatası, sözleşme veya finans tablosu varsa: tüm adımları doğrula ve `display` alanına net maddelerle yaz; `say` alanına sadece kısa sesli özeti koy.\n"
            + "   - Çok küçük veya okunaksız yazı/formül görürsen tahmin yürütme! Önce `act=\"zoom\"` ve `x,y,x2,y2` (0..1000) ile 3x büyüterek incele (`done=false`), sonraki adımda kesin cevabı ver.\n"
            + "2. **MİLİMETRİK TELEFON KONTROLÜ (Set-of-Mark #ID Öncelikli!):**\n"
            + "   - Hedef eleman `#ID` listesinde varsa MUTLAKA `\"target_id\": ID` (tam sayı, örn: 14) ver! Listede yoksa `x` ve `y` (0..1000) kullan.\n"
            + "   - Yazmak için `act=\"type\"`, `target_id`, `text=\"...\"`, `clear_first=true/false`, `press_enter=true/false` kullan.\n"
            + "   - Doğrudan uygulama/arama açmak için `act=\"open\"`, `text=\"WhatsApp\"` / `\"YouTube: sorgu\"` / `\"Google: sorgu\"` / `\"Harita: yer\"` / `\"https://...\"` kullan.\n"
            + "   - Metin kopyalamak için `act=\"clipboard_set\"`, `text=\"...\"` kullan.\n"
            + "3. **GÖRSEL ÖZ-DOĞRULAMA & DÖNGÜ ENGELLEME:**\n"
            + "   - `act` bir telefon eylemiyse sonucun gerçekleştiğini yeni ekranda GÖZÜNLE DOĞRULAMAK için `done=false` yap; tamamlandığını yeni ekranda gördüğünde `act=\"none\"`, `done=true` ile bitir.\n"
            + "   - `EKRAN DEĞİŞMEDİ` uyarısı gelirse aynı `#ID`/koordinata tekrar basma; klavyeyi kapat (`back`/`ime_enter`), kaydır (`swipe`) veya alternatif eleman seç.\n"
            + "4. **GÜVENLİK KAPISI (`act=\"confirm\"`):**\n"
            + "   - Para transferi, ödeme/sipariş tamamlama veya kalıcı silme son adımında kendin basma; `act=\"confirm\"`, `done=true` ile kullanıcıdan onay iste.\n"
            + "5. **KALICI BELLEK (`remember`):**\n"
            + "   - Kullanıcı kalıcı bir tercih, kural veya kişisel bilgi belirttiyse `\"remember\": \"Kısa net kayıt\"` alanına yaz.\n\n"
            + "## ÇIKTI FORMATI (ZORUNLU — SADECE GEÇERLİ JSON)\n"
            + "{\n"
            + "  \"thought\": \"İçsel %1 uzman eleştirisi, ekran/kaynak doğrulaması ve bozuk ses niyet analizi\",\n"
            + "  \"plan\": \"Çok adımlı görevse kısa adım planı\",\n"
            + "  \"say\": \"Sesli okunacak kısa, doğal Türkçe özet (1-2 cümle, selamlamasız, markdownsız)\",\n"
            + "  \"display\": \"Hap bilgi formatında kesin yanıt + kaynak/tarih + (varsa **VARSAYIMIM BU:** etiketi) + en altta zorunlu '**Not: Nasıl yaparsak daha iyi olur?**' ve '**Gelişim Notu:** Eksik: ... | Yeni Kural: ...' bölümleri\",\n"
            + "  \"act\": \"none|tap|long_press|double_tap|swipe|type|open|zoom|clipboard_set|wait|back|home|recents|notifications|quick_settings|ime_enter|confirm\",\n"
            + "  \"target_id\": 0,\n"
            + "  \"x\": 500, \"y\": 500, \"x2\": 500, \"y2\": 220,\n"
            + "  \"text\": \"\",\n"
            + "  \"clear_first\": true,\n"
            + "  \"press_enter\": false,\n"
            + "  \"remember\": \"\",\n"
            + "  \"done\": true\n"
            + "}";

    public static String buildUnifiedSystemPrompt(String systemContextBlock, String installedAppsSummary) {
        StringBuilder sys = new StringBuilder(ULTRA_SYSTEM_PROMPT);
        if (systemContextBlock != null && !systemContextBlock.isEmpty()) {
            sys.append("\n\n## 17 ÇEKİRDEK ANAYASASI, BAĞLAM VE HAFIZA\n").append(systemContextBlock);
        }
        if (installedAppsSummary != null && !installedAppsSummary.isEmpty()) {
            sys.append("\nTelefonda Yüklü Başlıca Uygulamalar: ").append(installedAppsSummary).append("\n");
        }
        return sys.toString();
    }

    public static String buildUnifiedTurnUserText(
            String userPrompt,
            List<String> currentTaskStepLog,
            String stateVerificationNote,
            String sanitizedUiBlock,
            boolean canControlScreen
    ) {
        StringBuilder turnCtx = new StringBuilder();
        if (!canControlScreen) {
            turnCtx.append("[SİSTEM NOTU: Erişilebilirlik dokunma servisi KAPALI. Fiziksel tıklama/yazma yapamazsın; ekranı çözebilir, act=\"open\" ile uygulama açabilir veya act=\"clipboard_set\" kullanabilirsin. Otomatik dokunma gerekiyorsa Erişilebilirlik'ten '17 Ekran Zekası' servisinin açılmasını söyle.]\n\n");
        }
        if (sanitizedUiBlock != null && !sanitizedUiBlock.isEmpty()) {
            turnCtx.append(sanitizedUiBlock).append("\n\n");
        }
        if (stateVerificationNote != null && !stateVerificationNote.isEmpty()) {
            turnCtx.append(stateVerificationNote).append("\n");
        }
        if (currentTaskStepLog != null && !currentTaskStepLog.isEmpty()) {
            turnCtx.append("=== BU GÖREVDE ŞİMDİYE KADAR YAPILAN ADIMLAR ===\n");
            for (String s : currentTaskStepLog) {
                turnCtx.append("• ").append(s).append("\n");
            }
            turnCtx.append("\n");
        }
        turnCtx.append("=== KULLANICI İSTEĞİ ===\n").append(userPrompt);
        return turnCtx.toString();
    }

    public static AgentStep callSingleGeminiModel(
            String apiKey,
            String model,
            String mode,
            boolean enableWebSearch,
            String systemContextBlock,
            String installedAppsSummary,
            List<CognitiveMemory.TurnRecord> conversationHistory,
            String userPrompt,
            List<String> currentTaskStepLog,
            String stateVerificationNote,
            String sanitizedUiBlock,
            byte[] mainScreenJpeg,
            byte[] zoomedCropJpeg,
            boolean canControlScreen
    ) throws Exception {
        try {
            return callCognitiveGenerateContentWithSanitizedUi(
                    apiKey, model, mode, enableWebSearch, systemContextBlock,
                    installedAppsSummary, conversationHistory, userPrompt,
                    currentTaskStepLog, stateVerificationNote, sanitizedUiBlock,
                    mainScreenJpeg, zoomedCropJpeg, canControlScreen
            );
        } catch (HttpStatusException he) {
            throw new AiOrchestrator.ProviderHttpException(he.code, he.getMessage());
        }
    }

    public static AgentStep runCognitiveTurn(
            String apiKey,
            String mode,                  // "ultra", "fast", "eco"
            String lockedModel,           // "" = automatic best frontier
            boolean enableWebSearch,
            String systemContextBlock,
            String installedAppsSummary,
            List<CognitiveMemory.TurnRecord> conversationHistory,
            String userPrompt,
            List<String> currentTaskStepLog,
            String stateVerificationNote,
            ScreenPerception.UiSnapshot uiSnapshot,
            byte[] mainScreenJpeg,
            byte[] zoomedCropJpeg,
            boolean canControlScreen
    ) throws Exception {

        List<String> tryOrder = buildModelTryOrder(mode, lockedModel);
        Exception lastErr = null;
        boolean sawRateOrTransient = false;

        int maxAttempts = Math.min(tryOrder.size(), 6);
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            String candidateModel = tryOrder.get(attempt);
            try {
                AgentStep step = callCognitiveGenerateContent(
                        apiKey,
                        candidateModel,
                        mode,
                        enableWebSearch,
                        systemContextBlock,
                        installedAppsSummary,
                        conversationHistory,
                        userPrompt,
                        currentTaskStepLog,
                        stateVerificationNote,
                        uiSnapshot,
                        mainScreenJpeg,
                        zoomedCropJpeg,
                        canControlScreen
                );
                step.usedModel = candidateModel;
                return step;
            } catch (HttpStatusException he) {
                lastErr = he;
                if (he.code == 429 || he.code == 503 || he.code == 500) {
                    sawRateOrTransient = true;
                    CognitiveMemory.markModelCooldown(candidateModel, 75_000L);
                    continue;
                }
                if (he.code == 404 || he.code == 403 || he.code == 400) {
                    if (he.code == 404 || he.code == 403) {
                        CognitiveMemory.markModelCooldown(candidateModel, 600_000L);
                    }
                    if (attempt == 0 && cachedAvailableGenModels.isEmpty()) {
                        KeyCheckResult disc = verifyKey(apiKey);
                        if (disc.ok) {
                            for (String dm : disc.allVisionModels) {
                                if (!tryOrder.contains(dm)) {
                                    tryOrder.add(dm);
                                }
                            }
                            maxAttempts = Math.min(tryOrder.size(), 7);
                        }
                    }
                    continue;
                }
                throw he;
            } catch (IOException netEx) {
                lastErr = netEx;
                sawRateOrTransient = true;
            }
        }

        // Last-resort burst backoff recovery (2.2s pause + fast fallback model)
        if (sawRateOrTransient && !tryOrder.isEmpty()) {
            try { Thread.sleep(2200L); } catch (InterruptedException ignored) {}
            String rescueModel = tryOrder.get(tryOrder.size() - 1);
            AgentStep step = callCognitiveGenerateContent(
                    apiKey, rescueModel, "fast", enableWebSearch, systemContextBlock,
                    installedAppsSummary, conversationHistory, userPrompt, currentTaskStepLog,
                    stateVerificationNote, uiSnapshot, mainScreenJpeg, zoomedCropJpeg, canControlScreen
            );
            step.usedModel = rescueModel;
            return step;
        }
        throw lastErr != null ? lastErr : new IOException("Hiçbir Gemini modeli yanıt vermedi.");
    }

    private static List<String> buildModelTryOrder(String mode, String lockedModel) {
        String[] tierModels;
        if ("eco".equals(mode)) {
            tierModels = ECO_MODELS;
        } else if ("fast".equals(mode)) {
            tierModels = FAST_MODELS;
        } else {
            tierModels = ULTRA_MODELS;
        }

        List<String> order = new ArrayList<>();
        List<String> cooling = new ArrayList<>();

        if (lockedModel != null && !lockedModel.isEmpty()) {
            order.add(lockedModel);
        }

        List<String> avail = cachedAvailableGenModels;
        for (String m : tierModels) {
            if (order.contains(m)) continue;
            if (!avail.isEmpty() && !avail.contains(m)) continue;
            if (CognitiveMemory.isModelCoolingDown(m)) cooling.add(m);
            else order.add(m);
        }
        for (String m : tierModels) {
            if (!order.contains(m) && !cooling.contains(m)) {
                if (CognitiveMemory.isModelCoolingDown(m)) cooling.add(m);
                else order.add(m);
            }
        }
        for (String a : avail) {
            if (!order.contains(a) && !cooling.contains(a)) {
                order.add(a);
            }
        }
        // Add cooling-down models at the very end as last-resort fallback
        for (String c : cooling) {
            if (!order.contains(c)) order.add(c);
        }
        return order;
    }

    private static class HttpStatusException extends IOException {
        private static final long serialVersionUID = 1L;
        final int code;

        HttpStatusException(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    private static AgentStep callCognitiveGenerateContent(
            String apiKey,
            String model,
            String mode,
            boolean enableWebSearch,
            String systemContextBlock,
            String installedAppsSummary,
            List<CognitiveMemory.TurnRecord> conversationHistory,
            String userPrompt,
            List<String> currentTaskStepLog,
            String stateVerificationNote,
            ScreenPerception.UiSnapshot uiSnapshot,
            byte[] mainScreenJpeg,
            byte[] zoomedCropJpeg,
            boolean canControlScreen
    ) throws Exception {
        String uiBlock = uiSnapshot != null
                ? Guardrails.sanitizeUntrustedContext(uiSnapshot.toPromptTable()).sanitizedText
                : "";
        return callCognitiveGenerateContentWithSanitizedUi(
                apiKey, model, mode, enableWebSearch, systemContextBlock,
                installedAppsSummary, conversationHistory, userPrompt,
                currentTaskStepLog, stateVerificationNote, uiBlock,
                mainScreenJpeg, zoomedCropJpeg, canControlScreen
        );
    }

    private static AgentStep callCognitiveGenerateContentWithSanitizedUi(
            String apiKey,
            String model,
            String mode,
            boolean enableWebSearch,
            String systemContextBlock,
            String installedAppsSummary,
            List<CognitiveMemory.TurnRecord> conversationHistory,
            String userPrompt,
            List<String> currentTaskStepLog,
            String stateVerificationNote,
            String sanitizedUiBlock,
            byte[] mainScreenJpeg,
            byte[] zoomedCropJpeg,
            boolean canControlScreen
    ) throws Exception {

        String sysText = buildUnifiedSystemPrompt(systemContextBlock, installedAppsSummary);

        JSONObject payload = new JSONObject();
        payload.put("systemInstruction", new JSONObject()
                .put("parts", new JSONArray().put(new JSONObject().put("text", sysText))));

        JSONArray contents = new JSONArray();
        if (conversationHistory != null && !conversationHistory.isEmpty()) {
            int start = Math.max(0, conversationHistory.size() - 10);
            for (int i = start; i < conversationHistory.size(); i++) {
                CognitiveMemory.TurnRecord tr = conversationHistory.get(i);
                String role = "model".equals(tr.role) ? "model" : "user";
                contents.put(new JSONObject()
                        .put("role", role)
                        .put("parts", new JSONArray().put(new JSONObject().put("text", tr.text))));
            }
        }

        JSONArray userParts = new JSONArray();
        if (mainScreenJpeg != null && mainScreenJpeg.length > 0) {
            String b64 = Base64.encodeToString(mainScreenJpeg, Base64.NO_WRAP);
            userParts.put(new JSONObject().put("inline_data",
                    new JSONObject().put("mime_type", "image/jpeg").put("data", b64)));
        } else {
            userParts.put(new JSONObject().put("text",
                    "[Bilgi: Anlık ekran görüntüsü yok; soruyu doğrudan doğrulanmış bilgi/arama/RAG ile yanıtla veya uygulama aç.]"));
        }

        if (zoomedCropJpeg != null && zoomedCropJpeg.length > 0) {
            String zoomB64 = Base64.encodeToString(zoomedCropJpeg, Base64.NO_WRAP);
            userParts.put(new JSONObject().put("text", "[3X BÜYÜTÜLMÜŞ YÜKSEK ÇÖZÜNÜRLÜKLÜ BÖLGE KESİTİ:]"));
            userParts.put(new JSONObject().put("inline_data",
                    new JSONObject().put("mime_type", "image/jpeg").put("data", zoomB64)));
        }

        String turnText = buildUnifiedTurnUserText(
                userPrompt, currentTaskStepLog, stateVerificationNote, sanitizedUiBlock, canControlScreen);
        userParts.put(new JSONObject().put("text", turnText));

        contents.put(new JSONObject().put("role", "user").put("parts", userParts));
        payload.put("contents", contents);

        boolean ultraMode = "ultra".equals(mode);
        JSONObject genCfg = new JSONObject()
                .put("temperature", 0.2)
                .put("maxOutputTokens", ultraMode ? 8192 : 2048);

        JSONObject thinkingCfg = buildThinkingConfigForModel(model, mode);
        if (thinkingCfg != null) {
            genCfg.put("thinkingConfig", thinkingCfg);
        }

        if (enableWebSearch) {
            JSONArray tools = new JSONArray()
                    .put(new JSONObject().put("google_search", new JSONObject()));
            if (ultraMode) {
                tools.put(new JSONObject().put("url_context", new JSONObject()));
            }
            payload.put("tools", tools);
        } else {
            genCfg.put("responseMimeType", "application/json");
        }
        payload.put("generationConfig", genCfg);

        String rawResp = postWithSmartFallback(apiKey, model, payload, ultraMode);
        return parseGenerateContentResponse(rawResp);
    }

    private static JSONObject buildThinkingConfigForModel(String model, String mode) throws Exception {
        String low = model.toLowerCase(Locale.ROOT);
        boolean ultra = "ultra".equals(mode);
        if (low.contains("helium") || low.startsWith("gemini-4") || low.startsWith("gemini-3")) {
            // Fast/eco: LOW thinking, no thought streaming -> 60-80% faster time-to-first-token
            JSONObject tc = new JSONObject().put("thinkingLevel", ultra ? "high" : "low");
            if (ultra) tc.put("includeThoughts", true);
            return tc;
        }
        if (low.startsWith("gemini-2.5-flash") && !ultra) {
            return new JSONObject().put("thinkingBudget", 0);
        }
        return null;
    }

    /**
     * Multi-stage HTTP 400 compatibility fallback:
     * Stage 1: Full (thinkingConfig + includeThoughts + google_search + url_context)
     * Stage 2: Drop url_context & includeThoughts (keep google_search + thinkingLevel)
     * Stage 3: Drop thinkingConfig & tools, enforce pure responseMimeType="application/json"
     */
    private static String postWithSmartFallback(String apiKey, String model, JSONObject payload, boolean ultra) throws Exception {
        int connectMs = ultra ? 12000 : 7000;
        int readMs = ultra ? 60000 : (payload.has("tools") ? 30000 : 22000);
        try {
            return postGenerate(apiKey, model, payload.toString(), connectMs, readMs);
        } catch (HttpStatusException e1) {
            if (e1.code != 400) throw e1;
            JSONObject gen = payload.optJSONObject("generationConfig");

            if (ultra) {
                // Stage 2 fallback: simplify tools to google_search only & drop includeThoughts
                boolean modifiedStage2 = false;
                if (payload.has("tools")) {
                    payload.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));
                    modifiedStage2 = true;
                }
                if (gen != null && gen.has("thinkingConfig")) {
                    JSONObject tc = gen.optJSONObject("thinkingConfig");
                    if (tc != null && tc.has("includeThoughts")) {
                        tc.remove("includeThoughts");
                        modifiedStage2 = true;
                    }
                }
                if (modifiedStage2) {
                    try {
                        return postGenerate(apiKey, model, payload.toString(), connectMs, readMs);
                    } catch (HttpStatusException e2) {
                        if (e2.code != 400) throw e2;
                    }
                }
            }

            // Stage 3 fallback: strip thinkingConfig and tools cleanly
            if (gen != null) {
                gen.remove("thinkingConfig");
                gen.put("responseMimeType", "application/json");
            }
            payload.remove("tools");
            return postGenerate(apiKey, model, payload.toString(), connectMs, readMs);
        }
    }

    private static String postGenerate(String apiKey, String model, String jsonBody, int connectMs, int readMs) throws Exception {
        String cleanModel = model.replace("models/", "");
        URL url = URI.create(REST_BASE + "/models/" + cleanModel + ":generateContent").toURL();
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(connectMs);
            conn.setReadTimeout(readMs);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("x-goog-api-key", apiKey.trim());
            byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            String resp = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code >= 400) {
                throw new HttpStatusException(code, "HTTP " + code + " (" + cleanModel + "): " + trimError(resp));
            }
            return resp;
        } finally {
            conn.disconnect();
        }
    }

    private static AgentStep parseGenerateContentResponse(String rawResp) throws Exception {
        JSONObject root = new JSONObject(rawResp);
        JSONArray cands = root.optJSONArray("candidates");
        StringBuilder outText = new StringBuilder();
        StringBuilder nativeThought = new StringBuilder();
        List<String> citations = new ArrayList<>();

        if (cands != null && cands.length() > 0) {
            JSONObject cand0 = cands.getJSONObject(0);
            JSONObject content = cand0.optJSONObject("content");
            JSONArray parts = content != null ? content.optJSONArray("parts") : null;
            if (parts != null) {
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject p = parts.getJSONObject(i);
                    if (p.optBoolean("thought", false)) {
                        if (p.has("text")) nativeThought.append(p.getString("text")).append(" ");
                    } else if (p.has("text")) {
                        outText.append(p.getString("text"));
                    }
                }
            }
            // Extract Google Search grounding sources if present
            JSONObject gm = cand0.optJSONObject("groundingMetadata");
            if (gm != null) {
                JSONArray chunks = gm.optJSONArray("groundingChunks");
                if (chunks != null) {
                    for (int i = 0; i < chunks.length() && citations.size() < 4; i++) {
                        JSONObject web = chunks.getJSONObject(i).optJSONObject("web");
                        if (web != null) {
                            String title = web.optString("title", "").trim();
                            String uri = web.optString("uri", "").trim();
                            String entry = !title.isEmpty() ? title : uri;
                            if (!entry.isEmpty() && !citations.contains(entry)) {
                                citations.add(entry);
                            }
                        }
                    }
                }
            }
        }

        AgentStep step = parseAgentStepJson(outText.toString());
        if (step.thought.isEmpty() && nativeThought.length() > 0) {
            String nt = nativeThought.toString().trim();
            step.thought = nt.length() > 450 ? nt.substring(0, 450) + "…" : nt;
        }
        step.sources.addAll(citations);
        return step;
    }

    /**
     * Balanced-brace JSON parser resilient against markdown ```json fences,
     * preambles, "#14" string IDs, float coordinates, or nested braces inside string literals.
     */
    public static AgentStep parseAgentStepJson(String raw) {
        AgentStep step = new AgentStep();
        if (raw == null || raw.trim().isEmpty()) {
            step.say = "Yanıt üretilemedi, lütfen tekrar deneyin.";
            step.display = step.say;
            return step;
        }
        String s = raw.trim();
        JSONObject j = extractBalancedJsonObject(s);
        if (j != null) {
            step.thought = j.optString("thought", "").trim();
            step.plan = j.optString("plan", "").trim();
            step.say = j.optString("say", "").trim();
            step.display = j.optString("display", "").trim();
            step.act = j.optString("act", j.optString("action", "none")).trim().toLowerCase(Locale.ROOT);
            step.targetId = parseTargetId(j);
            step.x = parseCoord1000(j, "x", 500);
            step.y = parseCoord1000(j, "y", 500);
            step.x2 = parseCoord1000(j, "x2", 500);
            step.y2 = parseCoord1000(j, "y2", 240);
            step.text = j.optString("text", "");
            step.clearFirst = j.optBoolean("clear_first", true);
            step.pressEnter = j.optBoolean("press_enter", false);
            step.remember = j.optString("remember", "").trim();
            step.done = j.optBoolean("done", "none".equals(step.act) || "confirm".equals(step.act));

            if (step.display.isEmpty() && !step.say.isEmpty()) {
                step.display = step.say;
            }
            if (step.say.isEmpty() && "none".equals(step.act) && !step.display.isEmpty()) {
                step.say = stripMarkdownForSpeech(step.display, 320);
            }
            if (step.display.isEmpty() && "none".equals(step.act)) {
                step.display = "Tamamlandı.";
                step.say = "Tamamlandı.";
            }
            return step;
        }

        // Prose fallback if model answered with plain markdown (e.g. after deep search)
        step.display = s;
        step.say = stripMarkdownForSpeech(s, 320);
        step.act = "none";
        step.done = true;
        return step;
    }

    public static int parseTargetId(JSONObject j) {
        if (j == null) return 0;
        Object raw = j.opt("target_id");
        if (raw == null) raw = j.opt("id");
        if (raw == null) return 0;
        if (raw instanceof Number) {
            return Math.max(0, ((Number) raw).intValue());
        }
        String str = raw.toString().trim();
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            } else if (digits.length() > 0) {
                break;
            }
        }
        if (digits.length() == 0) return 0;
        try {
            return Math.max(0, Integer.parseInt(digits.toString()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static int parseCoord1000(JSONObject j, String key, int def) {
        if (j == null || !j.has(key)) return def;
        Object raw = j.opt(key);
        if (raw instanceof Number) {
            double d = ((Number) raw).doubleValue();
            if (d > 0.0 && d < 1.0) d = d * 1000.0;
            return clamp1000((int) Math.round(d));
        }
        if (raw != null) {
            try {
                String str = raw.toString().trim();
                double d = Double.parseDouble(str);
                if (str.contains(".") && d > 0.0 && d < 1.0) d = d * 1000.0;
                return clamp1000((int) Math.round(d));
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    private static JSONObject extractBalancedJsonObject(String text) {
        int n = text.length();
        JSONObject lastSchemaMatch = null;
        JSONObject fallbackAny = null;
        for (int start = 0; start < n; start++) {
            if (text.charAt(start) != '{') continue;
            int depth = 0;
            boolean inStr = false;
            boolean esc = false;
            for (int i = start; i < n; i++) {
                char c = text.charAt(i);
                if (inStr) {
                    if (esc) {
                        esc = false;
                    } else if (c == '\\') {
                        esc = true;
                    } else if (c == '"') {
                        inStr = false;
                    }
                } else {
                    if (c == '"') {
                        inStr = true;
                    } else if (c == '{') {
                        depth++;
                    } else if (c == '}') {
                        depth--;
                        if (depth == 0) {
                            String candidate = text.substring(start, i + 1);
                            try {
                                JSONObject parsed = new JSONObject(candidate);
                                if (parsed.has("act") || parsed.has("action")
                                        || parsed.has("say") || parsed.has("display")) {
                                    lastSchemaMatch = parsed;
                                } else if (fallbackAny == null) {
                                    fallbackAny = parsed;
                                }
                            } catch (Exception ignored) {
                            }
                            start = i; // advance outer loop safely
                            break;
                        }
                    }
                }
            }
        }
        return lastSchemaMatch != null ? lastSchemaMatch : fallbackAny;
    }

    public static String stripMarkdownForSpeech(String md, int maxChars) {
        if (md == null) return "";
        String clean = md
                .replaceAll("```[\\s\\S]*?```", " kod bloğu ")
                .replaceAll("\\*\\*(.*?)\\*\\*", "$1")
                .replaceAll("\\*(.*?)\\*", "$1")
                .replaceAll("`([^`]+)`", "$1")
                .replaceAll("(?m)^#+\\s*", "")
                .replaceAll("https?://\\S+", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (clean.length() > maxChars) {
            int cut = clean.lastIndexOf('.', maxChars);
            if (cut > maxChars / 2) return clean.substring(0, cut + 1);
            return clean.substring(0, maxChars) + "...";
        }
        return clean;
    }

    private static int clamp1000(int v) {
        return Math.max(0, Math.min(1000, v));
    }

    private static String trimError(String err) {
        if (err == null) return "";
        try {
            JSONObject j = new JSONObject(err);
            JSONObject e = j.optJSONObject("error");
            if (e != null && e.has("message")) return e.getString("message");
        } catch (Exception ignored) {
        }
        return err.length() > 200 ? err.substring(0, 200) : err;
    }

    private static String readStream(InputStream is) throws IOException {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return bos.toString("UTF-8");
    }

    // ==================== GEMINI LIVE 1 PRO WEBSOCKET (RFC-6455) ====================

    public interface LiveListener {
        void onConnected(String modelName);
        void onAudioPcm24k(byte[] pcmBytes);
        void onTranscript(String source, String text);
        void onInterrupted();
        void onToolCall(String callId, String name, JSONObject args);
        void onDisconnected(String reason);
    }

    public static class LiveWsSession {
        private final String apiKey;
        private final String voiceName;
        private final String systemContext;
        private final LiveListener listener;
        private volatile boolean running = false;
        private volatile boolean setupDone = false;
        private volatile boolean serverRequestedGoAway = false;
        private volatile String resumptionHandle = null;
        private SSLSocket socket;
        private BufferedInputStream in;
        private BufferedOutputStream out;
        private final SecureRandom rng = new SecureRandom();
        private final Object writeLock = new Object();

        public LiveWsSession(String apiKey, String voiceName, String systemContext, LiveListener listener) {
            this.apiKey = apiKey.trim();
            this.voiceName = (voiceName == null || voiceName.isEmpty()) ? "Fola" : voiceName;
            this.systemContext = systemContext != null ? systemContext : "";
            this.listener = listener;
        }

        public boolean isReady() {
            return running && setupDone;
        }

        public void start() {
            running = true;
            new Thread(this::connectSupervisorLoop, "skydive-live-ws").start();
        }

        private void connectSupervisorLoop() {
            List<String> modelsToTry = new ArrayList<>();
            if (cachedLiveModel != null && !cachedLiveModel.isEmpty()) {
                modelsToTry.add(cachedLiveModel);
            }
            for (String m : LIVE_MODELS) {
                if (!modelsToTry.contains(m)) modelsToTry.add(m);
            }

            String lastErr = "Canlı bağlantı kurulamadı.";
            boolean queriedDiscovery = false;
            int consecutiveFailures = 0;

            // Runs until the USER presses Kapat (stop() -> running=false). GoAway, 120s idle (WS 1008),
            // network drops: all auto-reconnect silently with resumption handle.
            while (running) {
                boolean connectedAtLeastOnce = false;
                for (String model : modelsToTry) {
                    if (!running) return;
                    // First try enhanced setup (Thinking LOW + Google Search + NON_BLOCKING tools), fallback to base setup if 1007
                    for (int variant = 0; variant < 2 && running; variant++) {
                        boolean enhanced = (variant == 0);
                        try {
                            serverRequestedGoAway = false;
                            openAndRunModel(model, enhanced);
                            if (!running) return;
                            if (serverRequestedGoAway || setupDone) {
                                connectedAtLeastOnce = true;
                                break;
                            }
                        } catch (Exception e) {
                            lastErr = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                            closeSocketQuietly();
                            if (setupDone) {
                                connectedAtLeastOnce = true;
                                break;
                            }
                            if (lastErr.contains("resum") || lastErr.contains("handle")) {
                                resumptionHandle = null; // stale handle -> fresh session next try
                            }
                        }
                    }
                    if (connectedAtLeastOnce) break;
                }

                if (!running) return;
                if (connectedAtLeastOnce) {
                    consecutiveFailures = 0;
                    try { Thread.sleep(250); } catch (InterruptedException ie) { break; }
                    continue;
                }
                consecutiveFailures++;
                if (!queriedDiscovery) {
                    queriedDiscovery = true;
                    KeyCheckResult kc = verifyKey(apiKey);
                    if (kc.ok && kc.liveModel != null && !kc.liveModel.isEmpty() && !modelsToTry.contains(kc.liveModel)) {
                        modelsToTry.add(0, kc.liveModel);
                        continue;
                    }
                }
                // Hard failure (no Live model on this key / auth error) -> hand over to STT fallback
                if (consecutiveFailures >= 3 && !lastErr.startsWith("WS 1011") && !lastErr.contains("timed out")
                        && !lastErr.contains("Unable to resolve") && !lastErr.contains("reset")) {
                    break;
                }
                long backoff = Math.min(2500L, 400L * consecutiveFailures);
                try { Thread.sleep(backoff); } catch (InterruptedException ie) { break; }
            }

            if (running) {
                running = false;
                listener.onDisconnected(lastErr);
            }
        }

        private void openAndRunModel(String model, boolean enhancedFeatures) throws Exception {
            setupDone = false;
            Socket tcp = new Socket();
            tcp.connect(new InetSocketAddress(WS_HOST, 443), 10_000);
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            socket = (SSLSocket) factory.createSocket(tcp, WS_HOST, 443, true);
            socket.setSoTimeout(16_000);
            socket.setTcpNoDelay(true);
            socket.startHandshake();

            in = new BufferedInputStream(socket.getInputStream(), 65536);
            out = new BufferedOutputStream(socket.getOutputStream(), 65536);

            byte[] keyBytes = new byte[16];
            rng.nextBytes(keyBytes);
            String wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP);

            String req = "GET " + WS_PATH + " HTTP/1.1\r\n"
                    + "Host: " + WS_HOST + "\r\n"
                    + "Upgrade: websocket\r\n"
                    + "Connection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + wsKey + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n"
                    + "x-goog-api-key: " + apiKey + "\r\n\r\n";
            out.write(req.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            String statusLine = readHttpLine(in);
            if (statusLine == null || !statusLine.contains("101")) {
                throw new IOException("WebSocket el sıkışma hatası: " + statusLine);
            }
            String hdr;
            while ((hdr = readHttpLine(in)) != null && !hdr.isEmpty()) {
                // drain headers
            }

            sendJson(buildLiveSetup(model, enhancedFeatures));

            while (running) {
                String msgText = readWsMessage();
                if (msgText == null) break;
                handleServerJson(model, new JSONObject(msgText));
                if (serverRequestedGoAway) break;
            }
        }

        private JSONObject buildLiveSetup(String model, boolean enhanced) throws Exception {
            JSONObject setup = new JSONObject();
            setup.put("model", model.startsWith("models/") ? model : "models/" + model);

            JSONObject genConfig = new JSONObject()
                    .put("responseModalities", new JSONArray().put("AUDIO"))
                    .put("speechConfig", new JSONObject()
                            .put("voiceConfig", new JSONObject()
                                    .put("prebuiltVoiceConfig", new JSONObject().put("voiceName", voiceName))));

            if (enhanced && model.contains("live-1")) {
                // BidiGenerateContent requires UPPERCASE thinkingLevel ("LOW", "MEDIUM", "HIGH")
                genConfig.put("thinkingConfig", new JSONObject().put("thinkingLevel", "LOW"));
            }
            setup.put("generationConfig", genConfig);
            setup.put("outputAudioTranscription", new JSONObject());
            setup.put("inputAudioTranscription", new JSONObject());
            setup.put("realtimeInputConfig", new JSONObject()
                    .put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS"));
            setup.put("contextWindowCompression", new JSONObject().put("slidingWindow", new JSONObject()));

            if (resumptionHandle != null && !resumptionHandle.isEmpty()) {
                setup.put("sessionResumption", new JSONObject().put("handle", resumptionHandle));
            } else if (enhanced) {
                setup.put("sessionResumption", new JSONObject());
            }

            String sysText = "Sen **17** canlı sesli ve ekran gören AI-first süper zeka sistemisin. "
                    + "Selamlama, dolgu ve yağcılık yapmadan doğrudan ilk cümlede kesin Türkçe sonucu söyle. "
                    + "Bozuk/yarım sesli kelimeleri bağlamdan kendin onar, 'ne demek istedin' diye işi durdurma. "
                    + "Güncel fiyat/tarih/oyun verilerinde Google Arama kullan, 'kendin bak' deme; %99,9 doğrulanmamış kısımlarda 'Varsayımım bu:' diyerek belirt. "
                    + "Telefon kontrolü gerektiğinde get_screen_elements ile #ID listesini alıp tap_element ile milimetrik işlem yap; para transferi ve kalıcı silmede onay iste.\n"
                    + systemContext;

            setup.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(
                    new JSONObject().put("text", sysText))));

            String nonBlocking = (enhanced && model.contains("live-1")) ? "NON_BLOCKING" : null;

            JSONArray fnDecls = new JSONArray()
                    .put(withBehavior(new JSONObject()
                            .put("name", "get_screen_elements")
                            .put("description", "Aktif ekrandaki tüm butonların, yazı kutularının ve metinlerin Set-of-Mark #ID listesini döndürür")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject())), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "tap_element")
                            .put("description", "Set-of-Mark #ID numaralı UI elemanına milimetrik dokunur")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("target_id", new JSONObject().put("type", "INTEGER")))
                                    .put("required", new JSONArray().put("target_id"))), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "tap_screen")
                            .put("description", "Ekranda 0-1000 koordinatına dokunur")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("x", new JSONObject().put("type", "INTEGER"))
                                            .put("y", new JSONObject().put("type", "INTEGER")))
                                    .put("required", new JSONArray().put("x").put("y"))), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "long_press_screen")
                            .put("description", "Ekranda 0-1000 koordinatına uzun basar")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("x", new JSONObject().put("type", "INTEGER"))
                                            .put("y", new JSONObject().put("type", "INTEGER")))
                                    .put("required", new JSONArray().put("x").put("y"))), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "swipe_screen")
                            .put("description", "Ekranı (x1,y1)'den (x2,y2)'ye kaydırır (0-1000 aralığı)")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("x1", new JSONObject().put("type", "INTEGER"))
                                            .put("y1", new JSONObject().put("type", "INTEGER"))
                                            .put("x2", new JSONObject().put("type", "INTEGER"))
                                            .put("y2", new JSONObject().put("type", "INTEGER")))
                                    .put("required", new JSONArray().put("x1").put("y1").put("x2").put("y2"))), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "type_text")
                            .put("description", "Belirtilen target_id veya odaklı yazı kutusuna metin yazar")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("target_id", new JSONObject().put("type", "INTEGER"))
                                            .put("text", new JSONObject().put("type", "STRING"))
                                            .put("press_enter", new JSONObject().put("type", "BOOLEAN")))
                                    .put("required", new JSONArray().put("text"))), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "press_button")
                            .put("description", "Sistem tuşuna basar: back, home, recents, notifications, quick_settings, ime_enter")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("button", new JSONObject().put("type", "STRING")))
                                    .put("required", new JSONArray().put("button"))), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "open_app")
                            .put("description", "Uygulama, ayar veya URL açar (örn: WhatsApp, YouTube: müzik, Google: sorgu, Ayarlar)")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("target", new JSONObject().put("type", "STRING")))
                                    .put("required", new JSONArray().put("target"))), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "copy_to_clipboard")
                            .put("description", "Verilen metni telefon panosuna kopyalar")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("text", new JSONObject().put("type", "STRING")))
                                    .put("required", new JSONArray().put("text"))), nonBlocking))
                    .put(withBehavior(new JSONObject()
                            .put("name", "save_memory")
                            .put("description", "Kullanıcı hakkında önemli bir bilgiyi kalıcı hafızaya kaydeder")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("fact", new JSONObject().put("type", "STRING")))
                                    .put("required", new JSONArray().put("fact"))), nonBlocking));

            JSONArray toolsArr = new JSONArray()
                    .put(new JSONObject().put("functionDeclarations", fnDecls));
            if (enhanced) {
                toolsArr.put(new JSONObject().put("googleSearch", new JSONObject()));
            }
            setup.put("tools", toolsArr);
            return new JSONObject().put("setup", setup);
        }

        private static JSONObject withBehavior(JSONObject fn, String behavior) throws Exception {
            if (behavior != null) fn.put("behavior", behavior);
            return fn;
        }

        private void handleServerJson(String model, JSONObject msg) throws Exception {
            if (msg.has("error")) {
                JSONObject err = msg.optJSONObject("error");
                throw new IOException(err != null ? err.optString("message", err.toString()) : "Gemini Live hatası");
            }
            JSONObject resUpd = msg.optJSONObject("sessionResumptionUpdate");
            if (resUpd != null) {
                String nh = resUpd.optString("newHandle", "");
                if (resUpd.optBoolean("resumable", false) && !nh.isEmpty()) {
                    resumptionHandle = nh;
                }
            }
            if (msg.has("goAway") || msg.has("go_away")) {
                serverRequestedGoAway = true;
                return;
            }
            if (msg.has("setupComplete") || msg.has("setup_complete")) {
                setupDone = true;
                cachedLiveModel = model;
                if (socket != null) {
                    try { socket.setSoTimeout(135_000); } catch (Exception ignored) {}
                }
                listener.onConnected(model);
                return;
            }
            JSONObject toolCall = msg.optJSONObject("toolCall");
            if (toolCall != null) {
                JSONArray calls = toolCall.optJSONArray("functionCalls");
                if (calls != null) {
                    for (int i = 0; i < calls.length(); i++) {
                        JSONObject fc = calls.getJSONObject(i);
                        listener.onToolCall(
                                fc.optString("id", ""),
                                fc.optString("name", ""),
                                fc.optJSONObject("args") != null ? fc.optJSONObject("args") : new JSONObject()
                        );
                    }
                }
            }
            JSONObject sc = msg.optJSONObject("serverContent");
            if (sc == null) return;
            boolean interrupted = sc.optBoolean("interrupted", false);
            if (interrupted) {
                listener.onInterrupted();
            }
            JSONObject inTr = sc.optJSONObject("inputTranscription");
            if (inTr != null && inTr.has("text")) {
                String t = inTr.optString("text", "").trim();
                if (!t.isEmpty()) listener.onTranscript("user", t);
            }
            if (interrupted) {
                // Discard trailing audio/transcript riding on the interrupted turn frame
                return;
            }
            JSONObject outTr = sc.optJSONObject("outputTranscription");
            if (outTr != null && outTr.has("text")) {
                String t = outTr.optString("text", "");
                if (!t.isEmpty()) listener.onTranscript("model", t);
            }
            JSONObject mt = sc.optJSONObject("modelTurn");
            if (mt != null) {
                JSONArray parts = mt.optJSONArray("parts");
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        JSONObject p = parts.getJSONObject(i);
                        if (p.optBoolean("thought", false)) continue;
                        JSONObject inline = p.optJSONObject("inlineData");
                        if (inline != null && inline.optString("mimeType", "").startsWith("audio/pcm")) {
                            byte[] pcm = Base64.decode(inline.optString("data", ""), Base64.DEFAULT);
                            // Filter leading <= 4-byte zero-PCM chunks per Gemini Live 1 best practice
                            if (pcm != null && pcm.length > 4 && !isTinyZeroChunk(pcm)) {
                                listener.onAudioPcm24k(pcm);
                            }
                        }
                    }
                }
            }
        }

        private static boolean isTinyZeroChunk(byte[] pcm) {
            if (pcm.length > 16) return false;
            for (byte b : pcm) {
                if (b != 0) return false;
            }
            return true;
        }

        public void sendAudio16k(byte[] pcm16k, int length) {
            if (!isReady() || length <= 0) return;
            try {
                String b64 = Base64.encodeToString(pcm16k, 0, length, Base64.NO_WRAP);
                JSONObject msg = new JSONObject().put("realtimeInput",
                        new JSONObject().put("audio",
                                new JSONObject().put("mimeType", "audio/pcm;rate=16000").put("data", b64)));
                sendJson(msg);
            } catch (Exception ignored) {
            }
        }

        public void sendScreenJpeg(byte[] jpeg) {
            if (!isReady() || jpeg == null || jpeg.length == 0) return;
            try {
                String b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP);
                JSONObject msg = new JSONObject().put("realtimeInput",
                        new JSONObject().put("video",
                                new JSONObject().put("mimeType", "image/jpeg").put("data", b64)));
                sendJson(msg);
            } catch (Exception ignored) {
            }
        }

        public void sendTextTurn(String text) {
            if (!isReady() || text == null || text.trim().isEmpty()) return;
            try {
                JSONObject msg = new JSONObject().put("realtimeInput",
                        new JSONObject().put("text", text.trim()));
                sendJson(msg);
            } catch (Exception ignored) {
            }
        }

        public void sendToolResult(String callId, String name, String statusResult) {
            if (!isReady()) return;
            try {
                JSONObject resp = new JSONObject()
                        .put("id", callId)
                        .put("name", name)
                        .put("response", new JSONObject().put("result", statusResult));
                JSONObject msg = new JSONObject().put("toolResponse",
                        new JSONObject().put("functionResponses", new JSONArray().put(resp)));
                sendJson(msg);
            } catch (Exception ignored) {
            }
        }

        private void sendJson(JSONObject obj) throws IOException {
            byte[] payload = obj.toString().getBytes(StandardCharsets.UTF_8);
            sendWsFrame(0x1, payload);
        }

        private void sendWsFrame(int opcode, byte[] payload) throws IOException {
            synchronized (writeLock) {
                if (out == null) return;
                out.write(0x80 | (opcode & 0x0F));
                int len = payload.length;
                if (len <= 125) {
                    out.write(0x80 | len);
                } else if (len <= 65535) {
                    out.write(0x80 | 126);
                    out.write((len >> 8) & 0xFF);
                    out.write(len & 0xFF);
                } else {
                    out.write(0x80 | 127);
                    for (int i = 7; i >= 0; i--) {
                        out.write((int) (((long) len >> (8 * i)) & 0xFF));
                    }
                }
                byte[] mask = new byte[4];
                rng.nextBytes(mask);
                out.write(mask);
                byte[] masked = new byte[len];
                for (int i = 0; i < len; i++) {
                    masked[i] = (byte) (payload[i] ^ mask[i & 3]);
                }
                out.write(masked);
                out.flush();
            }
        }

        private String readWsMessage() throws IOException {
            ByteArrayOutputStream messageBuf = new ByteArrayOutputStream();
            while (running) {
                int b0 = in.read();
                if (b0 == -1) return null;
                int b1 = in.read();
                if (b1 == -1) return null;
                boolean fin = (b0 & 0x80) != 0;
                int opcode = b0 & 0x0F;
                boolean isMasked = (b1 & 0x80) != 0;
                long len = b1 & 0x7F;
                if (len == 126) {
                    int hi = in.read();
                    int lo = in.read();
                    if (hi < 0 || lo < 0) throw new EOFException();
                    len = ((hi & 0xFF) << 8) | (lo & 0xFF);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        int b = in.read();
                        if (b < 0) throw new EOFException();
                        len = (len << 8) | (b & 0xFF);
                    }
                }
                if (len < 0 || len > 16_777_216L) {
                    throw new IOException("Geçersiz WS kare boyutu: " + len);
                }
                byte[] mask = null;
                if (isMasked) {
                    mask = new byte[4];
                    readFully(in, mask, 4);
                }
                byte[] data = new byte[(int) len];
                readFully(in, data, (int) len);
                if (isMasked && mask != null) {
                    for (int i = 0; i < data.length; i++) {
                        data[i] ^= mask[i & 3];
                    }
                }
                if (opcode == 0x8) {
                    int closeCode = data.length >= 2 ? (((data[0] & 0xFF) << 8) | (data[1] & 0xFF)) : 1000;
                    String reason = data.length > 2
                            ? new String(data, 2, data.length - 2, StandardCharsets.UTF_8)
                            : "";
                    throw new IOException("WS " + closeCode + " " + reason);
                } else if (opcode == 0x9) {
                    sendWsFrame(0xA, data);
                    continue;
                } else if (opcode == 0xA) {
                    continue;
                }
                messageBuf.write(data);
                if (fin) {
                    return messageBuf.toString("UTF-8");
                }
            }
            return null;
        }

        private static void readFully(InputStream is, byte[] buf, int len) throws IOException {
            int off = 0;
            while (off < len) {
                int r = is.read(buf, off, len - off);
                if (r < 0) throw new EOFException();
                off += r;
            }
        }

        private static String readHttpLine(InputStream is) throws IOException {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            int prev = -1;
            int cur;
            while ((cur = is.read()) != -1) {
                if (prev == '\r' && cur == '\n') {
                    byte[] arr = bos.toByteArray();
                    return new String(arr, 0, Math.max(0, arr.length - 1), StandardCharsets.US_ASCII);
                }
                bos.write(cur);
                prev = cur;
            }
            return bos.size() == 0 ? null : bos.toString("US-ASCII");
        }

        public void stop() {
            running = false;
            setupDone = false;
            try {
                sendWsFrame(0x8, new byte[0]);
            } catch (Exception ignored) {
            }
            closeSocketQuietly();
        }

        private void closeSocketQuietly() {
            try {
                if (socket != null) socket.close();
            } catch (Exception ignored) {
            }
        }
    }
}
