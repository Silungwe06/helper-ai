package com.silungwe.helperai.momo;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.ContactsContract;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

    /** Best-matching contacts for {@code query}; empty when nothing matches or permission is missing. */
    public List<Candidate> find(String query) {
        List<Candidate> rows = new ArrayList<Candidate>();
        if (!hasPermission() || query == null || query.trim().isEmpty()) return rows;
        String q = query.trim();
        String first = q.split("\\s+")[0];
        Cursor c = null;
        try {
            c = context.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER},
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                    new String[]{"%" + first + "%"}, null);
            if (c != null) {
                int count = 0;
                while (c.moveToNext() && count++ < 200) {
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
        return rank(q, rows);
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
