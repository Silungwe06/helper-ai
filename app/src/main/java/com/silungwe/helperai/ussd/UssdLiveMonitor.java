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

    private final com.silungwe.helperai.ussd.core.UssdSessionTracker tracker = new com.silungwe.helperai.ussd.core.UssdSessionTracker();
    private static final java.util.regex.Pattern TRANSIENT = java.util.regex.Pattern.compile(
            "(ussd code running|please wait|processing|loading|connection problem or invalid mmi)",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    public synchronized void onScreenText(String text) {
        onScreenText(text, null);
    }

    /** A 1-2 digit menu choice typed in the USSD box (the tracker validates it against the menu on screen). */
    public synchronized void onChoice(int n, String pkg) {
        tracker.onChoice(n, pkg, System.currentTimeMillis());
    }

    /** Every USSD screen the user opens by hand (or another feature drives) is stored under its menu path. */
    public synchronized void onScreenText(String text, String pkg) {
        if (text == null || text.trim().isEmpty()) return;
        if (text.length() < 120 && TRANSIENT.matcher(text).find()) return;
        long now = System.currentTimeMillis();
        final UssdDatabase db = UssdDatabase.get(context);
        UssdMenu menu = UssdMenuParser.parse(text);
        String status;
        try {
            com.silungwe.helperai.ussd.core.UssdSessionTracker.Decision d = tracker.onScreen(menu, text, pkg, now,
                    new com.silungwe.helperai.ussd.core.UssdSessionTracker.Index() {
                        @Override
                        public com.silungwe.helperai.ussd.core.UssdSessionTracker.Located locate(UssdMenu live) {
                            UssdDatabase.Match m = db.findBestNode(live, 0.8);
                            return m == null ? null : new com.silungwe.helperai.ussd.core.UssdSessionTracker.Located(m.serviceId, m.path);
                        }
                    });
            UssdMenu keep = com.silungwe.helperai.ussd.core.UssdSessionTracker.sanitize(menu);
            switch (d.kind) {
                case KNOWN:
                case CHILD: {
                    UssdDatabase.Observation o = db.saveObservation(d.serviceId, UssdSessionManager.DEFAULT_SIM, d.path, keep);
                    db.logNav(d.serviceId, d.path, "LIVE_" + o.type.name(), o.summary);
                    status = "Stored " + describe(menu) + " at " + (d.path.isEmpty() ? "main menu" : "menu " + d.path) + ": " + o.type
                            + (o.type == UssdDatabase.Observation.Type.CHANGED ? " - " + o.summary : "");
                    break;
                }
                case NEW_ROOT: {
                    long svc = db.ensureAutoService(simMccMnc(), menu.title);
                    if (svc < 0) {
                        status = "Saw a new menu but couldn't file it.";
                        break;
                    }
                    UssdDatabase.Observation o = db.saveObservation(svc, UssdSessionManager.DEFAULT_SIM, "", keep);
                    db.logNav(svc, "", "LIVE_" + o.type.name(), "new menu from phone");
                    tracker.confirmRoot(svc, menu);
                    status = "Stored a new menu (" + menu.options.size() + " options). Set its dial code in the service list later.";
                    break;
                }
                default:
                    status = "Saw " + describe(menu) + (UssdSecurityManager.mustStopAutomation(menu) ? " (needs you)." : ".");
            }
        } catch (RuntimeException e) {
            status = "Saw a USSD screen but couldn't store it.";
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

    private static String describe(UssdMenu m) {
        return com.silungwe.helperai.ussd.core.UssdReplyClassifier.describe(m.kind);
    }

    private String simMccMnc() {
        try {
            java.util.List<UssdSessionManager.SimInfo> sims = new UssdSessionManager(context).listSims();
            if (!sims.isEmpty() && sims.get(0).mccMnc != null && !sims.get(0).mccMnc.isEmpty()) return sims.get(0).mccMnc;
        } catch (RuntimeException ignored) {
        }
        return "64501";
    }
}
