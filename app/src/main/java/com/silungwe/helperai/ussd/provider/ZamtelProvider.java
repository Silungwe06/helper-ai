package com.silungwe.helperai.ussd.provider;

import java.util.ArrayList;
import java.util.List;

/** Identity only: add the service entry code yourself in USSD Intelligence > Add service. */
public class ZamtelProvider implements UssdProvider {
    @Override public String id() { return "zamtel_zm"; }
    @Override public String displayName() { return "Zamtel"; }
    @Override public String mccMnc() { return "64503"; }
    @Override public List<String[]> defaultServices() { return new ArrayList<>(); }
}
