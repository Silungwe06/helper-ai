package com.silungwe.helperai.ussd;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.silungwe.helperai.ussd.core.UssdChangeDetector;
import com.silungwe.helperai.ussd.core.UssdMenu;
import com.silungwe.helperai.ussd.core.UssdNodeSnapshot;
import com.silungwe.helperai.ussd.core.UssdOption;
import com.silungwe.helperai.ussd.provider.UssdProvider;
import com.silungwe.helperai.ussd.provider.UssdProviders;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** SQLite store for learned USSD menus. Schema is versioned; add migrations in onUpgrade. */
public class UssdDatabase extends SQLiteOpenHelper {

    private static final String NAME = "ussd.db";
    private static final int VERSION = 1;

    public static final int UNVERIFIED = 0;
    public static final int VERIFIED = 1;
    public static final int CHANGED = 2;

    public static final class ServiceRow {
        public long id;
        public String operatorName;
        public String mccMnc;
        public String name;
        public String entryCode;
        @Override public String toString() { return operatorName + " - " + name + " (" + entryCode + ")"; }
    }

    public static final class Observation {
        public enum Type { NEW, VERIFIED, UNCHANGED, CHANGED }
        public final Type type;
        public final String summary;
        Observation(Type type, String summary) { this.type = type; this.summary = summary; }
    }

    private static UssdDatabase instance;

    public static synchronized UssdDatabase get(Context c) {
        if (instance == null) instance = new UssdDatabase(c.getApplicationContext());
        return instance;
    }

