package com.silungwe.helperai.momo;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * Works out which mobile money network each inserted SIM belongs to, using the SIM's own operator
 * code (not the dialled number's prefix). Also maps each SIM to the Telecom account needed to dial
 * on the right slot of a dual-SIM phone.
 */
public final class NetworkDetectionManager {

    public static final class SimInfo {
        public final int slotIndex;
        public final int subscriptionId;
        public final String carrierName;
        public final MobileNetwork network;
        /** Telecom account for dialling on this SIM, or null when it could not be matched. */
        public final PhoneAccountHandle handle;

        SimInfo(int slotIndex, int subscriptionId, String carrierName, MobileNetwork network,
                PhoneAccountHandle handle) {
            this.slotIndex = slotIndex;
            this.subscriptionId = subscriptionId;
            this.carrierName = carrierName;
            this.network = network;
            this.handle = handle;
        }
    }

    private final Context context;

    public NetworkDetectionManager(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean hasPhoneStatePermission() {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Active SIMs, with the mobile money network each belongs to (UNKNOWN when not recognised). */
    public List<SimInfo> activeSims() {
        List<SimInfo> out = new ArrayList<SimInfo>();
        if (!hasPhoneStatePermission()) return out;
        try {
            SubscriptionManager sm = (SubscriptionManager) context.getSystemService(
                    Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            List<SubscriptionInfo> subs = sm == null ? null : sm.getActiveSubscriptionInfoList();
            if (subs != null) {
                for (SubscriptionInfo info : subs) {
                    String code = operatorCode(info);
                    CharSequence name = info.getCarrierName();
                    String carrier = name == null ? "" : name.toString();
                    MobileNetwork net = OperatorClassifier.classify(code, carrier);
                    out.add(new SimInfo(info.getSimSlotIndex(), info.getSubscriptionId(), carrier, net,
                            findHandle(info)));
                }
            }
        } catch (SecurityException ignored) {
            // Permission revoked mid-run: report no SIMs and let the caller ask again.
        }
        if (out.isEmpty()) {
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null && tm.getSimState() == TelephonyManager.SIM_STATE_READY) {
                String carrier = tm.getSimOperatorName();
                out.add(new SimInfo(0, -1, carrier == null ? "" : carrier,
                        OperatorClassifier.classify(tm.getSimOperator(), carrier), null));
            }
        }
        return out;
    }

    private static String operatorCode(SubscriptionInfo info) {
        if (Build.VERSION.SDK_INT >= 29) {
            String mcc = info.getMccString();
            String mnc = info.getMncString();
            if (mcc != null && mnc != null) {
                if (mnc.length() == 1) mnc = "0" + mnc;
                return mcc + mnc;
            }
        }
        @SuppressWarnings("deprecation") int mcc = info.getMcc();
        @SuppressWarnings("deprecation") int mnc = info.getMnc();
        if (mcc == 0) return "";
        return String.valueOf(mcc) + (mnc < 10 ? "0" + mnc : String.valueOf(mnc));
    }

    private PhoneAccountHandle findHandle(SubscriptionInfo info) {
        try {
            TelecomManager tm = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) return null;
            List<PhoneAccountHandle> handles = tm.getCallCapablePhoneAccounts();
            if (handles == null) return null;
            TelephonyManager base = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            for (PhoneAccountHandle h : handles) {
                if (Build.VERSION.SDK_INT >= 30 && base != null) {
                    try {
                        if (base.getSubscriptionId(h) == info.getSubscriptionId()) return h;
                    } catch (RuntimeException ignored) { }
                }
                String id = h.getId();
                if (id != null && (id.equals(String.valueOf(info.getSubscriptionId()))
                        || id.equals(info.getIccId()))) {
                    return h;
                }
            }
        } catch (SecurityException ignored) { }
        return null;
    }
}
