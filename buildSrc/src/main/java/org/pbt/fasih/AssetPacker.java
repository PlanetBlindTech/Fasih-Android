package org.pbt.fasih;

import org.tukaani.xz.FinishableWrapperOutputStream;
import org.tukaani.xz.LZMA2Options;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

/**
 * Packs a large data file for the APK in the form {@link PackedData} reads: voices (voice.data) and dictionaries
 * (cmulex.fst) by their structure, any other file as one stream. The packed file is unpacked and compared with the
 * original before it is accepted; the same file always gives the same bytes.
 */
public final class AssetPacker {
    /** Numbers unpacked in one go: enough parts for several cores, little memory for each. */
    private static final int BLOCK = 1500000;
    /** A stream that LZMA makes less than 3 % smaller is stored: unpacking it would cost time for nothing. */
    private static final double WORTH = 0.97;

    private static final class Stream {
        int method;
        byte[] raw;
        byte[] packed;

        /** The smallest of the layouts given, each with its method bits. */
        static Stream best(int[] layouts, byte[][] raws) throws IOException {
            Stream best = null;
            for (int i = 0; i < raws.length; i++) {
                Stream s = new Stream();
                s.raw = raws[i];
                s.packed = raws[i];
                s.method = layouts[i];
                for (int lc : new int[]{0, 3}) {
                    byte[] p = lzma(raws[i], lc);
                    if (p.length < WORTH * raws[i].length && p.length < s.packed.length) {
                        s.packed = p;
                        s.method = layouts[i] | PackedData.LZMA2;
                    }
                }
                if (best == null || s.packed.length < best.packed.length) {
                    best = s;
                }
            }
            return best;
        }

        static Stream of(byte[] raw) throws IOException {
            return best(new int[]{0}, new byte[][]{raw});
        }
    }

    private static final class Part {
        int kind;
        int width;
        int at;
        int length;
        int crc;
        List<Stream> streams = new ArrayList<>();
    }

    private AssetPacker() {
    }

    public static void pack(File from, File to) throws IOException {
        byte[] b = Files.readAllBytes(from.toPath());
        List<Part> parts = from.getName().equals("voice.data") ? voice(b)
                : from.getName().endsWith(".fst") ? dictionary(b) : plain(b, 0, b.length);
        // Largest first: the cores finish at about the same time.
        parts.sort((x, y) -> Integer.compare(y.length, x.length));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(PackedData.MAGIC);
        out.writeInt(b.length);
        out.writeInt(parts.size());
        for (Part p : parts) {
            out.writeByte(p.kind);
            out.writeInt(p.width);
            out.writeInt(p.at);
            out.writeInt(p.length);
            out.writeInt(p.crc);
            out.writeByte(p.streams.size());
            for (Stream s : p.streams) {
                out.writeByte(s.method);
                out.writeInt(s.packed.length);
                out.writeInt(s.raw.length);
            }
        }
        for (Part p : parts) {
            for (Stream s : p.streams) {
                out.write(s.packed);
            }
        }
        byte[] packed = bytes.toByteArray();
        File test = File.createTempFile("fasih", ".unpacked");
        try {
            try (RandomAccessFile file = new RandomAccessFile(test, "rw")) {
                PackedData data = new PackedData(ByteBuffer.wrap(packed));
                for (int i = 0; i < data.parts(); i++) {
                    data.unpack(i, file.getChannel());
                }
            }
            if (!Arrays.equals(b, Files.readAllBytes(test.toPath()))) {
                throw new IOException(from + " does not come out as it was");
            }
        } finally {
            Files.deleteIfExists(test.toPath());
        }
        Files.write(to.toPath(), packed);
    }

    private static byte[] lzma(byte[] raw, int lc) throws IOException {
        LZMA2Options options = new LZMA2Options(9);
        options.setDictSize(PackedData.dictionary(raw.length));
        options.setNiceLen(LZMA2Options.NICE_LEN_MAX);
        options.setDepthLimit(512);
        options.setLcLp(lc, 0);
        options.setPb(0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream x = options.getOutputStream(new FinishableWrapperOutputStream(out))) {
            x.write(raw);
        }
        return out.toByteArray();
    }

    private static int crc(byte[] b, int from, int to) {
        CRC32 crc = new CRC32();
        crc.update(b, from, to - from);
        return (int) crc.getValue();
    }

    private static List<Part> plain(byte[] b, int from, int to) throws IOException {
        List<Part> out = new ArrayList<>();
        if (to > from) {
            Part p = new Part();
            p.kind = PackedData.PLAIN;
            p.at = from;
            p.length = to - from;
            p.crc = crc(b, from, to);
            p.streams.add(Stream.of(Arrays.copyOfRange(b, from, to)));
            out.add(p);
        }
        return out;
    }

