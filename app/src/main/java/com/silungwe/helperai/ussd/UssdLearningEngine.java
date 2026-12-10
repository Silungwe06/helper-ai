package com.silungwe.helperai.ussd;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdNavigationPlanner;
import com.silungwe.helperai.ussd.core.UssdNodeSnapshot;
import com.silungwe.helperai.ussd.core.UssdOption;
import com.silungwe.helperai.ussd.core.UssdSecurityManager;
import com.silungwe.helperai.ussd.core.UssdChangeDetector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * READ-ONLY discovery. Breadth-first over non-sensitive menu options only. Sensitive options are
 * recorded as "manual" and never opened. Stops at any PIN, input, confirmation or error screen.
 * Never types anything, never sends a PIN.
 */
public class UssdLearningEngine {

    public interface Listener {
        void onProgress(String line, String badge);
        void onFinished(String summary, boolean ok);
    }

    private static final int MAX_DEPTH = 4;
    private static final int MAX_REQUESTS = 60;
    private static final long GAP_MS = 3500;

    private final UssdDatabase db;
    private final UssdSessionManager session;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean running;
    private boolean cancelled;
    private long serviceId;
    private String entryCode;
    private int subId;
    private Listener listener;
    private final ArrayDeque<List<Integer>> queue = new ArrayDeque<>();
    private final Set<String> seen = new HashSet<>();
    private final Map<String, UssdMenu> menusByPath = new HashMap<>();
    private int requests;
    private int newNodes;
    private int updated;
    private int manual;

    public UssdLearningEngine(Context context, UssdDatabase db, UssdSessionManager session) {
        this.db = db;
        this.session = session;
    }

    public boolean isRunning() { return running; }

    public void start(UssdDatabase.ServiceRow service, int simSubId, Listener l) {
        if (running) return;
        running = true;
        cancelled = false;
        serviceId = service.id;
        entryCode = service.entryCode;
        subId = simSubId;
        listener = l;
        queue.clear();
        seen.clear();
        menusByPath.clear();
        requests = 0;
        newNodes = 0;
        updated = 0;
        manual = 0;
        queue.add(new ArrayList<Integer>());
        seen.add("");
        progress("Learning " + service.name + " (read-only)", "LEARNING");
        next();
    }

    public void stop() {
        cancelled = true;
    }

    private void progress(String line, String badge) {
        if (listener != null) listener.onProgress(line, badge);
    }

    private void finish(String summary, boolean ok) {
        running = false;
        db.logNav(serviceId, "", ok ? "LEARNED" : "STOPPED", summary);
        if (listener != null) listener.onFinished(summary, ok);
    }

    private void next() {
        if (cancelled) {
            finish("Stopped by you.", false);
            return;
        }
        if (queue.isEmpty() || requests >= MAX_REQUESTS) {
            finish("Done: " + newNodes + " new, " + updated + " updated, " + manual
                    + " left for manual use. Open each menu again later to verify it.", true);
            return;
        }
        final List<Integer> steps = queue.poll();
        final String path = join(steps);
        final String code = UssdNavigationPlanner.buildCode(entryCode, steps);
        if (code == null) {
            db.logFailure(serviceId, path, String.valueOf(entryCode), "invalid code");
            finish("Stopped: the entry code isn't a plain USSD code like *115#.", false);
            return;
        }
        requests++;
        progress("Reading " + code + " ...", "LEARNING");
        session.open(subId, entryCode, steps, new UssdSessionManager.Callback() {
            @Override
            public void onResponse(String text) {
                handle(steps, path, code, text);
            }

            @Override
            public void onFailure(String reason) {
                db.logFailure(serviceId, path, code, reason);
                progress("Failed " + code + ": " + reason, "SESSION FAILED");
                if (steps.isEmpty()) {
                    finish("Couldn't open the service: " + reason, false);
                } else {
                    schedule();
                }
            }
        });
    }

    private void schedule() {
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                next();
            }
        }, GAP_MS);
    }

    private void handle(List<Integer> steps, String path, String code, String text) {
        UssdMenu menu = UssdMenuParser.parse(text);

        if (steps.isEmpty() && !menu.isReliablyReadable()) {
            db.logFailure(serviceId, path, code, "unreadable root: " + menu.kind);
            String said = com.silungwe.helperai.ussd.core.UssdReplyClassifier.safeExcerpt(menu, 140);
            finish("I couldn't read a numbered menu from the first response ("
                    + com.silungwe.helperai.ussd.core.UssdReplyClassifier.describe(menu.kind) + ")."
                    + (said.isEmpty() ? "" : " The network said: \"" + said + "\".")
                    + " Nothing was saved. If another USSD session is still open, wait a minute and try again, "
                    + "or open the menu yourself and I'll read it.", false);
            return;
        }
        UssdMenu parent = steps.isEmpty() ? null : menusByPath.get(join(steps.subList(0, steps.size() - 1)));
        if (parent != null && menu.kind == UssdMenu.Kind.MENU
                && UssdChangeDetector.diff(parent.options, menu.options).isEmpty()) {
            db.logFailure(serviceId, path, code, "shortcut returned the parent menu");
            progress("Shortcut " + code + " wasn't followed by the network; skipped.", "SESSION FAILED");
            schedule();
            return;
        }
        if (menu.kind == UssdMenu.Kind.MENU && !menu.isReliablyReadable()) {
            db.logFailure(serviceId, path, code, "menu unreadable");
            progress("Couldn't read the menu at " + code + " reliably; skipped.", "UNVERIFIED");
            schedule();
            return;
        }

        UssdDatabase.Observation obs = db.saveObservation(serviceId, subId, path, menu);
        String badge;
        switch (obs.type) {
            case NEW: newNodes++; badge = "MENU DISCOVERED"; break;
            case CHANGED: updated++; badge = "MENU UPDATED"; break;
            case VERIFIED: badge = "VERIFIED"; break;
            default: badge = "VERIFIED";
        }
        String where = path.isEmpty() ? "main menu" : "menu " + path;
        progress(where + ": " + menu.kind + ", " + menu.options.size() + " options (" + obs.type
                + (obs.type == UssdDatabase.Observation.Type.CHANGED ? ": " + obs.summary : "") + ")", badge);
        db.logNav(serviceId, path, obs.type.name(), menu.kind + " " + menu.options.size() + " options");

        if (menu.kind == UssdMenu.Kind.MENU) {
            menusByPath.put(path, menu);
            if (steps.size() < MAX_DEPTH) {
                for (UssdOption o : menu.options) {
                    if (o.navigation) continue;
                    List<Integer> child = new ArrayList<>(steps);
                    child.add(o.number);
                    String childPath = join(child);
                    // Product/price options are saved by label (the parent menu already holds them) but NEVER opened:
                    // on some networks choosing one buys it.
                    if (!UssdSecurityManager.canExplore(o)
                            || com.silungwe.helperai.ussd.core.UssdBrowseLogic.looksLikeProduct(o.label)) {
                        db.saveManualNode(serviceId, subId, childPath, o.label);
                        manual++;
                        progress("Manual only: " + o.number + ". " + o.label, "UNVERIFIED");
                    } else if (seen.add(childPath)) {
                        queue.add(child);
                    }
                }
            }
        } else if (UssdSecurityManager.mustStopAutomation(menu)) {
            progress("Stopped at a " + menu.kind + " screen (needs you).", "UNVERIFIED");
        }
        schedule();
    }

    static String join(List<Integer> steps) {
        StringBuilder sb = new StringBuilder();
        for (int s : steps) {
            if (sb.length() > 0) sb.append('/');
            sb.append(s);
        }
        return sb.toString();
    }
}
