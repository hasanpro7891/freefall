package com.freefall.skydive;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Integrated 7-Repository Skill Pack & Runtime Engine Registry for "17":
 * 1. rtk (rtk-ai/rtk) — Context & Tool Output Token Compressor + RTK Gain Tracker
 * 2. caveman (JuliusBrussee/caveman) — Terse Answer-First Output Token Optimizer (/caveman)
 * 3. superpowers (obra/superpowers) — Spec-First, TDD, Systematic Debugging & Verification-Before-Completion
 * 4. karpathy-skills (multica-ai/andrej-karpathy-skills) — Think Before Coding, Simplicity First, Surgical Changes
 * 5. ponytail (DietrichGebert/ponytail) — Lazy Senior Dev YAGNI Mode (/ponytail)
 * 6. ui-ux-pro-max (nextlevelbuilder/ui-ux-pro-max-skill) — 10-Tier UI/UX Design Intelligence & Curated Palettes
 * 7. omniroute (cheaper-inference/OmniRoute) — Universal AI Gateway & Multi-Provider Combo Failover Router
 */
public class SkillPackRegistry {

    public static final String KEY_CAVEMAN_LEVEL = "skill_caveman_level_v4";   // "off", "lite", "full", "ultra"
    public static final String KEY_PONYTAIL_LEVEL = "skill_ponytail_level_v4"; // "off", "lite", "full", "ultra"
    public static final String KEY_RTK_SAVED_CHARS = "rtk_saved_chars_total_v4";
    public static final String KEY_RTK_INPUT_CHARS = "rtk_input_chars_total_v4";
    public static final String KEY_RTK_RUNS = "rtk_compress_runs_v4";

    public static class SkillPack {
        public final String id;
        public final String repoSlug;
        public final String titleTr;
        public final String summaryTr;
        public final boolean defaultEnabled;

        public SkillPack(String id, String repoSlug, String titleTr, String summaryTr, boolean defaultEnabled) {
            this.id = id;
            this.repoSlug = repoSlug;
            this.titleTr = titleTr;
            this.summaryTr = summaryTr;
            this.defaultEnabled = defaultEnabled;
        }
    }

    public static class RtkCompressResult {
        public final String compressedText;
        public final int originalChars;
        public final int compressedChars;
        public final int savedTokensEst;

        public RtkCompressResult(String text, int orig, int comp) {
            this.compressedText = text;
            this.originalChars = orig;
            this.compressedChars = comp;
            this.savedTokensEst = Math.max(0, (orig - comp) / 4);
        }
    }

    private static final Map<String, SkillPack> PACKS = new LinkedHashMap<>();

    static {
        register(new SkillPack(
                "rtk",
                "rtk-ai/rtk",
                "🦀 RTK (Rust Token Killer)",
                "UI ağacı, araç ve RAG çıktılarındaki tekrar/gürültüyü temizleyerek girdi tokenlarını %25-%80 sıkıştırır ve tasarrufu ölçer.",
                true));
        register(new SkillPack(
                "caveman",
                "JuliusBrussee/caveman",
                "🪨 Caveman Token Sıkıştırıcı",
                "Sıfır dolgu, önce cevap, en fazla 20 kelimelik net cümlelerle çıktı tokenlarını ~%65 azaltır; kod/sayı/güvenlik uyarısı tam korunur.",
                false));
        register(new SkillPack(
                "superpowers",
                "obra/superpowers",
                "⚡ Superpowers Mühendislik",
                "Kök-neden kanıtlı hata ayıklama (Systematic Debugging), TDD yaklaşımı, adım adım planlama ve tamamlandı demeden önce zorunlu doğrulama.",
                true));
        register(new SkillPack(
                "karpathy-skills",
                "multica-ai/andrej-karpathy-skills",
                "🧠 Karpathy Skills",
                "Kodlamadan önce düşün, önce sadelik, yalnızca istenen yere cerrahi müdahale yap ve doğrulanabilir hedef koy.",
                true));
        register(new SkillPack(
                "ponytail",
                "DietrichGebert/ponytail",
                "🐴 Ponytail (YAGNI Kıdemli Dev)",
                "En iyi kod yazılmayan koddur: gereksiz soyutlama ve bağımlılık eklemeden problemi tam çözen en küçük değişikliği üretir.",
                true));
        register(new SkillPack(
                "ui-ux-pro-max",
                "nextlevelbuilder/ui-ux-pro-max-skill",
                "🎨 UI/UX Pro Max Tasarım Zekası",
                "10 öncelikli tasarım/erişilebilirlik denetimi (WCAG 4.5:1+, >=48dp dokunma alanı, semantik renk/tipografi tokenları ve küratörlü paletler).",
                true));
        register(new SkillPack(
                "omniroute",
                "cheaper-inference/OmniRoute",
                "🌐 OmniRoute Evrensel AI Gateway",
                "Tek OpenAI-uyumlu uç noktadan (/v1/chat/completions) yüzlerce ücretsiz ve frontier modele kota duyarlı otomatik geçiş sağlar.",
                true));
    }