    /** An HTS voice: a text header that gives the place of each table; the tables of numbers are cut into blocks. */
    private static List<Part> voice(byte[] b) throws IOException {
        String marker = "[DATA]\n";
        String all = new String(b, 0, Math.min(b.length, 1 << 16), StandardCharsets.ISO_8859_1);
        int data = all.indexOf(marker) + marker.length();
        String head = all.substring(0, data);
        int numStates = Integer.parseInt(find(head, "NUM_STATES:(\\d+)"));
        TreeMap<Integer, int[]> tables = new TreeMap<>();           // where numbers start: end, width
        List<Integer> cuts = new ArrayList<>();
        Matcher m = Pattern.compile("(DURATION|STREAM)_(PDF|TREE)(?:\\[(\\w+)\\])?:(\\d+)-(\\d+)").matcher(head);
        while (m.find()) {
            int from = data + Integer.parseInt(m.group(4));
            int to = data + Integer.parseInt(m.group(5)) + 1;
            if (!m.group(2).equals("PDF")) {
                cuts.add(from);
                continue;
            }
            boolean duration = m.group(1).equals("DURATION");
            int width = 2 * numStates;
            if (!duration) {
                String s = "\\[" + m.group(3) + "\\]:(\\d+)";
                width = Integer.parseInt(find(head, "VECTOR_LENGTH" + s)) * Integer.parseInt(find(head, "NUM_WINDOWS" + s)) * 2
                        + Integer.parseInt(find(head, "IS_MSD" + s));
            }
            int start = from + 4 * (duration ? 1 : numStates);      // the counts of rows come first
            if ((to - start) % (4 * width) != 0) {
                throw new IOException("unexpected table " + m.group());
            }
            tables.put(start, new int[]{to, width});
        }
        List<Part> out = new ArrayList<>();
        int at = 0;
        for (Map.Entry<Integer, int[]> t : tables.entrySet()) {
            between(b, at, t.getKey(), cuts, out);
            int to = t.getValue()[0];
            int width = t.getValue()[1];
            int rows = (to - t.getKey()) / 4 / width;
            int blocks = Math.max(1, Math.round((float) (to - t.getKey()) / BLOCK));
            for (int k = 0; k < blocks; k++) {
                int r0 = (int) ((long) rows * k / blocks);
                int r1 = (int) ((long) rows * (k + 1) / blocks);
                out.add(numbers(b, t.getKey() + 4 * width * r0, r1 - r0, width));
            }
            at = to;
        }
        between(b, at, b.length, cuts, out);
        return out;
    }

    private static void between(byte[] b, int from, int to, List<Integer> cuts, List<Part> out) throws IOException {
        for (int cut : cuts) {
            if (cut > from && cut < to) {
                out.addAll(plain(b, from, cut));
                from = cut;
            }
        }
        out.addAll(plain(b, from, to));
    }

    private static String find(String text, String pattern) throws IOException {
        Matcher m = Pattern.compile(pattern).matcher(text);
        if (!m.find()) {
            throw new IOException("no " + pattern);
        }
        return m.group(1);
    }

