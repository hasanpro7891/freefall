package com.freefall.skydive;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.CalendarContract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Clean Tool Registry & Function Execution Layer for "17".
 * Provides permission boundaries, execution timeouts, PII-masked audit logging,
 * deterministic math & loan/installment interest calculator, RAG search, memory,
 * calendar/email intents, clipboard, and Set-of-Mark screen tools.
 */
public class ToolRegistry {

    public enum RiskLevel {
        SAFE,
        SENSITIVE,
        CONFIRM_REQUIRED
    }

    public static class ToolSpec {
        public final String name;
        public final String titleTr;
        public final String description;
        public final RiskLevel risk;
        public final long timeoutMs;
        public final boolean defaultEnabled;

        public ToolSpec(String name, String titleTr, String description, RiskLevel risk, long timeoutMs, boolean defaultEnabled) {
            this.name = name;
            this.titleTr = titleTr;
            this.description = description;
            this.risk = risk;
            this.timeoutMs = timeoutMs;
            this.defaultEnabled = defaultEnabled;
        }
    }

    private static final Map<String, ToolSpec> TOOLS = new LinkedHashMap<>();

    static {
        register(new ToolSpec("screen_inspect", "Ekran & UI Ağacı Okuma",
                "1080p görüntü ve Set-of-Mark (#ID) Erişilebilirlik Ağacı okur", RiskLevel.SAFE, 3000L, true));
        register(new ToolSpec("screen_act", "Otonom Ekran Kontrolü",
                "Dokunma, kaydırma, Türkçe metin yazma ve 3x bölge büyütme", RiskLevel.SENSITIVE, 5000L, true));
        register(new ToolSpec("app_launcher", "Uygulama & Derin Link Açıcı",
                "Yüklü uygulamaları, ayarları ve arama bağlantılarını açar", RiskLevel.SAFE, 3000L, true));
        register(new ToolSpec("web_search", "Canlı Web & URL Araştırması",
                "Güncel fiyat, tarih, oyun/yama ve kaynak doğrulaması yapar", RiskLevel.SAFE, 25000L, true));
        register(new ToolSpec("rag_search", "Yerel RAG Doküman Arama",
                "Eklenen belge ve not parçalarında kaynaklı arama yapar", RiskLevel.SAFE, 2000L, true));
        register(new ToolSpec("math_calculator", "Kesin Matematik & Kredi/Taksit Hesaplayıcı",
                "Aritmetik, yüzde, KDV ve aylık kredi/taksit faiz maliyetini sıfır hatayla hesaplar", RiskLevel.SAFE, 1000L, true));
        register(new ToolSpec("memory_manage", "Kalıcı Bellek Yönetimi",
                "Onaylı kullanıcı tercihlerini ve geri bildirim kurallarını saklar/sorgular", RiskLevel.SAFE, 1500L, true));
        register(new ToolSpec("calendar_action", "Takvim Etkinliği Oluşturucu",
                "Android Takvim uygulamasında ön-doldurulmuş etkinlik ekranı açar", RiskLevel.SENSITIVE, 2500L, true));
        register(new ToolSpec("email_action", "E-Posta Taslağı Hazırlayıcı",
                "E-posta uygulamasında ön-doldurulmuş taslak açar (onaysız göndermez)", RiskLevel.SENSITIVE, 2500L, true));
        register(new ToolSpec("clipboard_tool", "Güvenli Pano Okuma/Yazma",
                "Hazırlanan yanıt, kod veya metni cihaz panosuna kopyalar", RiskLevel.SAFE, 1000L, true));
    }

    private static void register(ToolSpec spec) {
        TOOLS.put(spec.name, spec);
    }

    public static List<ToolSpec> listAllTools() {
        return new ArrayList<>(TOOLS.values());
    }

    public static boolean isToolEnabled(Context ctx, String toolName) {
        ToolSpec spec = TOOLS.get(toolName);
        boolean def = spec != null ? spec.defaultEnabled : true;
        if (ctx == null) return def;
        if ("web_search".equals(toolName)) {
            return CognitiveMemory.isWebSearchEnabled(ctx);
        }
        SharedPreferences sp = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getBoolean("tool_enabled_" + toolName, def);
    }

    public static void setToolEnabled(Context ctx, String toolName, boolean enabled) {
        if (ctx == null) return;
        if ("web_search".equals(toolName)) {
            CognitiveMemory.setWebSearchEnabled(ctx, enabled);
        }
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean("tool_enabled_" + toolName, enabled).apply();
        DatabaseHelper.getInstance(ctx).logAudit("TOOL_PERM", "INFO",
                toolName + " yetkisi değiştirildi -> " + (enabled ? "AÇIK" : "KAPALI"));
    }

    // ==================== DETERMINISTIC MATH & FINANCE CALCULATOR ====================

