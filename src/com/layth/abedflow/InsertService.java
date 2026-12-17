package com.layth.abedflow;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Accessibility service that types dictated text into the focused text
 * field of whatever app is in front. It acts only right after a
 * dictation finishes (auto-insert, if enabled in settings) or when the
 * user taps "Insert" on the preview card. It never reads or transmits
 * screen content on its own; it only looks for the focused editable
 * field at insert time.
 */
public class InsertService extends AccessibilityService {

    private static InsertService instance;

    public static boolean isRunning() { return instance != null; }

    @Override
    protected void onServiceConnected() {
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Intentionally empty: we only act after a dictation / user tap.
    }

    @Override
    public void onInterrupt() { }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    /**
     * Append text to the focused editable field of the front app.
     * Returns true if it worked.
     *
     * The bubble/status/preview overlays are not focusable, so the active
     * window should already be the front app — but we still search every
     * interactive window and skip our own package, so an overlay can
     * never steal the insert target.
     */
    public static boolean insertText(String text) {
        InsertService svc = instance;
        if (svc == null || text == null || text.isEmpty()) return false;
        try {
            AccessibilityNodeInfo focus = svc.findFocusedEditable();
            if (focus == null) return false;

            String current = currentText(focus);
            boolean needSpace = !current.isEmpty()
                    && !current.endsWith(" ") && !current.endsWith("\n");
            String merged = current + (needSpace ? " " : "") + text;

            // Make sure the field actually holds input focus and the
            // cursor sits at the end, so paste appends instead of
            // prepending or replacing a selection.
            try { focus.performAction(AccessibilityNodeInfo.ACTION_FOCUS); }
            catch (Exception ignored) { }
            moveCursorToEnd(focus, current.length());

            // Try paste first (most apps handle it like real typing,
            // including rich/custom fields), then verify; fall back to
            // ACTION_SET_TEXT with the merged text. If paste secretly
            // worked but verification looks stale, SET_TEXT overwrites
            // with the same merged result, so no duplication.
            boolean ok = false;
            if (svc.pasteInto(focus, (needSpace ? " " : "") + text)) {
                ok = verifyInserted(focus, current, text);
            }
            if (!ok) {
                Bundle args = new Bundle();
                args.putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        merged);
                ok = focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            }
            if (ok) moveCursorToEnd(focus, merged.length());

            // Clipboard backup should hold the plain dictated text,
            // without the separator space we may have pasted.
            svc.setClipboard(text);
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    /** Existing field text, treating a shown hint as empty. */
    private static String currentText(AccessibilityNodeInfo node) {
        CharSequence existing = node.getText();
        String current = existing == null ? "" : existing.toString();
        CharSequence hint = node.getHintText();
        if (hint != null && current.equals(hint.toString())) current = "";
        return current;
    }

    private static void moveCursorToEnd(AccessibilityNodeInfo node, int length) {
        try {
            Bundle sel = new Bundle();
            sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, length);
            sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, length);
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel);
        } catch (Exception ignored) { }
    }

    private void setClipboard(String text) {
        try {
            ClipboardManager cm =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Abed Flow", text));
            }
        } catch (Exception ignored) { }
    }

    private boolean pasteInto(AccessibilityNodeInfo node, String pasteText) {
        try {
            setClipboard(pasteText);
            return node.performAction(AccessibilityNodeInfo.ACTION_PASTE);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Did the paste actually land? Re-read the field: success means the
     * text grew and now ends with (or contains) what we dictated.
     * Some apps report paste success but ignore it; those fall through
     * to ACTION_SET_TEXT.
     */
    private static boolean verifyInserted(AccessibilityNodeInfo node,
                                          String before, String inserted) {
        try {
            node.refresh();
            String after = currentText(node);
            if (after.length() <= before.length()) return false;
            String tail = inserted.trim();
            return tail.isEmpty() || after.contains(tail);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Find the focused editable field in the front app. Searches the
     * active window first, then every interactive window (skipping our
     * own overlays), preferring application windows.
     */
    private AccessibilityNodeInfo findFocusedEditable() {
        List<AccessibilityNodeInfo> roots = new ArrayList<AccessibilityNodeInfo>();

        AccessibilityNodeInfo active = null;
        try { active = getRootInActiveWindow(); } catch (Exception ignored) { }
        if (active != null && !getPackageName().equals(active.getPackageName())) {
            roots.add(active);
        }

        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                // Application windows first, then the rest.
                for (int pass = 0; pass < 2; pass++) {
                    for (AccessibilityWindowInfo w : windows) {
                        boolean isApp = w.getType()
                                == AccessibilityWindowInfo.TYPE_APPLICATION;
                        if ((pass == 0) != isApp) continue;
                        AccessibilityNodeInfo root = null;
                        try { root = w.getRoot(); } catch (Exception ignored) { }
                        if (root == null) continue;
                        if (getPackageName().equals(root.getPackageName())) continue;
                        if (!roots.contains(root)) roots.add(root);
                    }
                }
            }
        } catch (Exception ignored) {
            // getWindows needs flagRetrieveInteractiveWindows; if it ever
            // fails, the active-window root above is the fallback.
        }

        for (AccessibilityNodeInfo root : roots) {
            AccessibilityNodeInfo found = findInTree(root);
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo findInTree(AccessibilityNodeInfo root) {
        // 1) The input-focused node, if it is editable.
        try {
            AccessibilityNodeInfo focus =
                    root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focus != null && focus.isEditable()) return focus;
        } catch (Exception ignored) { }

        // 2) Any editable that reports focus / accessibility focus.
        List<AccessibilityNodeInfo> editables = new ArrayList<AccessibilityNodeInfo>();
        collectEditables(root, editables, 0);
        for (AccessibilityNodeInfo node : editables) {
            if (node.isFocused() || node.isAccessibilityFocused()) return node;
        }

        // 3) Exactly one editable field on screen (e.g. WhatsApp's
        // message box): that must be the target, even if the app
        // doesn't report focus through accessibility.
        if (editables.size() == 1) return editables.get(0);
        return null;
    }

    private void collectEditables(AccessibilityNodeInfo node,
                                  List<AccessibilityNodeInfo> out, int depth) {
        if (node == null || depth > 40 || out.size() > 20) return;
        if (node.isEditable() && node.isVisibleToUser()) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            collectEditables(node.getChild(i), out, depth + 1);
        }
    }
}
