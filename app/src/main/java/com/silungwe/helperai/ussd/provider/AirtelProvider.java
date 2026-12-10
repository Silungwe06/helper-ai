package com.silungwe.helperai.ussd.provider;

import java.util.ArrayList;
import java.util.List;

public class AirtelProvider implements UssdProvider {
    @Override public String id() { return "airtel_zm"; }
    @Override public String displayName() { return "Airtel Zambia"; }
    @Override public String mccMnc() { return "64501"; }
    @Override public List<String[]> defaultServices() {
        List<String[]> l = new ArrayList<>();
        // Entry code only; confirm it on your SIM. The menu itself is discovered, never hardcoded.
        l.add(new String[]{"Airtel Money", "*115#"});
        // Airtel Zambia's own page: dial *117# and choose 1 for Ikali (data and voice). Bundles are read live, never hardcoded.
        l.add(new String[]{"Ikali Data and Voice", "*117#"});
        return l;
    }
}
