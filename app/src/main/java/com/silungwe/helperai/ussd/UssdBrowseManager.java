package com.silungwe.helperai.ussd;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.silungwe.helperai.ussd.core.UssdBrowseLogic;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdNavigationPlanner;
import com.silungwe.helperai.ussd.core.UssdOption;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Answers "show me the data packages" by reading the LIVE USSD menus: open the service, follow the
 * option that leads towards the topic (max 3 levels), stop at products/prices or anything
 * transactional, and report what is on screen. Read-only: it never selects a product, never
 * answers a prompt, never touches a PIN. Live menus are also saved to the learned database.
 */
public class UssdBrowseManager {

    public interface Done {
        void on(String text);
    }

    private static final int MAX_SERVICES = 3;
    private static final int MAX_FOLLOWS = 3;
    private static final long GAP_MS = 1500;

    private static UssdBrowseManager instance;

    public static synchronized UssdBrowseManager get(Context c) {
        if (instance == null) instance = new UssdBrowseManager(c.getApplicationContext());
        return instance;
    }

    private final UssdDatabase db;
    private final UssdSessionManager session;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean running;
    private Done done;
    private UssdBrowseLogic.Topic topic;
    private List<UssdDatabase.ServiceRow> candidates;
    private int candIndex;
    private int subId;
    private final List<Integer> path = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private final List<String> tried = new ArrayList<>();
    private int token;

    private UssdBrowseManager(Context c) {
        db = UssdDatabase.get(c);
        session = new UssdSessionManager(c);
    }

    /** Returns true when the request is a USSD browse request and has been taken over (reply arrives via d). */
    public boolean tryHandle(String input, Done d) {
        String q = input == null ? "" : input.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        UssdBrowseLogic.Topic t = UssdBrowseLogic.parseTopic(q);
        if (t == null) return false;
        if (running) {
            d.on("I'm still reading a USSD menu. Give me a moment.");
            return true;
        }
        if (!session.hasCallPermission()) {
            d.on("I need call permission to read USSD menus. Open Settings, then USSD Intelligence, and allow it.");
            return true;
        }
        String wantMcc = q.contains("airtel") ? "64501" : q.contains("mtn") ? "64502" : q.contains("zamtel") ? "64503" : null;
        subId = UssdSessionManager.DEFAULT_SIM;
        for (UssdSessionManager.SimInfo s : session.listSims()) {
            if (wantMcc == null || wantMcc.equals(s.mccMnc)) {
                subId = s.subId;
                if (wantMcc == null) wantMcc = s.mccMnc;
                break;
            }
        }
        List<UssdDatabase.ServiceRow> found = new ArrayList<>();
        for (UssdDatabase.ServiceRow r : db.listServices()) {
            if (wantMcc == null || wantMcc.equals(r.mccMnc)) found.add(r);
            if (found.size() >= MAX_SERVICES) break;
        }
        if (found.isEmpty()) {
            d.on("I don't have a USSD service set up for that network yet. Open USSD Intelligence and tap Add service.");
            return true;
        }
        running = true;
        done = d;
        topic = t;
        candidates = found;
        candIndex = 0;
        tried.clear();
        final int my = ++token;
        startService();
        return my == token;
    }

    public void cancel() {
        token++;
        running = false;
        done = null;
    }

    private void startService() {
        path.clear();
        labels.clear();
        step(token);
    }

    private void step(final int my) {
        if (my != token || !running) return;
        final UssdDatabase.ServiceRow svc = candidates.get(candIndex);
        final String code = UssdNavigationPlanner.buildCode(svc.entryCode, path);
        if (code == null) {
            nextService("the entry code for " + svc.name + " isn't a plain USSD code");
            return;
        }
        session.send(subId, code, new UssdSessionManager.Callback() {
            @Override
            public void onResponse(String text) {
                if (my != token || !running) return;
                handle(my, svc, text);
            }

            @Override
            public void onFailure(String reason) {
                if (my != token || !running) return;
                db.logFailure(svc.id, join(), code, reason);
                nextService(svc.name + ": " + reason);
            }
        });
    }

    private void handle(final int my, UssdDatabase.ServiceRow svc, String text) {
        UssdMenu menu = UssdMenuParser.parse(text);
        String where = join();
        if (menu.kind == UssdMenu.Kind.MENU && menu.isReliablyReadable()) {
            db.saveObservation(svc.id, subId, where, menu);
            boolean stopHere = UssdBrowseLogic.hasProducts(menu)
                    || (!path.isEmpty() && UssdBrowseLogic.titleMatches(menu, topic.keywords));
            UssdOption follow = stopHere || path.size() >= MAX_FOLLOWS ? null : UssdBrowseLogic.chooseFollow(menu, topic.keywords);
            if (follow != null) {
                path.add(follow.number);
                labels.add(follow.label);
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        step(my);
                    }
                }, GAP_MS);
                return;
            }
            if (stopHere || !path.isEmpty()) {
                finish(UssdBrowseLogic.format(svc.name, String.join(" > ", labels), menu, 8));
                return;
            }
            nextService(svc.name + " has no entry about " + topic.name);
            return;
        }
        if (!path.isEmpty() && menu.kind == UssdMenu.Kind.INFO && !menu.raw.isEmpty()) {
            finish(svc.name + " > " + String.join(" > ", labels) + ":\n" + menu.raw
                    + "\nI only read this. I haven't selected or bought anything.");
            return;
        }
        if (!path.isEmpty()) {
            finish("I reached " + svc.name + " > " + String.join(" > ", labels) + ", but the next screen asks for input ("
                    + menu.kind + "), so I stopped. Dial it yourself to go further; I won't answer prompts for you.");
            return;
        }
        nextService(svc.name + ": I couldn't read a numbered menu (" + menu.kind + ")");
    }

    private void nextService(String why) {
        tried.add(why);
        candIndex++;
        if (candIndex < candidates.size()) {
            startService();
            return;
        }
        boolean transport = false;
        StringBuilder sb = new StringBuilder("I couldn't find " + topic.name + " this way. ");
        for (String t : tried) {
            sb.append(com.silungwe.helperai.ussd.core.UssdReplyClassifier.tidy(t)).append(". ");
            if (com.silungwe.helperai.ussd.core.UssdReplyClassifier.isTransportFailure(t)) transport = true;
        }
        if (!session.hasPhoneStatePermission()) {
            sb.append("I can't see which SIM is which, so I may have used the wrong one. Allow SIM info in "
                    + "USSD Intelligence. ");
        }
        if (transport) {
            sb.append("The network didn't give me a menu to read. Check the SIM is the right one for this service, "
                    + "that \"Helper AI USSD reader\" is on in Accessibility settings, and that no other USSD "
                    + "session is open (wait a minute), then ask again.");
        } else {
            sb.append("If the packages live behind a different USSD code (the one you dial for bundles), "
                    + "add it in USSD Intelligence > Add service and ask again.");
        }
        finish(sb.toString());
    }

    private void finish(String text) {
        Done d = done;
        running = false;
        done = null;
        if (d != null) d.on(text);
    }

    private String join() {
        StringBuilder sb = new StringBuilder();
        for (int n : path) {
            if (sb.length() > 0) sb.append('/');
            sb.append(n);
        }
        return sb.toString();
    }
}
