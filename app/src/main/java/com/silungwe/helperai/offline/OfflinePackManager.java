package com.silungwe.helperai.offline;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.silungwe.helperai.util.NetworkUtils;
import com.silungwe.helperai.voice.VoskRecognitionEngine;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Downloads (resumable) or imports (file picker / sideload) the Vosk model pack and installs it to
 * app-private storage. One operation at a time; state is readable from any screen.
 */
public class OfflinePackManager {

    public enum Phase { IDLE, DOWNLOADING, INSTALLING, ERROR }

    public interface Listener {
        void onChanged();
    }

    public static final String MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip";
    /** Hex SHA-256 of the model zip. Empty = not verified (the computed hash is shown after install). */
    public static final String MODEL_SHA256 = "";
    public static final long APPROX_BYTES = 40L * 1024 * 1024;
    private static final long MAX_UNZIPPED_BYTES = 800L * 1024 * 1024;

    private static OfflinePackManager instance;

    public static synchronized OfflinePackManager get(Context context) {
        if (instance == null) instance = new OfflinePackManager(context.getApplicationContext());
        return instance;
    }

    public static File modelDir(Context context) {
        return new File(context.getFilesDir(), "vosk-model");
    }

    public static boolean isInstalled(Context context) {
        return new File(modelDir(context), "am/final.mdl").exists();
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Phase phase = Phase.IDLE;
    private volatile long done;
    private volatile long total;
    private volatile String message = "";
    private volatile boolean cancel;
    private volatile Listener listener;

    private OfflinePackManager(Context app) {
        this.app = app;
    }

    public void setListener(Listener l) { listener = l; }
    public Phase getPhase() { return phase; }
    public long getDone() { return done; }
    public long getTotal() { return total; }
    public String getMessage() { return message; }
    public boolean isBusy() { return phase == Phase.DOWNLOADING || phase == Phase.INSTALLING; }
    public boolean isInstalled() { return isInstalled(app); }

    public long partialBytes() {
        File p = partFile();
        return p.exists() ? p.length() : 0;
    }

    // ------------------------------------------------------------------ actions

    public void startDownload() {
        if (isBusy()) return;
        if (!NetworkUtils.isOnline(app)) {
            fail("No internet connection. Connect, or use \"Import from file\" to sideload the pack.");
            return;
        }
        launch(new Runnable() {
            @Override
            public void run() {
                download();
            }
        });
    }

    public void startImport(final Uri uri) {
        if (isBusy()) return;
        launch(new Runnable() {
            @Override
            public void run() {
                importFrom(uri);
            }
        });
    }

    /** Stops a running download; the partial file is kept so it can be resumed. */
    public void cancel() {
        cancel = true;
    }

    public void delete() {
        if (isBusy()) return;
        VoskRecognitionEngine.unloadModel();
        deleteRecursive(modelDir(app));
        deleteRecursive(partFile());
        deleteRecursive(tmpDir());
        deleteRecursive(importFile());
        phase = Phase.IDLE;
        message = "Offline pack removed.";
        changed();
    }

    // ------------------------------------------------------------------ internals

    private File partFile() { return new File(app.getFilesDir(), "vosk-model.zip.part"); }
    private File tmpDir() { return new File(app.getFilesDir(), "vosk-model.tmp"); }
    private File importFile() { return new File(app.getCacheDir(), "vosk-import.zip"); }

    private void launch(final Runnable job) {
        cancel = false;
        done = 0;
        total = 0;
        phase = Phase.DOWNLOADING;
        message = "Starting…";
        changed();
        new Thread(new Runnable() {
            @Override
            public void run() {
                job.run();
            }
        }, "pack-worker").start();
    }

    private void changed() {
        main.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onChanged();
            }
        });
    }

    private void fail(String msg) {
        phase = Phase.ERROR;
        message = msg;
        changed();
    }

    private void download() {
        File part = partFile();
        HttpURLConnection c = null;
        try {
            long have = part.exists() ? part.length() : 0;
            message = "Connecting…";
            changed();
            c = (HttpURLConnection) new URL(MODEL_URL).openConnection();
            c.setConnectTimeout(20000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(true);
            if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
            int code = c.getResponseCode();

            boolean needBody = true;
            boolean append = false;
            if (code == 416 && have > 0) {
                needBody = false; // already complete
                total = have;
                done = have;
            } else if (code == 206) {
                append = true;
                total = have + c.getContentLengthLong();
                done = have;
            } else if (code == 200) {
                have = 0;
                total = c.getContentLengthLong();
                done = 0;
            } else {
                throw new IOException("Server returned HTTP " + code);
            }

            if (needBody) {
                long need = Math.max(total - have, 0) + 150L * 1024 * 1024;
                if (app.getFilesDir().getUsableSpace() < need) {
                    fail("Not enough free storage. About " + mb(need) + " needed.");
                    return;
                }
                message = "Downloading…";
                changed();
                InputStream in = c.getInputStream();
                OutputStream out = new FileOutputStream(part, append);
                try {
                    byte[] buf = new byte[32 * 1024];
                    long lastNotify = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cancel) break;
                        out.write(buf, 0, n);
                        done += n;
                        long now = SystemClock.elapsedRealtime();
                        if (now - lastNotify > 300) {
                            lastNotify = now;
                            changed();
                        }
                    }
                } finally {
                    out.close();
                    in.close();
                }
                if (cancel) {
                    phase = Phase.IDLE;
                    message = "Paused at " + mb(part.length()) + ". Tap Download to resume.";
                    changed();
                    return;
                }
                if (total > 0 && part.length() < total) {
                    throw new IOException("Connection closed early");
                }
            }

            try {
                installZip(part);
            } catch (PackException e) {
                deleteRecursive(part);
                fail(e.getMessage());
                return;
            }
            deleteRecursive(part);
            phase = Phase.IDLE;
            changed();
        } catch (IOException e) {
            fail("Download interrupted (" + e.getMessage() + "). Tap Download to resume.");
        } catch (Throwable t) {
            fail("Unexpected error: " + t);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void importFrom(Uri uri) {
        File copy = importFile();
        try {
            message = "Copying file…";
            changed();
            InputStream in = app.getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("Can't open that file");
            OutputStream out = new FileOutputStream(copy);
            try {
                byte[] buf = new byte[32 * 1024];
                long lastNotify = 0;
                int n;
                done = 0;
                total = 0;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastNotify > 300) {
                        lastNotify = now;
                        changed();
                    }
                }
            } finally {
                out.close();
                in.close();
            }
            installZip(copy);
            phase = Phase.IDLE;
            changed();
        } catch (PackException e) {
            fail(e.getMessage());
        } catch (Throwable t) {
            fail("Import failed: " + t.getMessage());
        } finally {
            deleteRecursive(copy);
        }
    }

    private static class PackException extends IOException {
        PackException(String m) { super(m); }
    }

    private void installZip(File zip) throws IOException {
        phase = Phase.INSTALLING;
        done = 0;
        total = 0;
        message = "Checking file…";
        changed();

        String hash = sha256(zip);
        if (!MODEL_SHA256.isEmpty() && !hash.equalsIgnoreCase(MODEL_SHA256)) {
            throw new PackException("Checksum mismatch: the file is corrupt or not the expected model.");
        }

        message = "Unpacking…";
        changed();
        File tmp = tmpDir();
        deleteRecursive(tmp);
        try {
            unzipSafely(zip, tmp);
        } catch (IOException e) {
            deleteRecursive(tmp);
            if (e instanceof PackException) throw e;
            throw new PackException("Not a valid zip file (" + e.getMessage() + ")");
        }
        if (!new File(tmp, "am/final.mdl").exists()) {
            deleteRecursive(tmp);
            throw new PackException("That file is not a Vosk model (am/final.mdl missing).");
        }
        VoskRecognitionEngine.unloadModel();
        File dest = modelDir(app);
        deleteRecursive(dest);
        if (!tmp.renameTo(dest)) {
            deleteRecursive(tmp);
            throw new PackException("Couldn't move the model into place.");
        }
        message = "Installed. SHA-256 " + hash.substring(0, 12) + "…";
        VoskRecognitionEngine.preload(app);
    }

    private void unzipSafely(File zip, File dest) throws IOException {
        ZipFile zf = new ZipFile(zip);
        try {
            // Find a single shared top-level folder to strip (e.g. vosk-model-small-en-us-0.15/).
            String prefix = null;
            boolean shared = true;
            int count = 0;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String name = en.nextElement().getName().replace('\\', '/');
                if (name.isEmpty()) continue;
                count++;
                int slash = name.indexOf('/');
                if (slash < 0) {
                    shared = false;
                    break;
                }
                String first = name.substring(0, slash + 1);
                if (prefix == null) prefix = first;
                else if (!prefix.equals(first)) {
                    shared = false;
                    break;
                }
            }
            if (count == 0) throw new PackException("The zip file is empty.");
            if (!shared || prefix == null) prefix = "";

            if (!dest.mkdirs() && !dest.isDirectory()) throw new IOException("Can't create folder");
            String root = dest.getCanonicalPath() + File.separator;
            total = count;
            done = 0;
            long written = 0;
            byte[] buf = new byte[32 * 1024];
            en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName().replace('\\', '/');
                if (name.isEmpty() || name.equals(prefix)) continue;
                if (!prefix.isEmpty() && name.startsWith(prefix)) name = name.substring(prefix.length());
                if (name.isEmpty()) continue;
                File out = new File(dest, name);
                String canonical = out.getCanonicalPath();
                if (!canonical.startsWith(root)) {
                    throw new PackException("Unsafe path in zip (blocked).");
                }
                if (e.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    InputStream in = zf.getInputStream(e);
                    OutputStream os = new FileOutputStream(out);
                    try {
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            written += n;
                            if (written > MAX_UNZIPPED_BYTES) throw new PackException("Zip is too large to be the expected model.");
                            os.write(buf, 0, n);
                        }
                    } finally {
                        os.close();
                        in.close();
                    }
                }
                done++;
            }
        } finally {
            zf.close();
        }
    }

    private static String sha256(File f) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            InputStream in = new FileInputStream(f);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            } finally {
                in.close();
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        f.delete();
    }

    public static String mb(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }
}
