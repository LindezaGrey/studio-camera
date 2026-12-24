package de.studio.camera;

import android.media.*;
import android.os.Build;
import android.os.Process;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.locks.LockSupport;

final class Sound extends Thread {
    private final Transport mux;
    private final AudioManager manager;
    volatile int selected, direction;
    volatile String warning = "";
    volatile double level;
    volatile boolean stopped;
    private AudioRecord record;
    private static final int RATE = 48000;

    Sound(Transport mux, AudioManager manager, int selected) {
        super("StudioAudio");
        this.mux = mux;
        this.manager = manager;
        this.selected = selected;
    }

    private void route(int id, int preferredDirection) {
        releaseInput();
        warning = "";
        if (id < 0) return;
        try {
            AudioDeviceInfo device = null;
            for (AudioDeviceInfo d : manager.getDevices(AudioManager.GET_DEVICES_INPUTS))
                if (d.getId() == id) device = d;
            if (id > 0 && device == null) throw new IllegalStateException();
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            record = new AudioRecord(MediaRecorder.AudioSource.CAMCORDER, RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min*2, 8192));
            if (device != null && !record.setPreferredDevice(device)) throw new IllegalStateException();
            if (Build.VERSION.SDK_INT >= 29 && preferredDirection != 0
                    && !record.setPreferredMicrophoneDirection(preferredDirection))
                warning = "Android unterstützt diese Richtung für den Eingang nicht. Die Standardaufnahme bleibt aktiv.";
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
        } catch (SecurityException e) {
            releaseInput();
            warning = "Erlaube den Mikrofonzugriff in den Android-Einstellungen.";
        } catch (RuntimeException e) { unavailable(); }
    }

    private void releaseInput() {
        if (record != null) record.release();
        record = null;
    }
    private void unavailable() {
        releaseInput();
        warning = "Mikrofon nicht verfügbar. Wähle einen anderen Eingang.";
    }

    // Send silent frames when muted so OBS can keep the same audio track.
    @Override public void run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        MediaCodec codec = null;
        try {
            MediaFormat f = MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 1);
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 128000);
            codec = MediaCodec.createEncoderByType("audio/mp4a-latm");
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            short[] pcm = new short[1024];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int current = -2, currentDirection = 0;
            long time = mux.nowUs();
            while (!stopped) {
                if (current != selected || currentDirection != direction) {
                    current = selected;
                    currentDirection = direction;
                    route(current, currentDirection);
                    time = mux.nowUs();
                }
                int count = 0;
                if (record != null) {
                    count = record.read(pcm, 0, pcm.length);
                    AudioDeviceInfo actual = record.getRoutedDevice();
                    if (count <= 0 || current > 0 && actual != null && actual.getId() != current) {
                        unavailable();
                        count = 0;
                    }
                }
                if (count == 0) {
                    Arrays.fill(pcm, (short)0);
                    count = pcm.length;
                    LockSupport.parkNanos(Math.max(0, (time + 21333 - mux.nowUs()) * 1000));
                }
                int peak = 0;
                for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int)pcm[i]));
                level = Math.max(level * .83, peak / 32768.0);
                if (Math.abs(time - mux.nowUs()) > 120000) time = mux.nowUs() - 21333;
                int index = codec.dequeueInputBuffer(10000);
                if (index >= 0) {
                    codec.getInputBuffer(index).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, 0, count);
                    codec.queueInputBuffer(index, 0, count * 2, time, 0);
                }
                time += count * 1000000L / RATE;
                while ((index = codec.dequeueOutputBuffer(info, 0)) >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        int n = info.size + 7;
                        byte[] packet = new byte[n];
                        ByteBuffer.wrap(packet).put((byte)0xff).put((byte)0xf1).put((byte)0x4c)
                                .put((byte)(0x40 | n >> 11)).put((byte)(n >> 3))
                                .put((byte)(n << 5 | 31)).put((byte)0xfc).put(codec.getOutputBuffer(index));
                        mux.send(false, false, info.presentationTimeUs, packet);
                    }
                    codec.releaseOutputBuffer(index, false);
                }
            }
        } catch (Exception e) {
            warning = "Ton ausgefallen. Starte den Stream erneut.";
        } finally {
            releaseInput();
            if (codec != null) codec.release();
        }
    }
}
