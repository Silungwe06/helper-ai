package com.silungwe.helperai.momo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bank RECOGNITION directory: what users call a bank, mapped to one canonical identity.
 *
 * This is NOT the list of banks Airtel's USSD menu supports. Support is only ever decided by
 * reading the live menu (see {@link BankMenuMatcher}); this class just understands speech.
 * Pure Java, configurable at runtime through {@link #add} and {@link #learnAlias}.
 */
public final class BankDirectory {

    public static final class Bank {
        public final String id;
        public final String displayName;

        Bank(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }
    }

    public static final class Match {
        public final Bank bank;
        public final int start;
        public final int end;

        Match(Bank bank, int start, int end) {
            this.bank = bank;
            this.start = start;
            this.end = end;
        }
    }

    private static final String GENERIC = "\\b(bank|zambia|plc|ltd|limited)\\b";

    private final Map<String, Bank> byId = new LinkedHashMap<String, Bank>();
    /** normalised alias -> bank id */
    private final Map<String, String> aliases = new LinkedHashMap<String, String>();

    public static BankDirectory defaults() {
        BankDirectory d = new BankDirectory();
        d.add("ZANACO", "Zanaco", "zanaco", "zambia national commercial bank");
        d.add("ABSA_BANK_ZAMBIA", "Absa Bank Zambia", "absa", "absa bank", "absa bank zambia",
                "barclays", "barclays bank", "barclays zambia"); // Barclays = legacy name, alias only
        d.add("STANBIC_BANK_ZAMBIA", "Stanbic Bank Zambia", "stanbic", "stanbic bank", "stanbic bank zambia");
        d.add("FNB_ZAMBIA", "First National Bank (FNB)", "fnb", "first national bank", "first national bank zambia");
        d.add("INDO_ZAMBIA_BANK", "Indo Zambia Bank", "indo zambia bank", "indo zambia", "izb");
        d.add("STANDARD_CHARTERED_ZAMBIA", "Standard Chartered Bank Zambia", "standard chartered",
                "standard chartered bank", "stanchart", "stan chart");
        d.add("ACCESS_BANK_ZAMBIA", "Access Bank Zambia", "access bank", "access bank zambia");
        d.add("ECOBANK_ZAMBIA", "Ecobank Zambia", "ecobank", "eco bank", "ecobank zambia");
        d.add("CITIBANK_ZAMBIA", "Citibank Zambia", "citibank", "citi bank", "citibank zambia");
        d.add("UBA_ZAMBIA", "UBA Zambia", "uba", "uba zambia", "united bank for africa");
        d.add("FIRST_ALLIANCE_BANK", "First Alliance Bank", "first alliance bank", "first alliance");
        return d;
    }

    public void add(String id, String displayName, String... names) {
        Bank b = byId.get(id);
        if (b == null) {
            b = new Bank(id, displayName);
            byId.put(id, b);
        }
        for (String n : names) {
            String a = normalize(n);
            if (!a.isEmpty()) aliases.put(a, id);
        }
    }

    /** Teaches a new way of saying an existing bank (e.g. a label seen on the live USSD menu). */
    public boolean learnAlias(String alias, String bankId) {
        String a = normalize(alias);
        if (a.length() < 3 || !byId.containsKey(bankId)) return false;
        aliases.put(a, bankId);
        return true;
    }

    public Bank byId(String id) {
        return byId.get(id);
    }

    public List<Bank> all() {
        return new ArrayList<Bank>(byId.values());
    }

    public List<String> aliasesOf(Bank bank) {
        List<String> out = new ArrayList<String>();
        for (Map.Entry<String, String> e : aliases.entrySet()) {
            if (e.getValue().equals(bank.id)) out.add(e.getKey());
        }
        return out;
    }

    /** Finds the longest known bank name inside free text, with its position, or null. */
    public Match findInText(String text) {
        if (text == null) return null;
        List<String> sorted = new ArrayList<String>(aliases.keySet());
        Collections.sort(sorted, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return b.length() - a.length();
            }
        });
        for (String alias : sorted) {
            String[] toks = alias.split(" ");
            StringBuilder re = new StringBuilder("(?i)(?<![a-z0-9])");
            for (int i = 0; i < toks.length; i++) {
                if (i > 0) re.append("[^a-z0-9]+");
                re.append(Pattern.quote(toks[i]));
            }
            re.append("(?![a-z0-9])");
            Matcher m = Pattern.compile(re.toString()).matcher(text);
            if (m.find()) return new Match(byId.get(aliases.get(alias)), m.start(), m.end());
        }
        return null;
    }

    public Bank resolve(String text) {
        Match m = findInText(text);
        return m == null ? null : m.bank;
    }

    /** True when a label read off the live USSD menu names this bank (generic words ignored). */
    public boolean labelMatches(Bank bank, String label) {
        String l = stripGeneric(normalize(label));
        if (l.length() < 2) return false;
        for (String a : aliasesOf(bank)) {
            String s = stripGeneric(a);
            if (s.isEmpty()) continue;
            if (s.equals(l)) return true;
            if (l.length() >= 3 && s.length() >= 3 && (l.contains(s) || s.contains(l))) return true;
        }
        return false;
    }

    static String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static String stripGeneric(String s) {
        return s.replaceAll(GENERIC, " ").replaceAll("\\s+", " ").trim();
    }
}
