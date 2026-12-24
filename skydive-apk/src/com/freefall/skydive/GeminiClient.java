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
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

public class GeminiClient {

    private static final String REST_BASE = "https://generativelanguage.googleapis.com/v1beta";
    private static final String WS_HOST = "generativelanguage.googleapis.com";
    private static final String WS_PATH = "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";

    private static final String[] VISION_MODELS = {
            "gemini-3.1-flash-lite",
            "gemini-3.5-flash-lite",
            "gemini-helium",
            "gemini-4-neon",
            "gemini-2.5-flash",
            "gemini-2.0-flash"
    };

    private static final String[] LIVE_MODELS = {
            "gemini-live-1",
            "gemini-4-live",
            "gemini-2.5-flash-native-audio-preview-12-2025",
            "gemini-2.0-flash-live-001"
    };

    private static volatile String cachedVisionModel = null;

    public static class AgentStep {
        public String say = "";
        public String act = "none";
        public int x = 500;
        public int y = 500;
        public int x2 = 500;
        public int y2 = 250;
        public String text = "";
        public boolean done = true;
    }

    public static class KeyCheckResult {
        public boolean ok;
        public String visionModel;
        public String liveModel;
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
            URL url = new URL(REST_BASE + "/models");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("x-goog-api-key", apiKey.trim());
            int code = conn.getResponseCode();
            String body = readStream(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code != 200) {
                res.ok = false;
                res.message = "HTTP " + code + ": API anahtarı doğrulanamadı.";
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
                    if (hasGen && !name.contains("tts") && !name.contains("image")
                            && !name.contains("embedding") && !name.contains("transcribe")) {
                        genModels.add(name);
                    }
                }
            }
            res.visionModel = pickBest(VISION_MODELS, genModels, "gemini-3.1-flash-lite");
            res.liveModel = pickBest(LIVE_MODELS, bidiModels, "gemini-live-1");
            cachedVisionModel = res.visionModel;
            res.ok = true;
            res.message = "Bağlandı! Ekonomik: " + res.visionModel + " | Canlı: " + res.liveModel;
            return res;
        } catch (Exception e) {
            res.ok = false;
            res.message = "Bağlantı hatası: " + e.getMessage();
            return res;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String pickBest(String[] preferred, List<String> available, String fallback) {
        for (String p : preferred) {
            if (available.contains(p)) return p;
        }
        for (String a : available) {
            if (a.contains("flash") || a.contains("helium") || a.contains("live")) return a;
        }
        return available.isEmpty() ? fallback : available.get(0);
    }

    private static final String SYSTEM_PROMPT =
            "Sen SkyDive AI'sın: Kullanıcının Android telefon ekranını gerçek zamanlı gören ve Türkçe konuşan sesli asistansın.\n"
            + "Kurallar:\n"
            + "1. SADECE tek bir geçerli JSON nesnesi döndür (markdown veya açıklama ekleme):\n"
            + "{\"say\":\"Kısa, doğal Türkçe sesli yanıt\",\"act\":\"none|tap|swipe|type|back|home|open\",\"x\":500,\"y\":500,\"x2\":500,\"y2\":200,\"text\":\"\",\"done\":true}\n"
            + "2. Kullanıcı sadece soru soruyorsa veya ekrandakini anlatmanı istiyorsa act=\"none\" ve done=true yap, cevabı say içine yaz.\n"
            + "3. Kullanıcı telefondan bir işlem istediyse (uygulama aç, tıkla, kaydır, yaz):\n"
            + "   - Koordinatlar ekran görüntüsü üzerinde 0..1000 aralığındadır (sol-üst 0,0; sağ-alt 1000,1000).\n"
            + "   - Uygulama veya site açmak için act=\"open\", text=\"YouTube\" veya \"Ayarlar\" veya \"https://...\" kullan.\n"
            + "   - Tıklamak için act=\"tap\", x ve y ver. Kaydırmak için act=\"swipe\", x,y başlangıç ve x2,y2 bitiş ver.\n"
            + "   - Odaklı kutuya yazmak için act=\"type\", text=\"yazılacak metin\" ver.\n"
            + "   - Daha sonraki adımlar gerekiyorsa done=false yap (yeni ekran görüntüsü gelecek); tüm görev bittiyse done=true yap.\n"
            + "4. Çok az token harcamak için say yanıtını öz ve net tut (1-3 cümle).";

    public static AgentStep runEconomicTurn(
            String apiKey,
            String preferredModel,
            String userPrompt,
            List<String> recentHistory,
            byte[] jpegBytes,
            boolean canControlScreen
    ) throws Exception {
        String model = (preferredModel != null && !preferredModel.isEmpty())
                ? preferredModel
                : (cachedVisionModel != null ? cachedVisionModel : VISION_MODELS[0]);

        List<String> tryOrder = new ArrayList<>();
        tryOrder.add(model);
        for (String m : VISION_MODELS) {
            if (!tryOrder.contains(m)) tryOrder.add(m);
        }

        Exception lastErr = null;
        for (int attempt = 0; attempt < Math.min(tryOrder.size(), 4); attempt++) {
            String m = tryOrder.get(attempt);
            try {
                AgentStep step = callGenerateContent(apiKey, m, userPrompt, recentHistory, jpegBytes, canControlScreen);
                cachedVisionModel = m;
                return step;
            } catch (HttpStatusException he) {
                lastErr = he;
                if (he.code == 404 || he.code == 400) {
                    if (attempt == 0) {
                        KeyCheckResult disc = verifyKey(apiKey);
                        if (disc.ok && disc.visionModel != null && !tryOrder.contains(disc.visionModel)) {
                            tryOrder.add(1, disc.visionModel);
                        }
                    }
                    continue;
                }
                throw he;
            }
        }
        throw lastErr != null ? lastErr : new IOException("Model yanıt vermedi.");
    }

    private static class HttpStatusException extends IOException {
        final int code;

        HttpStatusException(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    private static AgentStep callGenerateContent(
            String apiKey,
            String model,
            String userPrompt,
            List<String> recentHistory,
            byte[] jpegBytes,
            boolean canControlScreen
    ) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("systemInstruction", new JSONObject()
                .put("parts", new JSONArray().put(new JSONObject().put("text", SYSTEM_PROMPT))));

        JSONArray userParts = new JSONArray();
        if (jpegBytes != null && jpegBytes.length > 0) {
            String b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP);
            userParts.put(new JSONObject().put("inline_data",
                    new JSONObject().put("mime_type", "image/jpeg").put("data", b64)));
        } else {
            userParts.put(new JSONObject().put("text", "[Not: Ekran paylaşımı şu an kapalı, yalnız sesli/yazılı yanıt ver.]"));
        }

        StringBuilder ctx = new StringBuilder();
        if (!canControlScreen) {
            ctx.append("[Bilgi: Otomatik dokunma servisi kapalı; act=\"none\" veya act=\"open\" kullan ve kullanıcıya söyle.]\n");
        }
        if (recentHistory != null && !recentHistory.isEmpty()) {
            ctx.append("Önceki adımlar:\n");
            int start = Math.max(0, recentHistory.size() - 5);
            for (int i = start; i < recentHistory.size(); i++) {
                ctx.append("- ").append(recentHistory.get(i)).append("\n");
            }
        }
        ctx.append("Kullanıcı isteği: ").append(userPrompt);
        userParts.put(new JSONObject().put("text", ctx.toString()));

        payload.put("contents", new JSONArray()
                .put(new JSONObject().put("role", "user").put("parts", userParts)));

        JSONObject genCfg = new JSONObject()
                .put("temperature", 0.2)
                .put("maxOutputTokens", 1024)
                .put("responseMimeType", "application/json");
        if (model.startsWith("gemini-2.")) {
            genCfg.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
        } else if (model.contains("flash")) {
            genCfg.put("thinkingConfig", new JSONObject().put("thinkingLevel", "minimal"));
        }
        payload.put("generationConfig", genCfg);

        String rawResp = postJsonWithThinkingFallback(apiKey, model, payload);
        JSONObject root = new JSONObject(rawResp);
        JSONArray cands = root.optJSONArray("candidates");
        StringBuilder outText = new StringBuilder();
        if (cands != null && cands.length() > 0) {
            JSONObject content = cands.getJSONObject(0).optJSONObject("content");
            JSONArray parts = content != null ? content.optJSONArray("parts") : null;
            if (parts != null) {
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject p = parts.getJSONObject(i);
                    if (!p.optBoolean("thought", false) && p.has("text")) {
                        outText.append(p.getString("text"));
                    }
                }
            }
        }
        return parseAgentStep(outText.toString());
    }

    private static String postJsonWithThinkingFallback(String apiKey, String model, JSONObject payload) throws Exception {
        try {
            return postGenerate(apiKey, model, payload.toString());
        } catch (HttpStatusException e) {
            if (e.code == 400 && payload.optJSONObject("generationConfig") != null
                    && payload.getJSONObject("generationConfig").has("thinkingConfig")) {
                payload.getJSONObject("generationConfig").remove("thinkingConfig");
                payload.getJSONObject("generationConfig").put("maxOutputTokens", 2048);
                return postGenerate(apiKey, model, payload.toString());
            }
            throw e;
        }
    }

    private static String postGenerate(String apiKey, String model, String jsonBody) throws Exception {
        String cleanModel = model.replace("models/", "");
        URL url = new URL(REST_BASE + "/models/" + cleanModel + ":generateContent");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(35000);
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
                throw new HttpStatusException(code, "HTTP " + code + ": " + trimError(resp));
            }
            return resp;
        } finally {
            conn.disconnect();
        }
    }

    private static AgentStep parseAgentStep(String raw) {
        AgentStep step = new AgentStep();
        if (raw == null || raw.trim().isEmpty()) {
            step.say = "Yanıt alınamadı, tekrar deneyin.";
            return step;
        }
        String s = raw.trim();
        int firstBrace = s.indexOf('{');
        int lastBrace = s.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            try {
                JSONObject j = new JSONObject(s.substring(firstBrace, lastBrace + 1));
                step.say = j.optString("say", "");
                step.act = j.optString("act", j.optString("action", "none")).toLowerCase();
                step.x = clamp1000(j.optInt("x", 500));
                step.y = clamp1000(j.optInt("y", 500));
                step.x2 = clamp1000(j.optInt("x2", 500));
                step.y2 = clamp1000(j.optInt("y2", 250));
                step.text = j.optString("text", "");
                step.done = j.optBoolean("done", true);
                if (step.say.isEmpty() && "none".equals(step.act)) {
                    step.say = "Tamamlandı.";
                }
                return step;
            } catch (Exception ignored) {
            }
        }
        step.say = s.length() > 500 ? s.substring(0, 500) : s;
        step.act = "none";
        step.done = true;
        return step;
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
        return err.length() > 180 ? err.substring(0, 180) : err;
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

    // ==================== GEMINI LIVE WEBSOCKET (RFC-6455) ====================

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
        private final LiveListener listener;
        private volatile boolean running = false;
        private volatile boolean setupDone = false;
        private SSLSocket socket;
        private BufferedInputStream in;
        private BufferedOutputStream out;
        private final SecureRandom rng = new SecureRandom();
        private final Object writeLock = new Object();

        public LiveWsSession(String apiKey, LiveListener listener) {
            this.apiKey = apiKey.trim();
            this.listener = listener;
        }

        public boolean isReady() {
            return running && setupDone;
        }

        public void start() {
            running = true;
            new Thread(this::connectLoop, "skydive-live-ws").start();
        }

        private void connectLoop() {
            KeyCheckResult kc = verifyKey(apiKey);
            List<String> modelsToTry = new ArrayList<>();
            if (kc.ok && kc.liveModel != null) modelsToTry.add(kc.liveModel);
            for (String m : LIVE_MODELS) {
                if (!modelsToTry.contains(m)) modelsToTry.add(m);
            }

            String lastErr = "Bağlantı kurulamadı";
            for (String model : modelsToTry) {
                if (!running) return;
                try {
                    openAndRunModel(model);
                    return;
                } catch (Exception e) {
                    lastErr = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    closeSocketQuietly();
                    if (setupDone) break;
                }
            }
            running = false;
            listener.onDisconnected(lastErr);
        }

        private void openAndRunModel(String model) throws Exception {
            setupDone = false;
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            socket = (SSLSocket) factory.createSocket(WS_HOST, 443);
            socket.setSoTimeout(0);
            socket.setTcpNoDelay(true);
            socket.startHandshake();

            in = new BufferedInputStream(socket.getInputStream(), 32768);
            out = new BufferedOutputStream(socket.getOutputStream(), 32768);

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
                // drain HTTP response headers
            }

            sendJson(buildLiveSetup(model));

            while (running) {
                String msgText = readWsMessage();
                if (msgText == null) break;
                handleServerJson(model, new JSONObject(msgText));
            }
            if (running) {
                running = false;
                listener.onDisconnected("Canlı oturum kapandı.");
            }
        }

        private JSONObject buildLiveSetup(String model) throws Exception {
            JSONObject setup = new JSONObject();
            setup.put("model", model.startsWith("models/") ? model : "models/" + model);
            setup.put("generationConfig", new JSONObject()
                    .put("responseModalities", new JSONArray().put("AUDIO"))
                    .put("speechConfig", new JSONObject()
                            .put("voiceConfig", new JSONObject()
                                    .put("prebuiltVoiceConfig", new JSONObject().put("voiceName", "Aoede")))));
            setup.put("outputAudioTranscription", new JSONObject());
            setup.put("inputAudioTranscription", new JSONObject());
            setup.put("contextWindowCompression", new JSONObject().put("slidingWindow", new JSONObject()));
            setup.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(
                    new JSONObject().put("text",
                            "Sen SkyDive AI canlı sesli ve ekran gören asistansın. Kullanıcıyla doğal ve kısa Türkçe konuş. "
                            + "Sana gönderilen telefon ekran görüntülerine bakarak sorularını yanıtla. Kullanıcı ekrana tıklamanı, "
                            + "kaydırmanı, yazı yazmanı veya uygulama açmanı isterse ilgili aracı (tool) çağır. Koordinatlar 0-1000 aralığındadır."))));

            JSONArray fnDecls = new JSONArray()
                    .put(new JSONObject()
                            .put("name", "tap_screen")
                            .put("description", "Ekranda 0-1000 koordinatına dokunur")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("x", new JSONObject().put("type", "INTEGER"))
                                            .put("y", new JSONObject().put("type", "INTEGER")))
                                    .put("required", new JSONArray().put("x").put("y"))))
                    .put(new JSONObject()
                            .put("name", "swipe_screen")
                            .put("description", "Ekranı (x1,y1)'den (x2,y2)'ye kaydırır (0-1000 aralığı)")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("x1", new JSONObject().put("type", "INTEGER"))
                                            .put("y1", new JSONObject().put("type", "INTEGER"))
                                            .put("x2", new JSONObject().put("type", "INTEGER"))
                                            .put("y2", new JSONObject().put("type", "INTEGER")))
                                    .put("required", new JSONArray().put("x1").put("y1").put("x2").put("y2"))))
                    .put(new JSONObject()
                            .put("name", "type_text")
                            .put("description", "Odaklı metin kutusuna yazı yazar")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("text", new JSONObject().put("type", "STRING")))
                                    .put("required", new JSONArray().put("text"))))
                    .put(new JSONObject()
                            .put("name", "press_button")
                            .put("description", "Sistem tuşuna basar: back, home, recents, notifications")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("button", new JSONObject().put("type", "STRING")))
                                    .put("required", new JSONArray().put("button"))))
                    .put(new JSONObject()
                            .put("name", "open_app")
                            .put("description", "Uygulama adını veya URL'yi açar (örn: YouTube, WhatsApp, Ayarlar)")
                            .put("parameters", new JSONObject().put("type", "OBJECT")
                                    .put("properties", new JSONObject()
                                            .put("target", new JSONObject().put("type", "STRING")))
                                    .put("required", new JSONArray().put("target"))));
            setup.put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations", fnDecls)));
            return new JSONObject().put("setup", setup);
        }

        private void handleServerJson(String model, JSONObject msg) throws Exception {
            if (msg.has("error")) {
                JSONObject err = msg.optJSONObject("error");
                throw new IOException(err != null ? err.optString("message", err.toString()) : "Gemini Live hatası");
            }
            if (msg.has("setupComplete") || msg.has("setup_complete")) {
                setupDone = true;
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
            if (sc.optBoolean("interrupted", false)) {
                listener.onInterrupted();
            }
            JSONObject inTr = sc.optJSONObject("inputTranscription");
            if (inTr != null && inTr.has("text")) {
                String t = inTr.optString("text", "").trim();
                if (!t.isEmpty()) listener.onTranscript("user", t);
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
                        JSONObject inline = p.optJSONObject("inlineData");
                        if (inline != null && inline.optString("mimeType", "").startsWith("audio/pcm")) {
                            byte[] pcm = Base64.decode(inline.optString("data", ""), Base64.DEFAULT);
                            if (pcm.length > 4) listener.onAudioPcm24k(pcm);
                        }
                    }
                }
            }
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
                    len = ((in.read() & 0xFF) << 8) | (in.read() & 0xFF);
                } else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) {
                        len = (len << 8) | (in.read() & 0xFF);
                    }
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
                if (opcode == 0x8) { // Close
                    int closeCode = data.length >= 2 ? (((data[0] & 0xFF) << 8) | (data[1] & 0xFF)) : 1000;
                    String reason = data.length > 2
                            ? new String(data, 2, data.length - 2, StandardCharsets.UTF_8)
                            : "";
                    throw new IOException("WebSocket kapandı (" + closeCode + " " + reason + ")");
                } else if (opcode == 0x9) { // Ping -> Pong
                    sendWsFrame(0xA, data);
                    continue;
                } else if (opcode == 0xA) { // Pong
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