    private UssdDatabase(Context c) {
        super(c, NAME, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE operators(id INTEGER PRIMARY KEY AUTOINCREMENT, mcc_mnc TEXT UNIQUE, name TEXT NOT NULL)");
        db.execSQL("CREATE TABLE services(id INTEGER PRIMARY KEY AUTOINCREMENT, operator_id INTEGER NOT NULL, "
                + "name TEXT NOT NULL, entry_code TEXT NOT NULL, code_verified INTEGER NOT NULL DEFAULT 0, "
                + "created_at INTEGER NOT NULL, UNIQUE(operator_id, entry_code))");
        db.execSQL("CREATE TABLE menu_nodes(id INTEGER PRIMARY KEY AUTOINCREMENT, service_id INTEGER NOT NULL, "
                + "parent_id INTEGER, sim_sub_id INTEGER, path TEXT NOT NULL, title TEXT, kind TEXT NOT NULL, "
                + "status INTEGER NOT NULL DEFAULT 0, version INTEGER NOT NULL DEFAULT 1, "
                + "discovered_at INTEGER NOT NULL, last_seen_at INTEGER NOT NULL, UNIQUE(service_id, path))");
        db.execSQL("CREATE TABLE menu_options(id INTEGER PRIMARY KEY AUTOINCREMENT, node_id INTEGER NOT NULL, "
                + "number INTEGER NOT NULL, label TEXT NOT NULL, sensitive INTEGER NOT NULL, navigation INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE raw_responses(id INTEGER PRIMARY KEY AUTOINCREMENT, node_id INTEGER, "
                + "service_id INTEGER, text TEXT, captured_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE menu_versions(id INTEGER PRIMARY KEY AUTOINCREMENT, node_id INTEGER NOT NULL, "
                + "snapshot TEXT, summary TEXT, changed_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE nav_history(id INTEGER PRIMARY KEY AUTOINCREMENT, service_id INTEGER, path TEXT, "
                + "status TEXT, message TEXT, at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE failed_attempts(id INTEGER PRIMARY KEY AUTOINCREMENT, service_id INTEGER, path TEXT, "
                + "code TEXT, failure TEXT, at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_options_node ON menu_options(node_id)");
        seed(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Migrations go here, one block per version step, e.g.:
        // if (oldVersion < 2) { db.execSQL("ALTER TABLE menu_nodes ADD COLUMN ..."); }
    }

    private void seed(SQLiteDatabase db) {
        ensureDefaults(db);
    }

    /** Adds any built-in operator/service that is missing. Safe to run on every open (nothing is duplicated). */
    private void ensureDefaults(SQLiteDatabase db) {
        for (UssdProvider p : UssdProviders.all()) {
            long opId = -1;
            Cursor c = db.rawQuery("SELECT id FROM operators WHERE mcc_mnc = ?", new String[]{p.mccMnc()});
            try {
                if (c.moveToFirst()) opId = c.getLong(0);
            } finally {
                c.close();
            }
            if (opId < 0) {
                ContentValues op = new ContentValues();
                op.put("mcc_mnc", p.mccMnc());
                op.put("name", p.displayName());
                opId = db.insert("operators", null, op);
            }
            if (opId < 0) continue;
            for (String[] svc : p.defaultServices()) {
                ContentValues s = new ContentValues();
                s.put("operator_id", opId);
                s.put("name", svc[0]);
                s.put("entry_code", svc[1]);
                s.put("created_at", System.currentTimeMillis());
                db.insertWithOnConflict("services", null, s, SQLiteDatabase.CONFLICT_IGNORE);
            }
        }
    }

    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        if (!db.isReadOnly()) {
            try {
                ensureDefaults(db);
            } catch (RuntimeException ignored) {
                // Defaults are a convenience; never fail opening the database over them.
            }
        }
    }

    // ------------------------------------------------------------ services

    public List<ServiceRow> listServices() {
        List<ServiceRow> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery("SELECT s.id, o.name, o.mcc_mnc, s.name, s.entry_code "
                + "FROM services s JOIN operators o ON o.id = s.operator_id ORDER BY o.id, s.id", null);
        try {
            while (c.moveToNext()) {
                ServiceRow r = new ServiceRow();
                r.id = c.getLong(0);
                r.operatorName = c.getString(1);
                r.mccMnc = c.getString(2);
                r.name = c.getString(3);
                r.entryCode = c.getString(4);
                out.add(r);
            }
        } finally {
            c.close();
        }
        return out;
    }

    /**
     * A service created from menus the user opened by hand: the dialled code isn't visible, so it gets a
     * placeholder code ("?n") until the user sets the real one. Reuses the same placeholder for the same title.
     */
    public synchronized long ensureAutoService(String mccMnc, String title) {
        SQLiteDatabase db = getWritableDatabase();
        String name = "Seen on phone: " + (title == null || title.trim().isEmpty() ? "menu" : title.trim());
        Cursor c = db.rawQuery("SELECT s.id FROM services s WHERE s.name = ? AND s.entry_code LIKE '?%'", new String[]{name});
        try {
            if (c.moveToFirst()) return c.getLong(0);
        } finally {
            c.close();
        }
        long opId = -1;
        Cursor o = db.rawQuery("SELECT id FROM operators WHERE mcc_mnc = ? UNION ALL SELECT id FROM operators", new String[]{mccMnc});
        try {
            if (o.moveToFirst()) opId = o.getLong(0);
        } finally {
            o.close();
        }
        if (opId < 0) return -1;
        int n = 1;
        Cursor k = db.rawQuery("SELECT COUNT(*) FROM services WHERE entry_code LIKE '?%'", null);
        try {
            if (k.moveToFirst()) n = k.getInt(0) + 1;
        } finally {
            k.close();
        }
        ContentValues s = new ContentValues();
        s.put("operator_id", opId);
        s.put("name", name);
        s.put("entry_code", "?" + n);
        s.put("created_at", System.currentTimeMillis());
        return db.insert("services", null, s);
    }

    public synchronized boolean setServiceCode(long serviceId, String code) {
        ContentValues v = new ContentValues();
        v.put("entry_code", code);
        try {
            return getWritableDatabase().update("services", v, "id = ?", new String[]{String.valueOf(serviceId)}) > 0;
        } catch (RuntimeException e) {
            return false; // code already used by another service of that operator
        }
    }

    public boolean addService(String mccMnc, String name, String entryCode) {
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.rawQuery("SELECT id FROM operators WHERE mcc_mnc = ?", new String[]{mccMnc});
        long opId = -1;
        try {
            if (c.moveToFirst()) opId = c.getLong(0);
        } finally {
            c.close();
        }
        if (opId < 0) return false;
        ContentValues s = new ContentValues();
        s.put("operator_id", opId);
        s.put("name", name);
        s.put("entry_code", entryCode);
        s.put("created_at", System.currentTimeMillis());
        return db.insertWithOnConflict("services", null, s, SQLiteDatabase.CONFLICT_IGNORE) > 0;
    }

    // ------------------------------------------------------------ observations

    private static String snapshotText(List<UssdOption> options) {
        StringBuilder sb = new StringBuilder();
        for (UssdOption o : options) sb.append(o.number).append(". ").append(o.label).append('\n');
        return sb.toString();
    }

    private long findNodeId(SQLiteDatabase db, long serviceId, String path) {
        Cursor c = db.rawQuery("SELECT id FROM menu_nodes WHERE service_id = ? AND path = ?",
                new String[]{String.valueOf(serviceId), path});
        try {
            return c.moveToFirst() ? c.getLong(0) : -1;
        } finally {
            c.close();
        }
    }

    private void replaceOptions(SQLiteDatabase db, long nodeId, List<UssdOption> options) {
        db.delete("menu_options", "node_id = ?", new String[]{String.valueOf(nodeId)});
        for (UssdOption o : options) {
            ContentValues v = new ContentValues();
            v.put("node_id", nodeId);
            v.put("number", o.number);
            v.put("label", o.label);
            v.put("sensitive", o.sensitive ? 1 : 0);
            v.put("navigation", o.navigation ? 1 : 0);
            db.insert("menu_options", null, v);
        }
    }

    private void storeRaw(SQLiteDatabase db, long nodeId, long serviceId, String raw) {
        if (raw == null || raw.isEmpty()) return;
        ContentValues r = new ContentValues();
        r.put("node_id", nodeId);
        r.put("service_id", serviceId);
        r.put("text", raw);
        r.put("captured_at", System.currentTimeMillis());
        db.insert("raw_responses", null, r);
    }

    /** Stores what the operator actually returned and reports how it differs from what we knew. */
    public synchronized Observation saveObservation(long serviceId, int simSubId, String path, UssdMenu menu) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        db.beginTransaction();
        try {
            long nodeId = findNodeId(db, serviceId, path);
            Observation result;
            if (nodeId < 0) {
                ContentValues v = new ContentValues();
                v.put("service_id", serviceId);
                long parent = path.isEmpty() ? -1 : findNodeId(db, serviceId, UssdNodeSnapshot.parentPath(path));
                if (parent >= 0) v.put("parent_id", parent);
                v.put("sim_sub_id", simSubId);
                v.put("path", path);
                v.put("title", menu.title);
                v.put("kind", menu.kind.name());
                v.put("status", UNVERIFIED);
                v.put("discovered_at", now);
                v.put("last_seen_at", now);
                nodeId = db.insert("menu_nodes", null, v);
                replaceOptions(db, nodeId, menu.options);
                result = new Observation(Observation.Type.NEW, menu.options.size() + " options");
            } else {
                UssdNodeSnapshot old = loadNode(db, nodeId);
                UssdChangeDetector.UssdChange diff = UssdChangeDetector.diff(old.options, menu.options);
                boolean kindChanged = old.kind != menu.kind;
                ContentValues v = new ContentValues();
                v.put("last_seen_at", now);
                if (diff.isEmpty() && !kindChanged) {
                    if (old.status == UNVERIFIED) {
                        v.put("status", VERIFIED);
                        result = new Observation(Observation.Type.VERIFIED, "seen twice, identical");
                    } else {
                        result = new Observation(Observation.Type.UNCHANGED, "no changes");
                    }
                } else {
                    ContentValues ver = new ContentValues();
                    ver.put("node_id", nodeId);
                    ver.put("snapshot", snapshotText(old.options));
                    String summary = kindChanged ? "screen type changed" : diff.summary();
                    ver.put("summary", summary);
                    ver.put("changed_at", now);
                    db.insert("menu_versions", null, ver);
                    v.put("kind", menu.kind.name());
                    v.put("title", menu.title);
                    v.put("status", CHANGED);
                    db.execSQL("UPDATE menu_nodes SET version = version + 1 WHERE id = ?", new Object[]{nodeId});
                    replaceOptions(db, nodeId, menu.options);
                    result = new Observation(Observation.Type.CHANGED, summary);
                }
                db.update("menu_nodes", v, "id = ?", new String[]{String.valueOf(nodeId)});
            }
            storeRaw(db, nodeId, serviceId, menu.raw);
            db.setTransactionSuccessful();
            return result;
        } finally {
            db.endTransaction();
        }
    }

