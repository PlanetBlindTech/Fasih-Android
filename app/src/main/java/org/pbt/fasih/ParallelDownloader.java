package org.pbt.fasih;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Downloads one large file over several connections at once, each fetching its own byte range, as download
 * managers do. A single connection to a far server is often held to a fraction of the line's speed; several
 * together fill it.
 *
 * Nothing it writes is trusted on faith: every answer must be "206 Partial Content" for exactly the range asked
 * and the size expected, or the parallel download stops and the caller falls back to the plain one. The file is
 * written in place (each range at its own offset) into "name.pdl"; the ranges that are complete and flushed to
 * disk are listed in "name.pdl.done", so a later attempt continues from them. When the last range is in, the file
 * is renamed to its final name; the caller then checks its SHA-256 as for any download.
 *
 * Near the end, a connection that has nothing left to fetch takes over the second half of the largest range still
 * being fetched, so one slow connection never holds up the end of the download.
 */
final class ParallelDownloader {
    /** Finished: the complete file is at its final name (its checksum is still to be checked). */
    static final int DONE = 0;
    /** The server does not answer ranges as asked: use the plain download (nothing is lost). */
    static final int UNSUPPORTED = 1;
    /** Stopped by the user: everything written is deleted. */
    static final int CANCELLED = 2;
    /** Nothing arrived for too long: what was written is kept for the next attempt. */
    static final int STALLED = 3;
    /** The phone has no room left: what was written is kept, or deleted by the caller. */
    static final int NO_SPACE = 4;

    /** Opens a ranged GET (following redirects); answers with the connection, its status already read. */
    interface Opener {
        HttpURLConnection open(String url, long start, long end) throws Exception;
    }

    interface Progress {
        void bytes(long downloaded, long total);
    }

    private static final int BUFFER = 64 * 1024;
    private static final long MIN_STEAL = 128L * 1024L;
    /** A connection silent this long while the others still bring data is dropped and its piece asked again. */
    private static final long STUCK_MS = 10000L;

    private final String url;
    private final File target;
    private final File part;
    private final File doneList;
    private final String meta;
    private final long total;
    private final int connections;
    private final long pieceSize;
    private final long maxStallMs;
    private final AtomicBoolean cancelled;
    private final Opener opener;
    private final Progress progress;

    private final AtomicBoolean unsupported = new AtomicBoolean(false);
    private final AtomicBoolean noSpace = new AtomicBoolean(false);
    private final AtomicBoolean stop = new AtomicBoolean(false);
    private final AtomicLong received = new AtomicLong();
    private volatile long lastByteAt;
    /** Where the address finally led (a release file's signed link), so each piece skips the redirects. */
    private volatile String resolved;
    private final List<Piece> queue = new ArrayList<>();
    private final List<Piece> running = new ArrayList<>();
    private final List<HttpURLConnection> open = new ArrayList<>();
    private FileChannel channel;
    private FileOutputStream doneOut;

    private static final class Piece {
        long pos;
        long end;
        volatile HttpURLConnection conn;
        volatile long lastAt;

        Piece(long start, long end) {
            this.pos = start;
            this.end = end;
        }
    }

    ParallelDownloader(String url, File target, String meta, long total, int connections, long maxStallMs,
                       AtomicBoolean cancelled, Opener opener, Progress progress) {
        this.url = url;
        this.target = target;
        this.part = new File(target.getPath() + ".pdl");
        this.doneList = new File(target.getPath() + ".pdl.done");
        this.meta = meta.replace('\n', ' ') + " " + total;
        this.total = total;
        this.connections = Math.max(1, connections);
        // Pieces of 1-4 MB: enough requests to share the work, few enough to cost nothing.
        this.pieceSize = Math.max(1L << 20, Math.min(4L << 20, total / (this.connections * 6L)));
        this.maxStallMs = maxStallMs;
        this.cancelled = cancelled;
        this.opener = opener;
        this.progress = progress;
    }

    /** Deletes what a parallel download of {@code target} left behind. */
    static void discard(File target) {
        new File(target.getPath() + ".pdl").delete();
        new File(target.getPath() + ".pdl.done").delete();
    }

