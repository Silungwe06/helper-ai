package com.silungwe.helperai.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.BatteryManager;
import android.text.format.DateFormat;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Handles requests that can be answered on the device without an AI backend.
 * Returns null when the input is not a recognised local command.
 */
public class CommandProcessor {

    private final Context context;

    public CommandProcessor(Context context) {
        this.context = context.getApplicationContext();
    }

    public AssistantResponse tryHandle(String input) {
        String q = normalize(input);
        if (q.isEmpty()) return null;

        if (isOneOf(q, "hello", "hi", "hey", "hi there", "hello there", "hey there", "good morning",
                "good afternoon", "good evening")) {
            return AssistantResponse.reply("Hello! How can I help you?");
        }
        if (isOneOf(q, "who are you", "what is your name", "whats your name", "what are you", "your name")) {
            return AssistantResponse.reply("I'm Helper AI, your personal assistant.");
        }
        if (isOneOf(q, "help", "help me", "what can you do", "what can you help with", "commands")) {
            return AssistantResponse.reply("I can tell you the time and date, check your battery, "
                    + "open apps on your phone, and answer questions once you add an AI key in Settings. "
                    + "Try saying: open Settings.");
        }
        if (isOneOf(q, "clear conversation", "clear chat", "clear the chat", "clear the conversation",
                "new chat", "new conversation", "start over", "reset conversation")) {
            return AssistantResponse.clear("Conversation cleared.");
        }
        if (q.equals("time") || q.contains("what time") || q.contains("current time")
                || q.contains("the time")) {
            String time = DateFormat.getTimeFormat(context).format(new Date());
            return AssistantResponse.reply("It's " + time + ".");
        }
        if (q.equals("date") || q.contains("what day") || q.contains("the date")
                || q.contains("todays date") || q.contains("today's date")) {
            String date = new SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(new Date());
            return AssistantResponse.reply("Today is " + date + ".");
        }
        AssistantResponse ussd = com.silungwe.helperai.ussd.UssdVoiceHandler.tryHandle(context, q);
        if (ussd != null) return ussd;
        if (q.contains("battery")) {
            return batteryResponse();
        }
        if (q.startsWith("open ") || q.startsWith("launch ")) {
            return openApp(q.substring(q.indexOf(' ') + 1));
        }
        return null;
    }

    private AssistantResponse batteryResponse() {
        Intent status = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (status == null) return AssistantResponse.reply("I couldn't read the battery level.");
        int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int plug = status.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        if (level < 0 || scale <= 0) return AssistantResponse.reply("I couldn't read the battery level.");
        int percent = Math.round(level * 100f / scale);
        boolean charging = plug == BatteryManager.BATTERY_STATUS_CHARGING
                || plug == BatteryManager.BATTERY_STATUS_FULL;
        return AssistantResponse.reply("Your battery is at " + percent + " percent"
                + (charging ? " and charging." : "."));
    }

    private AssistantResponse openApp(String rawName) {
        String name = rawName.replaceAll("^(the|my)\\s+", "").replaceAll("\\s+app$", "").trim();
        if (name.isEmpty()) return AssistantResponse.reply("Which app should I open?");

        PackageManager pm = context.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);

        ResolveInfo exact = null, prefix = null, contains = null;
        for (ResolveInfo info : apps) {
            String label = normalize(String.valueOf(info.loadLabel(pm)));
            if (label.equals(name)) { exact = info; break; }
            if (prefix == null && label.startsWith(name)) prefix = info;
            if (contains == null && label.contains(name)) contains = info;
        }
        ResolveInfo match = exact != null ? exact : (prefix != null ? prefix : contains);

        if (match != null) {
            Intent launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                return AssistantResponse.launch("Opening " + match.loadLabel(pm) + ".", launch);
            }
        }
        // A long phrase starting with "open" is probably a question for the AI, not an app name.
        if (name.split("\\s+").length > 3) return null;
        return AssistantResponse.reply("I couldn't find an app called " + name + " on this phone.");
    }

    private static boolean isOneOf(String q, String... options) {
        for (String o : options) if (q.equals(o)) return true;
        return false;
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.getDefault()).replaceAll("[?.!,]", "").replaceAll("\\s+", " ").trim();
    }
}
