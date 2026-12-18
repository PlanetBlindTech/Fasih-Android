package org.pbt.fasih;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;

import java.io.File;
import java.io.RandomAccessFile;

/** What Android and Fasih can read in a converted file: for the error report when it cannot be played. */
final class MediaReport {
    private MediaReport() {
    }

    /** The PCM layout of a WAV file: where its samples start, how many bytes, rate and channels. */
    static final class Wav {
        long dataStart;
        long dataBytes;
        int rate;
        int channels;
        int bits;
        int encoding;
    }

    /** Reads a WAV file's chunks; null when it is not a WAV Fasih can play. */
    static Wav readWav(File f) {
        try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
            byte[] h = new byte[12];
            in.readFully(h);
            if (h[0] != 'R' || h[1] != 'I' || h[2] != 'F' || h[3] != 'F' || h[8] != 'W' || h[9] != 'A' || h[10] != 'V' || h[11] != 'E') {
                return null;
            }
            Wav w = new Wav();
            long len = in.length();
            while (in.getFilePointer() + 8 <= len) {
                byte[] id = new byte[4];
                in.readFully(id);
                long size = Integer.reverseBytes(in.readInt()) & 0xFFFFFFFFL;
                String tag = new String(id, java.nio.charset.StandardCharsets.US_ASCII);
                long next = in.getFilePointer() + size + (size & 1);
                if ("fmt ".equals(tag) && size >= 16) {
                    w.encoding = Short.reverseBytes(in.readShort()) & 0xFFFF;
                    w.channels = Short.reverseBytes(in.readShort()) & 0xFFFF;
                    w.rate = Integer.reverseBytes(in.readInt());
                    in.readInt();
                    in.readShort();
                    w.bits = Short.reverseBytes(in.readShort()) & 0xFFFF;
                } else if ("data".equals(tag)) {
                    w.dataStart = in.getFilePointer();
                    w.dataBytes = Math.min(size, len - w.dataStart);
                    return w.rate > 0 && w.channels > 0 ? w : null;
                }
                in.seek(next);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Null when the WAV file is complete and playable by Fasih; otherwise what is wrong. */
    static String wavProblem(File f) {
        Wav w = readWav(f);
        if (w == null) {
            return "not a readable WAV file";
        }
        if (w.encoding != 1 || w.bits != 16) {
            return "WAV encoding " + w.encoding + ", " + w.bits + " bits";
        }
        if (w.dataBytes <= 0) {
            return "WAV without sound";
        }
        return null;
    }

    /** Everything known about the file, for the report. */
    static String describe(File f) {
        StringBuilder b = new StringBuilder();
        b.append("File: ").append(f.getName()).append(", ").append(f.isFile() ? f.length() : -1).append(" bytes\n");
        b.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append("), ")
                .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
            byte[] head = new byte[(int) Math.min(48, in.length())];
            in.readFully(head);
            StringBuilder hex = new StringBuilder();
            for (byte x : head) {
                hex.append(String.format(java.util.Locale.ROOT, "%02x ", x));
            }
            b.append("Head: ").append(hex.toString().trim()).append('\n');
        } catch (Throwable t) {
            b.append("Head: unreadable (").append(t).append(")\n");
        }
        Wav w = readWav(f);
        if (w != null) {
            b.append("WAV: encoding ").append(w.encoding).append(", ").append(w.channels).append(" ch, ")
                    .append(w.rate).append(" Hz, ").append(w.bits).append(" bits, data ").append(w.dataBytes)
                    .append(" bytes at ").append(w.dataStart).append('\n');
        }
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(f.getAbsolutePath());
            b.append("MediaExtractor: ").append(ex.getTrackCount()).append(" track(s)");
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat mf = ex.getTrackFormat(i);
                b.append("; ").append(mf.toString());
            }
            b.append('\n');
        } catch (Throwable t) {
            b.append("MediaExtractor: ").append(t).append('\n');
        } finally {
            ex.release();
        }
        return b.toString();
    }
}
