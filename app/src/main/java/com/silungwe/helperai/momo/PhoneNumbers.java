package com.silungwe.helperai.momo;

/** Zambian mobile number helpers. Pure Java so it can be unit-tested. */
public final class PhoneNumbers {
    private PhoneNumbers() {}

    /**
     * Normalises to the local 10-digit form (09XXXXXXXX / 07XXXXXXXX), or returns null when the
     * input is not a plausible Zambian mobile number.
     */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String d = raw.replaceAll("[^0-9]", "");
        if (d.startsWith("00260")) d = d.substring(2);
        if (d.length() == 12 && d.startsWith("260")) {
            d = "0" + d.substring(3);
        } else if (d.length() == 9 && (d.charAt(0) == '7' || d.charAt(0) == '9')) {
            d = "0" + d;
        }
        if (d.length() == 10 && d.charAt(0) == '0' && (d.charAt(1) == '7' || d.charAt(1) == '9')) {
            return d;
        }
        return null;
    }

    /**
     * Prefix-based guess of the operator. This is only a HINT: number portability and re-issued
     * ranges make it unreliable, so callers must confirm with the user before relying on it.
     */
    public static MobileNetwork prefixHint(String normalized) {
        if (normalized == null || normalized.length() < 3) return MobileNetwork.UNKNOWN;
        String p = normalized.substring(0, 3);
        if (p.equals("097") || p.equals("077")) return MobileNetwork.AIRTEL;
        if (p.equals("096") || p.equals("076")) return MobileNetwork.MTN;
        if (p.equals("095") || p.equals("075")) return MobileNetwork.ZAMTEL;
        return MobileNetwork.UNKNOWN;
    }

    public static boolean sameNumber(String a, String b) {
        String na = normalize(a);
        String nb = normalize(b);
        return na != null && na.equals(nb);
    }

    public static String lastDigits(String number, int count) {
        if (number == null) return "";
        String d = number.replaceAll("[^0-9]", "");
        return d.length() <= count ? d : d.substring(d.length() - count);
    }

    /** "0977123456" -> "0977 123 456" for display. */
    public static String pretty(String local) {
        if (local == null || local.length() != 10) return local == null ? "" : local;
        return local.substring(0, 4) + " " + local.substring(4, 7) + " " + local.substring(7);
    }
}