    private static void register(SkillPack pack) {
        PACKS.put(pack.id, pack);
    }

    public static List<SkillPack> listAllPacks() {
        return new ArrayList<>(PACKS.values());
    }

    public static boolean isSkillEnabled(Context ctx, String skillId) {
        if ("caveman".equals(skillId)) {
            return !"off".equals(getCavemanLevel(ctx));
        }
        if ("ponytail".equals(skillId)) {
            return !"off".equals(getPonytailLevel(ctx));
        }
        SkillPack p = PACKS.get(skillId);
        boolean def = p != null ? p.defaultEnabled : true;
        if (ctx == null) return def;
        return ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean("skill_pack_enabled_" + skillId, def);
    }

    public static void setSkillEnabled(Context ctx, String skillId, boolean enabled) {
        if (ctx == null) return;
        if ("caveman".equals(skillId)) {
            setCavemanLevel(ctx, enabled ? "full" : "off");
            return;
        }
        if ("ponytail".equals(skillId)) {
            setPonytailLevel(ctx, enabled ? "full" : "off");
            return;
        }
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean("skill_pack_enabled_" + skillId, enabled).apply();
        DatabaseHelper.getInstance(ctx).logAudit("SKILL_PACK", "INFO",
                skillId + " durumu -> " + (enabled ? "AKTİF" : "KAPALI"));
    }

