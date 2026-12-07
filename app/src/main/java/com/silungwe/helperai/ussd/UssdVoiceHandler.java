package com.silungwe.helperai.ussd;

import android.content.Context;
import android.content.Intent;

import com.silungwe.helperai.assistant.AssistantResponse;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdNodeSnapshot;
import com.silungwe.helperai.ussd.core.UssdOption;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Voice entry point for USSD requests. It can read stored menus aloud and open the USSD screen.
 * It NEVER performs a transaction: money, airtime and balance requests are prepared on the USSD
 * screen where the live menu is checked, and the user finishes them with their own PIN.
 */
public final class UssdVoiceHandler {

    public static final String EXTRA_QUERY = "ussd_query";

    private static final Pattern NUMBER = Pattern.compile("(0\\d{9}|\\+?260\\d{9})");
    private static final Pattern AMOUNT = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:kwacha|zmw|k\\b)");

    private UssdVoiceHandler() { }

    /** q is already lower-case and punctuation-light. Returns null when it isn't a USSD request. */
    public static AssistantResponse tryHandle(Context ctx, String q) {
        boolean network = q.contains("airtel") || q.contains("mtn") || q.contains("zamtel")
                || q.contains("mobile money") || q.contains("momo") || q.contains("ussd");

        if (q.contains("ussd") && (q.contains("learn") || q.contains("discover") || q.contains("scan"))) {
            return AssistantResponse.launch("Opening USSD Intelligence. Tap Discover menus to start. "
                    + "I only read menus and never send money or enter a PIN.", open(ctx, null));
        }
        if (network && (q.contains("menu") || q.contains("options")) && (q.contains("show") || q.contains("read")
                || q.contains("list") || q.contains("what"))) {
            return readMenu(ctx, q);
        }

        // Send / withdraw / balance belong to the existing mobile-money flow (momo package), which runs first.
        String goal = null;
        if (q.contains("airtime") && (q.contains("buy") || q.contains("top up") || q.contains("recharge"))) goal = "airtime";
        if (goal == null) return null;

        String details = describeDetails(q);
        String say = "I'll prepare that on the USSD screen and check the live menu first"
                + (details.length() > 0 ? " (" + details + ")" : "")
                + ". I never enter your PIN or approve anything. You finish it yourself.";
        return AssistantResponse.launch(say, open(ctx, q));
    }

    /** Amount / recipient heard in the request, for the user to double-check on the real screens. */
    public static String describeDetails(String q) {
        StringBuilder details = new StringBuilder();
        Matcher a = AMOUNT.matcher(q);
        if (a.find()) details.append("amount ").append(a.group(1)).append(" kwacha");
        Matcher n = NUMBER.matcher(q);
        if (n.find()) details.append(details.length() > 0 ? ", " : "").append("recipient ").append(n.group(1));
        return details.toString();
    }

    public static String goalFor(String q) {
        if (q.contains("balance")) return "balance";
        if (q.contains("airtime")) return "airtime";
        if (q.contains("send") || q.contains("transfer")) return "send money";
        if (q.contains("withdraw")) return "withdraw";
        return null;
    }

    private static Intent open(Context ctx, String query) {
        Intent i = new Intent(ctx, UssdActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (query != null) i.putExtra(EXTRA_QUERY, query);
        return i;
    }

    private static AssistantResponse readMenu(Context ctx, String q) {
        UssdDatabase db = UssdDatabase.get(ctx);
        UssdDatabase.ServiceRow chosen = null;
        for (UssdDatabase.ServiceRow s : db.listServices()) {
            String op = s.operatorName.toLowerCase();
            if ((q.contains("airtel") && op.contains("airtel")) || (q.contains("mtn") && op.contains("mtn"))
                    || (q.contains("zamtel") && op.contains("zamtel"))) {
                chosen = s;
                break;
            }
            if (chosen == null && op.contains("airtel")) chosen = s;
        }
        if (chosen == null) return AssistantResponse.error("I don't have a USSD service set up yet.");
        List<UssdNodeSnapshot> nodes = db.loadNodes(chosen.id);
        UssdNodeSnapshot root = null;
        for (UssdNodeSnapshot nd : nodes) if (nd.path.isEmpty()) root = nd;
        if (root == null || root.kind != UssdMenu.Kind.MENU) {
            return AssistantResponse.reply("I haven't learned the " + chosen.name + " menu yet. "
                    + "Say learn USSD, or open USSD Intelligence from Settings.");
        }
        StringBuilder sb = new StringBuilder(chosen.name).append(" menu: ");
        for (UssdOption o : root.options) {
            if (o.navigation) continue;
            sb.append(o.number).append(", ").append(o.label).append(". ");
        }
        sb.append(root.status == UssdDatabase.VERIFIED ? "This was verified."
                : root.status == UssdDatabase.CHANGED ? "It changed since last verified, so check it on screen."
                : "This is not verified yet.");
        return AssistantResponse.reply(sb.toString());
    }
}
