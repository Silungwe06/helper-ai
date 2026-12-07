package com.silungwe.helperai.ussd;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import androidx.core.content.ContextCompat;

import com.silungwe.helperai.ussd.core.UssdNavigationPlanner;

import java.util.ArrayList;
import java.util.List;

/**
 * Sends ONE USSD request at a time through the documented TelephonyManager.sendUssdRequest API
 * (API 26+, CALL_PHONE). That API cannot continue an open session, so multi-step navigation is done
 * by dialling the full shortcut code (e.g. *115*6*1#). Support varies by device and operator.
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

    public void send(int subId, String code, final Callback cb) {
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

    private void done() {
        busy = false;
        if (timeout != null) handler.removeCallbacks(timeout);
    }
}
