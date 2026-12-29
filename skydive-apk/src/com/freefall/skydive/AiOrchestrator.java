package com.freefall.skydive;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI Orchestrator for "17":
 * - Broken-Voice & Typo Intent Classification
 * - Multi-Provider Abstraction: Google Gemini (AIza...), NVIDIA NIM (nvapi-...),
 *   OpenAI / Compatible (sk-... / Ollama / OpenRouter), and Anthropic Claude (sk-ant-...)
 * - Active-by-Default "Auto-Switch to Best Available Model" Router:
 *   Instantly detects token/quota exhaustion (HTTP 429, 402, 403 quota, 503, circuit breaker)
 *   and fails over mid-request to the next highest-IQ active model across all configured providers!
 * - Local RAG + Persistent SQLite Memory + Deterministic Math Calculator + Guardrails pipeline
 */
public class AiOrchestrator {

    public static final String KEY_NVIDIA_API = "nvidia_api_key_v2";
    public static final String KEY_OPENAI_API = "openai_api_key_v2";
    public static final String KEY_OPENAI_BASE = "openai_base_url_v2";
    public static final String KEY_ANTHROPIC_API = "anthropic_api_key_v2";
    public static final String KEY_OMNIROUTE_ENABLED = "omniroute_gateway_enabled_v4";
    public static final String KEY_OMNIROUTE_URL = "omniroute_base_url_v4";
    public static final String KEY_OMNIROUTE_API = "omniroute_api_key_v4";
    public static final String KEY_DISCOVERED_OMNIROUTE = "discovered_omniroute_models_csv_v4";
    public static final String KEY_AUTO_BEST_MODEL = "auto_best_model_switch_v2"; // default TRUE
    public static final String KEY_PINNED_ROUTE = "pinned_provider_model_v2";     // e.g. "nvidia:nvidia/nemotron-3.5-super-vl-120b-a12b"
    public static final String KEY_DISCOVERED_NVIDIA = "discovered_nvidia_models_csv_v2";

    public static final String NVIDIA_BASE_URL = "https://integrate.api.nvidia.com/v1";
    public static final String DEFAULT_OMNIROUTE_BASE_URL = "http://127.0.0.1:20128/v1";
    public static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1";
    public static final String ANTHROPIC_MESSAGES_URL = "https://api.anthropic.com/v1/messages";

    // Ranked 2026 NVIDIA NIM Vision-Language & Frontier Reasoning Models (build.nvidia.com)
    public static final String[] NVIDIA_FRONTIER_MODELS = {
            "nvidia/nemotron-3.5-super-vl-120b-a12b",
            "qwen/qwen3.5-vl-397b-a17b",
            "moonshotai/kimi-k2.5",
            "meta/llama-3.2-90b-vision-instruct",
            "qwen/qwen2.5-vl-72b-instruct",
            "nvidia/nemotron-nano-12b-v2-vl",
            "deepseek-ai/deepseek-r1",
            "nvidia/llama-3.3-nemotron-super-49b-v1",
            "qwen/qwen3-235b-a22b",
            "meta/llama-3.3-70b-instruct",
            "meta/llama-3.2-11b-vision-instruct"
    };

    // OmniRoute (cheaper-inference/OmniRoute) Combo & Multi-Provider Gateway Models
    public static final String[] OMNIROUTE_DEFAULT_MODELS = {
            "omniroute/auto",
            "claude-sonnet-4-5",
            "gemini-2.5-pro",
            "deepseek-r1",
            "qwen3-coder-plus",
            "gpt-4.1"
    };

    public static final String[] OPENAI_DEFAULT_MODELS = {
            "gpt-4.1",
            "gpt-4o",
            "gpt-4.1-mini",
            "gpt-4o-mini"
    };

    public static final String[] ANTHROPIC_DEFAULT_MODELS = {
            "claude-sonnet-4-5",
            "claude-3-7-sonnet-latest",
            "claude-3-5-haiku-latest"
    };

    public enum IntentType {
        SCREEN_AUTOMATION,
        RESEARCH_GROUNDED,
        FINANCE_CALC,
        RAG_KNOWLEDGE,
        IMAGE_IDENTITY,
        DIRECT_REASONING
    }

    public static class ModelRoute {
        public final String provider; // "gemini", "nvidia", "omniroute", "openai", "anthropic"
        public final String modelId;
        public final int iqScore;
        public final boolean supportsVision;

        public ModelRoute(String provider, String modelId, int iqScore, boolean supportsVision) {
            this.provider = provider;
            this.modelId = modelId;
            this.iqScore = iqScore;
            this.supportsVision = supportsVision;
        }

        public String routeKey() {
            return provider + ":" + modelId;
        }

        public String displayBadge() {
            String pTag;
            switch (provider) {
                case "nvidia": pTag = "NVIDIA"; break;
                case "omniroute": pTag = "OmniRoute"; break;
                case "openai": pTag = "OpenAI"; break;
                case "anthropic": pTag = "Claude"; break;
                default: pTag = "Gemini"; break;
            }
            return pTag + " · " + modelId;
        }
    }

    public static class OrchestratorResult {
        public GeminiClient.AgentStep step;
        public IntentType intent;
        public String routeUsed = "";
        public String failoverNotice = "";
        public String rationale = "";
        public long latencyMs = 0L;
        public int estimatedTokens = 0;
        public long persistedMessageId = -1L;
        public final List<String> nextSuggestions = new ArrayList<>();
    }

    // Circuit breaker & quota exhaustion state per "provider:model"
    private static final Map<String, Integer> consecutiveFailures = new HashMap<>();
    private static final Map<String, Long> routeCooldownUntilMs = new HashMap<>();
    private static final Map<String, String> routeCooldownReason = new HashMap<>();
    private static volatile List<String> cachedNvidiaModels = new ArrayList<>();
    private static volatile List<String> cachedOmniRouteModels = new ArrayList<>();

    // ==================== PROVIDER KEYS & AUTO-DETECTION ====================

    public static String detectProviderFromKey(String rawKey) {
        if (rawKey == null) return "gemini";
        String k = rawKey.trim();
        if (k.startsWith("nvapi-")) return "nvidia";
        if (k.startsWith("sk_omni_") || k.startsWith("omni_") || k.startsWith("or-omni-")) return "omniroute";
        if (k.startsWith("AIza")) return "gemini";
        if (k.startsWith("sk-ant-") || k.startsWith("ant-")) return "anthropic";
        if (k.startsWith("sk-")) return "openai";
        return "gemini";
    }

    /**
     * Auto-routes keys even if user pasted an nvapi- or sk_omni_ key into the primary API field!
     */
    public static String getEffectiveKey(Context ctx, String provider) {
        if (ctx == null) return "";
        SharedPreferences sp = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE);
        String primary = sp.getString(SkyDiveService.KEY_API, "").trim();
        String primaryType = detectProviderFromKey(primary);