    public static String getCavemanLevel(Context ctx) {
        if (ctx == null) return "off";
        String lv = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_CAVEMAN_LEVEL, "off");
        return (lv == null || lv.isEmpty()) ? "off" : lv;
    }

    public static void setCavemanLevel(Context ctx, String level) {
        if (ctx == null) return;
        String clean = (level == null || level.isEmpty()) ? "off" : level.toLowerCase(Locale.ROOT);
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_CAVEMAN_LEVEL, clean).apply();
    }

    public static String cycleCavemanLevel(Context ctx) {
        String cur = getCavemanLevel(ctx);
        String next;
        switch (cur) {
            case "off":  next = "full";  break;
            case "full": next = "ultra"; break;
            default:     next = "off";   break;
        }
        setCavemanLevel(ctx, next);
        return "🪨 Caveman Modu: " + next.toUpperCase(Locale.ROOT);
    }

    public static String getPonytailLevel(Context ctx) {
        if (ctx == null) return "full";
        String lv = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PONYTAIL_LEVEL, "full");
        return (lv == null || lv.isEmpty()) ? "full" : lv;
    }

    public static void setPonytailLevel(Context ctx, String level) {
        if (ctx == null) return;
        String clean = (level == null || level.isEmpty()) ? "off" : level.toLowerCase(Locale.ROOT);
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_PONYTAIL_LEVEL, clean).apply();
    }

    // ==================== INLINE SLASH / VOICE COMMAND HANDLER ====================

    /**
     * Handles inline commands like "/caveman", "/caveman ultra", "stop caveman",
     * "/ponytail ultra", "stop ponytail" and updates session preferences automatically.
     */
    public static String processInlineSkillSwitches(Context ctx, String prompt) {
        if (prompt == null) return "";
        String low = prompt.trim().toLowerCase(Locale.ROOT);
        List<String> notes = new ArrayList<>();

        if (low.contains("stop caveman") || low.contains("caveman kapat") || low.equals("/caveman off")) {
            setCavemanLevel(ctx, "off");
            notes.add("Caveman modu kapatıldı");
        } else if (low.contains("/caveman ultra") || low.contains("ultracave")) {
            setCavemanLevel(ctx, "ultra");
            notes.add("Caveman ULTRA aktif");
        } else if (low.startsWith("/caveman") || low.contains("caveman mode") || low.contains("caveman aç")) {
            setCavemanLevel(ctx, "full");
            notes.add("Caveman FULL aktif");
        }

        if (low.contains("stop ponytail") || low.equals("/ponytail off") || low.contains("ponytail kapat")) {
            setPonytailLevel(ctx, "off");
            notes.add("Ponytail kapatıldı");
        } else if (low.contains("/ponytail ultra")) {
            setPonytailLevel(ctx, "ultra");
            notes.add("Ponytail ULTRA aktif");
        } else if (low.contains("/ponytail lite")) {
            setPonytailLevel(ctx, "lite");
            notes.add("Ponytail LITE aktif");
        } else if (low.startsWith("/ponytail") || low.contains("ponytail aç")) {
            setPonytailLevel(ctx, "full");
            notes.add("Ponytail FULL aktif");
        }
        return String.join(" | ", notes);
    }

    // ==================== 1. RTK (rtk-ai/rtk) CONTEXT TOKEN COMPRESSOR ====================

    /**
     * Pure-Java port of RTK's token-killing output filter:
     * - Strips ANSI escape sequences & carriage-return progress redraws
     * - Collapses multiple spaces & decorative divider lines
     * - Deduplicates consecutive identical or repeat-label lines with `[xN]` counter
     * - Preserves 100% of Set-of-Mark `#ID` rows, coordinates, numbers, citations, and error lines.
     */
    public static RtkCompressResult compressContext(Context ctx, String rawText) {
        if (rawText == null || rawText.isEmpty()) {
            return new RtkCompressResult("", 0, 0);
        }
        int origLen = rawText.length();
        if (ctx != null && !isSkillEnabled(ctx, "rtk")) {
            return new RtkCompressResult(rawText, origLen, origLen);
        }

        // 1. Strip ANSI color codes and carriage-return progress redraw noise
        String cleaned = rawText
                .replaceAll("\\u001B\\[[;\\d]*[ -/]*[@-~]", "")
                .replaceAll("[^\\n]*\\r(?!\\n)", "");

        String[] lines = cleaned.split("\n");
        StringBuilder out = new StringBuilder(Math.max(64, origLen * 2 / 3));
        String prevNormalized = null;
        String prevKeptLine = null;
        int repeatCount = 0;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue; // RTK drops empty filler lines between structured data rows
            }
            // Drop purely decorative ASCII divider lines (e.g. "-----------" or "===========")
            if (trimmed.length() >= 4 && trimmed.matches("^[-=_*~]{4,}$")) {
                continue;
            }
            // Collapse internal runs of 2+ spaces/tabs to single space
            String compact = trimmed.replaceAll("[ \\t]{2,}", " ");
            if (compact.equals(prevNormalized)) {
                repeatCount++;
            } else {
                if (prevKeptLine != null) {
                    out.append(prevKeptLine);
                    if (repeatCount > 1) {
                        out.append(" [x").append(repeatCount).append("]");
                    }
                    out.append('\n');
                }
                prevNormalized = compact;
                prevKeptLine = compact;
                repeatCount = 1;
            }
        }
        if (prevKeptLine != null) {
            out.append(prevKeptLine);
            if (repeatCount > 1) {
                out.append(" [x").append(repeatCount).append("]");
            }
        }

        String finalStr = out.toString().trim();
        int compLen = finalStr.length();

        if (ctx != null && origLen > compLen) {
            SharedPreferences sp = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE);
            long prevSaved = sp.getLong(KEY_RTK_SAVED_CHARS, 0L);
            long prevInput = sp.getLong(KEY_RTK_INPUT_CHARS, 0L);
            int prevRuns = sp.getInt(KEY_RTK_RUNS, 0);
            sp.edit()
                    .putLong(KEY_RTK_SAVED_CHARS, prevSaved + (origLen - compLen))
                    .putLong(KEY_RTK_INPUT_CHARS, prevInput + origLen)
                    .putInt(KEY_RTK_RUNS, prevRuns + 1)
                    .apply();
        }
        return new RtkCompressResult(finalStr, origLen, compLen);
    }

    public static String getRtkGainSummary(Context ctx) {
        if (ctx == null) return "RTK Gain: Aktif";
        SharedPreferences sp = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE);
        int runs = sp.getInt(KEY_RTK_RUNS, 0);
        long savedChars = sp.getLong(KEY_RTK_SAVED_CHARS, 0L);
        long inputChars = sp.getLong(KEY_RTK_INPUT_CHARS, 0L);
        long savedTokens = savedChars / 4L;
        if (runs == 0 || inputChars <= 0) {
            return "🦀 RTK Gain: Hazır (UI Ağacı & RAG gürültü sıkıştırması aktif)";
        }
        int pct = (int) Math.min(95L, Math.round((savedChars * 100.0) / inputChars));
        return "🦀 RTK Gain: " + runs + " sıkıştırma · ~" + savedTokens + " token tasarruf (%" + pct + " azalma)";
    }

    // ==================== COMPOSITE 7-SKILL SYSTEM PROMPT BUILDER ====================

    public static String buildActiveSkillsSystemBlock(Context ctx, String userPrompt) {
        StringBuilder sb = new StringBuilder();
        sb.append("## AKTİF 7 YETENEK PAKETİ (KURULU REPO DİREKTİFLERİ)\n");

        // 1. Caveman (JuliusBrussee/caveman)
        String caveLv = getCavemanLevel(ctx);
        if (!"off".equals(caveLv)) {
            sb.append("- **[CAVEMAN MODU: ").append(caveLv.toUpperCase(Locale.ROOT)).append(" — JuliusBrussee/caveman]:** ")
              .append("Sıfır tören, sıfır dolgu. Önce net cevap (`[nesne] [eylem] [sebep]. [sonraki adım].`). ")
              .append("Cümle başına en fazla 20 kelime, etken çatı. Kod blokları, dosya yolları, sayılar, olumsuzluk ekleri (değil/asla/yalnızca) ve güvenlik/onay uyarıları %100 tam korunur.\n");
        }

        // 2. Superpowers (obra/superpowers)
        if (isSkillEnabled(ctx, "superpowers")) {
            sb.append("- **[SUPERPOWERS — obra/superpowers]:** ")
              .append("(1) Karmaşık isteklerde kodlamadan/tıklamadan önce kısa hedef-plan kur. ")
              .append("(2) Hata ayıklamada (Systematic Debugging) tahmine dayalı yama yapma; kanıtı ve veri akışını izle, kök nedeni tek seferde çöz. ")
              .append("(3) Verification-Before-Completion: Kanıt ve ekran/hesap doğrulaması olmadan 'tamamlandı' deme.\n");
        }

        // 3. Karpathy Skills (multica-ai/andrej-karpathy-skills)
        if (isSkillEnabled(ctx, "karpathy-skills")) {
            sb.append("- **[KARPATHY SKILLS — multica-ai/andrej-karpathy-skills]:** ")
              .append("Think Before Coding (varsayım ve ödünleşimleri açıkça yaz), Simplicity First (spekülatif soyutlama yok, problemi çözen en sade yapı), ")
              .append("Surgical Changes (yalnızca taleple doğrudan ilişkili satırlara dokun, çalışan komşu yapıyı bozma), Goal-Driven Execution.\n");
        }

        // 4. Ponytail (DietrichGebert/ponytail)
        String ponyLv = getPonytailLevel(ctx);
        if (!"off".equals(ponyLv)) {
            sb.append("- **[PONYTAIL (").append(ponyLv.toUpperCase(Locale.ROOT)).append(") — DietrichGebert/ponytail]:** ")
              .append("'En iyi kod hiç yazılmayan koddur.' İstenmeyen esneklik, sarmalayıcı (wrapper) veya harici bağımlılık ekleme; mevcut standart kütüphane ve platform bileşenlerini kullan. ")
              .append("Güvenlik, doğrulama (validation) ve erişilebilirlikten asla kısma");
            if ("ultra".equals(ponyLv)) {
                sb.append("; gereksiz karmaşıklık içeren taleplerde önce daha yalın alternatifi açıkça öner");
            }
            sb.append(".\n");
        }

        // 5. UI/UX Pro Max (nextlevelbuilder/ui-ux-pro-max-skill) — conditionally expanded on UI/design tasks
        if (isSkillEnabled(ctx, "ui-ux-pro-max") && isUiOrDesignRelated(userPrompt)) {
            sb.append("- **[UI/UX PRO MAX — nextlevelbuilder/ui-ux-pro-max-skill]:** ")
              .append("Arayüz tasarım/inceleme öncelik sırası: (1) Erişilebilirlik (WCAG >=4.5:1 kontrast, görünür odak halkası, ARIA/contentDescription), ")
              .append("(2) Dokunma & Etkileşim (>=44-48px hedef, >=8px boşluk, yükleme durumu), (3) CLS < 0.1 performans, ")
              .append("(4) Ürün tipine uyumlu tutarlı stil (rastgele stil karıştırma yok), (5) Mobil-öncelikli yatay taşmasız yerleşim, ")
              .append("(6) Semantik renk/tipografi tokenları (>=14-16px gövde metni).\n");
        }

        return sb.toString();
    }

    private static boolean isUiOrDesignRelated(String prompt) {
        if (prompt == null || prompt.isEmpty()) return false;
        String low = SkyDiveAccessibilityService.normalizeTurkish(prompt);
        return low.contains("ui") || low.contains("ux") || low.contains("arayuz")
                || low.contains("tasarim") || low.contains("buton") || low.contains("renk")
                || low.contains("tema") || low.contains("ekran") || low.contains("css")
                || low.contains("html") || low.contains("react") || low.contains("sayfa");
    }

    public static String getActiveSkillsShortSummary(Context ctx) {
        int active = 0;
        for (SkillPack p : PACKS.values()) {
            if (isSkillEnabled(ctx, p.id)) active++;
        }
        return active + "/" + PACKS.size() + " Yetenek Aktif";
    }
}
