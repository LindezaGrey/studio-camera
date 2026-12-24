package de.studio.camera;

import android.content.Context;
import android.os.SystemClock;
import org.json.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;

// Network clients may skip late packets. The recorder has its own bounded queue
// and always starts at a keyframe with the transport tables and AVC headers.
final class Recordings {
    static final long RESERVE = 128L * 1024 * 1024;
    private static final byte[] END = new byte[0];
    private final File directory;
    private final Runnable changed;
    private volatile Take current;
    private volatile String error = "";
    private JSONArray library;

    Recordings(Context context, Runnable changed) {
        directory = new File(context.getNoBackupFilesDir(), "recordings");
        this.changed = changed;
    }

    private final class Take extends Thread {
        final File file;
        final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(512);
        final AtomicLong queued = new AtomicLong();
        final long requested = SystemClock.elapsedRealtime();
        volatile long first, bytes;
        volatile boolean stopping;

        Take(File file) {
            super("StudioRecorder");
            this.file = file;
        }

        synchronized void offer(byte[] data, boolean key) {
            if (stopping || (first == 0 && !key)) return;
            if (first == 0) first = SystemClock.elapsedRealtime();
            if (queue.remainingCapacity() <= 1 || queued.addAndGet(data.length) > 16L*1024*1024) {
                finish("Speicher zu langsam. Die Aufnahme wurde vorzeitig beendet.");
                return;
            }
            queue.add(data);
        }

        synchronized void finish(String reason) {
            if (stopping) return;
            stopping = true;
            if (reason != null) error = reason;
            queue.add(END);
        }

        @Override public void run() {
            try (FileOutputStream stream = new FileOutputStream(file);
                 BufferedOutputStream out = new BufferedOutputStream(stream, 128*1024)) {
                long check = 0;
                for (;;) {
                    byte[] data = queue.take();
                    if (data == END) break;
                    queued.addAndGet(-data.length);
                    out.write(data);
                    bytes += data.length;
                    if (bytes >= check) {
                        check = bytes + 1024*1024;
                        if (free() <= RESERVE) finish("Wenig Speicher. Die Aufnahme wurde beendet.");
                    }
                }
                out.flush();
                stream.getFD().sync();
            } catch (IOException | InterruptedException e) {
                error = "Schreibfehler. Prüfe Speicherplatz und Aufnahme.";
            } finally {
                synchronized (Recordings.this) {
                    if (file.length() == 0) {
                        file.delete();
                        if (error.isEmpty()) error = "Keine Videodaten empfangen. Starte die Aufnahme erneut.";
                    }
                    library = null;
                    current = null;
                }
                changed.run();
            }
        }
    }

    boolean busy() { return current != null; }
    boolean stopping() { Take t = current; return t != null && t.stopping; }
    String error() { return error; }
    private long free() { return directory.getParentFile().getUsableSpace(); }
    long elapsed() {
        Take t = current;
        return t == null || t.first == 0 ? 0 : SystemClock.elapsedRealtime() - t.first;
    }

    synchronized void start(String size) {
        if (busy()) return;
        error = "";
        if (!directory.isDirectory() && !directory.mkdirs()) error = "Speicher nicht verfügbar.";
        else if (free() <= RESERVE) error = "Gib Speicherplatz auf dem Smartphone frei.";
        else {
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
            String name = "Studio-"+stamp+"-"+size+"-"+UUID.randomUUID().toString().substring(0,8)+".ts";
            current = new Take(new File(directory,name));
            current.start();
        }
        changed.run();
    }

    void offer(byte[] packet, boolean key) {
        Take t = current;
        if (t != null) t.offer(packet,key);
    }

    void stop(String reason) {
        Take t = current;
        if (t != null) t.finish(reason);
    }

    void check() {
        Take t = current;
        if (t != null && t.first == 0 && SystemClock.elapsedRealtime()-t.requested > 10000)
            t.finish("Kein Startbild empfangen. Prüfe die Kamera.");
    }

    void close() {
        Take t = current;
        if (t == null) return;
        t.finish(null);
        try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static boolean valid(String name) {
        return name != null && name.matches("Studio-[0-9]{8}-[0-9]{6}-[0-9]+x[0-9]+-[a-f0-9]{8}\\.ts");
    }

    synchronized File completed(String name) {
        if (!valid(name)) return null;
        File file = new File(directory,name);
        return (current == null || !current.file.equals(file)) && file.isFile() ? file : null;
    }

    synchronized boolean delete(String name) {
        File file = completed(name);
        if (file == null || !file.delete()) return false;
        library = null;
        return true;
    }

    synchronized JSONObject state() throws JSONException {
        if (library == null) {
            library = new JSONArray();
            File[] files = directory.listFiles();
            if (files != null) {
                Arrays.sort(files, Comparator.comparing(File::getName).reversed());
                for (File file : files) {
                    if (completed(file.getName()) == null || file.length() == 0) continue;
                    library.put(new JSONObject().put("name",file.getName()).put("bytes",file.length()));
                }
            }
        }
        Take t = current;
        return new JSONObject().put("files",library).put("free",free()).put("reserve",RESERVE)
                .put("active",t != null).put("stopping",stopping()).put("elapsed",elapsed())
                .put("bytes",t == null ? 0 : t.bytes).put("error",error);
    }
}
