package com.silungwe.helperai.ussd;

import android.accessibilityservice.AccessibilityService;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * READ-ONLY. Reads the visible text of the system USSD dialog so HELPER AI can recognise menus the
 * user opens. It never clicks, never types, and skips every input field and password field, so a PIN
 * entry box is never read. Limited to the phone/telecom packages in ussd_accessibility_config.xml.
 *
 * Its only action: when {@link UssdSessionManager} dialled a code itself and is waiting for the reply, the
 * reply is handed over and the pop-up is closed with BACK. Pop-ups you open yourself are never touched.
 */
public class UssdAccessibilityService extends AccessibilityService {

    private static volatile boolean connected;
    private final Handler main = new Handler(Looper.getMainLooper());

    public static boolean isConnected() { return connected; }

    /** True when the user has this reader switched on in Accessibility settings (even if Android isn't running it right now). */
    public static boolean isEnabledInSettings(android.content.Context ctx) {
        try {
            String list = android.provider.Settings.Secure.getString(ctx.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (list == null) return false;
            android.content.ComponentName me = new android.content.ComponentName(ctx, UssdAccessibilityService.class);
            for (String part : list.split(":")) {
                android.content.ComponentName c = android.content.ComponentName.unflattenFromString(part.trim());
                if (me.equals(c)) return true;
            }
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Plain-words state for the screen: ON, switched off by the user/Android, or on but not running. */
    public static String stateText(android.content.Context ctx) {
        if (connected) return "ON";
        return isEnabledInSettings(ctx) ? "Enabled but not running (Android or the battery saver stopped it)"
                : "OFF (switched off in Accessibility settings)";
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        connected = true;
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        connected = false;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }

    // An exception escaping from an accessibility service makes Android switch it off. Nothing may escape.
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            handleEvent(event);
        } catch (Throwable t) {
            try {
                com.silungwe.helperai.util.CrashLogger.record(this, "ussd reader", t);
            } catch (Throwable ignored) {
                // never throw from here
            }
        }
    }

    private void handleEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            // Only a 1-2 digit menu choice is ever noted (and only if it is a real option of the menu on screen).
            if (!event.isPassword() && event.getText() != null && !event.getText().isEmpty()) {
                String typed = String.valueOf(event.getText().get(0)).trim();
                if (typed.matches("\\d{1,2}")) {
                    UssdLiveMonitor.get(this).onChoice(Integer.parseInt(typed), String.valueOf(event.getPackageName()));
                }
            }
            return;
        }
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        StringBuilder sb = new StringBuilder();
        collect(root, sb, 0);
        String text = sb.toString().trim();
        if (text.isEmpty()) return;
        int handled = UssdSessionManager.deliverFromReader(text, typer);
        if (handled == UssdSessionManager.KEEP_OPEN) return;
        if (handled == UssdSessionManager.CLOSE) {
            // The reply we dialled for has been captured (or the walk stopped): close the pop-up so the session ends.
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                }
            }, 400);
            return;
        }
        UssdLiveMonitor.get(this).onScreenText(text, String.valueOf(event.getPackageName()));
    }

    /**
     * Types ONE menu number into the pop-up that the app itself dialled and presses Send. Only used while the app is
     * walking a menu it has checked step by step; refuses password fields, and never reads what is in the field.
     */
    private final UssdSessionManager.Typer typer = new UssdSessionManager.Typer() {
        @Override
        public boolean typeAndSend(String digits) {
            if (digits == null || !digits.matches("\\d{1,2}")) return false;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            AccessibilityNodeInfo[] found = new AccessibilityNodeInfo[2];
            findControls(root, found, 0);
            AccessibilityNodeInfo input = found[0];
            AccessibilityNodeInfo send = found[1];
            if (input == null || send == null || input.isPassword()) return false;
            android.os.Bundle args = new android.os.Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, digits);
            if (!input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false;
            return send.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
    };

    /** found[0] = the input field, found[1] = the Send/OK button (never Cancel). */
    private void findControls(AccessibilityNodeInfo n, AccessibilityNodeInfo[] found, int depth) {
        if (n == null || depth > 20) return;
        CharSequence cls = n.getClassName();
        String c = cls == null ? "" : cls.toString();
        if (n.isEditable() || c.contains("EditText")) {
            if (found[0] == null) found[0] = n;
        } else if (c.contains("Button")) {
            CharSequence t = n.getText();
            String l = t == null ? "" : t.toString().trim().toLowerCase(java.util.Locale.ROOT);
            if (found[1] == null && (l.equals("send") || l.equals("ok") || l.equals("reply") || l.equals("submit")
                    || l.equals("continue"))) found[1] = n;
        }
        for (int i = 0; i < n.getChildCount(); i++) findControls(n.getChild(i), found, depth + 1);
    }

    private void collect(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > 20) return;
        CharSequence cls = node.getClassName();
        String c = cls == null ? "" : cls.toString();
        if (node.isPassword() || node.isEditable() || c.contains("EditText") || c.contains("Button")) return;
        CharSequence t = node.getText();
        if (t != null && t.length() > 0) sb.append(t).append('\n');
        for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i), sb, depth + 1);
    }

    @Override
    public void onInterrupt() { }
}
