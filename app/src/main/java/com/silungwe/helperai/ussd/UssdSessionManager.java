package com.silungwe.helperai.ussd;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telecom.TelecomManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import androidx.core.content.ContextCompat;

import com.silungwe.helperai.momo.NetworkDetectionManager;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdMenuParser;
import com.silungwe.helperai.ussd.core.UssdBrowseLogic;
import com.silungwe.helperai.ussd.core.UssdNavigationPlanner;
import com.silungwe.helperai.ussd.core.UssdOption;
import com.silungwe.helperai.ussd.core.UssdSecurityManager;
import com.silungwe.helperai.ussd.core.UssdReplyClassifier;

import java.util.ArrayList;
import java.util.List;

/**
 * Sends ONE USSD request at a time. First choice is the documented TelephonyManager.sendUssdRequest API
 * (API 26+, CALL_PHONE): silent, no pop-up. Many networks and phones refuse it (code -1) or answer with an
 * error text, so when that happens the same code is dialled normally on the right SIM and the pop-up is read
 * by the read-only accessibility reader, then closed with BACK. Neither route can continue an open session,
 * so multi-step navigation dials the full shortcut code (e.g. *115*6*1#). Support varies by device and operator.
 */
public class UssdSessionManager {

    public interface Callback {
        void onResponse(String text);
        void onFailure(String reason);
    }

    public static final int DEFAULT_SIM = -1;
    private static final long TIMEOUT_MS = 30000;

    public static final class SimInfo {
        public final int subId;
        public final int slot;
        public final String name;
        public final String mccMnc;

        SimInfo(int subId, int slot, String name, String mccMnc) {
            this.subId = subId;
            this.slot = slot;
            this.name = name;
            this.mccMnc = mccMnc;
        }

        @Override public String toString() { return "SIM " + (slot + 1) + ": " + name; }
    }

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean busy;
    private Runnable timeout;

    public UssdSessionManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean hasCallPermission() {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED;
    }

    public boolean hasPhoneStatePermission() {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }

