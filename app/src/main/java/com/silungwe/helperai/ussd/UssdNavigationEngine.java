package com.silungwe.helperai.ussd;

import android.content.Intent;
import android.net.Uri;

import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdNavigationPlanner;
import com.silungwe.helperai.ussd.core.UssdNodeSnapshot;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves a goal to a stored path and checks it against the LIVE menu before anything is offered.
 * It never submits a transaction: for sensitive targets it only prepares an ACTION_DIAL intent and
 * the user presses call, reads every screen and types the PIN themselves.
 */
public class UssdNavigationEngine {

    public interface Result {
        /** verified = live menu matched the stored one. dialCode is what the dialer would open. */
        void onPlan(UssdNavigationPlanner.Plan plan, boolean verified, String message, String dialCode);
        void onNoPlan(String message);
    }

    private final UssdDatabase db;
    private final UssdSessionManager session;

    public UssdNavigationEngine(UssdDatabase db, UssdSessionManager session) {
        this.db = db;
        this.session = session;
    }

    public static Intent dialIntent(String code) {
        return new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(code)));
    }

    public void prepare(final UssdDatabase.ServiceRow service, final int subId, String goal, final Result cb) {
        final List<UssdNodeSnapshot> nodes = db.loadNodes(service.id);
        final UssdNavigationPlanner.Plan plan = UssdNavigationPlanner.findPlan(service.entryCode, nodes, goal);
        if (plan == null) {
            cb.onNoPlan("I haven't learned \"" + goal + "\" under " + service.name + " yet. Run Discover first.");
            return;
        }
        final String fullCode = UssdNavigationPlanner.buildCode(plan.entryCode, plan.allNumbers());
        if (fullCode == null) {
            cb.onNoPlan("The stored path can't be turned into a safe code.");
            return;
        }
        if (plan.parentPathHasSensitiveStep()) {
            cb.onPlan(plan, false, "This path passes through a sensitive menu, so I can't check it live. "
                    + "Open it yourself and read each screen.", fullCode);
            return;
        }
        final String parentCode = UssdNavigationPlanner.buildCode(plan.entryCode, plan.parentNumbers());
        final String parentPath = parentPath(plan);
        session.open(subId, plan.entryCode, plan.parentNumbers(), new UssdSessionManager.Callback() {
            @Override
            public void onResponse(String text) {
                UssdMenu live = UssdMenuParser.parse(text);
                UssdNavigationPlanner.Step t = plan.target();
                UssdNavigationPlanner.Match m = UssdNavigationPlanner.verifyLive(live, t.number, t.label);
                if (m == UssdNavigationPlanner.Match.MATCH) {
                    db.saveObservation(service.id, subId, parentPath, live);
                    db.logNav(service.id, parentPath, "VERIFIED_LIVE", "target " + t.number + ". " + t.label);
                    cb.onPlan(plan, true, "Checked live: option " + t.number + " is still \"" + t.label + "\".", fullCode);
                } else if (m == UssdNavigationPlanner.Match.CHANGED) {
                    if (live.isReliablyReadable()) db.saveObservation(service.id, subId, parentPath, live);
                    db.logNav(service.id, parentPath, "CHANGED", "expected " + t.number + ". " + t.label);
                    cb.onNoPlan("The menu has changed since I learned it, so I stopped. I've updated my notes; "
                            + "run Discover again before trying.");
                } else {
                    db.logNav(service.id, parentPath, "UNREADABLE", live.kind.name());
                    cb.onNoPlan("I couldn't read the live menu reliably, so I stopped.");
                }
            }

            @Override
            public void onFailure(String reason) {
                db.logFailure(service.id, parentPath, parentCode, reason);
                cb.onNoPlan("Live check failed: " + reason);
            }
        });
    }

    private static String parentPath(UssdNavigationPlanner.Plan plan) {
        List<Integer> nums = plan.parentNumbers();
        List<String> parts = new ArrayList<>();
        for (int n : nums) parts.add(String.valueOf(n));
        return String.join("/", parts);
    }
}
