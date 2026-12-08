package com.silungwe.helperai.ussd;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdSecurityManager;

/** Receives USSD dialog text seen by the accessibility service and keeps the database honest. */
public class UssdLiveMonitor {

    public interface Listener {
        void onLiveStatus(String status);
    }

    private static UssdLiveMonitor instance;

    public static synchronized UssdLiveMonitor get(Context c) {
        if (instance == null) instance = new UssdLiveMonitor(c.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Listener listener;
    private String lastText = "";
    private long lastAt;
    private volatile String lastStatus = "No USSD screen seen yet.";

    private UssdLiveMonitor(Context c) {
        context = c;
    }

    public void setListener(Listener l) { listener = l; }
    public String getLastStatus() { return lastStatus; }

    public synchronized void onScreenText(String text) {
        long now = System.currentTimeMillis();
        if (text.equals(lastText) && now - lastAt < 2500) return;
        lastText = text;
        lastAt = now;

        UssdMenu menu = UssdMenuParser.parse(text);
        String status;
        if (menu.kind == UssdMenu.Kind.PIN_PROMPT) {
            status = "PIN screen on display. Not read, not stored. Enter it yourself.";
        } else if (menu.kind == UssdMenu.Kind.MENU && menu.isReliablyReadable()) {
            UssdDatabase db = UssdDatabase.get(context);
            UssdDatabase.Match m = db.findBestNode(menu);
            if (m == null) {
                db.saveUnmatchedRaw(menu.raw);
                status = "Saw a menu I haven't learned (" + menu.options.size() + " options).";
            } else {
                UssdDatabase.Observation o = db.saveObservation(m.serviceId, UssdSessionManager.DEFAULT_SIM, m.path, menu);
                db.logNav(m.serviceId, m.path, "LIVE_" + o.type.name(), o.summary);
                status = "Live menu " + (m.path.isEmpty() ? "(main)" : m.path) + ": " + o.type
                        + (o.type == UssdDatabase.Observation.Type.CHANGED ? " - " + o.summary : "");
            }
        } else {
            status = "Saw " + com.silungwe.helperai.ussd.core.UssdReplyClassifier.describe(menu.kind)
                    + (UssdSecurityManager.mustStopAutomation(menu) ? " (needs you)." : ".");
        }
        lastStatus = status;
        final String s = status;
        main.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onLiveStatus(s);
            }
        });
    }
}
