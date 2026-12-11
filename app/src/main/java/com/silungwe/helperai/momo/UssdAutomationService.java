package com.silungwe.helperai.momo;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads the system USSD dialog and presses buttons for the transaction preparation flow.
 *
 * Safety rules enforced here:
 *  - It does nothing unless {@link MobileMoneyManager} has armed a USSD session, and nothing at all
 *    once that session is halted at the PIN screen.
 *  - It only looks at telephony/dialer windows.
 *  - It NEVER reads the text of an input field (editable or password): input nodes are only ever
 *    written to, and only with menu digits, the recipient number and the amount.
 */
public class UssdAutomationService extends AccessibilityService {

    private static volatile UssdAutomationService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String lastHandledText = "";
    private boolean awaitingChange;

    private final Runnable readRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                readAndAct();
            } catch (Throwable t) {
                try {
                    com.silungwe.helperai.util.CrashLogger.record(UssdAutomationService.this, "ussd automation read", t);
                } catch (Throwable ignored) {
                    // never throw from here
                }
            }
        }
    };

    // After typing something we wait for the next screen. If Android never sends an event for it (it happens on some
    // phones), re-read the window a few times instead of sitting on a screen that nobody handles. A screen that was
    // already handled is ignored while awaitingChange is true, so this can never type twice.
    private int watchdogTicks;
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            try {
                MobileMoneyManager mm = MobileMoneyManager.get(UssdAutomationService.this);
                if (!awaitingChange || !mm.isUssdSessionActive() || mm.isUssdHalted()) return;
                if (++watchdogTicks > 12) return;
                readAndAct();
                handler.postDelayed(this, 1200);
            } catch (Throwable t) {
                try {
                    com.silungwe.helperai.util.CrashLogger.record(UssdAutomationService.this, "ussd watchdog", t);
                } catch (Throwable ignored) {
                    // never throw from here
                }
            }
        }
    };

    private void armWatchdog() {
        watchdogTicks = 0;
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, 1500);
    }

    // ------------------------------------------------------------------ static helpers

    public static boolean isEnabled(Context context) {
        String enabled = Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabled)) return false;
        ComponentName ours = new ComponentName(context, UssdAutomationService.class);
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabled);
        while (splitter.hasNext()) {
            ComponentName c = ComponentName.unflattenFromString(splitter.next());
            if (c != null && c.equals(ours)) return true;
        }
        return false;
    }

    /** Dismisses the USSD dialog if it is on screen (used for user cancels). */
    public static void requestCancel() {
        UssdAutomationService s = instance;
        if (s != null) s.handler.post(new Runnable() {
            @Override
            public void run() {
                UssdAutomationService me = instance;
                if (me != null) me.cancelDialog(false);
            }
        });
    }

    // ------------------------------------------------------------------ service lifecycle

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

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

    @Override
    public void onInterrupt() { }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            handleEvent(event);
        } catch (Throwable t) {
            // An exception escaping an accessibility service makes Android switch it off.
            try {
                com.silungwe.helperai.util.CrashLogger.record(this, "ussd automation", t);
            } catch (Throwable ignored) {
                // never throw from here
            }
        }
    }

    private void handleEvent(AccessibilityEvent event) {
        if (event == null) return;
        MobileMoneyManager mm = MobileMoneyManager.get(this);
        // Outside an armed session, or once halted at the PIN screen, never touch any window.
        if (!mm.isUssdSessionActive() || mm.isUssdHalted()) return;
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null) return;
        String p = pkg.toString();
        if (p.equals(getPackageName())) return;
        if (!isTelephonyPackage(p)) {
            mm.noteIgnoredPackage(p);
            return;
        }
        handler.removeCallbacks(readRunnable);
        handler.postDelayed(readRunnable, 300);
    }

    // ------------------------------------------------------------------ reading

    private static boolean isTelephonyPackage(String p) {
        String l = p.toLowerCase(Locale.ROOT);
        return l.contains("phone") || l.contains("telecom") || l.contains("dialer")
                || l.contains("incallui") || l.contains("ussd");
    }

    private static final class Collected {
        final List<String> texts = new ArrayList<String>();
        final List<AccessibilityNodeInfo> buttons = new ArrayList<AccessibilityNodeInfo>();
        AccessibilityNodeInfo input;
        boolean password;
    }

    private void walk(AccessibilityNodeInfo n, Collected c, int depth) {
        if (n == null || depth > 25) return;
        CharSequence cls = n.getClassName();
        String cn = cls == null ? "" : cls.toString();
        boolean editable = n.isEditable() || cn.contains("EditText");
        if (editable) {
            // Remember the field so we can type into it. Its text is deliberately never read.
            c.input = n;
            if (n.isPassword()) c.password = true;
        } else if (cn.contains("Button")) {
            c.buttons.add(n);
        } else {
            CharSequence t = n.getText();
            if (t != null && t.length() > 0) c.texts.add(t.toString());
        }
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), c, depth + 1);
    }

    private String lastUssdPkg = "";

    private void readAndAct() {
        MobileMoneyManager mm = MobileMoneyManager.get(this);
        if (!mm.isUssdSessionActive() || mm.isUssdHalted()) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        CharSequence pkg = root.getPackageName();
        if (pkg == null || !isTelephonyPackage(pkg.toString())) return;

        Collected c = new Collected();
        walk(root, c, 0);
        if (c.texts.isEmpty()) return;

        StringBuilder sb = new StringBuilder();
        for (String t : c.texts) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(t);
        }
        String message = sb.toString();
        if (awaitingChange && message.equals(lastHandledText)) return; // same screen, still loading
        lastHandledText = message;
        awaitingChange = false;
        lastUssdPkg = pkg.toString();
        try {
            com.silungwe.helperai.ussd.UssdLiveMonitor.get(this).onScreenText(message, lastUssdPkg);
        } catch (Throwable ignored) {
            // learning must never disturb a money flow
        }

        UssdScreen screen = UssdScreenParser.parse(message, c.input != null, c.password);
        UssdAction action = mm.onUssdScreen(screen);
        execute(action, c);
    }

    // ------------------------------------------------------------------ acting

    private void execute(UssdAction a, Collected c) {
        switch (a.type) {
            case SEND_TEXT:
                if (c.input == null) {
                    mmFail("I couldn't find the input box on the USSD screen.");
                    return;
                }
                try {
                    if (a.value != null && a.value.matches("\\d{1,2}")) {
                        com.silungwe.helperai.ussd.UssdLiveMonitor.get(this).onChoice(Integer.parseInt(a.value), lastUssdPkg);
                    }
                } catch (Throwable ignored) {
                    // learning must never disturb a money flow
                }
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, a.value);
                c.input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                AccessibilityNodeInfo send = pickSend(c.buttons);
                if (send == null) {
                    mmFail("I couldn't find the Send button on the USSD screen.");
                    return;
                }
                awaitingChange = true;
                send.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                armWatchdog();
                break;
            case FAIL:
                clickCancel(c.buttons, true);
                break;
            case WAIT:
            case HALT:
            case VERIFY:
            default:
                break; // VERIFY is resolved by the manager into FAIL or HALT before it gets here
        }
    }

    private void mmFail(String why) {
        MobileMoneyManager.get(this).failFromService(why);
        cancelDialog(true);
    }

    private static AccessibilityNodeInfo pickSend(List<AccessibilityNodeInfo> buttons) {
        for (AccessibilityNodeInfo b : buttons) {
            String t = label(b);
            if (t.equals("send") || t.equals("ok") || t.equals("reply") || t.equals("submit")
                    || t.equals("continue") || t.equals("yes")) return b;
        }
        for (AccessibilityNodeInfo b : buttons) {
            String t = label(b);
            if (!isCancelLabel(t)) return b;
        }
        return null;
    }

    private static boolean isCancelLabel(String t) {
        return t.equals("cancel") || t.equals("dismiss") || t.equals("close") || t.equals("no");
    }

    private static String label(AccessibilityNodeInfo b) {
        CharSequence t = b.getText();
        return t == null ? "" : t.toString().trim().toLowerCase(Locale.ROOT);
    }

    private boolean clickCancel(List<AccessibilityNodeInfo> buttons, boolean allowBack) {
        for (AccessibilityNodeInfo b : buttons) {
            if (isCancelLabel(label(b))) {
                b.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                return true;
            }
        }
        if (allowBack) {
            performGlobalAction(GLOBAL_ACTION_BACK);
            return true;
        }
        return false;
    }

    /** Presses Cancel/Dismiss on the telephony dialog if it is the active window. Reads only button labels. */
    private void cancelDialog(boolean allowBack) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        CharSequence pkg = root.getPackageName();
        if (pkg == null || !isTelephonyPackage(pkg.toString())) return;
        List<AccessibilityNodeInfo> buttons = new ArrayList<AccessibilityNodeInfo>();
        collectButtons(root, buttons, 0);
        clickCancel(buttons, allowBack);
    }

    private void collectButtons(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 25) return;
        CharSequence cls = n.getClassName();
        if (cls != null && cls.toString().contains("Button")) out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collectButtons(n.getChild(i), out, depth + 1);
    }
}
