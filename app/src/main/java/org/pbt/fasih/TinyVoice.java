package org.pbt.fasih;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * What a Tiny Voca voice file says of its reading: the model's symbols, its language, its dialect with the lists of words, or
 * Chinese pinyin. The lists stay in the file, which is only mapped: they take 9 to 13 MB of it and nearly no memory.
 */
final class TinyVoice {
    private static final int LARGEST_TABLE = 4 << 20;

    private TinyVoice() {
    }

    /** The reader of a voice file; {@code engine} gives eSpeak's sounds of other languages (null when tested without them). */
    static TinyText open(File file, TinyText.Reader reader) throws IOException {
        return open(file, reader, null);
    }

    /** {@code letters}: the engine's reader of Hebrew letters. */
    static TinyText open(File file, TinyText.Reader reader, TinyHebrew.Letters letters) throws IOException {
        return read(file, reader, letters, null);
    }

    /** The names of signs and emoji in the voice's language, "sign tab name" lines; null in a file without them. */
    static String signs(File file) throws IOException {
        String[] signs = new String[1];
        read(file, null, null, signs);
        return signs[0];
    }

    private static TinyText read(File file, TinyText.Reader reader, TinyHebrew.Letters letters, String[] signs) throws IOException {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] head = new byte[32];
            in.readFully(head);
            ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            long data = h.getLong(24);
            if (h.getInt(0) != 0x4C524E46 || data < 32 || data > LARGEST_TABLE || data > file.length()) {     // "FNRL"
                throw new IOException("not a voice file");
            }
            byte[] table = new byte[(int) data - 32];
            in.readFully(table);
            ByteBuffer b = ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN);
            Map<String, String> meta = new HashMap<>();
            for (int n = b.getInt(); n > 0; n--) {
                String key = text(b);
                meta.put(key, text(b));
            }
            if (signs != null) {
                signs[0] = meta.get("signs");
                return null;
            }
            Map<String, ByteBuffer> words = new HashMap<>();
            for (int n = b.getInt(); n > 0; n--) {
                String name = text(b);
                ((java.nio.Buffer) b).position(b.position() + 20);     // by its old name, for Android before 9
                long at = b.getLong();
                long size = b.getLong();
                if (name.startsWith("words.")) {
                    words.put(name.substring(6), in.getChannel().map(FileChannel.MapMode.READ_ONLY, data + at, size));
                }
            }
            return make(meta, words, reader, letters);
        } catch (RuntimeException e) {
            throw new IOException("a wrong voice file", e);
        }
    }

    private static TinyText make(Map<String, String> meta, Map<String, ByteBuffer> words, TinyText.Reader reader,
                                 TinyHebrew.Letters letters) throws IOException {
        String symbols = meta.get("symbols");
        String language = meta.get("language");
        if (symbols == null || language == null) {
            throw new EOFException("a voice file without its symbols");
        }
        TinyArabic.Dialect dialect = null;
        String code = meta.get("dialect");
        if (code != null) {
            dialect = new TinyArabic.Dialect(code, pairs(meta.get("own_words")), new HashSet<>(Arrays.asList(meta.get("kept_q").split(" "))),
                    list(words, "arz"), list(words, "msa"), list(words, "apc"));
        }
        List<String> names = Arrays.asList(symbols.split("\n"));
        TinyText text = new TinyText(names, language, meta.get("reader"), dialect, meta.containsKey("pinyin") ? pairs(meta.get("pinyin")) : null, reader);
        if (meta.containsKey("rules")) {
            String ground = meta.get("ground");
            text.setRules(new TinyRules(meta.get("rules"), meta.get("marks"), reader), meta.get("aliases"), ground == null ? 0 : Integer.parseInt(ground));
        }
        if (meta.containsKey("letters.alphabet")) {
            text.setHebrew(new TinyHebrew(meta, letters, reader));
        }
        return text;
    }

    private static TinyArabic.Words list(Map<String, ByteBuffer> words, String name) {
        ByteBuffer b = words.get(name);
        return b == null ? null : new TinyArabic.Words(b);
    }

    private static Map<String, String> pairs(String lines) {
        Map<String, String> out = new HashMap<>();
        for (String l : lines.split("\n")) {
            int k = l.indexOf(' ');
            out.put(l.substring(0, k), l.substring(k + 1));
        }
        return out;
    }

    private static String text(ByteBuffer b) {
        byte[] s = new byte[b.getInt()];
        b.get(s);
        return new String(s, StandardCharsets.UTF_8);
    }
}
