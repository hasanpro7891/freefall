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
    public static final String KEY_ONBOARDING_DONE = "ui_onboarding_done_v2";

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
            this.isLight = light;
            if (light) {
                // High-contrast calm Slate/Paper Light Theme (WCAG AA >= 7:1 primary contrast)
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
            } else {
                // Deep Obsidian-Slate Pro Dark Theme (WCAG AA >= 9:1 primary contrast)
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

    public static boolean isLightTheme(Context ctx) {
        if (ctx == null) return false;
        return ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_LIGHT_THEME, false);
    }

    public static void setLightTheme(Context ctx, boolean light) {
        if (ctx == null) return;
        ctx.getSharedPreferences(CognitiveMemory.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_LIGHT_THEME, light).apply();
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
        return new Palette(isLightTheme(ctx));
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