    int run() {
        try {
            List<long[]> done = readDone();
            if (done == null) {
                discard(target);
                done = new ArrayList<>();
            }
            try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
                if (raf.length() != total) {
                    if (!done.isEmpty()) {
                        // The file does not match its list: start over rather than trust either.
                        done.clear();
                        doneList.delete();
                    }
                    raf.setLength(total);
                }
                channel = raf.getChannel();
                boolean fresh = !doneList.isFile();
                doneOut = new FileOutputStream(doneList, true);
                if (fresh) {
                    doneOut.write(("v1 " + meta + "\n").getBytes(StandardCharsets.UTF_8));
                    doneOut.flush();
                }
                long have = 0;
                for (long[] r : done) {
                    have += r[1] - r[0] + 1;
                }
                received.set(have);
                planMissing(done);
                lastByteAt = System.currentTimeMillis();
                report();
                int result = fetchAll();
                closeQuietly();
                if (result == UNSUPPORTED) {
                    discard(target);
                }
                if (result != DONE) {
                    return result;
                }
            }
            if (received.get() != total || !isComplete()) {
                discard(target);
                return UNSUPPORTED;
            }
            target.delete();
            if (!part.renameTo(target)) {
                discard(target);
                return UNSUPPORTED;
            }
            doneList.delete();
            return DONE;
        } catch (Throwable t) {
            closeQuietly();
            discard(target);
            return isCancelled() ? CANCELLED : DownloadResilienceHelper.isNoSpace(t) ? NO_SPACE : UNSUPPORTED;
        } finally {
            closeQuietly();
            if (isCancelled()) {
                discard(target);
            }
        }
    }

    private boolean isCancelled() {
        return cancelled != null && cancelled.get();
    }

    /** The ranges already on disk, or null when the list is for another file (or unreadable). */
    private List<long[]> readDone() {
        if (!doneList.isFile() || !part.isFile()) {
            return null;
        }
        List<long[]> out = new ArrayList<>();
        try (InputStream in = new FileInputStream(doneList)) {
            byte[] data = new byte[(int) Math.min(doneList.length(), 1 << 20)];
            int off = 0;
            while (off < data.length) {
                int r = in.read(data, off, data.length - off);
                if (r < 0) {
                    break;
                }
                off += r;
            }
            String[] lines = new String(data, 0, off, StandardCharsets.UTF_8).split("\n");
            if (lines.length == 0 || !lines[0].equals("v1 " + meta)) {
                return null;
            }
            for (int i = 1; i < lines.length; i++) {
                String[] p = lines[i].trim().split(" ");
                if (p.length != 2) {
                    continue;               // a line cut short by a crash: its range is fetched again
                }
                long a = Long.parseLong(p[0]);
                long b = Long.parseLong(p[1]);
                if (a < 0 || b < a || b >= total) {
                    return null;
                }
                out.add(new long[]{a, b});
            }
        } catch (Throwable t) {
            return null;
        }
        // Merge, so overlapping lines are counted once.
        Collections.sort(out, (x, y) -> Long.compare(x[0], y[0]));
        List<long[]> merged = new ArrayList<>();
        for (long[] r : out) {
            long[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && r[0] <= last[1] + 1) {
                last[1] = Math.max(last[1], r[1]);
            } else {
                merged.add(new long[]{r[0], r[1]});
            }
        }
        return merged;
    }

    /** Splits what is still missing into pieces. */
    private void planMissing(List<long[]> done) {
        long from = 0;
        for (long[] r : done) {
            addPieces(from, r[0] - 1);
            from = r[1] + 1;
        }
        addPieces(from, total - 1);
    }

    private void addPieces(long start, long end) {
        for (long s = start; s <= end; s += pieceSize) {
            queue.add(new Piece(s, Math.min(end, s + pieceSize - 1)));
        }
    }

    private boolean isComplete() {
        List<long[]> done = readDone();
        if (done == null || done.size() != 1) {
            return false;
        }
        return done.get(0)[0] == 0 && done.get(0)[1] == total - 1;
    }

    private int fetchAll() throws InterruptedException {
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < connections; i++) {
            Thread t = new Thread(this::work, "Fasih-Download-" + i);
            t.start();
            workers.add(t);
        }
        // Not counted while the app was frozen in the background: the download then goes on when it is back.
        StallClock clock = new StallClock(maxStallMs, 5000L, System.currentTimeMillis());
        try {
            while (true) {
                boolean alive = false;
                for (Thread t : workers) {
                    t.join(250);
                    alive |= t.isAlive();
                }
                if (isCancelled()) {
                    abort();
                    joinAll(workers);
                    return CANCELLED;
                }
                if (noSpace.get()) {
                    abort();
                    joinAll(workers);
                    return NO_SPACE;
                }
                if (unsupported.get()) {
                    abort();
                    joinAll(workers);
                    return UNSUPPORTED;
                }
                if (!alive) {
                    synchronized (this) {
                        return queue.isEmpty() && running.isEmpty() && received.get() == total ? DONE : UNSUPPORTED;
                    }
                }
                dropStuck();
                if (clock.tooLong(System.currentTimeMillis(), lastByteAt)) {
                    abort();
                    joinAll(workers);
                    return STALLED;
                }
            }
        } catch (InterruptedException e) {
            abort();
            joinAll(workers);
            if (isCancelled()) {
                return CANCELLED;
            }
            throw e;
        }
    }

    private void dropStuck() {
        long now = System.currentTimeMillis();
        if (now - lastByteAt > 3000L) {
            return;                         // nothing arrives at all: the network, not one connection
        }
        List<HttpURLConnection> stuck = new ArrayList<>();
        synchronized (this) {
            for (Piece p : running) {
                HttpURLConnection c = p.conn;
                if (c != null && now - p.lastAt > STUCK_MS) {
                    stuck.add(c);
                    p.conn = null;
                }
            }
        }
        for (HttpURLConnection c : stuck) {
            try {
                c.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    private void joinAll(List<Thread> workers) {
        for (Thread t : workers) {
            try {
                t.join(5000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void abort() {
        stop.set(true);
        List<HttpURLConnection> conns;
        synchronized (this) {
            conns = new ArrayList<>(open);
        }
        for (HttpURLConnection c : conns) {
            try {
                c.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    /** The next piece to fetch: from the queue, else the second half of the largest piece still running. */
    private synchronized Piece next() {
        if (!queue.isEmpty()) {
            Piece p = queue.remove(0);
            running.add(p);
            return p;
        }
        Piece largest = null;
        for (Piece p : running) {
            if (largest == null || p.end - p.pos > largest.end - largest.pos) {
                largest = p;
            }
        }
        if (largest == null || largest.end - largest.pos + 1 < 2 * MIN_STEAL) {
            return null;
        }
        long mid = largest.pos + (largest.end - largest.pos + 1) / 2;
        Piece taken = new Piece(mid, largest.end);
        largest.end = mid - 1;              // the old connection stops at the new end
        running.add(taken);
        return taken;
    }

    private void work() {
        byte[] buf = new byte[BUFFER];
        ByteBuffer bb = ByteBuffer.wrap(buf);
        int failures = 0;
        Piece piece = null;
        while (!stop.get() && !isCancelled()) {
            if (piece == null) {
                piece = next();
                if (piece == null) {
                    return;
                }
                failures = 0;
            }
            long start;
            long end;
            synchronized (this) {
                start = piece.pos;
                end = piece.end;
            }
            if (start > end) {
                finished(piece, -1, -1);
                piece = null;
                continue;
            }
            final Piece cur = piece;
            HttpURLConnection conn = null;
            boolean reusable = false;
            boolean viaOriginal = false;
            long rangeStart = start;
            try {
                String via = resolved;
                viaOriginal = via == null;
                try {
                    conn = opener.open(via != null ? via : url, start, end);
                } catch (Throwable t) {
                    // A link the server signed may have expired: ask the original address again.
                    resolved = null;
                    throw t;
                }
                if (via == null) {
                    resolved = conn.getURL().toString();
                }
                synchronized (this) {
                    open.add(conn);
                    piece.lastAt = System.currentTimeMillis();
                    piece.conn = conn;
                }
                if (stop.get()) {
                    return;
                }
                String range = conn.getHeaderField("Content-Range");
                if (conn.getResponseCode() != 206 || !rangeMatches(range, start, end) || !totalMatches(range)) {
                    unsupported.set(true);
                    return;
                }
                try (InputStream in = conn.getInputStream()) {
                    while (true) {
                        long limit;
                        synchronized (this) {
                            limit = piece.end - piece.pos + 1;
                        }
                        if (limit <= 0 || stop.get()) {
                            break;
                        }
                        int n = in.read(buf, 0, (int) Math.min(buf.length, limit));
                        if (n < 0) {
                            break;
                        }
                        long at;
                        synchronized (this) {
                            // A connection that took the second half may have moved the end meanwhile.
                            long room = piece.end - piece.pos + 1;
                            if (room <= 0) {
                                break;
                            }
                            n = (int) Math.min(n, room);
                            at = piece.pos;
                        }
                        bb.clear();
                        bb.limit(n);
                        while (bb.hasRemaining()) {
                            channel.write(bb, at + bb.position());
                        }
                        synchronized (this) {
                            piece.pos += n;
                        }
                        received.addAndGet(n);
                        lastByteAt = System.currentTimeMillis();
                        piece.lastAt = lastByteAt;
                        report();
                        failures = 0;
                    }
                }
                long pos;
                long pend;
                synchronized (this) {
                    pos = piece.pos;
                    pend = piece.end;
                }
                if (pos > pend) {
                    // The whole answer was read (its end was not moved): the connection can serve the next piece.
                    reusable = pend == end;
                    finished(piece, rangeStart, pend);
                    piece = null;
                } else if (pos > rangeStart) {
                    // The connection ended early: keep what arrived, fetch the rest of the piece again.
                    keep(rangeStart, pos - 1);
                }
            } catch (Throwable t) {
                if (stop.get() || isCancelled()) {
                    return;
                }
                if (DownloadResilienceHelper.isNoSpace(t)) {
                    noSpace.set(true);              // asking again cannot help
                    return;
                }
                if (t instanceof DownloadResilienceHelper.GoneException && viaOriginal) {
                    unsupported.set(true);          // the single connection tries once more, then gives up
                    return;
                }
                long pos;
                synchronized (this) {
                    pos = piece.pos;
                }
                if (pos > rangeStart) {
                    keep(rangeStart, pos - 1);
                }
                failures++;
                try {
                    Thread.sleep(Math.min(5000L, 400L * failures));
                } catch (InterruptedException e) {
                    return;
                }
            } finally {
                cur.conn = null;
                if (conn != null) {
                    synchronized (this) {
                        open.remove(conn);
                    }
                    if (!reusable) {
                        try {
                            conn.disconnect();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        }
    }

    /** The piece is complete: its last bytes are flushed to disk, then it is listed as done. */
    private void finished(Piece piece, long from, long to) {
        if (from >= 0 && to >= from) {
            keep(from, to);
        }
        synchronized (this) {
            running.remove(piece);
        }
    }

    private void keep(long from, long to) {
        try {
            channel.force(false);
            synchronized (this) {
                doneOut.write((from + " " + to + "\n").getBytes(StandardCharsets.UTF_8));
                doneOut.flush();
            }
        } catch (Throwable ignored) {
            // Not listed: the range is simply fetched again next time.
        }
    }

    private static boolean rangeMatches(String header, long start, long end) {
        // "bytes 100-199/1000"
        if (header == null) {
            return false;
        }
        String h = header.trim();
        if (!h.startsWith("bytes ")) {
            return false;
        }
        int dash = h.indexOf('-');
        int slash = h.indexOf('/');
        if (dash < 0 || slash < dash) {
            return false;
        }
        try {
            long a = Long.parseLong(h.substring(6, dash).trim());
            long b = Long.parseLong(h.substring(dash + 1, slash).trim());
            return a == start && b == end;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private boolean totalMatches(String header) {
        if (header == null) {
            return false;
        }
        int slash = header.lastIndexOf('/');
        try {
            return slash > 0 && Long.parseLong(header.substring(slash + 1).trim()) == total;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private final Object reportLock = new Object();

    private void report() {
        if (progress != null) {
            synchronized (reportLock) {
                progress.bytes(received.get(), total);
            }
        }
    }

    private void closeQuietly() {
        try {
            if (doneOut != null) {
                doneOut.close();
            }
        } catch (Throwable ignored) {
        }
        doneOut = null;
        try {
            if (channel != null) {
                channel.close();
            }
        } catch (Throwable ignored) {
        }
        channel = null;
    }
}