    /** Marks a sensitive option we deliberately did not open. */
    public synchronized void saveManualNode(long serviceId, int simSubId, String path, String label) {
        SQLiteDatabase db = getWritableDatabase();
        if (findNodeId(db, serviceId, path) >= 0) return;
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("service_id", serviceId);
        long parent = findNodeId(db, serviceId, UssdNodeSnapshot.parentPath(path));
        if (parent >= 0) v.put("parent_id", parent);
        v.put("sim_sub_id", simSubId);
        v.put("path", path);
        v.put("title", label);
        v.put("kind", UssdMenu.Kind.MANUAL.name());
        v.put("status", UNVERIFIED);
        v.put("discovered_at", now);
        v.put("last_seen_at", now);
        db.insert("menu_nodes", null, v);
    }

    private UssdNodeSnapshot loadNode(SQLiteDatabase db, long nodeId) {
        Cursor c = db.rawQuery("SELECT id, path, title, kind, status, last_seen_at FROM menu_nodes WHERE id = ?",
                new String[]{String.valueOf(nodeId)});
        try {
            if (!c.moveToFirst()) return null;
            UssdNodeSnapshot n = fromCursor(c);
            fillOptions(db, n);
            return n;
        } finally {
            c.close();
        }
    }

    private UssdNodeSnapshot fromCursor(Cursor c) {
        UssdMenu.Kind kind;
        try {
            kind = UssdMenu.Kind.valueOf(c.getString(3));
        } catch (Exception e) {
            kind = UssdMenu.Kind.INFO;
        }
        return new UssdNodeSnapshot(c.getLong(0), c.getString(1), c.getString(2), kind, c.getInt(4), c.getLong(5));
    }

