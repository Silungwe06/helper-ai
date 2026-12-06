package com.silungwe.helperai.conversation;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Saves the recent conversation in the app's private storage so it survives restarts.
 * Errors, hidden (PIN-looking) text and sensitive replies such as a wallet balance are never saved.
 */
public final class ConversationStore {
    private static final int MAX_SAVED = 40;

    private final File file;

    public ConversationStore(Context context) {
        file = new File(context.getApplicationContext().getFilesDir(), "conversation.json");
    }

    public void save(List<Message> messages) {
        List<Message> keep = new ArrayList<>();
        for (int i = messages.size() - 1; i >= 0 && keep.size() < MAX_SAVED; i--) {
            Message m = messages.get(i);
            String text = m.getText() == null ? "" : m.getText().trim();
            if (m.getRole() == Message.Role.ERROR || m.isSensitive() || text.isEmpty()
                    || text.startsWith("[hidden")) continue;
            keep.add(m);
        }
        Collections.reverse(keep);
        try {
            JSONArray arr = new JSONArray();
            for (Message m : keep) {
                JSONObject o = new JSONObject();
                o.put("role", m.getRole().name());
                o.put("text", m.getText());
                o.put("label", m.getModelLabel());
                arr.put(o);
            }
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(file)) {
                file.delete();
                tmp.renameTo(file);
            }
        } catch (Exception ignored) {
            // Memory is best effort: never crash the app because saving failed.
        }
    }

    public List<Message> load() {
        List<Message> out = new ArrayList<>();
        if (!file.exists()) return out;
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) != -1) buf.write(chunk, 0, n);
            JSONArray arr = new JSONArray(new String(buf.toByteArray(), StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Message.Role role;
                try {
                    role = Message.Role.valueOf(o.optString("role"));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (role == Message.Role.ERROR) continue;
                String text = o.optString("text", "");
                if (text.trim().isEmpty()) continue;
                Message m = new Message(role, text);
                m.setModelLabel(o.optString("label", ""));
                out.add(m);
            }
        } catch (IOException | org.json.JSONException e) {
            out.clear();
        }
        return out;
    }

    public void clear() {
        file.delete();
    }
}
