package org.pbt.fasih;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Plays a 16-bit PCM WAV file itself, through AudioTrack: used when Android's own player declines a converted WAV
 * file, which is complete and correct. Pause keeps the place; play goes on from it.
 */
final class WavPlayer {
    interface Done {
        void done();
    }

    private final MediaReport.Wav wav;
    private final RandomAccessFile in;
    private final AudioTrack track;
    private final Object lock = new Object();
    private volatile boolean paused;
    private volatile boolean released;
    private Thread thread;

    WavPlayer(File file) throws IOException {
        wav = MediaReport.readWav(file);
        if (wav == null || wav.encoding != 1 || wav.bits != 16 || wav.channels < 1 || wav.channels > 2) {
            throw new IOException("not a 16-bit PCM WAV file");
        }
        in = new RandomAccessFile(file, "r");
        in.seek(wav.dataStart);
        int channelMask = wav.channels == 2 ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
        int min = AudioTrack.getMinBufferSize(wav.rate, channelMask, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) {
            in.close();
            throw new IOException("no AudioTrack for " + wav.rate + " Hz");
        }
        int size = Math.max(min * 4, wav.rate * wav.channels);      // about half a second
        AudioTrack t;
        if (Build.VERSION.SDK_INT >= 23) {
            t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(wav.rate).setChannelMask(channelMask)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(size)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
        } else {
            t = new AudioTrack(AudioManager.STREAM_MUSIC, wav.rate, channelMask, AudioFormat.ENCODING_PCM_16BIT,
                    size, AudioTrack.MODE_STREAM);
        }
        if (t.getState() != AudioTrack.STATE_INITIALIZED) {
            t.release();
            in.close();
            throw new IOException("AudioTrack not initialized");
        }
        track = t;
    }

    /** Starts, or goes on after a pause. {@code done} is called (on the playing thread) at the end. */
    void play(Done done) {
        synchronized (lock) {
            if (released) {
                return;
            }
            paused = false;
            track.play();
            lock.notifyAll();
            if (thread != null) {
                return;
            }
            thread = new Thread(() -> feed(done), "Fasih-WavPlayer");
            thread.start();
        }
    }

    void pause() {
        synchronized (lock) {
            if (released) {
                return;
            }
            paused = true;
            try {
                track.pause();
            } catch (Throwable ignored) {
            }
        }
    }

    boolean isPlaying() {
        return thread != null && !paused && !released;
    }

    void release() {
        synchronized (lock) {
            if (released) {
                return;
            }
            released = true;
            lock.notifyAll();
        }
        try {
            track.pause();
            track.flush();
        } catch (Throwable ignored) {
        }
        Thread t = thread;
        if (t != null) {
            try {
                t.join(1000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            track.release();
        } catch (Throwable ignored) {
        }
        try {
            in.close();
        } catch (IOException ignored) {
        }
    }

    private void feed(Done done) {
        byte[] buf = new byte[8192];
        long left = wav.dataBytes;
        boolean ended = false;
        try {
            while (left > 0) {
                synchronized (lock) {
                    while (paused && !released) {
                        lock.wait();
                    }
                    if (released) {
                        return;
                    }
                }
                int n = in.read(buf, 0, (int) Math.min(buf.length, left & ~1L));
                if (n <= 0) {
                    break;
                }
                left -= n;
                int off = 0;
                while (off < n) {
                    if (released) {
                        return;
                    }
                    int w = track.write(buf, off, n - off);
                    if (w < 0) {
                        return;
                    }
                    if (w == 0) {
                        // Paused: the track takes nothing until it plays again.
                        synchronized (lock) {
                            while (paused && !released) {
                                lock.wait();
                            }
                        }
                    }
                    off += w;
                }
            }
            ended = true;
            // Let the last half second be heard.
            if (!released) {
                track.stop();
                long waitUntil = System.currentTimeMillis() + 2000;
                while (!released && System.currentTimeMillis() < waitUntil
                        && track.getPlaybackHeadPosition() < (wav.dataBytes / (2L * wav.channels)) - 1) {
                    Thread.sleep(50);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (ended && !released && done != null) {
                done.done();
            }
        }
    }
}
