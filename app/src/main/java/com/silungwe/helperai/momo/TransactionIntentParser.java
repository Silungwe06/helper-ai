package com.silungwe.helperai.momo;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns "Send K200 to 097XXXXXXX" style speech into a {@link TransactionIntent}.
 * Pure Java (no Android classes) so it is fully unit-testable.
 */
public final class TransactionIntentParser {
    private TransactionIntentParser() {}

    private static final Pattern VERB = Pattern.compile("\\b(send|transfer|pay|remit)\\b");
    private static final Pattern MONEY_WORD = Pattern.compile(
            "\\b(money|kwacha|zmw|momo|mobile money|airtel money|mtn money|cash)\\b");
    private static final Pattern PHONE = Pattern.compile("\\+?\\d[\\d\\s-]{7,14}\\d");
    private static final String NUM = "(\\d{1,3}(?:,\\d{3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)";
    private static final Pattern AMT_PREFIX =
            Pattern.compile("(?<![a-z0-9])(?:k|zmw|zk)\\s?" + NUM + "(?![\\d])");
    private static final Pattern AMT_SUFFIX =
            Pattern.compile("(?<![\\d.,])" + NUM + "\\s?(?:kwacha|zmw|zk)(?![a-z])");
    private static final Pattern AMT_BARE = Pattern.compile("(?<![\\d.,])" + NUM + "\\s+(?:to|for)\\b");
    private static final Pattern AMT_ONLY = Pattern.compile("^[^0-9]*" + NUM + "[^0-9]*$");
    private static final Pattern NETWORK = Pattern.compile(
            "(?:\\b(on|from|using|via|through|with|my|an?|the|to)\\s+)?\\b(airtel|mtn|zamtel)\\b");
    private static final Set<String> SENDER_PREFIX = new HashSet<String>(
            Arrays.asList("from", "using", "via", "through", "with", "my"));
    private static final Set<String> NAME_STOPLIST = new HashSet<String>(Arrays.asList(
            "someone", "somebody", "this number", "that number", "number", "this", "that", "him",
            "her", "them", "it", "money", "a number", "phone number", "mobile number", "this person",
            "that person", "me", "myself", "anyone"));

    private static final Map<String, Integer> WORDS = new HashMap<String, Integer>();
    static {
        String[] units = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
                "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
                "seventeen", "eighteen", "nineteen"};
        for (int i = 0; i < units.length; i++) WORDS.put(units[i], i);
        String[] tens = {"twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};
        for (int i = 0; i < tens.length; i++) WORDS.put(tens[i], (i + 2) * 10);
    }

    // ------------------------------------------------------------------ main entry

    /** Returns an intent when the text is a money-transfer request, otherwise null. */
    public static TransactionIntent parse(String raw) {
        if (raw == null) return null;
        String text = " " + raw.toLowerCase(Locale.ROOT).replace('’', '\'')
                .replaceAll("[?!;:]", " ").replaceAll("(?<!\\d)[.,]|[.,](?!\\d)", " ")
                .replaceAll("\\s+", " ").trim() + " ";
        Matcher vm = VERB.matcher(text);
        if (!vm.find()) return null;

        TransactionIntent t = new TransactionIntent();
        t.type = vm.group(1).equals("pay") ? TransactionIntent.Type.PAY : TransactionIntent.Type.SEND;

        // 1. Phone number first, so its digits are never mistaken for an amount.
        String work = text;
        Matcher pm = PHONE.matcher(work);
        while (pm.find()) {
            String n = PhoneNumbers.normalize(pm.group());
            if (n != null) {
                t.recipientNumber = n;
                work = work.substring(0, pm.start()) + " " + work.substring(pm.end());
                break;
            }
        }

        boolean moneyWord = MONEY_WORD.matcher(work).find();

        // 2. Amount.
        String rest = work;
        Matcher m = AMT_PREFIX.matcher(work);
        boolean found = false;
        if (m.find()) {
            t.amount = toAmount(m.group(1));
            rest = work.substring(0, m.start()) + " " + work.substring(m.end());
            found = true;
        }
        if (!found) {
            m = AMT_SUFFIX.matcher(work);
            if (m.find()) {
                t.amount = toAmount(m.group(1));
                rest = work.substring(0, m.start()) + " " + work.substring(m.end());
                found = true;
            }
        }
        if (!found) {
            m = AMT_BARE.matcher(work);
            if (m.find()) {
                t.amount = toAmount(m.group(1));
                rest = work.substring(0, m.start(1)) + " " + work.substring(m.end(1));
                found = true;
            }
        }
        if (!found) {
            String[] toks = work.trim().split(" ");
            int[] span = new int[2];
            BigDecimal v = wordsAmount(toks, span);
            if (v != null) {
                String next = span[1] < toks.length ? toks[span[1]] : "";
                boolean ok = moneyWord || next.equals("to") || next.equals("for") || next.equals("kwacha");
                if (ok) {
                    t.amount = v;
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < toks.length; i++) {
                        if (i < span[0] || i >= span[1]) sb.append(toks[i]).append(' ');
                    }
                    rest = " " + sb.toString();
                }
            }
        }

