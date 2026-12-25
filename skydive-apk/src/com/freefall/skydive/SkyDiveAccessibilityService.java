package com.freefall.skydive;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Deep Android UI-Tree perception + Set-of-Mark (SoM) node grounding + precision hybrid
 * accessibility & gesture execution service.
 */
public class SkyDiveAccessibilityService extends AccessibilityService {

    private static volatile SkyDiveAccessibilityService instance;
    private final ExecutorService screenshotExecutor = Executors.newSingleThreadExecutor();

    private static volatile String cachedAppsCatalog = null;
    private static volatile long cachedAppsTimeMs = 0L;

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
        // On-demand snapshot extraction keeps idle battery & CPU usage at 0%.
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        screenshotExecutor.shutdownNow();
        super.onDestroy();
    }

    // ==================== MULTI-WINDOW UI TREE & SET-OF-MARK EXTRACTION ====================

    private static class RawCandidate {
        String role;
        String label;
        String resourceId;
        Rect bounds;
        boolean clickable;
        boolean longClickable;
        boolean editable;
        boolean scrollable;
        boolean checkable;
        boolean checked;
        boolean focused;
        boolean selected;
        int priority;
    }

    public ScreenPerception.UiSnapshot captureUiSnapshot(int screenW, int screenH) {
        ScreenPerception.UiSnapshot snap = new ScreenPerception.UiSnapshot();
        snap.screenWidth = Math.max(360, screenW);
        snap.screenHeight = Math.max(640, screenH);

        List<AccessibilityNodeInfo> rootsToScan = new ArrayList<>();
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null && !windows.isEmpty()) {
                AccessibilityNodeInfo systemUiRoot = null;
                for (AccessibilityWindowInfo win : windows) {
                    if (win == null) continue;
                    int type = win.getType();
                    if (type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        snap.keyboardVisible = true;
                        continue;
                    }
                    AccessibilityNodeInfo root = win.getRoot();
                    if (root == null) continue;
                    String pkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
                    if ("com.freefall.skydive".equals(pkg)) {
                        continue; // Ignore our own floating overlay HUD
                    }
                    if ("com.android.systemui".equals(pkg)) {
                        if (win.isActive() || win.isFocused()) {
                            rootsToScan.add(root);
                            if (snap.foregroundPackage.isEmpty()) snap.foregroundPackage = pkg;
                        } else if (systemUiRoot == null) {
                            systemUiRoot = root;
                        }
                        continue;
                    }
                    if (type == AccessibilityWindowInfo.TYPE_APPLICATION
                            || type == AccessibilityWindowInfo.TYPE_SYSTEM
                            || win.isActive()) {
                        rootsToScan.add(root);
                        if (snap.foregroundPackage.isEmpty() && !pkg.isEmpty()) {
                            snap.foregroundPackage = pkg;
                        }
                    }
                }
                if (rootsToScan.isEmpty() && systemUiRoot != null) {
                    rootsToScan.add(systemUiRoot);
                    snap.foregroundPackage = "com.android.systemui";
                }
            }
        } catch (Throwable ignored) {
        }

        if (rootsToScan.isEmpty()) {
            try {
                AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
                if (activeRoot != null) {
                    String pkg = activeRoot.getPackageName() != null ? activeRoot.getPackageName().toString() : "";
                    if (!"com.freefall.skydive".equals(pkg)) {
                        rootsToScan.add(activeRoot);
                        snap.foregroundPackage = pkg;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (!snap.foregroundPackage.isEmpty()) {
            snap.foregroundAppName = resolveAppName(this, snap.foregroundPackage);
        }

        List<RawCandidate> rawList = new ArrayList<>();
        int[] visitCounter = new int[]{0};
        for (AccessibilityNodeInfo root : rootsToScan) {
            collectNodesDfs(root, 0, snap.screenWidth, snap.screenHeight, rawList, snap, visitCounter);
        }

        // Deduplicate identical-bounds wrapper elements (keep highest priority / richest label)
        List<RawCandidate> deduped = new ArrayList<>();
        for (RawCandidate c : rawList) {
            boolean merged = false;
            for (int i = 0; i < deduped.size(); i++) {
                RawCandidate ex = deduped.get(i);
                if (nearlySameRect(ex.bounds, c.bounds, 10)) {
                    if (c.priority > ex.priority
                            || (c.priority == ex.priority && c.label.length() > ex.label.length())) {
                        if (c.label.isEmpty() && !ex.label.isEmpty()) c.label = ex.label;
                        c.clickable |= ex.clickable;
                        c.editable |= ex.editable;
                        c.scrollable |= ex.scrollable;
                        deduped.set(i, c);
                    } else {
                        if (ex.label.isEmpty() && !c.label.isEmpty()) ex.label = c.label;
                        ex.clickable |= c.clickable;
                        ex.editable |= c.editable;
                    }
                    merged = true;
                    break;
                }
            }
            if (!merged) deduped.add(c);
        }

        // Keep top 58 highest-value elements, then sort in natural top-to-bottom, left-to-right order
        if (deduped.size() > 58) {
            Collections.sort(deduped, (a, b) -> Integer.compare(b.priority, a.priority));
            deduped = new ArrayList<>(deduped.subList(0, 58));
        }

        Collections.sort(deduped, (a, b) -> {
            int rowA = a.bounds.top / 44;
            int rowB = b.bounds.top / 44;
            if (rowA != rowB) return Integer.compare(rowA, rowB);
            return Integer.compare(a.bounds.left, b.bounds.left);
        });

        long sig = 1469598103934665603L;
        sig = (sig ^ snap.foregroundPackage.hashCode()) * 1099511628211L;
        sig = (sig ^ (snap.keyboardVisible ? 1 : 0)) * 1099511628211L;

        int nextId = 1;
        for (RawCandidate c : deduped) {
            ScreenPerception.UiElement el = new ScreenPerception.UiElement();
            el.id = nextId++;
            el.role = c.role;
            el.label = c.label;
            el.resourceId = c.resourceId;
            el.boundsPx = c.bounds;
            el.centerX1000 = clamp1000(Math.round((c.bounds.exactCenterX() / snap.screenWidth) * 1000f));
            el.centerY1000 = clamp1000(Math.round((c.bounds.exactCenterY() / snap.screenHeight) * 1000f));
            el.clickable = c.clickable;
            el.longClickable = c.longClickable;
            el.editable = c.editable;
            el.scrollable = c.scrollable;
            el.checkable = c.checkable;
            el.checked = c.checked;
            el.focused = c.focused;
            el.selected = c.selected;
            snap.elements.add(el);

            sig = (sig ^ el.role.hashCode()) * 1099511628211L;
            sig = (sig ^ el.label.hashCode()) * 1099511628211L;
            sig = (sig ^ (el.centerX1000 * 31 + el.centerY1000)) * 1099511628211L;
        }
        snap.treeSignature = sig;
        return snap;
    }

    private void collectNodesDfs(
            AccessibilityNodeInfo node,
            int depth,
            int screenW,
            int screenH,
            List<RawCandidate> out,
            ScreenPerception.UiSnapshot snap,
            int[] visitCounter
    ) {
        if (node == null || depth > 26 || visitCounter[0] > 650) return;
        visitCounter[0]++;

        try {
            if (!node.isVisibleToUser()) return;

            Rect rect = new Rect();
            node.getBoundsInScreen(rect);
            if (!rect.intersect(0, 0, screenW, screenH)) return;
            if (rect.width() < 10 || rect.height() < 10) return;

            boolean clickable = node.isClickable();
            boolean longClickable = node.isLongClickable();
            boolean editable = node.isEditable();
            boolean scrollable = node.isScrollable();
            boolean checkable = node.isCheckable();
            boolean checked = node.isChecked();
            boolean focused = node.isFocused() || node.isAccessibilityFocused();
            boolean selected = node.isSelected();

            String cls = node.getClassName() != null ? node.getClassName().toString() : "";
            String role = classifyRole(cls, editable, clickable, checkable, scrollable);

            String label = extractDirectLabel(node);
            if (editable && focused && node.getText() != null) {
                snap.focusedInputText = cleanSingleLine(node.getText().toString(), 120);
            }

            // Aggregate child text for unlabeled clickable cards/buttons/tabs
            if (label.isEmpty() && (clickable || checkable || editable)) {
                label = collectChildTextSummary(node, 0);
            }

            String viewId = "";
            String rawId = node.getViewIdResourceName();
            if (rawId != null && !rawId.isEmpty()) {
                int slash = rawId.indexOf('/');
                viewId = (slash >= 0 && slash + 1 < rawId.length()) ? rawId.substring(slash + 1) : rawId;
            }

            boolean isFullScreenContainer = (rect.width() > screenW * 0.94f && rect.height() > screenH * 0.88f);
            boolean keep = false;
            int priority = 0;

            if (editable) {
                keep = true;
                priority = 100 + (focused ? 20 : 0);
            } else if (clickable || checkable) {
                if (!isFullScreenContainer || !label.isEmpty()) {
                    keep = true;
                    priority = 80 + (!label.isEmpty() ? 12 : 0) + (!viewId.isEmpty() ? 5 : 0);
                }
            } else if (longClickable && (!label.isEmpty() || !viewId.isEmpty())) {
                keep = true;
                priority = 65;
            } else if (scrollable && rect.height() > dpApprox(80)) {
                keep = true;
                priority = 50;
            } else if (!label.isEmpty() && label.length() >= 2 && !isFullScreenContainer) {
                // Informative visible text/header/price
                keep = true;
                priority = 35;
            }

            if (keep) {
                RawCandidate rc = new RawCandidate();
                rc.role = role;
                rc.label = label;
                rc.resourceId = viewId;
                rc.bounds = rect;
                rc.clickable = clickable;
                rc.longClickable = longClickable;
                rc.editable = editable;
                rc.scrollable = scrollable;
                rc.checkable = checkable;
                rc.checked = checked;
                rc.focused = focused;
                rc.selected = selected;
                rc.priority = priority;
                out.add(rc);
            }

            int childCount = node.getChildCount();
            for (int i = 0; i < childCount; i++) {
                collectNodesDfs(node.getChild(i), depth + 1, screenW, screenH, out, snap, visitCounter);
            }
        } catch (Throwable ignored) {
        }
    }

    private static int dpApprox(int dp) {
        return dp * 2;
    }

    private static String extractDirectLabel(AccessibilityNodeInfo node) {
        StringBuilder sb = new StringBuilder();
        if (node.getText() != null && node.getText().length() > 0) {
            sb.append(node.getText());
        }
        if (node.getContentDescription() != null && node.getContentDescription().length() > 0) {
            String cd = node.getContentDescription().toString().trim();
            if (sb.length() == 0) {
                sb.append(cd);
            } else if (!sb.toString().toLowerCase(Locale.ROOT).contains(cd.toLowerCase(Locale.ROOT))) {
                sb.append(" | ").append(cd);
            }
        }
        if (sb.length() == 0 && Build.VERSION.SDK_INT >= 26 && node.getHintText() != null) {
            sb.append(node.getHintText());
        }
        if (Build.VERSION.SDK_INT >= 30 && node.getStateDescription() != null
                && node.getStateDescription().length() > 0) {
            String sd = node.getStateDescription().toString().trim();
            if (!sd.isEmpty() && !sb.toString().contains(sd)) {
                if (sb.length() > 0) sb.append(" (").append(sd).append(")");
                else sb.append(sd);
            }
        }
        return cleanSingleLine(sb.toString(), 90);
    }

    private static String collectChildTextSummary(AccessibilityNodeInfo parent, int depth) {
        if (parent == null || depth > 2) return "";
        StringBuilder sb = new StringBuilder();
        int count = Math.min(parent.getChildCount(), 8);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo ch = parent.getChild(i);
            if (ch == null) continue;
            String t = extractDirectLabel(ch);
            if (t.isEmpty()) {
                t = collectChildTextSummary(ch, depth + 1);
            }
            if (!t.isEmpty()) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(t);
                if (sb.length() >= 85) break;
            }
        }
        return cleanSingleLine(sb.toString(), 90);
    }

    private static String classifyRole(String cls, boolean editable, boolean clickable, boolean checkable, boolean scrollable) {
        String low = cls.toLowerCase(Locale.ROOT);
        if (editable || low.contains("edittext") || low.contains("autocomplete")) return "INPUT";
        if (checkable || low.contains("switch") || low.contains("checkbox") || low.contains("radiobutton") || low.contains("toggle")) return "SW";
        if (low.contains("tab")) return "TAB";
        if (scrollable || low.contains("recyclerview") || low.contains("scrollview") || low.contains("listview") || low.contains("viewpager")) return "LIST";
        if (clickable || low.contains("button") || low.contains("imagebutton")) return "BTN";
        if (low.contains("image")) return "IMG";
        return "TXT";
    }

    private static String cleanSingleLine(String s, int maxLen) {
        if (s == null) return "";
        String clean = s.replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ").trim();
        if (clean.length() > maxLen) {
            return clean.substring(0, maxLen - 1) + "…";
        }
        return clean;
    }

    private static boolean nearlySameRect(Rect a, Rect b, int tol) {
        return Math.abs(a.left - b.left) <= tol
                && Math.abs(a.top - b.top) <= tol
                && Math.abs(a.right - b.right) <= tol
                && Math.abs(a.bottom - b.bottom) <= tol;
    }

    private static int clamp1000(int v) {
        return Math.max(0, Math.min(1000, v));
    }

    private static String resolveAppName(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        try {
            PackageManager pm = ctx.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            return label != null ? label.toString() : pkg;
        } catch (Throwable ignored) {
            return pkg;
        }
    }

    // ==================== PRECISION HYBRID GESTURE & NODE ACTIONS ====================

    public boolean performTapElementOrCoord(ScreenPerception.UiSnapshot snap, int targetId, float fallbackPx, float fallbackPy) {
        if (snap != null && targetId > 0) {
            ScreenPerception.UiElement el = snap.findById(targetId);
            if (el != null) {
                // First try exact semantic node click if element is small or partially covered, else gesture at exact center
                AccessibilityNodeInfo liveNode = findNodeMatchingBounds(el.boundsPx, el.resourceId);
                if (liveNode != null) {
                    AccessibilityNodeInfo clickTarget = liveNode;
                    int hops = 0;
                    while (clickTarget != null && !clickTarget.isClickable() && hops < 3) {
                        clickTarget = clickTarget.getParent();
                        hops++;
                    }
                    if (clickTarget != null && clickTarget.isClickable()) {
                        if (clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                            return true;
                        }
                    }
                }
                return performTap(el.boundsPx.exactCenterX(), el.boundsPx.exactCenterY());
            }
        }
        return performTap(fallbackPx, fallbackPy);
    }

    public boolean performTap(float x, float y) {
        Path p = new Path();
        p.moveTo(Math.max(2f, x), Math.max(2f, y));
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(p, 0L, 65L);
        GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGestureSync(gd, 750L);
    }

    public boolean performLongPress(float x, float y) {
        Path p = new Path();
        p.moveTo(Math.max(2f, x), Math.max(2f, y));
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(p, 0L, 680L);
        GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGestureSync(gd, 1300L);
    }

    public boolean performDoubleTap(float x, float y) {
        float cx = Math.max(2f, x);
        float cy = Math.max(2f, y);
        Path p1 = new Path();
        p1.moveTo(cx, cy);
        Path p2 = new Path();
        p2.moveTo(cx, cy);
        GestureDescription gd = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p1, 0L, 45L))
                .addStroke(new GestureDescription.StrokeDescription(p2, 125L, 45L))
                .build();
        return dispatchGestureSync(gd, 900L);
    }

    public boolean performSwipe(float x1, float y1, float x2, float y2, long durationMs, int screenW, int screenH) {
        // Clamp away from extreme left/right 4% edges to avoid triggering Android system Back gesture
        float safeMarginX = Math.max(18f, screenW * 0.045f);
        float sx1 = Math.max(safeMarginX, Math.min(screenW - safeMarginX, x1));
        float sx2 = Math.max(12f, Math.min(screenW - 12f, x2));
        float sy1 = Math.max(16f, Math.min(screenH - 16f, y1));
        float sy2 = Math.max(16f, Math.min(screenH - 16f, y2));

        Path p = new Path();
        p.moveTo(sx1, sy1);
        float midX = (sx1 + sx2) * 0.5f;
        float midY = (sy1 + sy2) * 0.5f;
        p.quadTo(midX, midY, sx2, sy2);
        long dur = Math.max(180L, Math.min(durationMs, 1400L));
        GestureDescription.StrokeDescription stroke =
                new GestureDescription.StrokeDescription(p, 0L, dur);
        GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
        return dispatchGestureSync(gd, dur + 650L);
    }

    private boolean dispatchGestureSync(GestureDescription gd, long timeoutMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] success = new boolean[]{false};
        try {
            boolean accepted = dispatchGesture(gd, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    success[0] = true;
                    latch.countDown();
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    success[0] = false;
                    latch.countDown();
                }
            }, null);
            if (!accepted) return false;
            latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            return success[0];
        } catch (Throwable ignored) {
            return false;
        }
    }

    public boolean performSmartType(
            Context ctx,
            ScreenPerception.UiSnapshot snap,
            int targetId,
            String text,
            boolean clearFirst,
            boolean pressEnter
    ) {
        if (text == null) return false;

        // 1. If a specific target_id was supplied, tap/focus it first so fake search pills open real EditTexts
        if (snap != null && targetId > 0) {
            ScreenPerception.UiElement el = snap.findById(targetId);
            if (el != null && !el.focused) {
                performTapElementOrCoord(snap, targetId, el.boundsPx.exactCenterX(), el.boundsPx.exactCenterY());
                try { Thread.sleep(320); } catch (InterruptedException ignored) {}
            }
        }

        // 2. Locate focused or editable AccessibilityNodeInfo across active windows
        AccessibilityNodeInfo targetNode = findFocusedOrBestEditable(snap, targetId);
        if (targetNode == null && snap != null && targetId > 0) {
            ScreenPerception.UiElement el = snap.findById(targetId);
            if (el != null) {
                performTap(el.boundsPx.exactCenterX(), el.boundsPx.exactCenterY());
                try { Thread.sleep(380); } catch (InterruptedException ignored) {}
                targetNode = findFocusedOrBestEditable(null, 0);
            }
        }
        if (targetNode == null) return false;

        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS);

        String finalText = text;
        if (!clearFirst && targetNode.getText() != null && !targetNode.isShowingHintText()) {
            String existing = targetNode.getText().toString();
            if (!existing.isEmpty()) {
                finalText = existing + text;
            }
        }

        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText);
        boolean typed = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);

        // Fallback for custom WebView/Compose inputs: copy to clipboard and paste
        if (!typed && ctx != null) {
            copyToClipboard(ctx, text);
            typed = targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        }

        if (typed && pressEnter) {
            try { Thread.sleep(140); } catch (InterruptedException ignored) {}
            performImeEnter(targetNode);
        }
        return typed;
    }

    public boolean performImeEnter(AccessibilityNodeInfo focusedOverride) {
        AccessibilityNodeInfo node = focusedOverride != null ? focusedOverride : findFocusedOrBestEditable(null, 0);
        if (node != null && Build.VERSION.SDK_INT >= 30) {
            if (node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId())) {
                return true;
            }
        }
        return false;
    }

    private AccessibilityNodeInfo findFocusedOrBestEditable(ScreenPerception.UiSnapshot snap, int targetId) {
        if (snap != null && targetId > 0) {
            ScreenPerception.UiElement el = snap.findById(targetId);
            if (el != null) {
                AccessibilityNodeInfo matched = findNodeMatchingBounds(el.boundsPx, el.resourceId);
                if (matched != null && matched.isEditable()) return matched;
            }
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            AccessibilityNodeInfo focus = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focus != null && focus.isEditable()) return focus;
            AccessibilityNodeInfo first = findFirstEditable(root);
            if (first != null) return first;
        }
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    String pkg = r.getPackageName() != null ? r.getPackageName().toString() : "";
                    if ("com.freefall.skydive".equals(pkg)) continue;
                    AccessibilityNodeInfo f = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    if (f != null && f.isEditable()) return f;
                    AccessibilityNodeInfo e = findFirstEditable(r);
                    if (e != null) return e;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private AccessibilityNodeInfo findFirstEditable(AccessibilityNodeInfo node) {
        return findFirstEditableBounded(node, 0, new int[]{450});
    }

    private AccessibilityNodeInfo findFirstEditableBounded(AccessibilityNodeInfo node, int depth, int[] budget) {
        if (node == null || depth > 26 || budget[0]-- <= 0) return null;
        if (node.isVisibleToUser() && node.isEditable()) return node;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo found = findFirstEditableBounded(node.getChild(i), depth + 1, budget);
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo findNodeMatchingBounds(Rect targetBounds, String resourceId) {
        int[] budget = new int[]{500};
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            AccessibilityNodeInfo hit = searchNodeDfs(root, targetBounds, resourceId, 0, budget);
            if (hit != null) return hit;
        }
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    String pkg = r.getPackageName() != null ? r.getPackageName().toString() : "";
                    if ("com.freefall.skydive".equals(pkg)) continue;
                    AccessibilityNodeInfo hit = searchNodeDfs(r, targetBounds, resourceId, 0, budget);
                    if (hit != null) return hit;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private AccessibilityNodeInfo searchNodeDfs(
            AccessibilityNodeInfo node,
            Rect targetBounds,
            String resourceId,
            int depth,
            int[] budget
    ) {
        if (node == null || depth > 26 || budget[0]-- <= 0 || !node.isVisibleToUser()) return null;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (nearlySameRect(r, targetBounds, 18)) {
            return node;
        }
        if (resourceId != null && !resourceId.isEmpty() && node.getViewIdResourceName() != null
                && node.getViewIdResourceName().endsWith("/" + resourceId)
                && Rect.intersects(r, targetBounds)) {
            return node;
        }
        int c = node.getChildCount();
        for (int i = 0; i < c; i++) {
            AccessibilityNodeInfo found = searchNodeDfs(node.getChild(i), targetBounds, resourceId, depth + 1, budget);
            if (found != null) return found;
        }
        return null;
    }

    public boolean performGlobalKey(String name) {
        if (name == null) return false;
        String k = normalizeTurkish(name);
        switch (k) {
            case "back":
            case "geri":
                return performGlobalAction(GLOBAL_ACTION_BACK);
            case "home":
            case "ana ekran":
            case "anaekran":
                return performGlobalAction(GLOBAL_ACTION_HOME);
            case "recents":
            case "son uygulamalar":
                return performGlobalAction(GLOBAL_ACTION_RECENTS);
            case "notifications":
            case "bildirimler":
                return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
            case "quick_settings":
            case "hizli ayarlar":
                return performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
            case "ime_enter":
            case "enter":
                return performImeEnter(null);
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
            takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor,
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

    // ==================== CLIPBOARD, INTENTS & TURKISH-AWARE APP LAUNCHER ====================

    public static boolean copyToClipboard(Context ctx, String text) {
        if (ctx == null || text == null) return false;
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("SkyDive AI", text));
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static String readClipboard(Context ctx) {
        if (ctx == null) return "";
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                    && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(ctx);
                return cs != null ? cs.toString() : "";
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static String getInstalledAppsSummary(Context ctx) {
        long now = System.currentTimeMillis();
        if (cachedAppsCatalog != null && (now - cachedAppsTimeMs) < 60_000L) {
            return cachedAppsCatalog;
        }
        if (ctx == null) return "";
        try {
            PackageManager pm = ctx.getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            List<String> names = new ArrayList<>();
            for (ApplicationInfo ai : apps) {
                if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
                if ("com.freefall.skydive".equals(ai.packageName)) continue;
                String label = String.valueOf(pm.getApplicationLabel(ai)).trim();
                if (!label.isEmpty() && !names.contains(label)) {
                    names.add(label);
                }
            }
            Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
            StringBuilder sb = new StringBuilder();
            int cap = Math.min(names.size(), 90);
            for (int i = 0; i < cap; i++) {
                if (i > 0) sb.append(", ");
                sb.append(names.get(i));
            }
            cachedAppsCatalog = sb.toString();
            cachedAppsTimeMs = now;
            return cachedAppsCatalog;
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static boolean launchAppOrUrl(Context ctx, String target) {
        if (ctx == null || target == null || target.trim().isEmpty()) return false;
        String t = target.trim();
        String norm = normalizeTurkish(t);
        try {
            // Direct URI schemes & deep links
            if (t.startsWith("http://") || t.startsWith("https://")
                    || t.startsWith("tel:") || t.startsWith("mailto:") || t.startsWith("geo:")) {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(t));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }
            if (norm.startsWith("google:") || norm.startsWith("ara:")) {
                String q = t.substring(t.indexOf(':') + 1).trim();
                Intent i = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }
            if (norm.startsWith("youtube:")) {
                String q = t.substring(t.indexOf(':') + 1).trim();
                Intent i = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q)));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }
            if (norm.startsWith("harita:") || norm.startsWith("maps:")) {
                String q = t.substring(t.indexOf(':') + 1).trim();
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q)));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }

            // System settings shortcuts
            String settingsAction = matchSettingsShortcut(norm);
            if (settingsAction != null) {
                Intent i = new Intent(settingsAction);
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
                String labelNorm = normalizeTurkish(String.valueOf(pm.getApplicationLabel(ai)));
                String pkgNorm = ai.packageName.toLowerCase(Locale.ROOT);
                if (labelNorm.equals(norm)) {
                    bestPkg = ai.packageName;
                    break;
                }
                if (labelNorm.startsWith(norm) && labelNorm.length() < bestScore) {
                    bestScore = labelNorm.length();
                    bestPkg = ai.packageName;
                } else if ((labelNorm.contains(norm) || pkgNorm.contains(norm))
                        && (labelNorm.length() + 50) < bestScore) {
                    bestScore = labelNorm.length() + 50;
                    bestPkg = ai.packageName;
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

    private static String matchSettingsShortcut(String norm) {
        switch (norm) {
            case "ayarlar":
            case "settings":
                return Settings.ACTION_SETTINGS;
            case "wifi":
            case "wi-fi":
            case "internet ayarlari":
                return Settings.ACTION_WIFI_SETTINGS;
            case "bluetooth":
                return Settings.ACTION_BLUETOOTH_SETTINGS;
            case "konum":
            case "gps":
                return Settings.ACTION_LOCATION_SOURCE_SETTINGS;
            case "ses":
            case "ses ayarlari":
                return Settings.ACTION_SOUND_SETTINGS;
            case "ekran":
            case "parlaklik":
                return Settings.ACTION_DISPLAY_SETTINGS;
            case "pil":
            case "batarya":
                return Settings.ACTION_BATTERY_SAVER_SETTINGS;
            case "uygulamalar":
                return Settings.ACTION_APPLICATION_SETTINGS;
            case "erisilebilirlik":
                return Settings.ACTION_ACCESSIBILITY_SETTINGS;
            default:
                return null;
        }
    }

    public static String normalizeTurkish(String input) {
        if (input == null) return "";
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case 'ı': case 'I': case 'İ': case 'i': sb.append('i'); break;
                case 'ş': case 'Ş': sb.append('s'); break;
                case 'ğ': case 'Ğ': sb.append('g'); break;
                case 'ü': case 'Ü': sb.append('u'); break;
                case 'ö': case 'Ö': sb.append('o'); break;
                case 'ç': case 'Ç': sb.append('c'); break;
                default: sb.append(Character.toLowerCase(c)); break;
            }
        }
        return sb.toString().trim();
    }
}
