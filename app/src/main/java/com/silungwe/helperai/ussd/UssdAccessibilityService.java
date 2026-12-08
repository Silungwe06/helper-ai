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
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        StringBuilder sb = new StringBuilder();
        collect(root, sb, 0);
        String text = sb.toString().trim();
        if (text.isEmpty()) return;
        if (UssdSessionManager.deliverFromReader(text)) {
            // The reply we dialled for has been captured: close the pop-up so the session ends.
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    performGlobalAction(GLOBAL_ACTION_BACK);
                }
            }, 400);
            return;
        }
        UssdLiveMonitor.get(this).onScreenText(text);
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
