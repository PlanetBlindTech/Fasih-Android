package org.pbt.fasih;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Writes 16-bit mono speech to a file for Convert text to audio: MP3 (LAME, see {@link Mp3Encoder}), WAV, M4A
 * (AAC) or, on Android 10 and later, Opus in an Ogg file. M4A and Opus use Android's own encoders.
 */
abstract class AudioFileWriter {
    static final String WAV = "wav";
    static final String M4A = "m4a";
    static final String OPUS = "opus";
    static final String MP3 = "mp3";

    abstract void write(short[] pcm, int count) throws IOException;

    abstract void close() throws IOException;

    /** Leaves out what was written (the file is deleted by the caller). */
    abstract void abandon();

    static boolean opusAvailable() {
        if (Build.VERSION.SDK_INT < 29) {
            return false;
        }
        try {
            MediaCodec c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
            c.release();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean mp3Available() {
        return Mp3Encoder.available();
    }

    static String mimeOf(String format) {
        return MP3.equals(format) ? "audio/mpeg" : M4A.equals(format) ? "audio/mp4"
                : OPUS.equals(format) ? "audio/ogg" : "audio/wav";
    }

    static AudioFileWriter open(File file, String format, int sampleRate) throws IOException {
        if (WAV.equals(format)) {
            return new Wav(file, sampleRate);
        }
        if (MP3.equals(format)) {
            return new Mp3(file, sampleRate);
        }
        return new Encoded(file, format, sampleRate);
    }

    private static final class Wav extends AudioFileWriter {
        private final RandomAccessFile out;
        private final int rate;
        private long data;
        private final byte[] buf = new byte[16384];

        Wav(File file, int rate) throws IOException {
            this.rate = rate;
            out = new RandomAccessFile(file, "rw");
            out.setLength(0);
            out.write(new byte[44]);
        }

        @Override
        void write(short[] pcm, int count) throws IOException {
            int i = 0;
            while (i < count) {
                int n = Math.min(count - i, buf.length / 2);
                for (int k = 0; k < n; k++) {
                    short s = pcm[i + k];
                    buf[2 * k] = (byte) s;
                    buf[2 * k + 1] = (byte) (s >> 8);
                }
                out.write(buf, 0, 2 * n);
                data += 2L * n;
                i += n;
            }
        }

        @Override
        void close() throws IOException {
            ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            long riff = Math.min(0xFFFFFFFFL, 36 + data);
            h.put(new byte[]{'R', 'I', 'F', 'F'}).putInt((int) riff).put(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '})
                    .putInt(16).putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2)
                    .putShort((short) 2).putShort((short) 16).put(new byte[]{'d', 'a', 't', 'a'})
                    .putInt((int) Math.min(0xFFFFFFFFL, data));
            out.seek(0);
            out.write(h.array());
            out.close();
        }

        @Override
        void abandon() {
            try {
                out.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** MP3 through LAME: 64 kbit/s constant bit rate, mono, at the speech's own sample rate. */
    private static final class Mp3 extends AudioFileWriter {
        private static final int CHUNK = 8192;
        private final java.io.FileOutputStream out;
        private final byte[] frames = new byte[CHUNK * 5 / 4 + 7200];
        private final short[] part = new short[CHUNK];
        private long handle;

        Mp3(File file, int rate) throws IOException {
            handle = Mp3Encoder.nativeOpen(rate, 64);
            if (handle == 0) {
                throw new IOException("MP3 encoder refused " + rate + " Hz");
            }
            out = new java.io.FileOutputStream(file);
        }

        @Override
        void write(short[] pcm, int count) throws IOException {
            int i = 0;
            while (i < count) {
                int n = Math.min(CHUNK, count - i);
                System.arraycopy(pcm, i, part, 0, n);
                int bytes = Mp3Encoder.nativeEncode(handle, part, n, frames);
                if (bytes < 0) {
                    throw new IOException("MP3 encoder error " + bytes);
                }
                out.write(frames, 0, bytes);
                i += n;
            }
        }

        @Override
        void close() throws IOException {
            try {
                int bytes = Mp3Encoder.nativeFlush(handle, frames);
                if (bytes < 0) {
                    throw new IOException("MP3 encoder error " + bytes);
                }
                out.write(frames, 0, bytes);
                out.getFD().sync();
            } finally {
                release();
                out.close();
            }
        }

        @Override
        void abandon() {
            release();
            try {
                out.close();
            } catch (IOException ignored) {
            }
        }

        private void release() {
            if (handle != 0) {
                Mp3Encoder.nativeClose(handle);
                handle = 0;
            }
        }
    }

    private static final class Encoded extends AudioFileWriter {
        private final MediaCodec codec;
        private final MediaMuxer muxer;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private final int rate;
        private int track = -1;
        private boolean started;
        private long samples;

        Encoded(File file, String format, int rate) throws IOException {
            this.rate = rate;
            String mime = M4A.equals(format) ? MediaFormat.MIMETYPE_AUDIO_AAC : MediaFormat.MIMETYPE_AUDIO_OPUS;
            MediaFormat f = MediaFormat.createAudioFormat(mime, rate, 1);
            if (M4A.equals(format)) {
                f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                f.setInteger(MediaFormat.KEY_BIT_RATE, 64000);
            } else {
                f.setInteger(MediaFormat.KEY_BIT_RATE, 32000);
            }
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            int container = M4A.equals(format) ? MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                    : (Build.VERSION.SDK_INT >= 29 ? MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec c = MediaCodec.createEncoderByType(mime);
            MediaMuxer m = null;
            try {
                c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                m = new MediaMuxer(file.getAbsolutePath(), container);
                c.start();
            } catch (IOException | RuntimeException e) {
                c.release();                              // a phone has few encoders: none may stay taken
                if (m != null) {
                    m.release();
                }
                throw e;
            }
            codec = c;
            muxer = m;
        }

        @Override
        void write(short[] pcm, int count) throws IOException {
            int i = 0;
            while (i < count) {
                int in = codec.dequeueInputBuffer(10000);
                if (in >= 0) {
                    ByteBuffer b = codec.getInputBuffer(in);
                    b.clear();
                    int n = Math.min(count - i, b.remaining() / 2);
                    b.order(ByteOrder.LITTLE_ENDIAN);
                    for (int k = 0; k < n; k++) {
                        b.putShort(pcm[i + k]);
                    }
                    codec.queueInputBuffer(in, 0, 2 * n, samples * 1000000L / rate, 0);
                    samples += n;
                    i += n;
                }
                drain(false);
            }
        }

        private void drain(boolean end) {
            int waits = 0;
            while (true) {
                int out = codec.dequeueOutputBuffer(info, end ? 10000 : 0);
                if (out == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!end || ++waits > 500) {
                        return;              // at the end, never more than about five seconds
                    }
                    continue;
                }
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    started = true;
                    continue;
                }
                if (out < 0) {
                    continue;
                }
                ByteBuffer data = codec.getOutputBuffer(out);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    info.size = 0;
                }
                if (info.size > 0 && started && data != null) {
                    data.position(info.offset);
                    data.limit(info.offset + info.size);
                    muxer.writeSampleData(track, data, info);
                }
                codec.releaseOutputBuffer(out, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    return;
                }
            }
        }

        @Override
        void close() throws IOException {
            boolean ended = false;
            try {
                int in;
                int waits = 0;
                while ((in = codec.dequeueInputBuffer(10000)) < 0) {
                    drain(false);
                    if (++waits > 500) {
                        throw new IOException("encoder stalled");
                    }
                }
                codec.queueInputBuffer(in, 0, 0, samples * 1000000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                drain(true);
            } finally {
                ended = release();
            }
            if (!ended) {
                throw new IOException("the sound file was not ended");
            }
        }

        /** False when the file could not be ended (no room, for one): such a file does not play. */
        private boolean release() {
            boolean ended = true;
            try {
                codec.stop();
            } catch (Throwable t) {
                android.util.Log.w("Fasih.AudioFileWriter", "The encoder did not stop", t);
            }
            codec.release();
            try {
                if (started) {
                    muxer.stop();
                }
            } catch (Throwable t) {
                ended = false;
                android.util.Log.w("Fasih.AudioFileWriter", "The sound file was not ended", t);
            }
            muxer.release();
            return ended;
        }

        @Override
        void abandon() {
            release();
        }
    }
}