    private void fillOptions(SQLiteDatabase db, UssdNodeSnapshot n) {
        Cursor c = db.rawQuery("SELECT number, label, sensitive, navigation FROM menu_options WHERE node_id = ? ORDER BY number",
                new String[]{String.valueOf(n.id)});
        try {
            while (c.moveToNext()) {
                n.options.add(new UssdOption(c.getInt(0), c.getString(1), c.getInt(2) == 1, c.getInt(3) == 1));
            }
        } finally {
            c.close();
        }
    }

    public synchronized List<UssdNodeSnapshot> loadNodes(long serviceId) {
        SQLiteDatabase db = getReadableDatabase();
        List<UssdNodeSnapshot> out = new ArrayList<>();
        Cursor c = db.rawQuery("SELECT id, path, title, kind, status, last_seen_at FROM menu_nodes "
                + "WHERE service_id = ? ORDER BY length(path), path", new String[]{String.valueOf(serviceId)});
        try {
            while (c.moveToNext()) out.add(fromCursor(c));
        } finally {
            c.close();
        }
        for (UssdNodeSnapshot n : out) fillOptions(db, n);
        return out;
    }

    public static final class Match {
        public long serviceId;
        public String path;
        public double score;
    }

    /** Which stored menu does a live screen look like? Null if nothing is similar enough. */
    public synchronized Match findBestNode(UssdMenu live) {
        return findBestNode(live, 0.6);
    }

    /** Same, with a custom minimum similarity (0.8 = "this IS that stored menu"). */
    public synchronized Match findBestNode(UssdMenu live, double minScore) {
        Match best = null;
        for (ServiceRow s : listServices()) {
            for (UssdNodeSnapshot n : loadNodes(s.id)) {
                if (n.kind != UssdMenu.Kind.MENU) continue;
                double score = UssdChangeDetector.similarity(n.options, live.options);
                if (score >= minScore && (best == null || score > best.score)) {
                    best = new Match();
                    best.serviceId = s.id;
                    best.path = n.path;
                    best.score = score;
                }
            }
        }
        return best;
    }

    // ------------------------------------------------------------ history / housekeeping

    public synchronized void logNav(long serviceId, String path, String status, String message) {
        ContentValues v = new ContentValues();
        v.put("service_id", serviceId);
        v.put("path", path);
        v.put("status", status);
        v.put("message", message);
        v.put("at", System.currentTimeMillis());
        getWritableDatabase().insert("nav_history", null, v);
    }

    public synchronized void logFailure(long serviceId, String path, String code, String failure) {
        ContentValues v = new ContentValues();
        v.put("service_id", serviceId);
        v.put("path", path);
        v.put("code", code);
        v.put("failure", failure);
        v.put("at", System.currentTimeMillis());
        getWritableDatabase().insert("failed_attempts", null, v);
    }

    public synchronized void saveUnmatchedRaw(String raw) {
        ContentValues r = new ContentValues();
        r.put("text", raw);
        r.put("captured_at", System.currentTimeMillis());
        getWritableDatabase().insert("raw_responses", null, r);
    }

    public List<String> recentHistory(int limit) {
        List<String> out = new ArrayList<>();
        SimpleDateFormat f = new SimpleDateFormat("d MMM HH:mm", Locale.getDefault());
        Cursor c = getReadableDatabase().rawQuery("SELECT at, status, path, message FROM nav_history ORDER BY id DESC LIMIT ?",
                new String[]{String.valueOf(limit)});
        try {
            while (c.moveToNext()) {
                out.add(f.format(new Date(c.getLong(0))) + "  " + c.getString(1)
                        + (c.getString(2) == null || c.getString(2).isEmpty() ? "" : "  [" + c.getString(2) + "]")
                        + "  " + c.getString(3));
            }
        } finally {
            c.close();
        }
        return out;
    }

    public long lastDiscovery(long serviceId) {
        Cursor c = getReadableDatabase().rawQuery("SELECT MAX(last_seen_at) FROM menu_nodes WHERE service_id = ?",
                new String[]{String.valueOf(serviceId)});
        try {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } finally {
            c.close();
        }
    }

    /** Removes everything learned and all history; keeps operators and the services list. */
    public synchronized void clearLearned() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("menu_options", null, null);
            db.delete("menu_versions", null, null);
            db.delete("raw_responses", null, null);
            db.delete("menu_nodes", null, null);
            db.delete("nav_history", null, null);
            db.delete("failed_attempts", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