    private static Part numbers(byte[] b, int at, int rows, int width) throws IOException {
        Part p = new Part();
        p.kind = PackedData.NUMBERS;
        p.width = width;
        p.at = at;
        p.length = 4 * rows * width;
        p.crc = crc(b, at, at + p.length);
        for (int plane = 0; plane < 4; plane++) {
            byte[] byRow = new byte[rows * width];
            byte[] byColumn = new byte[rows * width];
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < width; c++) {
                    byte v = b[at + 4 * (r * width + c) + plane];
                    byRow[r * width + c] = v;
                    byColumn[c * rows + r] = v;
                }
            }
            p.streams.add(Stream.best(new int[]{0, PackedData.BY_COLUMN}, new byte[][]{byRow, byColumn}));
        }
        return p;
    }

    /** RHVoice's transducer: its symbols, then for each state a byte, the number of arcs, and 8 bytes for each arc. */
    private static List<Part> dictionary(byte[] b) throws IOException {
        ByteBuffer in = ByteBuffer.wrap(b);
        int[] at = null;
        int states = 0;
        for (int start = 0; start < 65536 && at == null; start++) {
            int[] offsets = new int[(b.length - start) / 5 + 1];
            int p = start;
            int n = 0;
            while (p + 5 <= b.length && (b[p] == 0 || b[p] == 1)) {
                int arcs = in.getInt(p + 1);
                if (arcs < 0 || arcs > 4000 || p + 5 + 8 * arcs > b.length) {
                    break;
                }
                offsets[n++] = p;
                p += 5 + 8 * arcs;
            }
            if (p == b.length && n > 1000) {
                at = offsets;
                states = n;
            }
        }
        if (at == null) {
            return plain(b, 0, b.length);
        }
        TreeMap<Integer, Integer> labels = new TreeMap<>();
        for (int n = 0; n < states; n++) {
            for (int j = 0, arcs = in.getInt(at[n] + 1); j < arcs; j++) {
                labels.put(in.getInt(at[n] + 9 + 8 * j), 0);
            }
        }
        if (labels.size() > PackedData.LABELS) {
            return plain(b, 0, b.length);
        }
        ByteArrayOutputStream headBytes = new ByteArrayOutputStream();
        DataOutputStream head = new DataOutputStream(headBytes);
        head.writeInt(states);
        head.writeInt(labels.size());
        int index = 0;
        for (Map.Entry<Integer, Integer> l : labels.entrySet()) {
            head.writeInt(l.getKey());
            l.setValue(index++);
        }
        int firstSize = at[1] - at[0];
        head.writeInt(firstSize);
        head.write(b, 0, at[0]);

        ByteArrayOutputStream codes = new ByteArrayOutputStream();
        ByteArrayOutputStream moreBytes = new ByteArrayOutputStream();
        DataOutputStream more = new DataOutputStream(moreBytes);
        ByteArrayOutputStream[] fresh = three();
        ByteArrayOutputStream[] again = three();
        ArrayList<Integer> pile = new ArrayList<>();
        Map<Integer, Integer> shared = new HashMap<>();
        byte[] seen = new byte[states];
        for (int n = 1; n <= states; n++) {
            int s = n % states;
            int arcs = in.getInt(at[s] + 1);
            int last = b[at[s]];
            boolean many = arcs != 1;
            if (many) {
                codes.write(PackedData.MANY + Math.min(arcs, PackedData.MANY_MAX));
                if (arcs >= PackedData.MANY_MAX) {
                    more.writeShort(arcs);
                }
                more.writeByte(last);
            }
            for (int j = 0; j < arcs; j++) {
                int to = in.getInt(at[s] + 5 + 8 * j);
                int label = labels.get(in.getInt(at[s] + 9 + 8 * j));
                int route;
                int depth = 0;
                if (seen[to] == 0) {
                    depth = pile.size() - 1;
                    int k = pile.lastIndexOf(to);
                    if (k < 0) {
                        return plain(b, 0, b.length);           // not numbered as expected
                    }
                    depth -= k;
                    pile.remove(k);
                    seen[to] = 1;
                    route = depth == 0 ? PackedData.LAST : PackedData.DEEPER;
                    if (depth > 65535) {
                        return plain(b, 0, b.length);
                    }
                } else if (seen[to] == 1) {
                    route = PackedData.NEW_SHARED;
                    seen[to] = 2;
                    shared.put(to, shared.size());
                    write(fresh, n - to);
                } else {
                    route = PackedData.SHARED;
                    write(again, shared.get(to));
                }
                if (many) {
                    more.writeByte(route);
                } else if (route != PackedData.LAST || last != 0) {
                    codes.write(PackedData.LABELS + route + 4 * last);
                }
                if (route == PackedData.DEEPER) {
                    more.writeShort(depth);
                }
                codes.write(label);
            }
            pile.add(n);
        }
        byte[] reversed = codes.toByteArray();
        for (int i = 0, j = reversed.length - 1; i < j; i++, j--) {
            byte t = reversed[i];
            reversed[i] = reversed[j];
            reversed[j] = t;
        }
        Part p = new Part();
        p.kind = PackedData.STATES;
        p.at = 0;
        p.length = b.length;
        CRC32 crc = new CRC32();
        crc.update(b, at[1], b.length - at[1]);
        crc.update(b, 0, at[1]);
        p.crc = (int) crc.getValue();
        p.streams.add(Stream.of(headBytes.toByteArray()));
        p.streams.add(Stream.of(reversed));
        p.streams.add(Stream.of(moreBytes.toByteArray()));
        for (ByteArrayOutputStream[] three : List.of(fresh, again)) {
            for (ByteArrayOutputStream plane : three) {
                p.streams.add(Stream.of(plane.toByteArray()));
            }
        }
        return new ArrayList<>(List.of(p));
    }

    private static ByteArrayOutputStream[] three() {
        return new ByteArrayOutputStream[]{new ByteArrayOutputStream(), new ByteArrayOutputStream(), new ByteArrayOutputStream()};
    }

    private static void write(ByteArrayOutputStream[] planes, int v) {
        planes[0].write(v);
        planes[1].write(v >> 8);
        planes[2].write(v >> 16);
    }
}
