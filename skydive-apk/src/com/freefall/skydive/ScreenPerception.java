package com.freefall.skydive;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Set-of-Mark (SoM) hybrid visual + Accessibility UI-Tree perception engine,
 * high-resolution region zooming, and perceptual state hashing.
 */
public class ScreenPerception {

    public static class UiElement {
        public int id;                  // 1-based Set-of-Mark index (#1..#N)
        public String role = "VIEW";    // BTN, INPUT, SW, TAB, LIST, IMG, TXT
        public String label = "";       // Visible text / contentDescription / hint
        public String resourceId = "";  // Short viewId suffix (e.g. search_src_text)
        public Rect boundsPx = new Rect();
        public int centerX1000;
        public int centerY1000;
        public boolean clickable;
        public boolean longClickable;
        public boolean editable;
        public boolean scrollable;
        public boolean checkable;
        public boolean checked;
        public boolean focused;
        public boolean selected;

        public boolean isInteractive() {
            return clickable || editable || scrollable || checkable || longClickable;
        }
    }

    public static class UiSnapshot {
        public String foregroundPackage = "";
        public String foregroundAppName = "";
        public boolean keyboardVisible = false;
        public String focusedInputText = "";
        public int screenWidth = 1080;
        public int screenHeight = 2400;
        public final List<UiElement> elements = new ArrayList<>();
        public long treeSignature = 0L;

        public UiElement findById(int targetId) {
            if (targetId <= 0) return null;
            for (UiElement el : elements) {
                if (el.id == targetId) return el;
            }
            return null;
        }

        public String toPromptTable() {
            StringBuilder sb = new StringBuilder();
            sb.append("=== AKTİF EKRAN DURUMU ===\n");
            if (!foregroundAppName.isEmpty() || !foregroundPackage.isEmpty()) {
                sb.append("Açık Uygulama: ")
                        .append(foregroundAppName.isEmpty() ? foregroundPackage : foregroundAppName + " (" + foregroundPackage + ")")
                        .append("\n");
            }
            sb.append("Ekran Klavyesi (IME): ").append(keyboardVisible ? "AÇIK (Alt ekranı kapatabilir; göndermek için act=\"ime_enter\" veya gizlemek için act=\"back\" kullanabilirsin)" : "KAPALI").append("\n");
            if (!focusedInputText.isEmpty()) {
                sb.append("Odaklı Yazı Kutusundaki Mevcut Metin: \"").append(focusedInputText).append("\"\n");
            }
            if (elements.isEmpty()) {
                sb.append("UI Ağacı: Erişilebilirlik düğümü yok (Oyun/WebView/Tuval veya servis kapalı — görüntü üzerinden 0..1000 x,y koordinatı kullan).\n");
                return sb.toString();
            }
            sb.append("Ekrandaki Set-of-Mark (#ID) Elemanları (Tıklama/yazma için target_id ver!):\n");
            for (UiElement e : elements) {
                sb.append("#").append(e.id).append(" [").append(e.role).append("]");
                if (!e.label.isEmpty()) {
                    sb.append(" \"").append(e.label).append("\"");
                }
                if (!e.resourceId.isEmpty()) {
                    sb.append(" (id:").append(e.resourceId).append(")");
                }
                List<String> flags = new ArrayList<>();
                if (e.editable) flags.add("YAZILABİLİR");
                else if (e.clickable) flags.add("TIKLANIR");
                if (e.scrollable) flags.add("KAYDIRILIR");
                if (e.checkable) flags.add(e.checked ? "SEÇİLİ✓" : "SEÇİLEBİLİR");
                if (e.focused) flags.add("ODAKLI");
                if (e.selected) flags.add("AKTİF");
                if (!flags.isEmpty()) {
                    sb.append(" {");
                    for (int i = 0; i < flags.size(); i++) {
                        if (i > 0) sb.append(",");
                        sb.append(flags.get(i));
                    }
                    sb.append("}");
                }
                sb.append(" @(").append(e.centerX1000).append(",").append(e.centerY1000).append(")\n");
            }
            return sb.toString();
        }
    }

