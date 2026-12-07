package com.silungwe.helperai.ussd.provider;

import java.util.ArrayList;
import java.util.List;

public final class UssdProviders {
    private UssdProviders() { }

    public static List<UssdProvider> all() {
        List<UssdProvider> l = new ArrayList<>();
        l.add(new AirtelProvider());
        l.add(new MtnProvider());
        l.add(new ZamtelProvider());
        return l;
    }

    public static UssdProvider forMccMnc(String mccMnc) {
        for (UssdProvider p : all()) if (p.mccMnc().equals(mccMnc)) return p;
        return null;
    }
}
