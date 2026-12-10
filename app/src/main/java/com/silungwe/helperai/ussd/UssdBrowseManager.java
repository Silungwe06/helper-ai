package com.silungwe.helperai.ussd;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.silungwe.helperai.ussd.core.UssdBrowseLogic;
import com.silungwe.helperai.ussd.core.UssdIntentMatcher;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdNavigationPlanner;
import com.silungwe.helperai.ussd.core.UssdOption;
import com.silungwe.helperai.ussd.core.UssdSecurityManager;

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

        /** Reply plus a USSD code the user may open in the phone dialer (they confirm and enter any PIN themselves). */
        default void onDial(String text, String code) {
            on(text);
        }
    }

    private static final long CTX_FRESH_MS = 15 * 60 * 1000L;
    private static final long CTX_KEEP_MS = 2 * 60 * 60 * 1000L;

    private static final int MAX_SERVICES = 3;
    private static final int MAX_FOLLOWS = 3;
    private static final long GAP_MS = 1500;

    private static UssdBrowseManager instance;

    public static synchronized UssdBrowseManager get(Context c) {
        if (instance == null) instance = new UssdBrowseManager(c.getApplicationContext());
        return instance;
    }

    private final Context appCtx;
    private final UssdDatabase db;
    private final UssdSessionManager session;
    private UssdLearningEngine learner;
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

    // What was last really read, so follow-ups ("1", "all networks soche", "back") act on it.
    private UssdDatabase.ServiceRow ctxSvc;
    private UssdMenu ctxMenu;
    private long ctxTime;
    private String pendingDial;
    private String lastRaw = "";

    private UssdBrowseManager(Context c) {
        appCtx = c;
        db = UssdDatabase.get(c);
        session = new UssdSessionManager(c);
    }

    /** Returns true when the request is a USSD browse request and has been taken over (reply arrives via d). */
    public boolean tryHandle(String input, Done d) {
        String q = input == null ? "" : input.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        com.silungwe.helperai.ussd.core.UssdServiceCommand add = com.silungwe.helperai.ussd.core.UssdServiceCommand.parse(input);
        if (add != null) {
            addService(add, q, d);
            return true;
        }
        if (learnCommand(q, d)) return true;
        if (smartMatch(input, q, d)) return true;
        UssdBrowseLogic.Topic t = UssdBrowseLogic.parseTopic(q);
        if (t == null) return followUp(input, d);
        clearContext();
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
        // Bundles, packages, minutes, voice, offers, Ikali and Soche all live behind the bundle menu (*117#): use it only.
        List<UssdDatabase.ServiceRow> bundle = new ArrayList<>();
        for (UssdDatabase.ServiceRow r : found) if (isBundleService(r)) bundle.add(r);
        if (bundle.isEmpty()) {
            for (UssdDatabase.ServiceRow r : db.listServices()) {
                if (isBundleService(r) && (wantMcc == null || wantMcc.equals(r.mccMnc))) bundle.add(r);
            }
        }
        if (!bundle.isEmpty()) found = bundle;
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
        if (learner != null && learner.isRunning()) learner.stop();
    }

    private void startService() {
        lastRaw = "";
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
        session.open(subId, svc.entryCode, new ArrayList<Integer>(path), new UssdSessionManager.Callback() {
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
            if (!path.isEmpty() && menu.raw.equals(lastRaw)) {
                // Same screen again: the phone ignored the step. Never store it under the deeper path.
                finish("The network showed the same menu again, so it didn't open \"" + labels.get(labels.size() - 1)
                        + "\". Turn on \"Helper AI USSD reader\" in Accessibility settings so I can open menus step by step, "
                        + "or open it yourself and I'll read it. I haven't selected or bought anything.");
                return;
            }
            lastRaw = menu.raw;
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
            boolean showRoot = path.isEmpty() && isBundleService(svc);
            if (stopHere || !path.isEmpty() || showRoot) {
                remember(svc, menu);
                String out = UssdBrowseLogic.format(svc.name, String.join(" > ", labels), menu, 12);
                if (showRoot) {
                    out += "\nI wasn't sure which of these matches \"" + topic.name + "\". Tell me a number or a name and I'll open it.";
                }
                if (topic.buy) {
                    out += "\nI can't buy for you. Pick what you want and I'll open the dialer so you confirm it and enter your PIN yourself.";
                }
                finish(out);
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

    /** "Add USSD service Ikali Data and Voice code *117#": stores only the entry code; menus are read live later. */
    private void addService(com.silungwe.helperai.ussd.core.UssdServiceCommand cmd, String q, Done d) {
        String mcc = q.contains("mtn") ? "64502" : q.contains("zamtel") ? "64503" : q.contains("airtel") ? "64501" : null;
        if (mcc == null) {
            // Ikali is an Airtel product; otherwise use the network of the SIM that is active.
            mcc = cmd.name.toLowerCase(Locale.ROOT).contains("ikali") ? "64501" : null;
        }
        if (mcc == null) {
            for (UssdSessionManager.SimInfo s : session.listSims()) {
                if (s.mccMnc != null && !s.mccMnc.isEmpty()) {
                    mcc = s.mccMnc;
                    break;
                }
            }
        }
        if (mcc == null) mcc = "64501";
        for (UssdDatabase.ServiceRow r : db.listServices()) {
            if (mcc.equals(r.mccMnc) && cmd.code.equals(r.entryCode)) {
                d.on(r.name + " (" + r.entryCode + ") is already on my list. Say \"show me the data packages\" and I'll read it.");
                return;
            }
        }
        if (db.addService(mcc, cmd.name, cmd.code)) {
            d.on("Added " + cmd.name + " with code " + cmd.code + (cmd.codeFromBuiltIn
                    ? " (the code Airtel publishes for it; check it opens the right menu)" : "")
                    + ". Only the code is saved. I read the menu live from your phone. Say \"show me the data packages\" to try it.");
        } else {
            d.on("I couldn't save that service. The network for it isn't set up in USSD Intelligence yet.");
        }
    }

    // ------------------------------------------------------------------ smart matching on saved menus

    /** SIM sub id for the network named in the request (or the first SIM). */
    private int pickSub(String wantMcc) {
        int sub = UssdSessionManager.DEFAULT_SIM;
        for (UssdSessionManager.SimInfo s : session.listSims()) {
            if (wantMcc == null || wantMcc.equals(s.mccMnc)) {
                sub = s.subId;
                break;
            }
        }
        return sub;
    }

    /**
     * "Buy ikali for K2": compares the request with the menus already learned, goes to the menu that holds the
     * best match (typing only menu numbers, read-only) and stops there. Purchases are never selected: the user
     * is told what matched and can open the dialer to confirm and enter the PIN themselves.
     */
    private boolean smartMatch(String input, String q, final Done d) {
        if (running || UssdBrowseLogic.isExcluded(q)
                || com.silungwe.helperai.momo.ConversationGuards.isChatQuestion(input)) return false;
        final UssdIntentMatcher.Request req = UssdIntentMatcher.parse(input);
        if (!req.worthMatching() || !session.hasCallPermission()) return false;
        String wantMcc = q.contains("airtel") ? "64501" : q.contains("mtn") ? "64502" : q.contains("zamtel") ? "64503" : null;
        UssdDatabase.ServiceRow chosen = null;
        List<UssdIntentMatcher.Candidate> best = null;
        for (int pass = 0; pass < 2 && chosen == null; pass++) {
            for (UssdDatabase.ServiceRow r : db.listServices()) {
                if (wantMcc != null && !wantMcc.equals(r.mccMnc)) continue;
                if (isBundleService(r) != (pass == 0)) continue;
                List<com.silungwe.helperai.ussd.core.UssdNodeSnapshot> nodes = db.loadNodes(r.id);
                if (nodes.isEmpty()) continue;
                List<UssdIntentMatcher.Candidate> ranked = UssdIntentMatcher.rank(req, nodes, 3);
                if (UssdIntentMatcher.isConfident(req, ranked)) {
                    chosen = r;
                    best = ranked;
                    break;
                }
            }
        }
        if (chosen == null) return false;

        clearContext();
        final UssdDatabase.ServiceRow svc = chosen;
        final UssdIntentMatcher.Candidate cand = best.get(0);
        subId = pickSub(wantMcc != null ? wantMcc : svc.mccMnc);
        running = true;
        done = d;
        final int my = ++token;
        session.open(subId, svc.entryCode, new ArrayList<Integer>(cand.parentNumbers), new UssdSessionManager.Callback() {
            @Override
            public void onResponse(String text) {
                if (my != token || !running) return;
                UssdMenu menu = UssdMenuParser.parse(text);
                if (!(menu.kind == UssdMenu.Kind.MENU && menu.isReliablyReadable())) {
                    finish("I know where \"" + cand.option.label + "\" is (" + cand.trail() + "), but the phone gave me a screen "
                            + "I can't safely go through (" + menu.kind + "), so I stopped. You can dial "
                            + UssdNavigationPlanner.buildCode(svc.entryCode, cand.fullNumbers()) + " yourself. "
                            + "I haven't selected or bought anything.");
                    return;
                }
                path.clear();
                path.addAll(cand.parentNumbers);
                labels.clear();
                labels.addAll(cand.parentLabels);
                db.saveObservation(svc.id, subId, join(), menu);
                remember(svc, menu);
                UssdNavigationPlanner.Match m = UssdNavigationPlanner.verifyLive(menu, cand.option.number, cand.option.label);
                if (m != UssdNavigationPlanner.Match.MATCH) {
                    finish("I had learned \"" + cand.trail() + "\", but that menu looks different now, so I won't pick from my "
                            + "old notes. Here is what it shows today:\n"
                            + UssdBrowseLogic.format(svc.name, String.join(" > ", labels), menu, 12));
                    return;
                }
                final Done dd = done;
                running = false;
                done = null;
                final String intro = "For \"" + req.text + "\" the best match I learned is \"" + cand.option.label + "\" ("
                        + cand.trail() + "). I opened that menu and checked it is still there.";
                Done wrapped = new Done() {
                    @Override
                    public void on(String t) {
                        if (dd != null) dd.on(intro + "\n" + t);
                    }

                    @Override
                    public void onDial(String t, String code) {
                        if (dd != null) dd.onDial(intro + "\n" + t, code);
                    }
                };
                select(menu.optionByNumber(cand.option.number), wrapped);
            }

            @Override
            public void onFailure(String reason) {
                if (my != token || !running) return;
                db.logFailure(svc.id, cand.trail(), "", reason);
                finish("I know where \"" + cand.option.label + "\" is (" + cand.trail() + ") but couldn't open it: "
                        + com.silungwe.helperai.ussd.core.UssdReplyClassifier.tidy(reason) + " You can dial "
                        + UssdNavigationPlanner.buildCode(svc.entryCode, cand.fullNumbers())
                        + " yourself. I haven't selected or bought anything.");
            }
        });
        return true;
    }

    private static final java.util.regex.Pattern LEARN = java.util.regex.Pattern.compile(
            "^(please )?(can you |could you |i want you to |go and )?(learn|discover|explore|crawl|scan|study|map)\\b.*"
                    + "\\b(ikali|bundles?|packages?|packs?|menus?|ussd|airtel|options)\\b");

    /** "Learn the ikali menus": reads every safe menu, saves it, and tells you when it is done. */
    private boolean learnCommand(String q, final Done d) {
        if (!LEARN.matcher(q).find()) return false;
        if (running || (learner != null && learner.isRunning())) {
            d.on("I'm already busy with a USSD menu. Give me a moment, then ask again.");
            return true;
        }
        if (!session.hasCallPermission()) {
            d.on("I need call permission to read USSD menus. Open Settings, then USSD Intelligence, and allow it.");
            return true;
        }
        String wantMcc = q.contains("mtn") ? "64502" : q.contains("zamtel") ? "64503" : "64501";
        UssdDatabase.ServiceRow svc = null;
        for (UssdDatabase.ServiceRow r : db.listServices()) {
            if (!wantMcc.equals(r.mccMnc)) continue;
            if (isBundleService(r)) { svc = r; break; }
            if (svc == null) svc = r;
        }
        if (svc == null) {
            d.on("I don't have a USSD service for that network yet. Open USSD Intelligence and tap Add service.");
            return true;
        }
        subId = pickSub(wantMcc);
        running = true;
        done = null;
        learner = new UssdLearningEngine(appCtx, db, session);
        d.on("Learning the " + svc.name + " menus now. I open each menu myself, read it and save it, one option after another. "
                + "I never buy, send or type a PIN, and I skip anything that looks like a purchase. This takes a few minutes; "
                + "keep the reader switched on and don't dial anything meanwhile. I'll tell you when it's done.");
        learner.start(svc, subId, new UssdLearningEngine.Listener() {
            @Override
            public void onProgress(String line, String badge) { }

            @Override
            public void onFinished(String summary, boolean ok) {
                running = false;
                d.on(summary + (ok ? " Now try: \"buy ikali for K2\"." : ""));
            }
        });
        return true;
    }

    private static boolean isBundleService(UssdDatabase.ServiceRow r) {
        return "*117#".equals(r.entryCode) || r.name.toLowerCase(Locale.ROOT).contains("ikali");
    }

    private void remember(UssdDatabase.ServiceRow svc, UssdMenu menu) {
        ctxSvc = svc;
        ctxMenu = menu;
        ctxTime = System.currentTimeMillis();
        pendingDial = null;
    }

    private void clearContext() {
        ctxSvc = null;
        ctxMenu = null;
        pendingDial = null;
    }

    private static final String HOW_TO = "Say a number or an option name, \"back\", or \"stop\".";

    /** Follow-ups to a menu that was really read. Returns false only when the message is not about it. */
    private boolean followUp(String input, final Done d) {
        boolean ussdish = com.silungwe.helperai.ussd.core.UssdFollowUp.looksLikeUssdAction(input);
        if (ctxSvc == null || ctxMenu == null) {
            if (ussdish) {
                d.on("I don't have a USSD menu open, so I haven't selected anything. Say \"show me the data packages\" "
                        + "and I'll read the real menu from your phone, then you can pick an option.");
                return true;
            }
            return false;
        }
        long age = System.currentTimeMillis() - ctxTime;
        com.silungwe.helperai.ussd.core.UssdFollowUp.Result r = com.silungwe.helperai.ussd.core.UssdFollowUp.parse(input);
        boolean chat = com.silungwe.helperai.momo.ConversationGuards.isChatQuestion(input);
        if (age > CTX_KEEP_MS) {
            clearContext();
            return false;
        }
        if (age > CTX_FRESH_MS) {
            if (chat) return false;
            if (r.kind == com.silungwe.helperai.ussd.core.UssdFollowUp.Kind.NONE && !ussdish) return false;
            clearContext();
            d.on("That USSD menu has closed, so I haven't selected anything. Ask me to show the data packages again.");
            return true;
        }
        if (chat) {
            clearContext();
            return false;
        }
        if (running) {
            d.on("I'm still reading a USSD menu. Give me a moment.");
            return true;
        }
        com.silungwe.helperai.ussd.core.UssdFollowUp.Kind k = r.kind;
        switch (k) {
            case STOP:
                clearContext();
                d.on("Okay, I've left the USSD menu. I didn't select or buy anything.");
                return true;
            case REPEAT:
                d.on(UssdBrowseLogic.format(ctxSvc.name, String.join(" > ", labels), ctxMenu, 12));
                return true;
            case DIAL:
                if (pendingDial == null) {
                    d.on("There's nothing waiting to dial. Pick an option first.");
                } else {
                    d.onDial("Opening the dialer with " + pendingDial + ". Check it, press call, and enter your PIN yourself if asked.", pendingDial);
                }
                return true;
            case BACK:
                if (path.isEmpty()) {
                    d.on("You're already at the first menu. " + HOW_TO);
                    return true;
                }
                List<Integer> np = new ArrayList<>(path.subList(0, path.size() - 1));
                List<String> nl = new ArrayList<>(labels.subList(0, labels.size() - 1));
                navigate(np, nl, d);
                return true;
            case SELECT_NUMBER: {
                UssdOption o = ctxMenu.optionByNumber(r.number);
                if (o == null) {
                    d.on("There is no option " + r.number + " in this menu.\n"
                            + UssdBrowseLogic.format(ctxSvc.name, String.join(" > ", labels), ctxMenu, 12));
                    return true;
                }
                select(o, d);
                return true;
            }
            case SELECT_LABEL: {
                UssdOption o = com.silungwe.helperai.ussd.core.UssdFollowUp.matchLabel(ctxMenu, r.label);
                if (o == null) {
                    d.on("I couldn't match \"" + r.label + "\" to anything on the menu I read, so I haven't selected anything.\n"
                            + UssdBrowseLogic.format(ctxSvc.name, String.join(" > ", labels), ctxMenu, 12));
                    return true;
                }
                select(o, d);
                return true;
            }
            default:
                if (ussdish) {
                    d.on("I'm in the " + ctxSvc.name + " menu. " + HOW_TO + "\n"
                            + UssdBrowseLogic.format(ctxSvc.name, String.join(" > ", labels), ctxMenu, 12));
                    return true;
                }
                return false;
        }
    }

    private void select(UssdOption o, Done d) {
        List<Integer> np = new ArrayList<>(path);
        np.add(o.number);
        List<String> nl = new ArrayList<>(labels);
        nl.add(o.label);
        String code = UssdNavigationPlanner.buildCode(ctxSvc.entryCode, np);
        if (o.sensitive || UssdBrowseLogic.looksLikeProduct(o.label) || UssdSecurityManager.isBrowseBlocked(o.label)
                || UssdSecurityManager.isSensitiveLabel(o.label)) {
            pendingDial = code;
            String msg = "\"" + o.label + "\" is a purchase or transaction option, so I won't select it for you.";
            if (code != null) {
                msg += " I can open the dialer with " + code + " ready. You press call, choose and enter your PIN yourself. "
                        + "Say \"open the dialer\" if you want that.";
                d.on(msg);
            } else {
                d.on(msg + " Dial it yourself and choose it there.");
            }
            return;
        }
        navigate(np, nl, d);
    }

    /** Opens the menu at the given path (read-only) and reports exactly what the phone returned. */
    private void navigate(final List<Integer> np, final List<String> nl, final Done d) {
        final UssdDatabase.ServiceRow svc = ctxSvc;
        final String code = UssdNavigationPlanner.buildCode(svc.entryCode, np);
        if (code == null) {
            d.on("I can't build a dial code for that, so I haven't opened it.");
            return;
        }
        running = true;
        done = d;
        final int my = ++token;
        session.open(subId, svc.entryCode, np, new UssdSessionManager.Callback() {
            @Override
            public void onResponse(String text) {
                if (my != token || !running) return;
                UssdMenu menu = UssdMenuParser.parse(text);
                if (menu.kind == UssdMenu.Kind.MENU && menu.isReliablyReadable()) {
                    if (np.size() > path.size() && ctxMenu != null && menu.raw.equals(ctxMenu.raw)) {
                        finish("The network showed the same menu again, so it didn't open \"" + nl.get(nl.size() - 1)
                                + "\". Turn on \"Helper AI USSD reader\" so I can open menus step by step. Nothing was selected.");
                        return;
                    }
                    path.clear();
                    path.addAll(np);
                    labels.clear();
                    labels.addAll(nl);
                    db.saveObservation(svc.id, subId, join(), menu);
                    remember(svc, menu);
                    finish(UssdBrowseLogic.format(svc.name, String.join(" > ", nl), menu, 12));
                } else if (menu.kind == UssdMenu.Kind.INFO && !menu.raw.isEmpty()) {
                    pendingDial = null;
                    finish(svc.name + " > " + String.join(" > ", nl) + ":\n" + menu.raw
                            + "\nI only read this. I haven't selected or bought anything.");
                } else {
                    pendingDial = code;
                    finish("I opened " + String.join(" > ", nl) + " but the phone returned a screen I can't safely go through ("
                            + menu.kind + "), so I stopped. Say \"open the dialer\" to continue yourself; I won't answer prompts or enter a PIN.");
                }
            }

            @Override
            public void onFailure(String reason) {
                if (my != token || !running) return;
                db.logFailure(svc.id, join(), code, reason);
                finish("I couldn't open that: " + com.silungwe.helperai.ussd.core.UssdReplyClassifier.tidy(reason)
                        + " Nothing was selected. You can try again or say \"open the dialer\".");
                pendingDial = code;
            }
        });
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
