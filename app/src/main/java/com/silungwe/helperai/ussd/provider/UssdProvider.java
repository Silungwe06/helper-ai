package com.silungwe.helperai.ussd.provider;

import java.util.List;

/** A mobile network. Providers only describe the network and its known entry codes; menus are always discovered. */
public interface UssdProvider {
    String id();
    String displayName();
    /** MCC+MNC as returned by TelephonyManager.getSimOperator(), e.g. "64501". */
    String mccMnc();
    /** Starting points the user can confirm or change. Never menu contents. */
    List<String[]> defaultServices(); // {name, entryCode}
}
