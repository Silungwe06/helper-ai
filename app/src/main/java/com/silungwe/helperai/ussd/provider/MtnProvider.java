package com.silungwe.helperai.ussd.provider;

import java.util.ArrayList;
import java.util.List;

/** Identity only: add the MoMo entry code yourself in USSD Intelligence > Add service. */
public class MtnProvider implements UssdProvider {
    @Override public String id() { return "mtn_zm"; }
    @Override public String displayName() { return "MTN Zambia"; }
    @Override public String mccMnc() { return "64502"; }
    @Override public List<String[]> defaultServices() { return new ArrayList<>(); }
}