    public boolean hasTelephony() {
        return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY);
    }

    public boolean isBusy() { return busy; }

    public List<SimInfo> listSims() {
        List<SimInfo> out = new ArrayList<>();
        if (!hasPhoneStatePermission()) return out;
        try {
            SubscriptionManager sm = (SubscriptionManager) context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            TelephonyManager base = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            List<SubscriptionInfo> subs = sm == null ? null : sm.getActiveSubscriptionInfoList();
            if (subs == null) return out;
            for (SubscriptionInfo s : subs) {
                String mccMnc = "";
                try {
                    mccMnc = base.createForSubscriptionId(s.getSubscriptionId()).getSimOperator();
                } catch (Exception ignored) {
                }
                CharSequence n = s.getDisplayName();
                out.add(new SimInfo(s.getSubscriptionId(), s.getSimSlotIndex(), n == null ? "SIM" : n.toString(),
                        mccMnc == null ? "" : mccMnc));
            }
        } catch (SecurityException ignored) {
        }
        return out;
    }

    public String describeCapabilities() {
        StringBuilder sb = new StringBuilder();
        sb.append("Android API ").append(Build.VERSION.SDK_INT).append(" (USSD request API needs 26+)\n");
        sb.append("Phone hardware: ").append(hasTelephony() ? "yes" : "NO").append('\n');
        sb.append("Call permission: ").append(hasCallPermission() ? "granted" : "not granted").append('\n');
        sb.append("SIM info permission: ").append(hasPhoneStatePermission() ? "granted" : "not granted").append('\n');
        sb.append("SIMs found: ").append(listSims().size()).append('\n');
        sb.append("Live screen reading: ").append(UssdAccessibilityService.isConnected() ? "on" : "off");
        return sb.toString();
    }

    /** Reader hands this to the session so a typed step can be entered into the pop-up. */
    public interface Typer {
        /** Types digits into the pop-up's input and presses Send. False when there is no safe input to use. */
        boolean typeAndSend(String digits);
    }

    public static final int NOT_MINE = 0;
    /** The reader should leave the pop-up open: a step was typed or the screen is still loading. */
    public static final int KEEP_OPEN = 1;
    /** The request is finished: the reader should close the pop-up. */
    public static final int CLOSE = 2;

    /**
     * Opens the menu at {@code path} under {@code entryCode} and returns the screen text. With the reader on it dials the
     * entry code once and types each menu number itself (only after checking the option is a plain, non-transaction
     * menu entry); otherwise it falls back to the one-shot shortcut code (e.g. *117*1#), which many networks ignore.
     */
    public void open(int subId, String entryCode, List<Integer> path, Callback cb) {
        if (path == null || path.isEmpty()) {
            send(subId, entryCode, cb);
            return;
        }
        if (busy) {
            cb.onFailure("Another USSD request is still running.");
            return;
        }
        if (UssdNavigationPlanner.isValidUssdCode(entryCode) && Build.VERSION.SDK_INT >= 26 && hasTelephony()
                && canUseDialer()) {
            viaDialerTyped(subId, entryCode, new ArrayList<Integer>(path), cb);
            return;
        }
        String code = UssdNavigationPlanner.buildCode(entryCode, path);
        if (code == null) {
            cb.onFailure("I can't build a safe code for that path.");
            return;
        }
        send(subId, code, cb);
    }

    public void send(final int subId, final String code, final Callback cb) {
        if (busy) {
            cb.onFailure("Another USSD request is still running.");
            return;
        }
        if (!UssdNavigationPlanner.isValidUssdCode(code)) {
            cb.onFailure("Refused: not a plain USSD code.");
            return;
        }
        if (Build.VERSION.SDK_INT < 26 || !hasTelephony()) {
            cb.onFailure("This device can't send USSD requests from apps.");
            return;
        }
        if (!hasCallPermission()) {
            cb.onFailure("Call permission is needed to send USSD requests.");
            return;
        }
        sendViaApi(subId, code, new Callback() {
            @Override
            public void onResponse(String text) {
                // Some phones hand back the system's error text ("Connection problem or invalid MMI code")
                // as if it were the network's answer. Treat that like a failure and try the dialer.
                if (UssdReplyClassifier.needsFallback(UssdMenuParser.parse(text)) && canUseDialer()) {
                    viaDialer(subId, code, cb, "The app-to-network request came back as an error screen.");
                } else {
                    cb.onResponse(text);
                }
            }

            @Override
            public void onFailure(String reason) {
                if (canUseDialer()) viaDialer(subId, code, cb, reason);
                else cb.onFailure(UssdReplyClassifier.tidy(reason) + "." + dialerHint());
            }
        });
    }

    private void sendViaApi(int subId, String code, final Callback cb) {
        TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) {
            cb.onFailure("Telephony service unavailable.");
            return;
        }
        try {
            if (subId != DEFAULT_SIM) tm = tm.createForSubscriptionId(subId);
        } catch (Exception e) {
            cb.onFailure("Couldn't use the selected SIM.");
            return;
        }
        busy = true;
        timeout = new Runnable() {
            @Override
            public void run() {
                if (!busy) return;
                busy = false;
                cb.onFailure("No answer from the network (timeout).");
            }
        };
        handler.postDelayed(timeout, TIMEOUT_MS);
        try {
            tm.sendUssdRequest(code, new TelephonyManager.UssdResponseCallback() {
                @Override
                public void onReceiveUssdResponse(TelephonyManager t, String request, CharSequence response) {
                    if (!busy) return;
                    done();
                    cb.onResponse(response == null ? "" : response.toString());
                }

                @Override
                public void onReceiveUssdResponseFailed(TelephonyManager t, String request, int failureCode) {
                    if (!busy) return;
                    done();
                    cb.onFailure(failureCode == -2 ? "Service unavailable on this SIM/network (code -2)."
                            : "The network rejected the request (code " + failureCode + ").");
                }
            }, handler);
        } catch (SecurityException e) {
            done();
            cb.onFailure("Permission denied by Android.");
        } catch (Exception e) {
            done();
            cb.onFailure("Could not send: " + e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------ dialer fallback

    private static final long DIALER_TIMEOUT_MS = 25000;

    private static final class DialerRequest {
        final UssdSessionManager owner;
        final Callback cb;
        Runnable timeout;
        List<Integer> path;
        int idx;
        String lastText = "";

        DialerRequest(UssdSessionManager owner, Callback cb) {
            this.owner = owner;
            this.cb = cb;
        }
    }

    private static volatile DialerRequest pendingDialer;

    /** The dialer route needs the read-only reader to see the pop-up, and permission to place the call. */
    private boolean canUseDialer() {
        return UssdAccessibilityService.isConnected() && hasCallPermission() && pendingDialer == null;
    }

    private String dialerHint() {
        return UssdAccessibilityService.isConnected() ? ""
                : " Turn on \"Helper AI USSD reader\" in Accessibility settings and I can read the dialer pop-up instead.";
    }

    private void viaDialer(int subId, String code, final Callback cb, final String apiReason) {
        final Intent call = buildDialIntent(subId, code);
        if (call == null) {
            cb.onFailure(UssdReplyClassifier.tidy(apiReason) + ". I couldn't tell which SIM to dial on, so I didn't "
                    + "try the dialer. Set the SIM for this network as your default for calls and try again.");
            return;
        }
        busy = true;
        final DialerRequest req = new DialerRequest(this, cb);
        req.timeout = new Runnable() {
            @Override
            public void run() {
                if (pendingDialer != req) return;
                pendingDialer = null;
                busy = false;
                cb.onFailure(UssdReplyClassifier.tidy(apiReason) + ". I then dialled it normally, but no readable "
                        + "reply appeared on screen in time.");
            }
        };
        pendingDialer = req;
        handler.postDelayed(req.timeout, DIALER_TIMEOUT_MS);
        try {
            context.startActivity(call);
        } catch (RuntimeException e) {
            pendingDialer = null;
            handler.removeCallbacks(req.timeout);
            busy = false;
            cb.onFailure(UssdReplyClassifier.tidy(apiReason) + ". I couldn't start the dialer either ("
                    + e.getClass().getSimpleName() + ").");
        }
    }

    /** Dial intent for the chosen SIM, or null on a dual-SIM phone when that SIM's account can't be identified. */
    private Intent buildDialIntent(int subId, String code) {
        Intent i = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(code)));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (subId == DEFAULT_SIM) return i;
        List<NetworkDetectionManager.SimInfo> sims = new NetworkDetectionManager(context).activeSims();
        for (NetworkDetectionManager.SimInfo s : sims) {
            if (s.subscriptionId == subId && s.handle != null) {
                i.putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, s.handle);
                return i;
            }
        }
        return sims.size() > 1 ? null : i;
    }

    private void viaDialerTyped(int subId, String entryCode, List<Integer> path, final Callback cb) {
        final Intent call = buildDialIntent(subId, entryCode);
        if (call == null) {
            cb.onFailure("I couldn't tell which SIM to dial on. Set the SIM for this network as your default for calls and try again.");
            return;
        }
        busy = true;
        final DialerRequest req = new DialerRequest(this, cb);
        req.path = path;
        armTimeout(req);
        pendingDialer = req;
        try {
            context.startActivity(call);
        } catch (RuntimeException e) {
            pendingDialer = null;
            handler.removeCallbacks(req.timeout);
            busy = false;
            cb.onFailure("I couldn't start the dialer (" + e.getClass().getSimpleName() + ").");
        }
    }

    private void armTimeout(final DialerRequest req) {
        if (req.timeout != null) handler.removeCallbacks(req.timeout);
        req.timeout = new Runnable() {
            @Override
            public void run() {
                if (pendingDialer != req) return;
                pendingDialer = null;
                busy = false;
                req.cb.onFailure("No readable reply appeared on screen in time"
                        + (req.path != null ? " (stopped at step " + (req.idx + 1) + " of " + req.path.size() + ")" : "") + ".");
            }
        };
        handler.postDelayed(req.timeout, DIALER_TIMEOUT_MS);
    }

    /**
     * Called by the reader for every screen text it sees. NOT_MINE: ordinary screen. KEEP_OPEN: the app handled it
     * (typed a menu number or ignored a repeat). CLOSE: the request finished, close the pop-up.
     */
    public static int deliverFromReader(final String text, Typer typer) {
        final DialerRequest r = pendingDialer;
        if (r == null || UssdReplyClassifier.isPlaceholder(text)) return NOT_MINE;
        if (r.path != null && r.idx < r.path.size()) {
            if (text.equals(r.lastText)) return KEEP_OPEN;
            UssdMenu menu = UssdMenuParser.parse(text);
            int number = r.path.get(r.idx);
            String problem = com.silungwe.helperai.ussd.core.UssdStepGuard.problem(menu, number);
            if (problem == null && !typer.typeAndSend(String.valueOf(number))) problem = "I couldn't find the input box";
            if (problem != null) {
                finishDialer(r, null, "I stopped at step " + (r.idx + 1) + ": " + problem + ". Nothing was bought or sent.");
                return CLOSE;
            }
            r.lastText = text;
            r.idx++;
            r.owner.handler.post(new Runnable() {
                @Override
                public void run() {
                    if (pendingDialer == r) r.owner.armTimeout(r);
                }
            });
            return KEEP_OPEN;
        }
        if (r.path != null && text.equals(r.lastText)) return KEEP_OPEN;
        finishDialer(r, text, null);
        return CLOSE;
    }

    private static void finishDialer(final DialerRequest r, final String text, final String failure) {
        pendingDialer = null;
        r.owner.handler.post(new Runnable() {
            @Override
            public void run() {
                r.owner.handler.removeCallbacks(r.timeout);
                r.owner.busy = false;
                if (text != null) r.cb.onResponse(text);
                else r.cb.onFailure(failure);
            }
        });
    }

    private void done() {
        busy = false;
        if (timeout != null) handler.removeCallbacks(timeout);
    }
}
