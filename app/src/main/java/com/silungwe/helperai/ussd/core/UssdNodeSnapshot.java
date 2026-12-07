package com.silungwe.helperai.ussd.core;

import java.util.ArrayList;
import java.util.List;

/** A stored menu node. path is "" for the root, "6" for option 6 of the root, "6/1" for its option 1. */
public final class UssdNodeSnapshot {
    public final long id;
    public final String path;
    public final String title;
    public final UssdMenu.Kind kind;
    public final int status; // 0 unverified, 1 verified, 2 changed since last verification
    public final long lastSeen;
    public final List<UssdOption> options = new ArrayList<>();

    public UssdNodeSnapshot(long id, String path, String title, UssdMenu.Kind kind, int status, long lastSeen) {
        this.id = id;
        this.path = path;
        this.title = title;
        this.kind = kind;
        this.status = status;
        this.lastSeen = lastSeen;
    }

    public static String childPath(String parentPath, int number) {
        return parentPath.isEmpty() ? String.valueOf(number) : parentPath + "/" + number;
    }

    public static String parentPath(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }
}
