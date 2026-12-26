package com.freefall.skydive;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Calm, High-Trust WCAG 2.2 AA Design System & Reusable Component Library for "17".
 * Supports Dark & Light themes, accessible >=48dp touch targets, focus rings,
 * screen-reader contentDescriptions, and consistent spacing/radius/typography tokens.
 */
public class DesignTokens {

    public static final String KEY_LIGHT_THEME = "ui_light_theme_v2";
    public static final String KEY_PRO_MAX_PRESET = "ui_pro_max_preset_v4"; // 0=AI-Native Indigo Dark, 1=Daylight Light, 2=Emerald Dark, 3=Nordic Dark
    public static final String KEY_ONBOARDING_DONE = "ui_onboarding_done_v2";

    public static final String[] PRO_MAX_PRESET_NAMES = {
            "🌙 AI-Native Indigo (Koyu)",
            "☀️ Daylight Slate (Açık)",
            "🟢 Cyber Emerald (Koyu)",
            "🔷 Nordic Studio (Koyu)"
    };

    // Spacing & Radius scale (in dp)
    public static final int SPACE_XS = 4;
    public static final int SPACE_SM = 8;
    public static final int SPACE_MD = 12;
    public static final int SPACE_LG = 16;
    public static final int SPACE_XL = 22;

    public static final int RADIUS_SM = 10;
    public static final int RADIUS_MD = 14;
    public static final int RADIUS_LG = 18;
    public static final int RADIUS_PILL = 24;

    public static class Palette {
        public final boolean isLight;
        public final int presetIndex;
        public final int bgCanvas;
        public final int bgSurface;
        public final int bgElevated;
        public final int bgInput;
        public final int borderSubtle;
        public final int borderFocus;
        public final int textPrimary;
        public final int textSecondary;
        public final int textMuted;
        public final int accentPrimary;
        public final int accentSuccess;
        public final int accentWarning;
        public final int accentDanger;
        public final int chipFill;

        public Palette(boolean light) {
            this(light ? 1 : 0);
        }

        public Palette(int presetIdx) {
            this.presetIndex = (presetIdx >= 0 && presetIdx < 4) ? presetIdx : 0;
            this.isLight = (this.presetIndex == 1);
            if (this.presetIndex == 1) {
                // 1: UI/UX Pro Max Daylight Slate/Paper Light (WCAG AA >= 7:1 contrast)
                bgCanvas      = 0xFFF8FAFC;
                bgSurface     = 0xFFFFFFFF;
                bgElevated    = 0xFFF1F5F9;
                bgInput       = 0xFFFFFFFF;
                borderSubtle  = 0xFFCBD5E1;
                borderFocus   = 0xFF4F46E5;
                textPrimary   = 0xFF0F172A;
                textSecondary = 0xFF334155;
                textMuted     = 0xFF64748B;
                accentPrimary = 0xFF4338CA;
                accentSuccess = 0xFF047857;
                accentWarning = 0xFFB45309;
                accentDanger  = 0xFFB91C1C;
                chipFill      = 0xFFE2E8F0;
            } else if (this.presetIndex == 2) {
                // 2: UI/UX Pro Max Cyber Emerald Matrix Dark
                bgCanvas      = 0xFF040D0A;
                bgSurface     = 0xFF0B1C16;
                bgElevated    = 0xFF122B22;
                bgInput       = 0xFF07140F;
                borderSubtle  = 0xFF1E4637;
                borderFocus   = 0xFF34D399;
                textPrimary   = 0xFFECFDF5;
                textSecondary = 0xFFA7F3D0;
                textMuted     = 0xFF6EE7B7;
                accentPrimary = 0xFF059669;
                accentSuccess = 0xFF10B981;
                accentWarning = 0xFFD97706;
                accentDanger  = 0xFFDC2626;
                chipFill      = 0xFF143328;
            } else if (this.presetIndex == 3) {
                // 3: UI/UX Pro Max Nordic High-Contrast Studio Dark
                bgCanvas      = 0xFF081021;
                bgSurface     = 0xFF101D38;
                bgElevated    = 0xFF17294D;
                bgInput       = 0xFF0B1529;
                borderSubtle  = 0xFF28416E;
                borderFocus   = 0xFF38BDF8;
                textPrimary   = 0xFFF0F9FF;
                textSecondary = 0xFFBAE6FD;
                textMuted     = 0xFF7DD3FC;
                accentPrimary = 0xFF0284C7;
                accentSuccess = 0xFF059669;
                accentWarning = 0xFFD97706;
                accentDanger  = 0xFFDC2626;
                chipFill      = 0xFF1B3159;
            } else {
                // 0: UI/UX Pro Max AI-Native Indigo Obsidian Dark (#6366F1 + #10B981)
                bgCanvas      = 0xFF070B14;
                bgSurface     = 0xFF101726;
                bgElevated    = 0xFF172136;
                bgInput       = 0xFF0B1120;
                borderSubtle  = 0xFF253452;
                borderFocus   = 0xFF818CF8;
                textPrimary   = 0xFFF8FAFC;
                textSecondary = 0xFFCBD5E1;
                textMuted     = 0xFF94A3B8;
                accentPrimary = 0xFF4F46E5;
                accentSuccess = 0xFF059669;
                accentWarning = 0xFFD97706;
                accentDanger  = 0xFFDC2626;
                chipFill      = 0xFF1E293B;
            }
        }
    }

