package com.freefall.skydive;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Path;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class SkyDiveAccessibilityService extends AccessibilityService {

    private static volatile SkyDiveAccessibilityService instance;

    public static SkyDiveAccessibilityService getInstance() {
        return instance;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Event-driven hooks unused to save battery & CPU.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    public boolean performTap(float x, float y) {
        Path p = new Path();
        p.moveTo(Math.max(1f, x), Math.max(1f, y));
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(p, 0L, 60L);
        GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGesture(gd, null, null);
    }

    public boolean performSwipe(float x1, float y1, float x2, float y2, long durationMs) {
        Path p = new Path();
        p.moveTo(Math.max(1f, x1), Math.max(1f, y1));
        p.lineTo(Math.max(1f, x2), Math.max(1f, y2));
        long dur = Math.max(120L, Math.min(durationMs, 1500L));
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(p, 0L, dur);
        GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGesture(gd, null, null);
    }

    public boolean performType(String text) {
        if (text == null || text.isEmpty()) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        AccessibilityNodeInfo focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focus == null) {
            focus = findFirstEditable(root);
        }
        if (focus == null) return false;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        focus.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        return focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    private AccessibilityNodeInfo findFirstEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable()) return node;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo found = findFirstEditable(node.getChild(i));
            if (found != null) return found;
        }
        return null;
    }

    public boolean performGlobalKey(String name) {
        if (name == null) return false;
        String k = name.trim().toLowerCase(Locale.ROOT);
        switch (k) {
            case "back":
            case "geri":
                return performGlobalAction(GLOBAL_ACTION_BACK);
            case "home":
            case "ana ekran":
                return performGlobalAction(GLOBAL_ACTION_HOME);
            case "recents":
            case "son uygulamalar":
                return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case "notifications":
            case "bildirimler":
                return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
            default:
                return false;
        }
    }

    public Bitmap captureScreenshotSync(long timeoutMs) {
        if (Build.VERSION.SDK_INT < 30) {
            return null;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<Bitmap> ref = new AtomicReference<>(null);
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, Executors.newSingleThreadExecutor(),
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult result) {
                            try (HardwareBuffer hb = result.getHardwareBuffer()) {
                                ColorSpace cs = result.getColorSpace();
                                Bitmap hw = Bitmap.wrapHardwareBuffer(hb, cs);
                                if (hw != null) {
                                    ref.set(hw.copy(Bitmap.Config.ARGB_8888, false));
                                    hw.recycle();
                                }
                            } catch (Throwable ignored) {
                            } finally {
                                latch.countDown();
                            }
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            latch.countDown();
                        }
                    });
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Throwable ignored) {
        }
        return ref.get();
    }

    public static boolean launchAppOrUrl(Context ctx, String target) {
        if (target == null || target.trim().isEmpty()) return false;
        String t = target.trim();
        String low = t.toLowerCase(Locale.ROOT);
        try {
            if (low.startsWith("http://") || low.startsWith("https://")) {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(t));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }
            if (low.equals("ayarlar") || low.equals("settings")) {
                Intent i = new Intent(Settings.ACTION_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }
            if (low.equals("wifi") || low.equals("wi-fi")) {
                Intent i = new Intent(Settings.ACTION_WIFI_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }
            PackageManager pm = ctx.getPackageManager();
            Intent direct = pm.getLaunchIntentForPackage(t);
            if (direct != null) {
                direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(direct);
                return true;
            }
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            String bestPkg = null;
            int bestScore = Integer.MAX_VALUE;
            for (ApplicationInfo ai : apps) {
                Intent launch = pm.getLaunchIntentForPackage(ai.packageName);
                if (launch == null) continue;
                String label = String.valueOf(pm.getApplicationLabel(ai)).toLowerCase(Locale.ROOT);
                String pkg = ai.packageName.toLowerCase(Locale.ROOT);
                if (label.equals(low)) {
                    bestPkg = ai.packageName;
                    break;
                }
                if (label.contains(low) || pkg.contains(low)) {
                    int score = label.length();
                    if (score < bestScore) {
                        bestScore = score;
                        bestPkg = ai.packageName;
                    }
                }
            }
            if (bestPkg != null) {
                Intent launch = pm.getLaunchIntentForPackage(bestPkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(launch);
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}
