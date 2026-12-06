package com.silungwe.helperai.momo;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Bookkeeping for one USSD run: whether automation is armed, whether it has been halted for the PIN,
 * a watchdog timer, and a short log of screens (for diagnosing menu changes). Main thread only.
 */
public final class UssdSessionManager {
    private static final int LOG_LIMIT = 12;
    public static final int MAX_STEPS = 14;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Deque<String> screens = new ArrayDeque<String>();
    private final Set<String> ignoredPackages = new LinkedHashSet<String>();
    private Runnable watchdog;
    private boolean active;
    private boolean halted;
    private int steps;

    public boolean isActive() { return active; }
    public boolean isHalted() { return halted; }

    public void begin() {
        end();
        active = true;
        halted = false;
        steps = 0;
        screens.clear();
        ignoredPackages.clear();
    }

    /** From here on the automation must not read or touch the dialog. */
    public void halt() {
        halted = true;
    }

    public void end() {
        active = false;
        halted = false;
        cancelTimer();
    }

    /** Counts a handled screen; false once the step budget is spent (prevents loops). */
    public boolean nextStep() {
        return ++steps <= MAX_STEPS;
    }

    public void startTimer(long ms, Runnable onTimeout) {
        cancelTimer();
        watchdog = onTimeout;
        handler.postDelayed(onTimeout, ms);
    }

    public void cancelTimer() {
        if (watchdog != null) handler.removeCallbacks(watchdog);
        watchdog = null;
    }

    public void logScreen(UssdScreen s) {
        String line = "[" + s.kind + "] " + s.text.replaceAll("\\s+", " ");
        if (line.length() > 300) line = line.substring(0, 300) + "...";
        screens.addLast(line);
        while (screens.size() > LOG_LIMIT) screens.removeFirst();
    }

    public void noteIgnoredPackage(String pkg) {
        if (ignoredPackages.size() < 10) ignoredPackages.add(pkg);
    }

    public String dump() {
        StringBuilder sb = new StringBuilder("USSD log (newest last):\n");
        if (screens.isEmpty()) sb.append("(no screens read yet)\n");
        for (String s : screens) sb.append("- ").append(s).append('\n');
        if (!ignoredPackages.isEmpty()) {
            sb.append("Windows ignored from: ").append(ignoredPackages).append('\n');
        }
        return sb.toString().trim();
    }
}