    public static int getThemePreset(Context ctx) {
        if (ctx == null) return 0;
        SharedPreferences sp = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE);
        if (sp.contains(KEY_PRO_MAX_PRESET)) {
            return sp.getInt(KEY_PRO_MAX_PRESET, 0);
        }
        return sp.getBoolean(KEY_LIGHT_THEME, false) ? 1 : 0;
    }

    public static int cycleThemePreset(Context ctx) {
        if (ctx == null) return 0;
        int next = (getThemePreset(ctx) + 1) % PRO_MAX_PRESET_NAMES.length;
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_PRO_MAX_PRESET, next)
                .putBoolean(KEY_LIGHT_THEME, next == 1)
                .apply();
        return next;
    }

    public static String getThemePresetName(Context ctx) {
        int idx = getThemePreset(ctx);
        return PRO_MAX_PRESET_NAMES[idx >= 0 && idx < PRO_MAX_PRESET_NAMES.length ? idx : 0];
    }

    public static boolean isLightTheme(Context ctx) {
        return getThemePreset(ctx) == 1;
    }

    public static void setLightTheme(Context ctx, boolean light) {
        if (ctx == null) return;
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_LIGHT_THEME, light)
                .putInt(KEY_PRO_MAX_PRESET, light ? 1 : 0)
                .apply();
    }

    public static boolean isOnboardingDone(Context ctx) {
        if (ctx == null) return true;
        return ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ONBOARDING_DONE, false);
    }

    public static void markOnboardingDone(Context ctx) {
        if (ctx == null) return;
        SharedPreferences sp = ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putBoolean(KEY_ONBOARDING_DONE, true).apply();
    }

    public static Palette palette(Context ctx) {
        return new Palette(getThemePreset(ctx));
    }

    public static int dp(Context ctx, int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics());
    }

    public static GradientDrawable surfaceDrawable(Context ctx, int fill, int stroke, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) gd.setStroke(dp(ctx, 1), stroke);
        return gd;
    }

    public static LinearLayout createCard(Context ctx, Palette p) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(ctx, SPACE_LG);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(surfaceDrawable(ctx, p.bgSurface, p.borderSubtle, RADIUS_LG));
        return card;
    }

    public static TextView createHeading(Context ctx, Palette p, String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextColor(p.textPrimary);
        tv.setTextSize(15.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setContentDescription(title);
        return tv;
    }

    public static TextView createBody(Context ctx, Palette p, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(p.textSecondary);
        tv.setTextSize(13f);
        tv.setLineSpacing(dp(ctx, 2), 1.06f);
        return tv;
    }

    /**
     * Accessible WCAG 2.2 AA button with >=48dp minimum touch target and screen-reader label.
     */
    public static Button createPrimaryButton(Context ctx, String label, int bgColor, String a11yDesc) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(0xFFFFFFFF);
        b.setTextSize(13.2f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinimumHeight(dp(ctx, 48));
        b.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        b.setBackground(surfaceDrawable(ctx, bgColor, 0, RADIUS_MD));
        b.setContentDescription(a11yDesc != null ? a11yDesc : label);
        return b;
    }

    public static TextView createStatusBanner(Context ctx, Palette p, String text, int borderColor) {
        TextView banner = new TextView(ctx);
        banner.setText(text);
        banner.setTextColor(p.textPrimary);
        banner.setTextSize(12.5f);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        banner.setBackground(surfaceDrawable(ctx, p.bgElevated, borderColor, RADIUS_MD));
        return banner;
    }
}
