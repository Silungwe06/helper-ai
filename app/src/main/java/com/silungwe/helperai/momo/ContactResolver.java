package com.silungwe.helperai.momo;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Finds a contact's mobile number. A number is only ever returned from the user's own contacts;
 * nothing is guessed. When several people (or several numbers) match, all are returned so the
 * caller can ask which one is meant.
 */
public final class ContactResolver {

    public static final class Candidate {
        public final String name;
        /** Normalised local number. */
        public final String number;
        /** Match quality from {@link ContactResolver#fuzzyRank}; higher is closer. */
        public int score;
        /** True when every word the user said matches a word of the contact name exactly. */
        public boolean exact;
        /** True when every word the user said matched some word of the name (exactly or closely). */
        public boolean full;

        public Candidate(String name, String number) {
            this.name = name;
            this.number = number;
        }
    }

    private final Context context;

    public ContactResolver(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean hasPermission() {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Every contact that has a valid mobile number (up to 5000). Empty without permission. */
    private List<Candidate> loadAll() {
        List<Candidate> rows = new ArrayList<Candidate>();
        if (!hasPermission()) return rows;
        Cursor c = null;
        try {
            c = context.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, null);
            if (c != null) {
                int count = 0;
                while (c.moveToNext() && count++ < 5000) {
                    String name = c.getString(0);
                    String number = PhoneNumbers.normalize(c.getString(1));
                    if (name != null && number != null) rows.add(new Candidate(name, number));
                }
            }
        } catch (SecurityException ignored) {
            return new ArrayList<Candidate>();
        } finally {
            if (c != null) c.close();
        }
        return rows;
    }

    /** Best-matching contacts for {@code query}; empty when nothing matches or permission is missing. */
    public List<Candidate> find(String query) {
        return find(query, null);
    }

    /** Like {@link #find(String)} but also tries the recognizer's other guesses at the same words. */
    public List<Candidate> find(String query, List<String> alternatives) {
        if (query == null || query.trim().isEmpty()) return new ArrayList<Candidate>();
        return matchWithAlternatives(query.trim(), alternatives, loadAll());
    }

    private static List<String> biasCache = new ArrayList<String>();
    private static long biasCacheTime;

    /**
     * Contact names to hand to the speech recognizer as hints (Android 13+), so it prefers "Paul Chanda"
     * over "Port Chanda". Cached for a minute because it runs every time the mic opens.
     */
    public List<String> biasNames(int limit) {
        long now = System.currentTimeMillis();
        if (now - biasCacheTime < 60000 && !biasCache.isEmpty()) return biasCache;
        List<String> names = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (Candidate c : loadAll()) {
            String n = c.name.trim();
            if (n.length() < 3 || n.length() > 40) continue;
            if (seen.add(n.toLowerCase(Locale.ROOT))) names.add(n);
            if (names.size() >= limit) break;
        }
        biasCache = names;
        biasCacheTime = now;
        return names;
    }

    /** Every contact with a word starting with {@code letter}, A-Z by name; empty without permission. */
    public List<Candidate> findByLetter(String letter) {
        List<Candidate> out = new ArrayList<Candidate>();
        if (!hasPermission() || letter == null || letter.isEmpty()) return out;
        Cursor c = null;
        try {
            c = context.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, null);
            Set<String> seen = new HashSet<String>();
            if (c != null) {
                int count = 0;
                while (c.moveToNext() && count++ < 5000) {
                    String name = c.getString(0);
                    String number = PhoneNumbers.normalize(c.getString(1));
                    if (name == null || number == null) continue;
                    if (!ConversationGuards.hasWordStartingWith(name, letter)) continue;
                    if (seen.add(name.toLowerCase(Locale.ROOT) + "|" + number)) out.add(new Candidate(name, number));
                }
            }
        } catch (SecurityException ignored) {
            return new ArrayList<Candidate>();
        } finally {
            if (c != null) c.close();
        }
        Collections.sort(out, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    /**
     * Contacts whose name matches {@code query} exactly OR sounds/spells close to it (speech recognition
     * often drops or changes a letter: "Chand" for "Chanda"). Best matches first. Pure logic.
     */
    public static List<Candidate> fuzzyRank(String query, List<Candidate> rows) {
        String[] qt = tokens(query);
        List<Candidate> full = new ArrayList<Candidate>();
        List<Candidate> partial = new ArrayList<Candidate>();
        if (qt.length == 0) return full;
        Set<String> seen = new HashSet<String>();
        String qJoined = join(qt);
        for (Candidate c : rows) {
            String[] nt = tokens(c.name);
            int total = 0;
            int matched = 0;
            int strong = 0;
            int bonus = 0;
            boolean allExact = true;
            for (String q : qt) {
                int best = 0;
                for (String n : nt) best = Math.max(best, tokenScore(q, n));
                if (best == 0) {
                    allExact = false;
                    // A misheard word ("Port" for "Paul") often still starts with the same letter.
                    for (String n : nt) if (n.charAt(0) == q.charAt(0)) { bonus = 1; break; }
                    continue;
                }
                matched++;
                if (best >= 2) strong++;
                if (best < 3) allExact = false;
                total += best;
            }
            if (matched == 0) continue;
            boolean all = matched == qt.length;
            // Partly matching names ("Port Chanda" -> "Paul Chanda Mapalo") need at least one solid word.
            if (!all && strong == 0) continue;
            if (!seen.add(c.name.toLowerCase(Locale.ROOT) + "|" + c.number)) continue;
            Candidate r = new Candidate(c.name, c.number);
            r.score = total + bonus + (all && join(nt).equals(qJoined) ? 5 : 0);
            r.full = all;
            r.exact = all && allExact;
            (all ? full : partial).add(r);
        }
        // Names that match every word beat names that match only some of them.
        List<Candidate> out = full.isEmpty() ? partial : full;
        sortByScore(out);
        return out.size() > 12 ? new ArrayList<Candidate>(out.subList(0, 12)) : out;
    }

    private static void sortByScore(List<Candidate> list) {
        Collections.sort(list, new Comparator<Candidate>() {
            @Override
            public int compare(Candidate a, Candidate b) {
                if (a.score != b.score) return b.score - a.score;
                return a.name.compareToIgnoreCase(b.name);
            }
        });
    }

    /**
     * Matches what the recognizer heard first; when that has no full match, also tries its other guesses
     * ("Paul Chanda" as the 2nd guess for "Port Chanda"). Anything found through another guess is never
     * treated as exact, so the user always confirms it. Pure logic.
     */
    public static List<Candidate> matchWithAlternatives(String primary, List<String> alternatives,
                                                        List<Candidate> rows) {
        List<Candidate> first = fuzzyRank(primary, rows);
        if (!first.isEmpty() && first.get(0).full) return first;

        List<Candidate> altFull = new ArrayList<Candidate>();
        List<Candidate> altPartial = new ArrayList<Candidate>();
        if (alternatives != null) {
            for (String alt : alternatives) {
                if (alt == null || alt.trim().isEmpty() || alt.equalsIgnoreCase(primary)) continue;
                for (Candidate c : fuzzyRank(alt, rows)) (c.full ? altFull : altPartial).add(c);
            }
        }
        List<Candidate> pool = new ArrayList<Candidate>();
        if (!altFull.isEmpty()) {
            pool.addAll(altFull);
        } else {
            pool.addAll(first);
            pool.addAll(altPartial);
        }
        Map<String, Candidate> best = new LinkedHashMap<String, Candidate>();
        for (Candidate c : pool) {
            String key = c.name.toLowerCase(Locale.ROOT) + "|" + c.number;
            Candidate old = best.get(key);
            if (old == null || c.score > old.score) {
                Candidate copy = new Candidate(c.name, c.number);
                copy.score = c.score + (old != null ? 1 : 0); // heard by more than one guess
                copy.full = c.full;
                copy.exact = false;
                best.put(key, copy);
            } else {
                old.score += 1;
            }
        }
        List<Candidate> out = new ArrayList<Candidate>(best.values());
        sortByScore(out);
        return out.size() > 12 ? new ArrayList<Candidate>(out.subList(0, 12)) : out;
    }

    static String[] tokens(String s) {
        List<String> out = new ArrayList<String>();
        for (String w : s.toLowerCase(Locale.ROOT).split("[^\\p{L}0-9']+")) {
            if (!w.isEmpty()) out.add(w);
        }
        return out.toArray(new String[0]);
    }

    private static String join(String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(p);
        }
        return sb.toString();
    }

    /** 3 = same word, 2 = prefix or one slip away, 1 = sounds alike, 0 = unrelated. */
    static int tokenScore(String q, String n) {
        if (q.equals(n)) return 3;
        int min = Math.min(q.length(), n.length());
        if (min >= 3 && (n.startsWith(q) || q.startsWith(n))) return 2;
        int limit = min >= 7 ? 2 : (min >= 4 ? 1 : 0);
        if (editDistance(q, n) <= limit) return 2;
        if (min >= 3 && soundex(q).equals(soundex(n))) return 1;
        return 0;
    }

    static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    static String soundex(String w) {
        String codes = "01230120022455012623010202";
        StringBuilder sb = new StringBuilder();
        char last = 0;
        for (int i = 0; i < w.length() && sb.length() < 4; i++) {
            char ch = w.charAt(i);
            if (ch < 'a' || ch > 'z') continue;
            char code = codes.charAt(ch - 'a');
            if (sb.length() == 0) {
                sb.append(Character.toUpperCase(ch));
                last = code;
            } else {
                if (code != '0' && code != last) sb.append(code);
                if (ch != 'h' && ch != 'w') last = code;
            }
        }
        while (sb.length() > 0 && sb.length() < 4) sb.append('0');
        return sb.toString();
    }


    /**
     * Keeps only the best-scoring tier of matches and removes duplicate numbers. Pure logic, so it
     * is unit-tested without a device.
     */
    public static List<Candidate> rank(String query, List<Candidate> rows) {
        String q = query.toLowerCase(Locale.ROOT).trim();
        String[] qt = q.split("\\s+");
        int best = 0;
        List<Integer> scores = new ArrayList<Integer>();
        for (Candidate c : rows) {
            int s = score(q, qt, c.name.toLowerCase(Locale.ROOT).trim());
            scores.add(s);
            if (s > best) best = s;
        }
        Map<String, Candidate> out = new LinkedHashMap<String, Candidate>();
        if (best == 0) return new ArrayList<Candidate>();
        for (int i = 0; i < rows.size(); i++) {
            if (scores.get(i) == best && !out.containsKey(rows.get(i).number)) {
                out.put(rows.get(i).number, rows.get(i));
            }
        }
        return new ArrayList<Candidate>(out.values());
    }

    private static int score(String q, String[] qt, String name) {
        if (name.equals(q)) return 100;
        List<String> nt = new ArrayList<String>();
        for (String w : name.split("[^a-z0-9']+")) if (!w.isEmpty()) nt.add(w);
        boolean all = true;
        for (String t : qt) if (!nt.contains(t)) { all = false; break; }
        if (all) return 80;
        if (name.startsWith(q)) return 70;
        if (name.contains(q)) return 50;
        return 0;
    }
}