        if ("gemini".equals(provider)) {
            return "gemini".equals(primaryType) ? primary : "";
        }
        if ("nvidia".equals(provider)) {
            String nv = sp.getString(KEY_NVIDIA_API, "").trim();
            if (!nv.isEmpty()) return nv;
            return "nvidia".equals(primaryType) ? primary : "";
        }
        if ("omniroute".equals(provider)) {
            if (!SkillPackRegistry.isSkillEnabled(ctx, "omniroute")) return "";
            String omKey = sp.getString(KEY_OMNIROUTE_API, "").trim();
            if (!omKey.isEmpty()) return omKey;
            if ("omniroute".equals(primaryType) && !primary.isEmpty()) return primary;
            boolean gwEnabled = sp.getBoolean(KEY_OMNIROUTE_ENABLED, false);
            return gwEnabled ? "omniroute-local" : "";
        }
        if ("openai".equals(provider)) {
            String oa = sp.getString(KEY_OPENAI_API, "").trim();
            if (!oa.isEmpty()) return oa;
            return "openai".equals(primaryType) ? primary : "";
        }
        if ("anthropic".equals(provider)) {
            String an = sp.getString(KEY_ANTHROPIC_API, "").trim();
            if (!an.isEmpty()) return an;
            return "anthropic".equals(primaryType) ? primary : "";
        }
        return "";
    }

    public static String getOmniRouteBaseUrl(Context ctx) {
        if (ctx == null) return DEFAULT_OMNIROUTE_BASE_URL;
        String u = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_OMNIROUTE_URL, DEFAULT_OMNIROUTE_BASE_URL).trim();
        if (u.isEmpty()) return DEFAULT_OMNIROUTE_BASE_URL;
        return u.replaceAll("/+$", "");
    }

    public static NvidiaVerifyResult verifyOmniRouteGateway(Context ctx, String baseUrl, String apiKey) {
        NvidiaVerifyResult res = new NvidiaVerifyResult();
        String cleanUrl = (baseUrl == null || baseUrl.trim().isEmpty())
                ? DEFAULT_OMNIROUTE_BASE_URL
                : baseUrl.trim().replaceAll("/+$", "");
        HttpURLConnection conn = null;
        try {
            URL url = URI.create(cleanUrl + "/models").toURL();
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(9000);
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            }
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            String body = readUtf8(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code != 200) {
                res.ok = false;
                res.message = "OmniRoute HTTP " + code + " (" + cleanUrl + ")";
                return res;
            }
            JSONObject root = new JSONObject(body);
            JSONArray data = root.optJSONArray("data");
            if (data != null) {
                for (int i = 0; i < data.length() && res.discoveredModels.size() < 30; i++) {
                    String id = data.getJSONObject(i).optString("id", "").trim();
                    if (!id.isEmpty() && !res.discoveredModels.contains(id)) {
                        res.discoveredModels.add(id);
                    }
                }
            }
            if (res.discoveredModels.isEmpty()) {
                Collections.addAll(res.discoveredModels, OMNIROUTE_DEFAULT_MODELS);
            }
            cachedOmniRouteModels = new ArrayList<>(res.discoveredModels);
            if (ctx != null) {
                saveCsvPref(ctx, KEY_DISCOVERED_OMNIROUTE, res.discoveredModels);
            }
            clearRouteCooldownsForProvider("omniroute");
            res.bestModel = res.discoveredModels.get(0);
            res.ok = true;
            res.message = "OmniRoute Gateway Aktif! (" + res.discoveredModels.size() + " model/kombo · En iyi: " + res.bestModel + ")";
            return res;
        } catch (Exception e) {
            res.ok = false;
            res.message = "OmniRoute Gateway erişilemedi (" + cleanUrl + "): " + e.getMessage();
            return res;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static boolean hasAnyConfiguredKey(Context ctx) {
        return !getEffectiveKey(ctx, "gemini").isEmpty()
                || !getEffectiveKey(ctx, "nvidia").isEmpty()
                || !getEffectiveKey(ctx, "omniroute").isEmpty()
                || !getEffectiveKey(ctx, "openai").isEmpty()
                || !getEffectiveKey(ctx, "anthropic").isEmpty();
    }

    public static boolean isAutoBestModelEnabled(Context ctx) {
        if (ctx == null) return true;
        return ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_BEST_MODEL, true);
    }

    public static void setAutoBestModelEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_BEST_MODEL, enabled).apply();
    }

    public static String getPinnedRoute(Context ctx) {
        if (ctx == null) return "";
        return ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PINNED_ROUTE, "").trim();
    }

    public static void setPinnedRoute(Context ctx, String routeKey) {
        if (ctx == null) return;
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_PINNED_ROUTE, routeKey != null ? routeKey.trim() : "").apply();
    }

    // ==================== NVIDIA NIM KEY VERIFICATION & MODEL DISCOVERY ====================

    public static class NvidiaVerifyResult {
        public boolean ok;
        public String bestModel = "";
        public final List<String> discoveredModels = new ArrayList<>();
        public String message = "";
    }

    public static NvidiaVerifyResult verifyNvidiaKey(Context ctx, String nvApiKey) {
        NvidiaVerifyResult res = new NvidiaVerifyResult();
        if (nvApiKey == null || nvApiKey.trim().isEmpty()) {
            res.ok = false;
            res.message = "NVIDIA API anahtarı boş.";
            return res;
        }
        HttpURLConnection conn = null;
        try {
            URL url = URI.create(NVIDIA_BASE_URL + "/models").toURL();
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Authorization", "Bearer " + nvApiKey.trim());
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            String body = readUtf8(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code != 200) {
                res.ok = false;
                res.message = "NVIDIA HTTP " + code + ": Anahtar doğrulanamadı.";
                return res;
            }
            JSONObject root = new JSONObject(body);
            JSONArray data = root.optJSONArray("data");
            List<String> found = new ArrayList<>();
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject item = data.getJSONObject(i);
                    String id = item.optString("id", "").trim();
                    if (!id.isEmpty() && isChatCapableNvidiaModel(id)) {
                        found.add(id);
                    }
                }
            }
            // Rank preferred NVIDIA frontier & VLM models first
            for (String pref : NVIDIA_FRONTIER_MODELS) {
                if (found.contains(pref) && !res.discoveredModels.contains(pref)) {
                    res.discoveredModels.add(pref);
                }
            }
            for (String f : found) {
                if (!res.discoveredModels.contains(f)) {
                    res.discoveredModels.add(f);
                }
            }
            if (res.discoveredModels.isEmpty()) {
                Collections.addAll(res.discoveredModels, NVIDIA_FRONTIER_MODELS);
            }
            cachedNvidiaModels = new ArrayList<>(res.discoveredModels);
            if (ctx != null) {
                saveCsvPref(ctx, KEY_DISCOVERED_NVIDIA, res.discoveredModels);
            }
            clearRouteCooldownsForProvider("nvidia");
            res.bestModel = res.discoveredModels.get(0);
            res.ok = true;
            res.message = "NVIDIA NIM Aktif! En İyi: " + res.bestModel + " (" + res.discoveredModels.size() + " model)";
            return res;
        } catch (Exception e) {
            res.ok = false;
            res.message = "NVIDIA bağlantı hatası: " + e.getMessage();
            return res;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static boolean isChatCapableNvidiaModel(String id) {
        String low = id.toLowerCase(Locale.ROOT);
        return !low.contains("embed")
                && !low.contains("rerank")
                && !low.contains("parakeet")
                && !low.contains("transcribe")
                && !low.contains("ocr")
                && !low.contains("guard")
                && !low.contains("parse")
                && !low.contains("clip")
                && !low.contains("sdxl")
                && !low.contains("stable-diffusion");
    }

    // ==================== QUOTA COOLDOWN & CIRCUIT BREAKER ====================

    public static synchronized void markRouteQuotaOrFailure(String routeKey, int httpCode, String errorDetail) {
        if (routeKey == null || routeKey.isEmpty()) return;
        int fails = consecutiveFailures.getOrDefault(routeKey, 0) + 1;
        consecutiveFailures.put(routeKey, fails);

        String low = errorDetail != null ? errorDetail.toLowerCase(Locale.ROOT) : "";
        boolean hardQuotaExhausted = (httpCode == 402)
                || low.contains("quota")
                || low.contains("insufficient")
                || low.contains("credit")
                || low.contains("billing")
                || low.contains("daily")
                || low.contains("exhausted");

        long cooldownMs;
        String reason;
        if (hardQuotaExhausted) {
            cooldownMs = 30 * 60_000L; // 30 minutes for exhausted token/credit quota
            reason = "Token/Kota Bitti";
        } else if (httpCode == 429) {
            cooldownMs = 90_000L; // 90s for RPM burst rate limit
            reason = "Hız Sınırı (429)";
        } else if (httpCode == 404 || httpCode == 403) {
            cooldownMs = 15 * 60_000L;
            reason = "Erişim Yok (" + httpCode + ")";
        } else if (fails >= 3) {
            cooldownMs = 120_000L; // Circuit breaker tripped
            reason = "Devre Kesici (3 Hata)";
        } else {
            cooldownMs = 30_000L;
            reason = "Geçici Hata";
        }

        routeCooldownUntilMs.put(routeKey, System.currentTimeMillis() + cooldownMs);
        routeCooldownReason.put(routeKey, reason);
        if (routeKey.startsWith("gemini:")) {
            CognitiveMemory.markModelCooldown(routeKey.substring("gemini:".length()), cooldownMs);
        }
    }

    public static synchronized void markRouteSuccess(String routeKey) {
        if (routeKey == null) return;
        consecutiveFailures.remove(routeKey);
        routeCooldownUntilMs.remove(routeKey);
        routeCooldownReason.remove(routeKey);
    }

    public static synchronized boolean isRouteCoolingDown(String routeKey) {
        if (routeKey == null) return false;
        Long until = routeCooldownUntilMs.get(routeKey);
        if (until != null) {
            if (System.currentTimeMillis() >= until) {
                routeCooldownUntilMs.remove(routeKey);
                routeCooldownReason.remove(routeKey);
                consecutiveFailures.remove(routeKey);
                return false;
            }
            return true;
        }
        if (routeKey.startsWith("gemini:")) {
            return CognitiveMemory.isModelCoolingDown(routeKey.substring("gemini:".length()));
        }
        return false;
    }

    public static synchronized String getRouteStatusLabel(String routeKey) {
        if (!isRouteCoolingDown(routeKey)) return "🟢 Aktif";
        String r = routeCooldownReason.get(routeKey);
        return "⏳ " + (r != null ? r : "Beklemede");
    }

    public static synchronized void clearAllRouteCooldowns() {
        consecutiveFailures.clear();
        routeCooldownUntilMs.clear();
        routeCooldownReason.clear();
        CognitiveMemory.clearAllCooldowns();
    }

    public static synchronized void clearRouteCooldownsForProvider(String provider) {
        String prefix = provider + ":";
        routeCooldownUntilMs.keySet().removeIf(k -> k.startsWith(prefix));
        routeCooldownReason.keySet().removeIf(k -> k.startsWith(prefix));
        consecutiveFailures.keySet().removeIf(k -> k.startsWith(prefix));
    }

    // ==================== UNIFIED GLOBAL MODEL ROUTER ====================

    public static List<ModelRoute> buildUnifiedCandidateRoutes(Context ctx, String mode, boolean needsVision) {
        List<ModelRoute> allConfigured = listAllConfiguredRoutes(ctx);
        if (allConfigured.isEmpty()) return allConfigured;

        String pinned = getPinnedRoute(ctx);
        boolean autoBest = isAutoBestModelEnabled(ctx);

        // Sort by effective score for the requested mode & vision requirement
        List<ModelRoute> ready = new ArrayList<>();
        List<ModelRoute> cooling = new ArrayList<>();
        ModelRoute pinnedObj = null;

        for (ModelRoute mr : allConfigured) {
            if (!pinned.isEmpty() && pinned.equals(mr.routeKey())) {
                pinnedObj = mr;
            }
            if (isRouteCoolingDown(mr.routeKey())) {
                cooling.add(mr);
            } else {
                ready.add(mr);
            }
        }

        Collections.sort(ready, (a, b) -> Integer.compare(
                effectiveScore(b, mode, needsVision),
                effectiveScore(a, mode, needsVision)));

        Collections.sort(cooling, (a, b) -> Integer.compare(
                effectiveScore(b, mode, needsVision),
                effectiveScore(a, mode, needsVision)));

        List<ModelRoute> ordered = new ArrayList<>();
        // If user manually selected a model and it is NOT out of tokens, try it first
        if (pinnedObj != null && !isRouteCoolingDown(pinnedObj.routeKey())) {
            ordered.add(pinnedObj);
        } else if (!autoBest && pinnedObj != null) {
            ordered.add(pinnedObj);
        }

        for (ModelRoute r : ready) {
            if (!containsRoute(ordered, r.routeKey())) ordered.add(r);
        }
        // Append cooling routes at the end as last-resort recovery if every single model hit burst limits
        for (ModelRoute c : cooling) {
            if (!containsRoute(ordered, c.routeKey())) ordered.add(c);
        }
        return ordered;
    }

    private static volatile boolean autoDiscoveredGemini = false;
    private static volatile boolean autoDiscoveredNvidia = false;

    private static void ensureAutoDiscoveredModels(Context ctx) {
        if (ctx == null) return;
        try {
            String gemKey = getEffectiveKey(ctx, "gemini");
            if (!gemKey.isEmpty() && !autoDiscoveredGemini && CognitiveMemory.getDiscoveredModels(ctx).isEmpty()) {
                autoDiscoveredGemini = true;
                GeminiClient.KeyCheckResult r = GeminiClient.verifyKey(gemKey);
                if (r.ok && !r.allVisionModels.isEmpty()) {
                    CognitiveMemory.saveDiscoveredModels(ctx, r.allVisionModels);
                }
            }
        } catch (Throwable ignored) {}
        try {
            String nvKey = getEffectiveKey(ctx, "nvidia");
            if (!nvKey.isEmpty() && !autoDiscoveredNvidia
                    && cachedNvidiaModels.isEmpty() && loadCsvPref(ctx, KEY_DISCOVERED_NVIDIA).isEmpty()) {
                autoDiscoveredNvidia = true;
                verifyNvidiaKey(ctx, nvKey);
            }
        } catch (Throwable ignored) {}
    }

    public static List<ModelRoute> listAllConfiguredRoutes(Context ctx) {
        List<ModelRoute> list = new ArrayList<>();

        // 1. Google Gemini Models
        if (!getEffectiveKey(ctx, "gemini").isEmpty()) {
            List<String> disc = CognitiveMemory.getDiscoveredModels(ctx);
            List<String> gemPool = new ArrayList<>();
            for (String m : GeminiClient.ULTRA_MODELS) {
                if (disc.isEmpty() || disc.contains(m)) gemPool.add(m);
            }
            for (String d : disc) {
                if (!gemPool.contains(d)) gemPool.add(d);
            }
            if (gemPool.isEmpty()) Collections.addAll(gemPool, GeminiClient.ULTRA_MODELS);
            for (String m : gemPool) {
                list.add(new ModelRoute("gemini", m, scoreGeminiModel(m), true));
            }
        }

        // 2. NVIDIA NIM Models (nvapi-...)
        if (!getEffectiveKey(ctx, "nvidia").isEmpty()) {
            List<String> nvDisc = !cachedNvidiaModels.isEmpty()
                    ? cachedNvidiaModels
                    : loadCsvPref(ctx, KEY_DISCOVERED_NVIDIA);
            List<String> nvPool = new ArrayList<>();
            for (String m : NVIDIA_FRONTIER_MODELS) {
                if (nvDisc.isEmpty() || nvDisc.contains(m)) nvPool.add(m);
            }
            for (String d : nvDisc) {
                if (!nvPool.contains(d) && nvPool.size() < 28) nvPool.add(d);
            }
            if (nvPool.isEmpty()) Collections.addAll(nvPool, NVIDIA_FRONTIER_MODELS);
            for (String m : nvPool) {
                list.add(new ModelRoute("nvidia", m, scoreNvidiaModel(m), isNvidiaVisionModel(m)));
            }
        }

        // 3. OmniRoute Universal AI Gateway (cheaper-inference/OmniRoute)
        if (!getEffectiveKey(ctx, "omniroute").isEmpty()) {
            List<String> omDisc = !cachedOmniRouteModels.isEmpty()
                    ? cachedOmniRouteModels
                    : loadCsvPref(ctx, KEY_DISCOVERED_OMNIROUTE);
            List<String> omPool = new ArrayList<>();
            for (String m : OMNIROUTE_DEFAULT_MODELS) {
                if (omDisc.isEmpty() || omDisc.contains(m)) omPool.add(m);
            }
            for (String d : omDisc) {
                if (!omPool.contains(d) && omPool.size() < 24) omPool.add(d);
            }
            if (omPool.isEmpty()) Collections.addAll(omPool, OMNIROUTE_DEFAULT_MODELS);
            for (String m : omPool) {
                int sc = m.contains("auto") ? 96 : (m.contains("sonnet") || m.contains("pro") ? 95 : 91);
                boolean vis = !m.contains("deepseek-r1") && !m.contains("coder");
                list.add(new ModelRoute("omniroute", m, sc, vis));
            }
        }

        // 4. OpenAI / Compatible Models
        if (!getEffectiveKey(ctx, "openai").isEmpty()) {
            for (String m : OPENAI_DEFAULT_MODELS) {
                int sc = m.contains("mini") ? 82 : 93;
                list.add(new ModelRoute("openai", m, sc, true));
            }
        }

        // 5. Anthropic Claude Models
        if (!getEffectiveKey(ctx, "anthropic").isEmpty()) {
            for (String m : ANTHROPIC_DEFAULT_MODELS) {
                int sc = m.contains("haiku") ? 83 : 95;
                list.add(new ModelRoute("anthropic", m, sc, true));
            }
        }
        return list;
    }

    private static int effectiveScore(ModelRoute r, String mode, boolean needsVision) {
        int s = r.iqScore;
        if (needsVision && !r.supportsVision) {
            s -= 18; // Still usable via Set-of-Mark UI Tree text, but prefer true VLMs first!
        }
        String low = r.modelId.toLowerCase(Locale.ROOT);
        if ("fast".equals(mode)) {
            if (low.contains("helium") || low.contains("neon") || low.contains("2.5-flash")
                    || low.contains("nano-12b-v2-vl") || low.contains("11b-vision")
                    || low.contains("llama-3.3-70b") || low.contains("qwen2.5-vl-72b")
                    || low.contains("flash") || low.contains("mini")) {
                s += 14;
            }
            if (low.contains("helium")) s += 4;
            if (low.contains("397b") || low.contains("120b") || low.contains("235b")
                    || low.contains("deepseek-r1") || low.contains("kimi") || low.contains("carbon")) {
                s -= 10;
            }
        } else if ("eco".equals(mode)) {
            if (low.contains("lite") || low.contains("helium")
                    || low.contains("nano") || low.contains("11b") || low.contains("mini")) {
                s += 18;
            }
        }
        return s;
    }

    private static int scoreGeminiModel(String m) {
        String low = m.toLowerCase(Locale.ROOT);
        if (low.contains("gemini-4-carbon")) return 100;
        if (low.contains("gemini-4-neon")) return 98;
        if (low.contains("gemini-helium")) return 95;
        if (low.contains("gemini-4-hydrogen")) return 93;
        if (low.contains("2.5-pro")) return 90;
        if (low.contains("pro")) return 89;
        if (low.contains("2.5-flash-lite")) return 78;
        if (low.contains("2.5-flash")) return 86;
        if (low.contains("3.5-flash-lite")) return 82;
        if (low.contains("3.1-flash-lite")) return 79;
        return 80;
    }

    /**
     * Sub-5ms local reflex layer for unambiguous single-intent Turkish voice/text commands.
     * Bypasses LLM round-trip for instant physical phone control.
     */
    public static GeminiClient.AgentStep tryInstantReflexStep(String rawPrompt) {
        if (rawPrompt == null) return null;
        String trimmed = rawPrompt.trim();
        if (trimmed.isEmpty() || trimmed.length() > 48) return null;
        String n = SkyDiveAccessibilityService.normalizeTurkish(trimmed)
                .replaceAll("[?!.,]+$", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (n.isEmpty() || n.contains(" ve ") || n.contains(" sonra ") || n.contains(" yaz") || n.contains(" gonder")) {
            return null;
        }
        GeminiClient.AgentStep step = new GeminiClient.AgentStep();
        step.done = true;
        if (n.equals("geri") || n.equals("geri git") || n.equals("geri don") || n.equals("geriye git")) {
            step.act = "back";
            step.say = "Geri.";
            step.display = "Geri gidildi";
            return step;
        }
        if (n.equals("ana ekran") || n.equals("ana ekrana don") || n.equals("ana ekrana git") || n.equals("ev")) {
            step.act = "home";
            step.say = "Ana ekran.";
            step.display = "Ana ekrana dönüldü";
            return step;
        }
        if (n.equals("asagi kaydir") || n.equals("asagi in") || n.equals("kaydir")) {
            step.act = "scroll_down";
            step.say = "Kaydırdım.";
            step.display = "Aşağı kaydırıldı";
            return step;
        }
        if (n.equals("yukari kaydir") || n.equals("yukari cik")) {
            step.act = "scroll_up";
            step.say = "Yukarı kaydırdım.";
            step.display = "Yukarı kaydırıldı";
            return step;
        }
        if (n.equals("bildirimler") || n.equals("bildirimleri ac") || n.equals("bildirim paneli")) {
            step.act = "notifications";
            step.say = "Bildirimler.";
            step.display = "Bildirimler açıldı";
            return step;
        }
        if (n.equals("son uygulamalar") || n.equals("arka plan")) {
            step.act = "recents";
            step.say = "Son uygulamalar.";
            step.display = "Son uygulamalar açıldı";
            return step;
        }
        if (n.endsWith(" ac") || n.endsWith(" acin") || n.endsWith(" acar misin")) {
            String target = n.replaceAll(" (ac|acin|acar misin)$", "").trim();
            // Strip common Turkish accusative suffixes attached with apostrophe or bare
            target = target.replaceAll("['’](yi|yi|yu|yu|i|u|a|e)$", "").trim();
            target = target.replaceAll(" uygulamasini$", "").replaceAll(" uygulamasin$", "").trim();
            String[] words = target.split("\\s+");
            if (!target.isEmpty() && words.length <= 2
                    && !target.equals("ekrani") && !target.equals("sesi")
                    && !target.equals("wifi") && !target.equals("bluetooth")
                    && !target.equals("feneri") && !target.equals("fener")) {
                step.act = "open";
                step.text = target;
                step.say = target + " açılıyor.";
                step.display = target + " açılıyor";
                return step;
            }
        }
        return null;
    }

    private static int scoreNvidiaModel(String m) {
        String low = m.toLowerCase(Locale.ROOT);
        if (low.contains("nemotron-3.5-super-vl")) return 97;
        if (low.contains("qwen3.5") && low.contains("vl")) return 97;
        if (low.contains("kimi-k2.5")) return 95;
        if (low.contains("deepseek-r1")) return 95;
        if (low.contains("qwen3-235b")) return 94;
        if (low.contains("llama-3.2-90b-vision")) return 92;
        if (low.contains("qwen2.5-vl-72b")) return 91;
        if (low.contains("nemotron-super-49b")) return 90;
        if (low.contains("nemotron-nano-12b-v2-vl")) return 87;
        if (low.contains("llama-3.3-70b")) return 88;
        if (low.contains("llama-3.2-11b-vision")) return 83;
        if (isNvidiaVisionModel(low)) return 86;
        return 81;
    }

    public static boolean isNvidiaVisionModel(String modelId) {
        String low = modelId.toLowerCase(Locale.ROOT);
        return low.contains("-vl")
                || low.contains("vl-")
                || low.contains("vision")
                || low.contains("kimi-k2.5")
                || low.contains("pixtral")
                || low.contains("cosmos")
                || low.contains("neva")
                || low.contains("paligemma")
                || low.contains("phi-3.5-vision")
                || low.contains("phi-4-multimodal")
                || low.contains("llama-4");
    }

    private static boolean containsRoute(List<ModelRoute> list, String key) {
        for (ModelRoute r : list) {
            if (r.routeKey().equals(key)) return true;
        }
        return false;
    }

    // ==================== INTENT CLASSIFIER & ORCHESTRATED EXECUTION ====================

    public static IntentType classifyIntent(String prompt) {
        if (prompt == null) return IntentType.DIRECT_REASONING;
        String low = SkyDiveAccessibilityService.normalizeTurkish(prompt);
        if (low.contains("yuz") && (low.contains("referans") || low.contains("kimlik") || low.contains("fotograf"))) {
            return IntentType.IMAGE_IDENTITY;
        }
        if (low.contains("kredi") || low.contains("taksit") || low.contains("faiz") || low.contains("yuzde")
                || low.matches(".*\\d+\\s*[+\\-*/]\\s*\\d+.*")) {
            return IntentType.FINANCE_CALC;
        }
        if (low.contains("tikla") || low.contains("dokun") || low.contains("kaydir")
                || low.contains("uygulamasini ac") || low.contains("whatsapp") || low.contains("instagram")
                || low.contains("youtube") || low.contains("ayarlar")) {
            return IntentType.SCREEN_AUTOMATION;
        }
        if (low.contains("belge") || low.contains("kaynak") || low.contains("dokuman") || low.contains("notlarim")) {
            return IntentType.RAG_KNOWLEDGE;
        }
        if (low.contains("fiyat") || low.contains("kac tl") || low.contains("guncel")
                || low.contains("yama") || low.contains("etkinlik") || low.contains("haber") || low.contains("dolar")) {
            return IntentType.RESEARCH_GROUNDED;
        }
        return IntentType.DIRECT_REASONING;
    }

    public static OrchestratorResult orchestrateTurn(
            Context ctx,
            long sessionId,
            String mode,
            String rawUserPrompt,
            List<String> currentTaskStepLog,
            String stateVerificationNote,
            ScreenPerception.UiSnapshot uiSnapshot,
            byte[] mainScreenJpeg,
            byte[] zoomedCropJpeg,
            boolean canControlScreen,
            boolean persistToDb
    ) throws Exception {

        long t0 = System.currentTimeMillis();
        String validatedPrompt = Guardrails.validateUserPrompt(rawUserPrompt);
        String inlineSwitchNote = SkillPackRegistry.processInlineSkillSwitches(ctx, validatedPrompt);
        MasterPromptConstitution.RepairedInput repaired = MasterPromptConstitution.analyzeAndRepairInput(validatedPrompt);
        IntentType intent = classifyIntent(repaired.normalizedHint);

        DatabaseHelper db = ctx != null ? DatabaseHelper.getInstance(ctx) : null;

        // 1. Gather Local RAG Grounding
        List<RagEngine.RetrievedChunk> ragChunks = new ArrayList<>();
        if (ctx != null && ToolRegistry.isToolEnabled(ctx, "rag_search")) {
            long rt0 = System.currentTimeMillis();
            ragChunks = RagEngine.retrieveTopK(ctx, repaired.normalizedHint, 3);
            if (db != null && !ragChunks.isEmpty()) {
                db.logToolCall(sessionId, "rag_search", repaired.normalizedHint,
                        ragChunks.size() + " kaynak parça bulundu", "OK", System.currentTimeMillis() - rt0);
            }
        }

        // 2. Deterministic Math / Installment Pre-Calculation
        String calcContext = buildDeterministicMathContext(ctx, sessionId, repaired.normalizedHint);

        // 3. Sanitize Untrusted Screen UI Tree against Prompt Injection + RTK Token Compression
        String sanitizedUiBlock = "";
        int rtkSavedThisTurn = 0;
        if (uiSnapshot != null) {
            SkillPackRegistry.RtkCompressResult uiRtk = SkillPackRegistry.compressContext(ctx, uiSnapshot.toPromptTable());
            rtkSavedThisTurn += uiRtk.savedTokensEst;
            Guardrails.InspectionResult ir = Guardrails.sanitizeUntrustedContext(uiRtk.compressedText);
            sanitizedUiBlock = ir.sanitizedText;
            if (ir.injectionDetected && db != null) {
                db.logAudit("PROMPT_INJECTION_BLOCKED", "BLOCK", String.join("; ", ir.findings));
            }
        }

        // 4. Assemble Full 17 System Context (Master Constitution + 7 Repo Skill Packs + Memories + RTK-Compressed RAG + Math)
        StringBuilder fullSysContext = new StringBuilder();
        fullSysContext.append(MasterPromptConstitution.CORE_CONSTITUTION_PROMPT).append("\n");
        fullSysContext.append(SkillPackRegistry.buildActiveSkillsSystemBlock(ctx, repaired.normalizedHint)).append("\n");
        if (ctx != null) {
            fullSysContext.append(CognitiveMemory.buildSystemContextBlock(ctx)).append("\n");
            if (db != null && ToolRegistry.isToolEnabled(ctx, "memory_manage")) {
                List<DatabaseHelper.MemoryRow> sqlMems = db.listMemories(true);
                if (!sqlMems.isEmpty()) {
                    fullSysContext.append("Onaylı Kalıcı Bellek Kayıtları (SQLite):\n");
                    int cap = Math.min(sqlMems.size(), 20);
                    for (int i = 0; i < cap; i++) {
                        fullSysContext.append("• [").append(sqlMems.get(i).category).append("] ")
                                .append(sqlMems.get(i).fact).append("\n");
                    }
                }
            }
        }
        if (!ragChunks.isEmpty()) {
            SkillPackRegistry.RtkCompressResult ragRtk = SkillPackRegistry.compressContext(
                    ctx, RagEngine.formatGroundedRagBlock(ragChunks));
            rtkSavedThisTurn += ragRtk.savedTokensEst;
            fullSysContext.append("\n").append(ragRtk.compressedText).append("\n");
        }
        if (!calcContext.isEmpty()) {
            fullSysContext.append("\n=== KESİN HESAP MAKİNESİ ÇIKTISI (BU DEĞERİ KULLAN) ===\n")
                    .append(calcContext).append("\n");
        }
        if (!repaired.appliedRepairs.isEmpty()) {
            fullSysContext.append("\n[Bozuk Ses/Yazım Onarım İpucu: ")
                    .append(String.join(", ", repaired.appliedRepairs))
                    .append(" -> Onarılmış metin: \"").append(repaired.normalizedHint).append("\"]\n");
        }

        // 5. Route Across Unified Multi-Provider Queue with Automatic Token-Exhaustion Failover
        ensureAutoDiscoveredModels(ctx);
        boolean hasImage = (mainScreenJpeg != null && mainScreenJpeg.length > 0);
        List<ModelRoute> routes = buildUnifiedCandidateRoutes(ctx, mode, hasImage);
        if (routes.isEmpty()) {
            throw new IOException("API anahtarı bulunamadı. Ayarlar sekmesinden Gemini (AIza...), NVIDIA (nvapi-...) veya OmniRoute Gateway yapılandırın.");
        }

        String appsSummary = ctx != null ? SkyDiveAccessibilityService.getInstalledAppsSummary(ctx) : "";
        List<CognitiveMemory.TurnRecord> convHistory = CognitiveMemory.getSessionTurnsSnapshot();
        boolean webToolAllowed = ctx == null || ToolRegistry.isToolEnabled(ctx, "web_search");
        String lowPrompt = validatedPrompt.toLowerCase(Locale.ROOT);
        boolean needsWeb = intent == IntentType.RESEARCH_GROUNDED
                || lowPrompt.contains("araştır") || lowPrompt.contains("arastir")
                || lowPrompt.contains("google") || lowPrompt.contains("internette")
                || lowPrompt.contains("haber") || lowPrompt.contains("fiyat")
                || lowPrompt.contains("hava") || lowPrompt.contains("güncel")
                || lowPrompt.contains("guncel") || lowPrompt.contains("bugün");
        boolean webSearch = webToolAllowed && needsWeb;

        GeminiClient.AgentStep winningStep = null;
        ModelRoute winningRoute = null;
        List<String> failedOverFrom = new ArrayList<>();
        Exception lastException = null;

        int maxTries = Math.min(routes.size(), "ultra".equals(mode) ? 7 : 5);
        for (int i = 0; i < maxTries; i++) {
            ModelRoute candidate = routes.get(i);
            try {
                GeminiClient.AgentStep step = invokeProviderRoute(
                        ctx,
                        candidate,
                        mode,
                        webSearch,
                        fullSysContext.toString(),
                        appsSummary,
                        convHistory,
                        validatedPrompt,
                        currentTaskStepLog,
                        stateVerificationNote,
                        uiSnapshot,
                        sanitizedUiBlock,
                        mainScreenJpeg,
                        zoomedCropJpeg,
                        canControlScreen
                );
                markRouteSuccess(candidate.routeKey());
                winningStep = step;
                winningRoute = candidate;
                break;
            } catch (ProviderHttpException phe) {
                lastException = phe;
                markRouteQuotaOrFailure(candidate.routeKey(), phe.code, phe.getMessage());
                failedOverFrom.add(candidate.displayBadge() + " (" + phe.code + ")");
                if (db != null) {
                    db.logAudit("MODEL_FAILOVER", "WARN",
                            candidate.routeKey() + " hata/kota (" + phe.code + ") -> sıradaki en iyi modele geçiliyor.");
                }
            } catch (Exception ex) {
                lastException = ex;
                markRouteQuotaOrFailure(candidate.routeKey(), 503, ex.getMessage());
                failedOverFrom.add(candidate.displayBadge());
            }
        }

        if (winningStep == null || winningRoute == null) {
            throw lastException != null ? lastException : new IOException("Tüm aktif modellerde kota/bağlantı hatası oluştu.");
        }

        // 6. Post-Execution Safety Gate & Master Constitution Compliance
        if (Guardrails.requiresSafetyConfirmation(validatedPrompt, winningStep, uiSnapshot)) {
            String blockedAct = winningStep.act;
            winningStep.act = "confirm";
            winningStep.done = true;
            String warn = "⚠️ **Güvenlik Onayı Gerekli:** `" + blockedAct
                    + "` işlemi finansal veya geri dönülmez bir hedef içeriyor. Devam etmem için 'Onaylıyorum' yazın.\n\n";
            winningStep.display = warn + winningStep.display;
            winningStep.say = "Güvenlik kapısı: Bu işlemi onaylıyor musunuz?";
            if (db != null) {
                db.logAudit("SAFETY_GATE_CONFIRM", "WARN", "Onay istendi: " + blockedAct);
            }
        }

        // Attach RAG citations to sources list
        for (RagEngine.RetrievedChunk rc : ragChunks) {
            String cite = rc.citationLabel();
            if (!winningStep.sources.contains(cite)) {
                winningStep.sources.add(cite);
            }
        }

        winningStep.usedModel = winningRoute.displayBadge();
        winningStep.display = MasterPromptConstitution.ensureMandatoryFooter(
                winningStep.display, winningStep.act, winningRoute.displayBadge());

        // Persist newly learned memory to both SharedPreferences & SQLite
        if (ctx != null && winningStep.remember != null && !winningStep.remember.isEmpty()) {
            CognitiveMemory.saveFact(ctx, winningStep.remember);
            if (db != null && ToolRegistry.isToolEnabled(ctx, "memory_manage")) {
                db.upsertMemory("auto_learned", winningStep.remember, true, winningRoute.routeKey());
            }
        }

        long elapsed = Math.max(1L, System.currentTimeMillis() - t0);
        int estTokens = Math.max(60, (validatedPrompt.length() + winningStep.display.length() + fullSysContext.length() / 3) / 4);

        OrchestratorResult result = new OrchestratorResult();
        result.step = winningStep;
        result.intent = intent;
        result.routeUsed = winningRoute.routeKey();
        result.latencyMs = elapsed;
        result.estimatedTokens = estTokens;

        if (!failedOverFrom.isEmpty()) {
            result.failoverNotice = "🔄 Kota/Hata nedeniyle otomatik geçildi: "
                    + failedOverFrom.get(0) + " → " + winningRoute.displayBadge();
        }

        // Build concise "Neden bu yanıtı verdim?" transparency rationale
        StringBuilder rat = new StringBuilder();
        rat.append("Niyet: ").append(intent.name())
           .append(" | Model: ").append(winningRoute.displayBadge())
           .append(" | Süre: ").append(elapsed).append(" ms");
        if (rtkSavedThisTurn > 0) {
            rat.append(" | RTK Tasarruf: -").append(rtkSavedThisTurn).append(" tok");
        }
        if (!inlineSwitchNote.isEmpty()) {
            rat.append(" | ").append(inlineSwitchNote);
        }
        if (!ragChunks.isEmpty()) {
            rat.append(" | Yerel RAG: ").append(ragChunks.size()).append(" kaynak");
        }
        if (!winningStep.sources.isEmpty()) {
            rat.append(" | Doğrulanan Kaynak: ").append(winningStep.sources.size());
        }
        if (!result.failoverNotice.isEmpty()) {
            rat.append("\n").append(result.failoverNotice);
        }
        if (!winningStep.thought.isEmpty()) {
            String shortT = winningStep.thought.length() > 220
                    ? winningStep.thought.substring(0, 220) + "…"
                    : winningStep.thought;
            rat.append("\nÖz-Denetim Özeti: ").append(shortT);
        }
        result.rationale = rat.toString();

        // Populate contextual next-step suggestions
        populateSuggestions(result, intent);

        if (persistToDb && db != null && ("none".equals(winningStep.act) || winningStep.done)) {
            long sid = sessionId > 0 ? sessionId : db.getActiveSessionId();
            db.insertMessage(sid, "user", validatedPrompt, "", null, "", 0, validatedPrompt.length() / 4);
            result.persistedMessageId = db.insertMessage(
                    sid, "model", winningStep.display, result.rationale,
                    winningStep.sources, winningRoute.displayBadge(), elapsed, estTokens);
        }
        return result;
    }

    private static void populateSuggestions(OrchestratorResult res, IntentType intent) {
        switch (intent) {
            case FINANCE_CALC:
                res.nextSuggestions.add("Aylık faiz oranını %3.99 ile tekrar hesapla");
                res.nextSuggestions.add("Toplam maliyeti panoya kopyala");
                break;
            case SCREEN_AUTOMATION:
                res.nextSuggestions.add("Sonraki adımı doğrula");
                res.nextSuggestions.add("Ekrandaki sonucu özetle");
                break;
            case RESEARCH_GROUNDED:
                res.nextSuggestions.add("Alternatif fiyat/performans muadillerini karşılaştır");
                res.nextSuggestions.add("Bu bilgiyi RAG kaynaklarına kaydet");
                break;
            default:
                res.nextSuggestions.add("Daha kısa maddelerle özetle");
                res.nextSuggestions.add("Yanıtı panoya kopyala");
                break;
        }
    }

    public static String getActiveRouteSummary(Context ctx) {
        List<ModelRoute> routes = buildUnifiedCandidateRoutes(ctx, "ultra", true);
        if (routes.isEmpty()) {
            return "Anahtar Bekleniyor";
        }
        String pinned = getPinnedRoute(ctx);
        boolean autoBest = isAutoBestModelEnabled(ctx);
        ModelRoute top = routes.get(0);
        if (pinned.isEmpty()) {
            return "⚡ Oto En İyi: " + top.displayBadge();
        }
        if (isRouteCoolingDown(pinned) && autoBest) {
            return "🔄 Yedek Aktif: " + top.displayBadge();
        }
        return "📌 " + top.displayBadge();
    }

    public static String cycleNextActiveRoute(Context ctx) {
        List<ModelRoute> all = listAllConfiguredRoutes(ctx);
        if (all.isEmpty()) {
            return "Önce API anahtarı girin (Gemini veya NVIDIA).";
        }
        List<ModelRoute> activeOnly = new ArrayList<>();
        for (ModelRoute r : all) {
            if (!isRouteCoolingDown(r.routeKey())) {
                activeOnly.add(r);
            }
        }
        if (activeOnly.isEmpty()) {
            activeOnly = all;
        }
        String cur = getPinnedRoute(ctx);
        if (cur.isEmpty()) {
            ModelRoute first = activeOnly.get(0);
            setPinnedRoute(ctx, first.routeKey());
            return "📌 Seçildi: " + first.displayBadge();
        }
        int idx = -1;
        for (int i = 0; i < activeOnly.size(); i++) {
            if (activeOnly.get(i).routeKey().equals(cur)) {
                idx = i;
                break;
            }
        }
        if (idx < 0 || idx + 1 >= Math.min(activeOnly.size(), 8)) {
            setPinnedRoute(ctx, "");
            setAutoBestModelEnabled(ctx, true);
            return "⚡ Otomatik En İyi Aktif Model modu AÇIK";
        }
        ModelRoute next = activeOnly.get(idx + 1);
        setPinnedRoute(ctx, next.routeKey());
        return "📌 Model Değiştirildi: " + next.displayBadge();
    }

    private static String buildDeterministicMathContext(Context ctx, long sessionId, String text) {
        if (ctx != null && !ToolRegistry.isToolEnabled(ctx, "math_calculator")) return "";
        if (text == null) return "";
        StringBuilder out = new StringBuilder();

        // 1. Detect arithmetic expressions like "1450 * 12" or "(3500 - 420) / 4"
        Matcher m = Pattern.compile("(\\(?\\d+[\\d.,]*\\s*[+\\-*/^]\\s*\\d+[\\d.,+\\-*/^()\\s]*\\d\\)?)").matcher(text);
        if (m.find()) {
            String expr = m.group(1);
            String val = ToolRegistry.evaluateMathExpression(expr);
            if (!val.isEmpty()) {
                out.append("İfade: ").append(expr.trim()).append(" = ").append(val).append("\n");
                if (ctx != null) {
                    DatabaseHelper.getInstance(ctx).logToolCall(sessionId, "math_calculator", expr, val, "OK", 1L);
                }
            }
        }

        // 2. Detect loan/installment queries e.g. "50000 TL %4.25 faiz 12 ay"
        String low = SkyDiveAccessibilityService.normalizeTurkish(text);
        if (low.contains("kredi") || low.contains("taksit") || low.contains("faiz")) {
            Matcher rateM = Pattern.compile("(?:%|yuzde\\s*|faiz\\s*)(\\d+(?:[.,]\\d+)?)").matcher(low);
            Matcher monthM = Pattern.compile("(\\d{1,3})\\s*(?:ay|taksit|vade)").matcher(low);
            Matcher amtM = Pattern.compile("(\\d{4,9}(?:[.,]\\d+)?)\\s*(?:tl|lira)?").matcher(low);
            if (amtM.find() && monthM.find()) {
                try {
                    double principal = Double.parseDouble(amtM.group(1).replace(",", "."));
                    int months = Integer.parseInt(monthM.group(1));
                    double rate = rateM.find() ? Double.parseDouble(rateM.group(1).replace(",", ".")) : 0.0;
                    String sched = ToolRegistry.calculateInstallmentSchedule(principal, rate, months);
                    if (!sched.isEmpty()) {
                        out.append("Kredi/Taksit Hesabı: ").append(sched).append("\n");
                        if (ctx != null) {
                            DatabaseHelper.getInstance(ctx).logToolCall(sessionId, "math_calculator",
                                    principal + " TL, %" + rate + ", " + months + " ay", sched, "OK", 1L);
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return out.toString().trim();
    }

    // ==================== MULTI-PROVIDER HTTP ADAPTERS ====================

    public static class ProviderHttpException extends IOException {
        private static final long serialVersionUID = 1L;
        public final int code;

        public ProviderHttpException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static GeminiClient.AgentStep invokeProviderRoute(
            Context ctx,
            ModelRoute route,
            String mode,
            boolean webSearch,
            String systemContextBlock,
            String appsSummary,
            List<CognitiveMemory.TurnRecord> convHistory,
            String userPrompt,
            List<String> taskSteps,
            String stateVerificationNote,
            ScreenPerception.UiSnapshot uiSnapshot,
            String sanitizedUiBlock,
            byte[] mainJpeg,
            byte[] zoomJpeg,
            boolean canControlScreen
    ) throws Exception {

        if ("gemini".equals(route.provider)) {
            String gemKey = getEffectiveKey(ctx, "gemini");
            return GeminiClient.callSingleGeminiModel(
                    gemKey,
                    route.modelId,
                    mode,
                    webSearch,
                    systemContextBlock,
                    appsSummary,
                    convHistory,
                    userPrompt,
                    taskSteps,
                    stateVerificationNote,
                    sanitizedUiBlock,
                    mainJpeg,
                    zoomJpeg,
                    canControlScreen
            );
        }

        boolean ultra = "ultra".equals(mode);

        if ("nvidia".equals(route.provider)) {
            String nvKey = getEffectiveKey(ctx, "nvidia");
            return callOpenAiCompatibleEndpoint(
                    NVIDIA_BASE_URL,
                    nvKey,
                    route.modelId,
                    route.supportsVision,
                    ultra,
                    systemContextBlock,
                    appsSummary,
                    convHistory,
                    userPrompt,
                    taskSteps,
                    stateVerificationNote,
                    sanitizedUiBlock,
                    mainJpeg,
                    zoomJpeg,
                    canControlScreen
            );
        }

        if ("omniroute".equals(route.provider)) {
            String omKey = getEffectiveKey(ctx, "omniroute");
            String omBase = getOmniRouteBaseUrl(ctx);
            return callOpenAiCompatibleEndpoint(
                    omBase,
                    omKey,
                    route.modelId,
                    route.supportsVision,
                    ultra,
                    systemContextBlock,
                    appsSummary,
                    convHistory,
                    userPrompt,
                    taskSteps,
                    stateVerificationNote,
                    sanitizedUiBlock,
                    mainJpeg,
                    zoomJpeg,
                    canControlScreen
            );
        }

        if ("openai".equals(route.provider)) {
            String oaKey = getEffectiveKey(ctx, "openai");
            String baseUrl = DEFAULT_OPENAI_BASE_URL;
            if (ctx != null) {
                String custom = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                        .getString(KEY_OPENAI_BASE, DEFAULT_OPENAI_BASE_URL).trim();
                if (!custom.isEmpty()) baseUrl = custom.replaceAll("/+$", "");
            }
            return callOpenAiCompatibleEndpoint(
                    baseUrl,
                    oaKey,
                    route.modelId,
                    route.supportsVision,
                    ultra,
                    systemContextBlock,
                    appsSummary,
                    convHistory,
                    userPrompt,
                    taskSteps,
                    stateVerificationNote,
                    sanitizedUiBlock,
                    mainJpeg,
                    zoomJpeg,
                    canControlScreen
            );
        }

        if ("anthropic".equals(route.provider)) {
            String anKey = getEffectiveKey(ctx, "anthropic");
            return callAnthropicEndpoint(
                    anKey,
                    route.modelId,
                    ultra,
                    systemContextBlock,
                    appsSummary,
                    convHistory,
                    userPrompt,
                    taskSteps,
                    stateVerificationNote,
                    sanitizedUiBlock,
                    mainJpeg,
                    canControlScreen
            );
        }

        throw new IOException("Bilinmeyen sağlayıcı: " + route.provider);
    }

    /**
     * OpenAI & NVIDIA NIM (`https://integrate.api.nvidia.com/v1/chat/completions`) Adapter.
     * Supports VLM `image_url` multimodal payloads, automatic fallback to Set-of-Mark UI-Tree text
     * if a text-only reasoning model rejects `image_url`, and `<think>...</think>` extraction!
     */
    private static GeminiClient.AgentStep callOpenAiCompatibleEndpoint(
            String baseUrl,
            String apiKey,
            String modelId,
            boolean tryVisionFirst,
            boolean ultra,
            String systemContextBlock,
            String appsSummary,
            List<CognitiveMemory.TurnRecord> convHistory,
            String userPrompt,
            List<String> taskSteps,
            String stateVerificationNote,
            String sanitizedUiBlock,
            byte[] mainJpeg,
            byte[] zoomJpeg,
            boolean canControlScreen
    ) throws Exception {

        String fullSystemPrompt = GeminiClient.buildUnifiedSystemPrompt(systemContextBlock, appsSummary);
        String userTextPayload = GeminiClient.buildUnifiedTurnUserText(
                userPrompt, taskSteps, stateVerificationNote, sanitizedUiBlock, canControlScreen);

        boolean attachImages = tryVisionFirst && mainJpeg != null && mainJpeg.length > 0;
        try {
            return executeOpenAiChatRequest(baseUrl, apiKey, modelId, ultra, fullSystemPrompt,
                    convHistory, userTextPayload, attachImages ? mainJpeg : null, attachImages ? zoomJpeg : null);
        } catch (ProviderHttpException e) {
            // If a text-only NVIDIA/OpenAI model rejected image_url (400 or 422), retry instantly with UI-Tree text!
            if (attachImages && (e.code == 400 || e.code == 422)) {
                return executeOpenAiChatRequest(baseUrl, apiKey, modelId, ultra, fullSystemPrompt,
                        convHistory, userTextPayload, null, null);
            }
            throw e;
        }
    }

    private static GeminiClient.AgentStep executeOpenAiChatRequest(
            String baseUrl,
            String apiKey,
            String modelId,
            boolean ultra,
            String systemPrompt,
            List<CognitiveMemory.TurnRecord> convHistory,
            String userTextPayload,
            byte[] mainJpeg,
            byte[] zoomJpeg
    ) throws Exception {

        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", systemPrompt));

        if (convHistory != null && !convHistory.isEmpty()) {
            int start = Math.max(0, convHistory.size() - 8);
            for (int i = start; i < convHistory.size(); i++) {
                CognitiveMemory.TurnRecord tr = convHistory.get(i);
                String role = "model".equals(tr.role) ? "assistant" : "user";
                messages.put(new JSONObject().put("role", role).put("content", tr.text));
            }
        }

        if (mainJpeg != null && mainJpeg.length > 0) {
            JSONArray contentArr = new JSONArray();
            String b64 = Base64.encodeToString(mainJpeg, Base64.NO_WRAP);
            contentArr.put(new JSONObject()
                    .put("type", "image_url")
                    .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + b64)));
            if (zoomJpeg != null && zoomJpeg.length > 0) {
                String zb64 = Base64.encodeToString(zoomJpeg, Base64.NO_WRAP);
                contentArr.put(new JSONObject()
                        .put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + zb64)));
            }
            contentArr.put(new JSONObject().put("type", "text").put("text", userTextPayload));
            messages.put(new JSONObject().put("role", "user").put("content", contentArr));
        } else {
            messages.put(new JSONObject().put("role", "user").put("content", userTextPayload));
        }

        JSONObject body = new JSONObject()
                .put("model", modelId)
                .put("messages", messages)
                .put("temperature", 0.2)
                .put("max_tokens", ultra ? 4096 : 2048);

        URL url = URI.create(baseUrl + "/chat/completions").toURL();
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(ultra ? 15000 : 8000);
            conn.setReadTimeout(ultra ? 60000 : 25000);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int code = conn.getResponseCode();
            String resp = readUtf8(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code >= 400) {
                throw new ProviderHttpException(code, "HTTP " + code + " (" + modelId + "): " + resp);
            }

            JSONObject json = new JSONObject(resp);
            JSONArray choices = json.optJSONArray("choices");
            String content = "";
            String reasoningContent = "";
            if (choices != null && choices.length() > 0) {
                JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                if (msg != null) {
                    content = msg.optString("content", "");
                    reasoningContent = msg.optString("reasoning_content", "");
                }
            }
            return parseWithThinkTags(content, reasoningContent);
        } finally {
            conn.disconnect();
        }
    }

    private static GeminiClient.AgentStep callAnthropicEndpoint(
            String apiKey,
            String modelId,
            boolean ultra,
            String systemContextBlock,
            String appsSummary,
            List<CognitiveMemory.TurnRecord> convHistory,
            String userPrompt,
            List<String> taskSteps,
            String stateVerificationNote,
            String sanitizedUiBlock,
            byte[] mainJpeg,
            boolean canControlScreen
    ) throws Exception {

        String fullSystemPrompt = GeminiClient.buildUnifiedSystemPrompt(systemContextBlock, appsSummary);
        String userTextPayload = GeminiClient.buildUnifiedTurnUserText(
                userPrompt, taskSteps, stateVerificationNote, sanitizedUiBlock, canControlScreen);

        JSONArray messages = new JSONArray();
        if (convHistory != null && !convHistory.isEmpty()) {
            int start = Math.max(0, convHistory.size() - 6);
            for (int i = start; i < convHistory.size(); i++) {
                CognitiveMemory.TurnRecord tr = convHistory.get(i);
                String role = "model".equals(tr.role) ? "assistant" : "user";
                if (messages.length() > 0 && role.equals(messages.getJSONObject(messages.length() - 1).optString("role"))) {
                    continue; // Anthropic requires strict user/assistant alternation
                }
                messages.put(new JSONObject().put("role", role).put("content", tr.text));
            }
            if (messages.length() > 0 && "user".equals(messages.getJSONObject(messages.length() - 1).optString("role"))) {
                messages.remove(messages.length() - 1);
            }
        }

        JSONArray userBlocks = new JSONArray();
        if (mainJpeg != null && mainJpeg.length > 0) {
            userBlocks.put(new JSONObject()
                    .put("type", "image")
                    .put("source", new JSONObject()
                            .put("type", "base64")
                            .put("media_type", "image/jpeg")
                            .put("data", Base64.encodeToString(mainJpeg, Base64.NO_WRAP))));
        }
        userBlocks.put(new JSONObject().put("type", "text").put("text", userTextPayload));
        messages.put(new JSONObject().put("role", "user").put("content", userBlocks));

        JSONObject body = new JSONObject()
                .put("model", modelId)
                .put("max_tokens", ultra ? 4096 : 2048)
                .put("system", fullSystemPrompt)
                .put("messages", messages);

        URL url = URI.create(ANTHROPIC_MESSAGES_URL).toURL();
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(ultra ? 15000 : 8000);
            conn.setReadTimeout(ultra ? 60000 : 25000);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("x-api-key", apiKey.trim());
            conn.setRequestProperty("anthropic-version", "2023-06-01");
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int code = conn.getResponseCode();
            String resp = readUtf8(code >= 400 ? conn.getErrorStream() : conn.getInputStream());
            if (code >= 400) {
                throw new ProviderHttpException(code, "Anthropic HTTP " + code + ": " + resp);
            }
            JSONObject json = new JSONObject(resp);
            JSONArray content = json.optJSONArray("content");
            StringBuilder out = new StringBuilder();
            if (content != null) {
                for (int i = 0; i < content.length(); i++) {
                    JSONObject b = content.getJSONObject(i);
                    if ("text".equals(b.optString("type"))) {
                        out.append(b.optString("text", ""));
                    }
                }
            }
            return GeminiClient.parseAgentStepJson(out.toString());
        } finally {
            conn.disconnect();
        }
    }

    /**
     * Extracts `<think>...</think>` blocks emitted by NVIDIA Nemotron / DeepSeek-R1 / Qwen3 models
     * before parsing the JSON AgentStep.
     */
    public static GeminiClient.AgentStep parseWithThinkTags(String rawContent, String extraReasoning) {
        String content = rawContent != null ? rawContent : "";
        String extractedThink = extraReasoning != null ? extraReasoning.trim() : "";
        int tStart = content.indexOf("<think>");
        int tEnd = content.indexOf("</think>");
        if (tStart >= 0 && tEnd > tStart) {
            String inner = content.substring(tStart + 7, tEnd).trim();
            if (!inner.isEmpty()) {
                extractedThink = extractedThink.isEmpty() ? inner : (extractedThink + " " + inner);
            }
            content = (content.substring(0, tStart) + " " + content.substring(tEnd + 8)).trim();
        }
        GeminiClient.AgentStep step = GeminiClient.parseAgentStepJson(content);
        if (step.thought.isEmpty() && !extractedThink.isEmpty()) {
            step.thought = extractedThink.length() > 450 ? extractedThink.substring(0, 450) + "…" : extractedThink;
        }
        return step;
    }

    private static void saveCsvPref(Context ctx, String key, List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(items.get(i));
        }
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(key, sb.toString()).apply();
    }

    private static List<String> loadCsvPref(Context ctx, String key) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        String csv = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE).getString(key, "");
        if (csv != null && !csv.isEmpty()) {
            for (String p : csv.split(",")) {
                String t = p.trim();
                if (!t.isEmpty() && !out.contains(t)) out.add(t);
            }
        }
        return out;
    }

    private static String readUtf8(InputStream is) throws IOException {
        if (is == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return bos.toString("UTF-8");
    }
}