    /**
     * Encodes a high-resolution frame with optional Set-of-Mark (#1..#N) visual badges
     * drawn cleanly on interactive UI elements so the VLM aligns visual pixels with exact node IDs.
     */
    public static byte[] encodeAnnotatedJpeg(
            Bitmap rawFrame,
            UiSnapshot snapshot,
            int maxEdge,
            int jpegQuality,
            boolean drawSomBadges
    ) {
        if (rawFrame == null || rawFrame.isRecycled()) return null;
        try {
            int srcW = rawFrame.getWidth();
            int srcH = rawFrame.getHeight();
            if (srcW <= 0 || srcH <= 0) return null;

            float scale = Math.min(1f, (float) maxEdge / Math.max(srcW, srcH));
            int outW = Math.max(1, Math.round(srcW * scale));
            int outH = Math.max(1, Math.round(srcH * scale));

            boolean shouldAnnotate = drawSomBadges && snapshot != null && !snapshot.elements.isEmpty()
                    && snapshot.screenWidth > 0 && snapshot.screenHeight > 0;

            Bitmap work;
            if (shouldAnnotate) {
                Bitmap scaled = (scale < 0.995f)
                        ? Bitmap.createScaledBitmap(rawFrame, outW, outH, true)
                        : rawFrame;
                if (scaled == null) return null;
                work = scaled.copy(Bitmap.Config.ARGB_8888, true);
                if (scaled != rawFrame) scaled.recycle();
                if (work == null) return null;
                drawSetOfMarkOverlay(work, snapshot);
            } else {
                work = (scale < 0.995f)
                        ? Bitmap.createScaledBitmap(rawFrame, outW, outH, true)
                        : rawFrame;
                if (work == null) return null;
            }

            ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
            work.compress(Bitmap.CompressFormat.JPEG, jpegQuality, bos);
            if (work != rawFrame) {
                work.recycle();
            }
            return bos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void drawSetOfMarkOverlay(Bitmap canvasBmp, UiSnapshot snap) {
        int bmpW = canvasBmp.getWidth();
        int bmpH = canvasBmp.getHeight();
        float sx = (float) bmpW / (float) snap.screenWidth;
        float sy = (float) bmpH / (float) snap.screenHeight;

        Canvas canvas = new Canvas(canvasBmp);
        Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(Math.max(1.8f, bmpW / 420f));

        Paint badgeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        badgeBgPaint.setStyle(Paint.Style.FILL);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        float textSize = Math.max(13f, Math.min(22f, bmpW / 46f));
        textPaint.setTextSize(textSize);

        int drawn = 0;
        for (UiElement el : snap.elements) {
            if (!el.isInteractive()) continue;
            if (drawn >= 42) break; // keep screenshot clean and readable

            float l = el.boundsPx.left * sx;
            float t = el.boundsPx.top * sy;
            float r = el.boundsPx.right * sx;
            float b = el.boundsPx.bottom * sy;
            if (r - l < 8f || b - t < 8f) continue;

            int strokeColor;
            int badgeColor;
            if (el.editable) {
                strokeColor = 0xCC10B981; // Emerald for inputs
                badgeColor = 0xEE047857;
            } else if (el.scrollable && !el.clickable) {
                strokeColor = 0x99F59E0B; // Amber for scroll containers
                badgeColor = 0xDDB45309;
            } else {
                strokeColor = 0xBB38BDF8; // Sky-cyan for clickable controls
                badgeColor = 0xEE0369A1;
            }

            boxPaint.setColor(strokeColor);
            RectF rect = new RectF(l, t, r, b);
            canvas.drawRoundRect(rect, 4f, 4f, boxPaint);

            String tag = String.valueOf(el.id);
            float tw = textPaint.measureText(tag);
            float padX = 4.5f;
            float badgeW = tw + padX * 2f;
            float badgeH = textSize + 5f;
            float bx = Math.max(1f, Math.min(bmpW - badgeW - 1f, l));
            float by = (t >= badgeH + 2f) ? (t - badgeH + 2f) : Math.max(1f, t);

            badgeBgPaint.setColor(badgeColor);
            RectF pill = new RectF(bx, by, bx + badgeW, by + badgeH);
            canvas.drawRoundRect(pill, 5f, 5f, badgeBgPaint);
            canvas.drawText(tag, bx + padX, by + textSize - 1f, textPaint);
            drawn++;
        }
    }

    /**
     * Crops a high-definition magnified region (0..1000 coordinates) from the raw frame
     * at 94% JPEG quality so the model can read tiny formulas, numbers, or icons.
     */
    public static byte[] cropMagnifiedRegionJpeg(Bitmap rawFrame, int nx1, int ny1, int nx2, int ny2) {
        if (rawFrame == null || rawFrame.isRecycled()) return null;
        try {
            int w = rawFrame.getWidth();
            int h = rawFrame.getHeight();
            int minX = Math.max(0, Math.min(nx1, nx2));
            int maxX = Math.min(1000, Math.max(nx1, nx2));
            int minY = Math.max(0, Math.min(ny1, ny2));
            int maxY = Math.min(1000, Math.max(ny1, ny2));

            // Ensure at least a 18% x 18% window if the model gave a single point or tiny box
            if (maxX - minX < 140) {
                int cx = (minX + maxX) / 2;
                minX = Math.max(0, cx - 120);
                maxX = Math.min(1000, cx + 120);
            }
            if (maxY - minY < 140) {
                int cy = (minY + maxY) / 2;
                minY = Math.max(0, cy - 120);
                maxY = Math.min(1000, cy + 120);
            }

            int px = Math.max(0, Math.round((minX / 1000f) * w));
            int py = Math.max(0, Math.round((minY / 1000f) * h));
            int pw = Math.min(w - px, Math.max(32, Math.round(((maxX - minX) / 1000f) * w)));
            int ph = Math.min(h - py, Math.max(32, Math.round(((maxY - minY) / 1000f) * h)));

            Bitmap cropped = Bitmap.createBitmap(rawFrame, px, py, pw, ph);
            ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
            cropped.compress(Bitmap.CompressFormat.JPEG, 94, bos);
            if (cropped != rawFrame) cropped.recycle();
            return bos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 64-bit perceptual difference hash (dHash) to detect whether a screen transition occurred.
     */
    public static long computePerceptualHash(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return 0L;
        try {
            Bitmap tiny = Bitmap.createScaledBitmap(bmp, 9, 8, true);
            long hash = 0L;
            int bit = 0;
            for (int y = 0; y < 8; y++) {
                int prevLum = lum(tiny.getPixel(0, y));
                for (int x = 1; x < 9; x++) {
                    int curLum = lum(tiny.getPixel(x, y));
                    if (curLum > prevLum + 2) {
                        hash |= (1L << bit);
                    }
                    prevLum = curLum;
                    bit++;
                }
            }
            if (tiny != bmp) tiny.recycle();
            return hash;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static int hammingDistance(long h1, long h2) {
        return Long.bitCount(h1 ^ h2);
    }

    private static int lum(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 77 + g * 150 + b * 29) >> 8;
    }
}
