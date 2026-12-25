package com.freefall.skydive;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Persistent long-term semantic memory, user persona/instructions, multi-turn conversation thread,
 * and adaptive model rate-limit cooldown tracker for SkyDive AI Ultra.
 */
public class CognitiveMemory {

    public static final String PREFS_NAME = "skydive_prefs";
    public static final String KEY_FACTS_JSON = "cognitive_facts_v2";
    public static final String KEY_CUSTOM_PERSONA = "custom_persona_v2";
    public static final String KEY_WEB_SEARCH = "enable_web_search_v2";
    public static final String KEY_SOM_OVERLAY = "enable_som_marks_v2";
    public static final String KEY_MODEL_LOCK = "locked_model_v2"; // "" = auto-best
    public static final String KEY_DISCOVERED_MODELS = "discovered_models_csv_v2";
    public static final String KEY_VOICE_NAME = "live_voice_name_v2";
    public static final String KEY_TTS_MUTED = "tts_muted_v2";

    private static final int MAX_FACTS = 45;
    private static final int MAX_CONVERSATION_TURNS = 16;

    public static class TurnRecord {
        public final String role; // "user" or "model"
        public final String text;
        public final long timestampMs;

        public TurnRecord(String role, String text) {
            this.role = role;
            this.text = text != null ? text.trim() : "";
            this.timestampMs = System.currentTimeMillis();
        }
    }

    private static final List<TurnRecord> sessionTurns = new ArrayList<>();
    private static final Map<String, Long> modelCooldownUntilMs = new HashMap<>();

    public static synchronized void addTurn(String role, String text) {
        if (text == null || text.trim().isEmpty()) return;
        String clean = text.trim();
        if (clean.length() > 1600) {
            clean = clean.substring(0, 1600) + "...";
        }
        sessionTurns.add(new TurnRecord(role, clean));
        while (sessionTurns.size() > MAX_CONVERSATION_TURNS) {
            sessionTurns.remove(0);
        }
    }

    public static synchronized List<TurnRecord> getSessionTurnsSnapshot() {
        return new ArrayList<>(sessionTurns);
    }

    public static synchronized void clearSessionTurns() {
        sessionTurns.clear();
    }

    public static synchronized void markModelCooldown(String model, long durationMs) {
        if (model == null || model.isEmpty()) return;
        modelCooldownUntilMs.put(model.replace("models/", ""), System.currentTimeMillis() + durationMs);
    }

    public static synchronized boolean isModelCoolingDown(String model) {
        if (model == null || model.isEmpty()) return false;
        String clean = model.replace("models/", "");
        Long until = modelCooldownUntilMs.get(clean);
        if (until == null) return false;
        if (System.currentTimeMillis() >= until) {
            modelCooldownUntilMs.remove(clean);
            return false;
        }
        return true;
    }

    public static synchronized void clearAllCooldowns() {
        modelCooldownUntilMs.clear();
    }

    public static synchronized void saveFact(Context ctx, String rawFact) {
        if (ctx == null || rawFact == null) return;
        String fact = rawFact.trim();
        if (fact.length() < 3) return;
        if (fact.length() > 280) fact = fact.substring(0, 280);

        List<String> existing = getFacts(ctx);
        String normNew = fact.toLowerCase(Locale.ROOT);
        for (int i = existing.size() - 1; i >= 0; i--) {
            String old = existing.get(i).toLowerCase(Locale.ROOT);
            if (old.equals(normNew)) {
                return; // already known
            }
            // Replace older version if same prefix key "Key: value"
            int colonNew = normNew.indexOf(':');
            int colonOld = old.indexOf(':');
            if (colonNew > 2 && colonNew < 35 && colonNew == colonOld
                    && normNew.substring(0, colonNew).equals(old.substring(0, colonOld))) {
                existing.remove(i);
            }
        }
        existing.add(fact);
        while (existing.size() > MAX_FACTS) {
            existing.remove(0);
        }
        persistFacts(ctx, existing);
    }

    public static synchronized List<String> getFacts(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_FACTS_JSON, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static synchronized void clearFacts(Context ctx) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_FACTS_JSON, "[]").apply();
    }

    private static void persistFacts(Context ctx, List<String> facts) {
        JSONArray arr = new JSONArray();
        for (String f : facts) arr.put(f);
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_FACTS_JSON, arr.toString()).apply();
    }

    public static String getCustomPersona(Context ctx) {
        if (ctx == null) return "";
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_CUSTOM_PERSONA, "").trim();
    }

    public static void setCustomPersona(Context ctx, String persona) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_CUSTOM_PERSONA, persona != null ? persona.trim() : "").apply();
    }

    public static boolean isWebSearchEnabled(Context ctx) {
        if (ctx == null) return true;
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_WEB_SEARCH, true);
    }

    public static void setWebSearchEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_WEB_SEARCH, enabled).apply();
    }

    public static boolean isSomOverlayEnabled(Context ctx) {
        if (ctx == null) return true;
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SOM_OVERLAY, true);
    }

    public static String getLockedModel(Context ctx) {
        if (ctx == null) return "";
        return ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_MODEL_LOCK, "").trim();
    }

    public static void setLockedModel(Context ctx, String model) {
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_MODEL_LOCK, model != null ? model.trim() : "").apply();
    }

    public static void saveDiscoveredModels(Context ctx, List<String> models) {
        if (ctx == null || models == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < models.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(models.get(i));
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_DISCOVERED_MODELS, sb.toString()).apply();
    }

    public static List<String> getDiscoveredModels(Context ctx) {
        List<String> list = new ArrayList<>();
        if (ctx == null) return list;
        String csv = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_DISCOVERED_MODELS, "");
        if (csv != null && !csv.isEmpty()) {
            for (String p : csv.split(",")) {
                String t = p.trim();
                if (!t.isEmpty() && !list.contains(t)) list.add(t);
            }
        }
        return list;
    }

    public static String buildSystemContextBlock(Context ctx) {
        StringBuilder sb = new StringBuilder();
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", Locale.forLanguageTag("tr-TR"));
        sb.append("Güncel Tarih/Saat: ").append(sdf.format(new Date())).append("\n");

        String persona = getCustomPersona(ctx);
        if (!persona.isEmpty()) {
            sb.append("Kullanıcı Özel Talimatı: ").append(persona).append("\n");
        }

        List<String> facts = getFacts(ctx);
        if (!facts.isEmpty()) {
            sb.append("Uzun Süreli Hafıza (Kullanıcı Hakkında Bilinenler):\n");
            int start = Math.max(0, facts.size() - 25);
            for (int i = start; i < facts.size(); i++) {
                sb.append("• ").append(facts.get(i)).append("\n");
            }
        }
        return sb.toString();
    }
}
