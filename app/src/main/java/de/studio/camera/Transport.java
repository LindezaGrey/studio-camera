package de.studio.camera;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;

// Single-program MPEG-TS. One access unit per PES, with a common monotonic clock.
final class Transport {
    private static final int VIDEO = 256, AUDIO = 257;
    private final int[] continuity = new int[4097];
    private final Set<Client> clients = new HashSet<>();
    private boolean closed, keyRequested;
    private final Recordings recordings;

    Transport(Recordings recordings) { this.recordings = recordings; }

    synchronized void record(String size) {
        if (closed || recordings.busy()) return;
        recordings.start(size);
        keyRequested = true;
    }
    private long lastKeyRequestUs;
    private final long epoch = System.nanoTime();
    long nowUs() { return (System.nanoTime() - epoch) / 1000 + 1_000_000; }

    record Chunk(byte[] data, long queuedUs) {}
    static final class Client {
        final ArrayBlockingQueue<Chunk> packets = new ArrayBlockingQueue<>(48);
        boolean waiting = true;
        void end() { packets.clear(); packets.offer(new Chunk(new byte[0],0)); }
    }
    synchronized Client join() {
        Client client = new Client();
        if (closed) client.end();
        else {
            clients.add(client);
            keyRequested = true;
        }
        return client;
    }
    // Coalesce requests so a slow viewer cannot force every frame to be an IDR.
    synchronized boolean takeKeyRequest() {
        if (!keyRequested || (clients.isEmpty() && !recordings.busy())) return false;
        long now = nowUs();
        if (now - lastKeyRequestUs < 250_000) return false;
        lastKeyRequestUs = now;
        keyRequested = false;
        return true;
    }
    synchronized void leave(Client client) { clients.remove(client); }
    synchronized void close() {
        closed = true;
        for (Client client : clients) client.end();
        clients.clear();
    }

    private void table(ByteArrayOutputStream out, int pid, int... section) {
        byte[] packet = new byte[188];
        Arrays.fill(packet, (byte)0xff);
        packet[0] = 0x47;
        packet[1] = (byte)(0x40 | pid >> 8);
        packet[2] = (byte)pid;
        packet[3] = (byte)(0x10 | (continuity[pid]++ & 15));
        packet[4] = 0;
        int i = 5, crc = -1;
        for (int v : section) {
            packet[i++] = (byte)v;
            crc ^= v << 24;
            for (int bit = 0; bit < 8; bit++)
                crc = (crc << 1) ^ (crc < 0 ? 0x04c11db7 : 0);
        }
        for (int shift = 24; shift >= 0; shift -= 8) packet[i++] = (byte)(crc >>> shift);
        out.write(packet, 0, packet.length);
    }

    synchronized void send(boolean video, boolean key, long timeUs, byte[] payload) {
        if (closed || (clients.isEmpty() && !recordings.busy())) return;
        int pid = video ? VIDEO : AUDIO;
        long pts = timeUs * 9 / 100;
        ByteArrayOutputStream out = new ByteArrayOutputStream(payload.length + 1024);
        if (key) {
            table(out, 0, 0,0xb0,13, 0,1,0xc1,0,0, 0,1,0xf0,0);
            table(out, 4096, 2,0xb0,23, 0,1,0xc1,0,0, 0xe1,0,0xf0,0,
                    0x1b,0xe1,0,0xf0,0, 0x0f,0xe1,1,0xf0,0);
        }
        int size = video ? 0 : payload.length + 8;
        byte[] header = {0,0,1,(byte)(video ? 0xe0 : 0xc0),(byte)(size >> 8),(byte)size,
                (byte)0x80,(byte)0x80,5,(byte)(0x21 | (pts >> 29 & 14)),(byte)(pts >> 22),
                (byte)(1 | (pts >> 14 & 254)),(byte)(pts >> 7),(byte)(1 | pts << 1)};
        int offset = 0;
        boolean first = true;
        while (offset < payload.length) {
            boolean pcr = first && video;
            int extra = first ? header.length : 0;
            int length = Math.min(184 - extra - (pcr ? 8 : 0), payload.length - offset);
            int pad = 184 - extra - length;
            out.write(0x47);
            out.write((first ? 64 : 0) | pid >> 8);
            out.write(pid);
            out.write((pad > 0 ? 0x30 : 0x10) | (continuity[pid]++ & 15));
            if (pad > 0) out.write(pad - 1);
            if (pad > 1) out.write(pcr ? (key ? 0x50 : 0x10) : 0);
            if (pcr) {
                long clock = pts - 9000;
                for (int shift = 25; shift >= 1; shift -= 8) out.write((int)(clock >> shift));
                out.write((int)(clock << 7) | 0x7e);
                out.write(0);
            }
            for (int i = pcr ? 8 : 2; i < pad; i++) out.write(0xff);
            if (first) out.write(header, 0, header.length);
            out.write(payload, offset, length);
            first = false;
            offset += length;
        }
        Chunk chunk = new Chunk(out.toByteArray(), nowUs());
        recordings.offer(chunk.data(), key);
        if (key) keyRequested = false;
        for (Client client : clients) {
            // Drop only this client's backlog. Resume with complete video and audio.
            Chunk oldest = client.packets.peek();
            if (oldest != null && (chunk.queuedUs() - oldest.queuedUs() > 250_000
                    || client.packets.remainingCapacity() == 0)) {
                client.packets.clear();
                client.waiting = true;
                if (!key) keyRequested = true;
            }
            if (key) client.waiting = false;
            if (!client.waiting) client.packets.offer(chunk);
        }
    }
}