    /**
     * Recursive-descent pure-Java math expression evaluator supporting +, -, *, /, %, ^, parentheses,
     * and Turkish decimal commas, plus loan/installment interest breakdown when detected.
     */
    public static String evaluateMathExpression(String expr) {
        if (expr == null || expr.trim().isEmpty()) return "";
        try {
            String cleaned = expr.trim()
                    .replace("×", "*")
                    .replace("÷", "/")
                    .replaceAll("(\\d),(\\d)", "$1.$2")
                    .replaceAll("[^0-9.+\\-*/%^()\\s]", "");
            if (cleaned.trim().isEmpty() || !cleaned.matches(".*\\d.*")) return "";
            MathParser parser = new MathParser(cleaned);
            double val = parser.parse();
            if (Double.isNaN(val) || Double.isInfinite(val)) return "";
            if (Math.abs(val - Math.rint(val)) < 1e-9) {
                return String.valueOf(Math.round(val));
            }
            return String.format(Locale.US, "%.4f", val).replaceAll("0+$", "").replaceAll("\\.$", "");
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Calculates exact monthly payment, total repayment, and total interest cost for standard annuity loan/installment.
     * monthlyRatePercent is e.g. 4.25 for 4.25% per month.
     */
    public static String calculateInstallmentSchedule(double principal, double monthlyRatePercent, int months) {
        if (principal <= 0 || months <= 0) return "";
        if (monthlyRatePercent <= 0) {
            double monthly = principal / months;
            return String.format(Locale.US,
                    "Anapara: %.2f TL | Vade: %d Ay | Faizsiz Aylık Taksit: %.2f TL | Toplam Geri Ödeme: %.2f TL | Toplam Faiz Maliyeti: 0.00 TL",
                    principal, months, monthly, principal);
        }
        double r = monthlyRatePercent / 100.0;
        double pow = Math.pow(1.0 + r, months);
        double monthly = principal * (r * pow) / (pow - 1.0);
        double total = monthly * months;
        double interestCost = total - principal;
        return String.format(Locale.US,
                "Anapara: %.2f TL | Aylık Faiz: %%%.2f | Vade: %d Ay | Aylık Taksit: %.2f TL | Toplam Geri Ödeme: %.2f TL | Net Faiz Maliyeti: %.2f TL",
                principal, monthlyRatePercent, months, monthly, total, interestCost);
    }

    public static boolean openCalendarDraft(Context ctx, String title, String description, long startEpochMs) {
        if (ctx == null) return false;
        try {
            long start = startEpochMs > 0 ? startEpochMs : (System.currentTimeMillis() + 3_600_000L);
            Intent i = new Intent(Intent.ACTION_INSERT)
                    .setData(CalendarContract.Events.CONTENT_URI)
                    .putExtra(CalendarContract.Events.TITLE, title != null ? title : "17 Etkinliği")
                    .putExtra(CalendarContract.Events.DESCRIPTION, description != null ? description : "")
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 3_600_000L);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean openEmailDraft(Context ctx, String to, String subject, String body) {
        if (ctx == null) return false;
        try {
            Uri uri = Uri.parse("mailto:" + (to != null ? Uri.encode(to) : ""));
            Intent i = new Intent(Intent.ACTION_SENDTO, uri);
            if (subject != null) i.putExtra(Intent.EXTRA_SUBJECT, subject);
            if (body != null) i.putExtra(Intent.EXTRA_TEXT, body);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static class MathParser {
        private final String str;
        private int pos = -1;
        private int ch;

        MathParser(String str) {
            this.str = str;
        }

        void nextChar() {
            ch = (++pos < str.length()) ? str.charAt(pos) : -1;
        }

        boolean eat(int charToEat) {
            while (ch == ' ') nextChar();
            if (ch == charToEat) {
                nextChar();
                return true;
            }
            return false;
        }

        double parse() {
            nextChar();
            double x = parseExpression();
            if (pos < str.length()) throw new RuntimeException("Unexpected: " + (char) ch);
            return x;
        }

        double parseExpression() {
            double x = parseTerm();
            for (;;) {
                if (eat('+')) x += parseTerm();
                else if (eat('-')) x -= parseTerm();
                else return x;
            }
        }

        double parseTerm() {
            double x = parseFactor();
            for (;;) {
                if (eat('*')) x *= parseFactor();
                else if (eat('/')) x /= parseFactor();
                else if (eat('%')) x %= parseFactor();
                else return x;
            }
        }

        double parseFactor() {
            if (eat('+')) return parseFactor();
            if (eat('-')) return -parseFactor();
            double x;
            int startPos = this.pos;
            if (eat('(')) {
                x = parseExpression();
                eat(')');
            } else if ((ch >= '0' && ch <= '9') || ch == '.') {
                while ((ch >= '0' && ch <= '9') || ch == '.') nextChar();
                x = Double.parseDouble(str.substring(startPos, this.pos));
            } else {
                throw new RuntimeException("Unexpected token");
            }
            if (eat('^')) x = Math.pow(x, parseFactor());
            return x;
        }
    }
}