        if (!moneyWord && t.amount == null) return null; // "send a message to John"

        // 3. Network mentions.
        Matcher nm = NETWORK.matcher(text);
        boolean loose = false;
        while (nm.find()) {
            String pre = nm.group(1);
            MobileNetwork net = MobileNetwork.fromText(nm.group(2));
            boolean simWord = text.substring(nm.end()).matches("^\\s*(sim|sim card|simcard|line)\\b.*");
            if ((pre != null && SENDER_PREFIX.contains(pre)) || simWord) {
                t.senderNetwork = net;
            } else {
                t.recipientNetwork = net;
                loose = (pre == null || pre.equals("on"));
            }
        }
        // "send 200 to 0966733314 on Airtel": Airtel is the recipient network AND a soft hint for the SIM.
        t.recipientNetworkLoose = loose && !t.senderNetwork.isKnown();

        // 4. Recipient name.
        if (t.recipientNumber == null) {
            t.recipientName = extractName(rest);
        } else {
            t.recipientName = extractName(rest); // "send 100 to Sharon 0977..." keeps the name for display
        }
        return t;
    }

    private static String extractName(String rest) {
        Matcher rv = VERB.matcher(rest);
        String tail = (rv.find() ? rest.substring(rv.end()) : rest).trim();
        String cand = null;
        Matcher tm = Pattern.compile("\\b(?:to|for)\\s+(.+)$").matcher(tail);
        if (tm.find()) {
            cand = tm.group(1);
        } else {
            String t2 = tail.replaceAll("\\b(money|kwacha|zmw|zk|k|cash|to|for)\\b", " ").trim();
            if (!t2.isEmpty()) cand = t2;
        }
        if (cand == null) return null;
        cand = cand.replaceAll("\\s+(on|via|using|through|with|from|at)\\s.*$", " ");
        cand = cand.replaceAll("\\b(please|now|thanks|thank you|today|quickly|right now|kwacha|zmw)\\b", " ");
        cand = cand.replaceAll("\\s+", " ").trim();
        cand = cand.replaceAll("^(a|an|the|my)\\s+", "").trim();
        if (cand.isEmpty() || NAME_STOPLIST.contains(cand)) return null;
        if (cand.matches(".*\\d.*")) return null;
        if (cand.matches(".*\\b(airtel|mtn|zamtel)\\b.*")) return null;
        return titleCase(ConversationGuards.stripFiller(cand));
    }

    // ------------------------------------------------------------------ follow-up answers

    /** Parses an amount given as a standalone answer ("150", "K150", "one hundred kwacha"). */
    public static BigDecimal parseAmountAnswer(String raw) {
        if (raw == null) return null;
        String t = raw.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        Matcher m = AMT_PREFIX.matcher(t);
        if (m.find()) return toAmount(m.group(1));
        m = AMT_SUFFIX.matcher(t);
        if (m.find()) return toAmount(m.group(1));
        m = AMT_ONLY.matcher(t);
        if (m.find()) return toAmount(m.group(1));
        BigDecimal v = wordsAmount(t.split(" "), new int[2]);
        return v;
    }

    /** First valid Zambian mobile number inside the text, in local format, or null. */
    public static String parsePhoneNumber(String raw) {
        if (raw == null) return null;
        Matcher pm = PHONE.matcher(raw);
        while (pm.find()) {
            String n = PhoneNumbers.normalize(pm.group());
            if (n != null) return n;
        }
        return PhoneNumbers.normalize(raw);
    }

    /** Cleans a spoken recipient answer ("send it to sharon") into a name, or null. */
    public static String parseNameAnswer(String raw) {
        if (raw == null) return null;
        String c = raw.toLowerCase(Locale.ROOT).replaceAll("[?!.,;:]", " ")
                .replaceAll("^\\s*(send it to|send to|send money to|it's|it is|its|to|for|the|my)\\s+", "")
                .replaceAll("\\s+", " ").trim();
        c = c.replaceAll("^(a|an|the|my)\\s+", "").trim();
        if (c.isEmpty() || NAME_STOPLIST.contains(c) || c.matches(".*\\d.*")) return null;
        return titleCase(ConversationGuards.stripFiller(c));
    }

    public static boolean isYes(String raw) {
        String t = lower(raw);
        return t.matches("^(yes|yeah|yep|yup|correct|right|sure|ok|okay|confirm|confirmed|affirmative|that is right|that's right|thats right|it is|it's correct)\\b.*");
    }

    public static boolean isNo(String raw) {
        String t = lower(raw);
        return t.matches("^(no|nope|nah|wrong|incorrect|negative|not)\\b.*");
    }

    private static final Pattern BALANCE = Pattern.compile(
            "\\b(check|show|get|tell me|what is|what's|whats|how much is)\\b.*\\bbalance\\b"
                    + "|\\bmy (airtel |mtn |zamtel )?(money |momo |mobile money |wallet )?balance\\b"
                    + "|\\b(airtel|mtn|zamtel)( money| momo)? balance\\b"
                    + "|\\bhow much (money )?(do i have|is left|have i got)\\b");

    /** "check my balance", "what is my Airtel Money balance", "how much money do I have". */
    public static boolean isBalanceRequest(String raw) {
        if (raw == null) return false;
        String t = raw.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
        if (t.matches(".*\\b(send|pay|transfer)\\b.*")) return false;
        return BALANCE.matcher(t).find();
    }

    private static final Pattern WITHDRAW = Pattern.compile(
            "\\b(withdraw|cash ?out|get cash|take out (some )?(money|cash))\\b");
    private static final Pattern AGENT_CODE = Pattern.compile(
            "(?i)\\bagent(?:\\s+(?:code|number|no\\.?))?\\s*(?:is|:|#)?\\s*(\\d[\\d\\s-]{1,13}\\d)");
    private static final Pattern FROM_NUMBER = Pattern.compile("(?i)\\bfrom\\s+(\\d[\\d\\s-]{1,13}\\d)");

    /** What the user asked for when cashing out at an agent. Fields may be missing. */
    public static final class WithdrawIntent {
        public java.math.BigDecimal amount;
        /** Agent code or number, digits only. */
        public String agentCode;
        public MobileNetwork network = MobileNetwork.UNKNOWN;
    }

    /** "withdraw 200 from agent 0573613848", "cash out", "get cash from an Airtel agent". */
    public static boolean isWithdrawRequest(String raw) {
        if (raw == null) return false;
        String t = raw.toLowerCase(Locale.ROOT);
        if (t.matches(".*\\b(send|pay|transfer)\\b.*")) return false;
        return WITHDRAW.matcher(t).find();
    }

    public static WithdrawIntent parseWithdraw(String raw) {
        WithdrawIntent w = new WithdrawIntent();
        if (raw == null) return w;
        String t = raw;
        Matcher m = AGENT_CODE.matcher(t);
        if (m.find()) {
            w.agentCode = digitsOnly(m.group(1));
            t = t.substring(0, m.start()) + " " + t.substring(m.end());
        } else {
            m = FROM_NUMBER.matcher(t);
            if (m.find()) {
                w.agentCode = digitsOnly(m.group(1));
                t = t.substring(0, m.start()) + " " + t.substring(m.end());
            }
        }
        if (w.agentCode != null && (w.agentCode.length() < 3 || w.agentCode.length() > 12)) w.agentCode = null;
        w.amount = parseAmountAnswer(t);
        w.network = MobileNetwork.fromText(raw);
        return w;
    }

    /** An answer to "What is the agent's code?": 3 to 12 digits, or null. */
    public static String parseAgentCode(String raw) {
        if (raw == null) return null;
        String d = digitsOnly(raw);
        return (d.length() >= 3 && d.length() <= 12) ? d : null;
    }

    private static String digitsOnly(String s) {
        return s.replaceAll("[^0-9]", "");
    }

    public static boolean isCancel(String raw) {
        String t = lower(raw);
        return t.matches(".*\\b(cancel|abort|never mind|nevermind|forget it|stop)\\b.*")
                || t.matches(".*\\bdon't (send|do)\\b.*");
    }

    /** 0-based index chosen by "first", "2", "the second one"..., or -1. */
    public static int parseChoice(String raw, int max) {
        String t = lower(raw);
        String[][] words = {{"first", "1", "one"}, {"second", "2", "two"}, {"third", "3", "three"},
                {"fourth", "4", "four"}};
        for (int i = 0; i < words.length && i < max; i++) {
            for (String w : words[i]) {
                if (t.equals(w) || t.matches(".*\\b" + w + "\\b.*")) return i;
            }
        }
        return -1;
    }

    /** True when the text looks like someone speaking or typing a PIN. */
    public static boolean looksLikePin(String raw) {
        String t = lower(raw);
        if (t.matches(".*\\bpin\\b.*\\d.*") || t.matches(".*\\d.*\\bpin\\b.*")) return true;
        return t.matches("^[0-9][0-9 .-]*$") && t.replaceAll("[^0-9]", "").length() >= 4
                && t.replaceAll("[^0-9]", "").length() <= 6;
    }

    // ------------------------------------------------------------------ helpers

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[?!.,;]", " ")
                .replaceAll("\\s+", " ").trim();
    }

    private static BigDecimal toAmount(String s) {
        try {
            BigDecimal v = new BigDecimal(s.replace(",", ""));
            if (v.signum() <= 0 || v.compareTo(new BigDecimal("1000000")) > 0) return null;
            return v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String titleCase(String s) {
        StringBuilder sb = new StringBuilder();
        for (String w : s.split(" ")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    /** Finds the first run of number words ("one hundred and fifty"); span = [startToken, endToken). */
    static BigDecimal wordsAmount(String[] toks, int[] span) {
        int i = 0;
        while (i < toks.length) {
            String w = toks[i];
            boolean starts = WORDS.containsKey(w) || w.equals("hundred") || w.equals("thousand")
                    || ((w.equals("a")) && i + 1 < toks.length
                    && (toks[i + 1].equals("hundred") || toks[i + 1].equals("thousand")));
            if (!starts) { i++; continue; }
            int j = i;
            long total = 0, cur = 0;
            boolean any = false;
            while (j < toks.length) {
                String x = toks[j];
                if (WORDS.containsKey(x)) { cur += WORDS.get(x); any = true; }
                else if (x.equals("hundred")) { cur = (cur == 0 ? 1 : cur) * 100; any = true; }
                else if (x.equals("thousand")) { total += (cur == 0 ? 1 : cur) * 1000; cur = 0; any = true; }
                else if (x.equals("a") && j == i) { /* "a hundred" */ }
                else if (x.equals("and") && j + 1 < toks.length && isNumberWord(toks[j + 1])) { /* skip */ }
                else break;
                j++;
            }
            long value = total + cur;
            if (any && value > 0) {
                span[0] = i;
                span[1] = j;
                return BigDecimal.valueOf(value);
            }
            i = Math.max(j, i + 1);
        }
        return null;
    }

    private static boolean isNumberWord(String w) {
        return WORDS.containsKey(w) || w.equals("hundred") || w.equals("thousand");
    }

    /** Exposed for tests. */
    static List<String> tokens(String s) {
        return new ArrayList<String>(Arrays.asList(s.split(" ")));
    }
}
