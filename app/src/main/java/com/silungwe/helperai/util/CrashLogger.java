package com.silungwe.helperai.util;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Remembers the last crash (or a handled error) in a private file so the app can show it on the next
 * launch. API keys and bearer tokens are masked before anything is written.
 */
public final class CrashLogger {
    private static final String FILE = "last_crash.txt";
    private static final int MAX_CHARS = 1800;

    private CrashLogger() {}

    public static void install(Context context) {
        final Context app = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                record(app, "crash on thread " + thread.getName(), error);
                if (previous != null) previous.uncaughtException(thread, error);
            }
        });
    }

    public static void record(Context context, String where, Throwable error) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + " " + where);
            error.printStackTrace(pw);
            pw.flush();
            String text = mask(sw.toString());
            if (text.length() > MAX_CHARS) text = text.substring(0, MAX_CHARS) + "...";
            File f = new File(context.getApplicationContext().getFilesDir(), FILE);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
            // never fail while reporting a failure
        }
    }

    /** Returns the saved report once, then deletes it. Null when there is none. */
    public static String take(Context context) {
        try {
            File f = new File(context.getApplicationContext().getFilesDir(), FILE);
            if (!f.exists()) return null;
            byte[] data = new byte[(int) Math.min(f.length(), 4000)];
            try (FileInputStream in = new FileInputStream(f)) {
                int n = in.read(data);
                f.delete();
                return n <= 0 ? null : new String(data, 0, n, StandardCharsets.UTF_8);
            }
        } catch (Throwable e) {
            return null;
        }
    }

    static String mask(String s) {
        return s.replaceAll("(?i)bearer\\s+\\S+", "Bearer [hidden]")
                .replaceAll("(gsk_|sk-|AIza|xai-)[A-Za-z0-9_\\-]{6,}", "[key hidden]");
    }
}
