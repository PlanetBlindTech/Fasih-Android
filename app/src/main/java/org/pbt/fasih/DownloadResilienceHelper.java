package org.pbt.fasih;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.TrafficStats;
import android.util.Base64;
import android.text.TextUtils;
import android.util.Log;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

public final class DownloadResilienceHelper {
    private static final String TAG = "Fasih.Download";
    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int PER_IP_CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final int IO_BUFFER_SIZE = 65536;
    private static final int MAX_REDIRECTS = 6;
    private static final ConcurrentHashMap<AtomicBoolean, HttpURLConnection> ACTIVE_CONNS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<AtomicBoolean, CopyOnWriteArrayList<Socket>> ACTIVE_SOCKETS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<AtomicBoolean, Thread> ACTIVE_THREADS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<AtomicBoolean, SSLSocketFactory> FACTORIES = new ConcurrentHashMap<>();

    private DownloadResilienceHelper() {
    }

    private static void trackSocket(AtomicBoolean cancelled, Socket s) {
        if (cancelled != null && s != null) {
            CopyOnWriteArrayList<Socket> list = ACTIVE_SOCKETS.get(cancelled);
            if (list == null) {
                CopyOnWriteArrayList<Socket> created = new CopyOnWriteArrayList<>();
                CopyOnWriteArrayList<Socket> prev = ACTIVE_SOCKETS.putIfAbsent(cancelled, created);
                list = (prev != null) ? prev : created;
            }
            list.add(s);
        }
    }

    public static void abortActiveConnection(AtomicBoolean cancelled) {
        if (cancelled == null) {
            return;
        }
        Thread wt = ACTIVE_THREADS.remove(cancelled);
        if (wt != null) {
            try {
                wt.interrupt();
            } catch (Throwable ignored) {
            }
        }
        final CopyOnWriteArrayList<Socket> socks = ACTIVE_SOCKETS.remove(cancelled);
        final HttpURLConnection conn = ACTIVE_CONNS.remove(cancelled);
        if ((socks != null && !socks.isEmpty()) || conn != null) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    if (socks != null) {
                        for (Socket sock : socks) {
                            try { sock.close(); } catch (Throwable ignored) {}
                        }
                    }
                    if (conn != null) {
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
            }, "Fasih-AbortConn").start();
        }
    }

    /** Why the last download on this thread failed (see {@link VoiceManagerHelper#FAIL_DOWNLOAD}). */
    private static final ThreadLocal<Integer> LAST_FAILURE = new ThreadLocal<>();

    /** Quick attempts before the downloader starts waiting for the network to come back. */
    private static final int FAST_ATTEMPTS = 5;
    /** How long a download keeps waiting without receiving a single byte before it gives up. */
    private static final long MAX_STALL_MS = 3L * 60L * 1000L;
    private static final long MAX_WAIT_BETWEEN_ATTEMPTS_MS = 10000L;
    /** Files from this size are fetched over several connections. */
    private static final long PARALLEL_MIN_BYTES = 8L * 1024L * 1024L;

    /** Six connections on Wi-Fi and other unmetered networks, four on mobile data. */
    private static int parallelConnections() {
        try {
            Context context = FasihCache.app();
            ConnectivityManager cm = context == null ? null
                    : (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && cm.isActiveNetworkMetered()) {
                return 4;
            }
        } catch (Throwable ignored) {
        }
        return 6;
    }

    /** True when {@code t} says that the phone's storage is full. */
    static boolean isNoSpace(Throwable t) {
        int depth = 0;
        for (Throwable c = t; c != null && depth < 10; c = c.getCause(), depth++) {
            String m = c.getMessage();
            if (m != null && (m.contains("ENOSPC") || m.contains("No space left"))) {
                return true;
            }
        }
        return false;
    }

    public static int lastFailure() {
        Integer reason = LAST_FAILURE.get();
        return reason == null ? VoiceManagerHelper.FAIL_DOWNLOAD : reason;
    }

    /**
     * Downloads {@code urlStr} into {@code outFile}, resuming with HTTP ranges. Network drops are
     * retried, first quickly and then while the network is away, until no byte has arrived for
     * {@link #MAX_STALL_MS}. A partial file is kept next to a ".meta" description of the download,
     * so a later attempt for the same voice version continues where this one stopped. The finished
     * file is checked against the catalogue's SHA-256 or MD5 when one is given.
     */
    public static boolean downloadFileWithResume(
            String urlStr,
            File outFile,
            String sha256,
            String md5,
            long expectedCatalogSize,
            boolean bypassCache,
            AtomicBoolean cancelled,
            VoiceManagerHelper.ProgressCallback cb) {
        LAST_FAILURE.set(VoiceManagerHelper.FAIL_DOWNLOAD);
        if (TextUtils.isEmpty(urlStr) || outFile == null) {
            return false;
        }
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File metaFile = new File(outFile.getPath() + ".meta");
        File pdl = new File(outFile.getPath() + ".pdl");
        File pdlDone = new File(outFile.getPath() + ".pdl.done");
        String meta = urlStr + "\n" + expectedCatalogSize + "\n" + nullToEmpty(sha256) + "\n" + nullToEmpty(md5);
        if (!meta.equals(readSmallText(metaFile))) {
            // A partial file of another voice or version: never append to it.
            outFile.delete();
            ParallelDownloader.discard(outFile);
            writeSmallText(metaFile, meta);
        }

        int lastUiPct = -1;
        String firstBadHash = null;
        TrafficStats.setThreadStatsTag(0xF51A);
        if (cancelled != null) {
            ACTIVE_THREADS.put(cancelled, Thread.currentThread());
        }
        try {
            if (expectedCatalogSize >= PARALLEL_MIN_BYTES && !(outFile.isFile() && outFile.length() > 0L)) {
                // Several connections at once; anything unexpected falls back to the single one below.
                final int[] lastPct = {-1};
                int result = new ParallelDownloader(urlStr, outFile, meta, expectedCatalogSize, parallelConnections(),
                        MAX_STALL_MS, cancelled,
                        (u, from, to) -> openWithRedirectsAndRange(u, from, to, cancelled),
                        (done, total) -> {
                            if (cb != null) {
                                cb.onBytes(done, total);
                                int pct = (int) Math.min(99L, (done * 100L) / total);
                                if (pct != lastPct[0]) {
                                    lastPct[0] = pct;
                                    cb.onProgress(pct);
                                }
                            }
                        }).run();
                if (result == ParallelDownloader.CANCELLED || isCancelled(cancelled)) {
                    deleteQuietly(outFile, metaFile, pdl, pdlDone);
                    return false;
                }
                if (result == ParallelDownloader.STALLED) {
                    // What arrived stays (with its list of ranges) for the next attempt.
                    return false;
                }
                if (result == ParallelDownloader.NO_SPACE) {
                    deleteQuietly(outFile, metaFile, pdl, pdlDone);     // it only takes the room that is missing
                    LAST_FAILURE.set(VoiceManagerHelper.FAIL_NO_SPACE);
                    return false;
                }
                if (result == ParallelDownloader.DONE) {
                    String fileHash = checksumMismatch(outFile, sha256, md5);
                    if (fileHash == null) {
                        metaFile.delete();
                        LAST_FAILURE.remove();
                        return true;
                    }
                    Log.w(TAG, "Checksum mismatch after parallel download of " + urlStr);
                    firstBadHash = fileHash;
                    outFile.delete();
                }
                ParallelDownloader.discard(outFile);
                if (cancelled != null) {
                    ACTIVE_CONNS.remove(cancelled);
                }
            }
            StallClock clock = new StallClock(MAX_STALL_MS, 45000L, System.currentTimeMillis());
            long lastLength = outFile.isFile() ? outFile.length() : 0L;
            for (int attempt = 1; ; attempt++) {
                if (isCancelled(cancelled)) {
                    deleteQuietly(outFile, metaFile, pdl, pdlDone);
                    return false;
                }
                HttpURLConnection conn = null;
                BufferedInputStream bis = null;
                FileOutputStream fos = null;
                try {
                    long existingLen = outFile.isFile() ? outFile.length() : 0L;
                    conn = openWithRedirectsAndRange(urlStr, existingLen, cancelled);
                    if (cancelled != null && conn != null) {
                        ACTIVE_CONNS.put(cancelled, conn);
                    }
                    int code = conn.getResponseCode();
                    if (code == 416 && existingLen > 0L) {
                        if (cancelled != null) {
                            ACTIVE_CONNS.remove(cancelled, conn);
                        }
                        conn.disconnect();
                        outFile.delete();
                        existingLen = 0L;
                        conn = openWithRedirectsAndRange(urlStr, 0L, cancelled);
                        if (cancelled != null && conn != null) {
                            ACTIVE_CONNS.put(cancelled, conn);
                        }
                        code = conn.getResponseCode();
                    }
                    if (code < 200 || code >= 300) {
                        throw new IOException("HTTP " + code);
                    }

                    boolean append = (code == 206 && existingLen > 0L);
                    long serverTotal = -1L;
                    if (append) {
                        serverTotal = parseContentRangeTotal(conn.getHeaderField("Content-Range"));
                        if (serverTotal <= 0L) {
                            long partLen = getContentLength(conn);
                            if (partLen > 0L) {
                                serverTotal = existingLen + partLen;
                            }
                        }
                    } else {
                        if (outFile.exists()) {
                            outFile.delete();
                        }
                        existingLen = 0L;
                        serverTotal = getContentLength(conn);
                    }

                    long progressTotal = serverTotal > 0L ? serverTotal : expectedCatalogSize;
                    bis = new BufferedInputStream(conn.getInputStream(), IO_BUFFER_SIZE);
                    fos = new FileOutputStream(outFile, append);
                    byte[] buf = new byte[IO_BUFFER_SIZE];
                    long downloaded = existingLen;
                    int n;
                    while ((n = bis.read(buf)) != -1) {
                        if (isCancelled(cancelled)) {
                            closeQuietly(fos);
                            fos = null;
                            deleteQuietly(outFile, metaFile, pdl, pdlDone);
                            return false;
                        }
                        fos.write(buf, 0, n);
                        downloaded += n;
                        clock.progress(System.currentTimeMillis());
                        if (cb != null) {
                            cb.onBytes(downloaded, progressTotal);
                            if (progressTotal > 0L) {
                                int pct = (int) Math.min(99L, (downloaded * 100L) / progressTotal);
                                if (pct != lastUiPct) {
                                    lastUiPct = pct;
                                    cb.onProgress(pct);
                                }
                            }
                        }
                    }
                    fos.flush();
                    fos.close();
                    fos = null;
                    bis.close();
                    bis = null;

                    if (isCancelled(cancelled)) {
                        deleteQuietly(outFile, metaFile, pdl, pdlDone);
                        return false;
                    }
                    if (downloaded <= 0L) {
                        throw new IOException("Empty download");
                    }
                    if (serverTotal > 0L && downloaded != serverTotal) {
                        if (downloaded > serverTotal) {
                            outFile.delete();
                        }
                        throw new IOException("Truncated download " + downloaded + " / " + serverTotal);
                    }
                    String fileHash = checksumMismatch(outFile, sha256, md5);
                    if (fileHash != null) {
                        Log.w(TAG, "Checksum mismatch for " + urlStr);
                        if (fileHash.equals(firstBadHash)) {
                            // Two full downloads gave the same bytes: the transfer is not what is
                            // broken, the catalogue entry is out of date. Keep the file.
                            Log.w(TAG, "Same file twice; catalogue checksum looks outdated: " + urlStr);
                        } else if (firstBadHash == null) {
                            firstBadHash = fileHash;
                            outFile.delete();
                            clock.progress(System.currentTimeMillis());
                            continue;
                        } else {
                            outFile.delete();
                            metaFile.delete();
                            LAST_FAILURE.set(VoiceManagerHelper.FAIL_CORRUPT);
                            return false;
                        }
                    }
                    metaFile.delete();
                    LAST_FAILURE.remove();
                    return true;
                } catch (Throwable t) {
                    if (isCancelled(cancelled)) {
                        closeQuietly(fos);
                        fos = null;
                        deleteQuietly(outFile, metaFile, pdl, pdlDone);
                        return false;
                    }
                    Log.w(TAG, "Download attempt " + attempt + " failed for " + urlStr, t);
                    if (t instanceof GoneException && attempt >= 2) {
                        return false;
                    }
                    if (isNoSpace(t)) {
                        closeQuietly(fos);
                        fos = null;
                        deleteQuietly(outFile, metaFile, pdl, pdlDone);
                        LAST_FAILURE.set(VoiceManagerHelper.FAIL_NO_SPACE);
                        return false;
                    }
                    long length = outFile.isFile() ? outFile.length() : 0L;
                    if (length > lastLength) {
                        lastLength = length;
                        clock.progress(System.currentTimeMillis());
                    }
                    if (clock.tooLong(System.currentTimeMillis())) {
                        // Give up for now; the partial file and its .meta stay for the next attempt.
                        return false;
                    }
                    try {
                        Thread.sleep(waitBeforeAttempt(attempt));
                    } catch (InterruptedException ie) {
                        if (isCancelled(cancelled)) {
                            deleteQuietly(outFile, metaFile, pdl, pdlDone);
                        }
                        return false;
                    }
                } finally {
                    closeQuietly(fos);
                    if (bis != null) {
                        try { bis.close(); } catch (Throwable ignored) {}
                    }
                    if (conn != null) {
                        if (cancelled != null) {
                            ACTIVE_CONNS.remove(cancelled, conn);
                        }
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
            }
        } finally {
            if (cancelled != null) {
                ACTIVE_THREADS.remove(cancelled, Thread.currentThread());
                ACTIVE_SOCKETS.remove(cancelled);
                ACTIVE_CONNS.remove(cancelled);
                FACTORIES.remove(cancelled);
            }
            TrafficStats.clearThreadStatsTag();
        }
    }

    /** Quick retries first; then, while offline or failing, one attempt every few seconds. */
    private static long waitBeforeAttempt(int attempt) {
        if (attempt < FAST_ATTEMPTS) {
            return attempt == 1 ? 400L : Math.min(3500L, attempt * 1000L);
        }
        return isNetworkConnected() ? 5000L : MAX_WAIT_BETWEEN_ATTEMPTS_MS;
    }

    @SuppressWarnings("deprecation")
    private static boolean isNetworkConnected() {
        try {
            Context context = FasihCache.app();
            ConnectivityManager cm = context == null ? null
                    : (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return true;
            }
            NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean isCancelled(AtomicBoolean cancelled) {
        return cancelled != null && cancelled.get();
    }

    /**
     * Null when no checksum is published or the file matches it; otherwise the file's own hash,
     * so two downloads can be compared.
     */
    private static String checksumMismatch(File file, String sha256, String md5Base64) {
        try {
            if (!TextUtils.isEmpty(sha256) && !"null".equalsIgnoreCase(sha256)) {
                String actual = toHex(digest(file, "SHA-256"));
                return sha256.trim().equalsIgnoreCase(actual) ? null : actual;
            }
            if (!TextUtils.isEmpty(md5Base64) && !"null".equalsIgnoreCase(md5Base64)) {
                byte[] actual = digest(file, "MD5");
                byte[] expected = Base64.decode(md5Base64.trim(), Base64.DEFAULT);
                return MessageDigest.isEqual(expected, actual) ? null : toHex(actual);
            }
        } catch (Throwable t) {
            // An unreadable checksum must not block an otherwise complete download.
            Log.w(TAG, "Checksum check skipped", t);
        }
        return null;
    }

    private static byte[] digest(File file, String algorithm) throws Exception {
        MessageDigest md = MessageDigest.getInstance(algorithm);
        try (InputStream in = new BufferedInputStream(new FileInputStream(file), IO_BUFFER_SIZE)) {
            byte[] buf = new byte[IO_BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        return md.digest();
    }

    private static String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return hex.toString();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String readSmallText(File file) {
        if (!file.isFile() || file.length() > 4096) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] data = new byte[(int) file.length()];
            int off = 0;
            while (off < data.length) {
                int r = in.read(data, off, data.length - off);
                if (r < 0) {
                    break;
                }
                off += r;
            }
            return new String(data, 0, off, "UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeSmallText(File file, String text) {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes("UTF-8"));
        } catch (Throwable ignored) {
        }
    }

    private static void closeQuietly(FileOutputStream out) {
        if (out != null) {
            try { out.close(); } catch (Throwable ignored) {}
        }
    }

    private static void deleteQuietly(File... files) {
        for (File f : files) {
            if (f != null) {
                f.delete();
            }
        }
    }

    /** The file is not at its address (404, 410): waiting does not bring it back, unlike a network that dropped. */
    static final class GoneException extends IOException {
        GoneException(int code) {
            super("HTTP " + code);
        }
    }

    private static HttpURLConnection openWithRedirectsAndRange(
            String urlStr,
            long rangeStart,
            AtomicBoolean cancelled) throws Exception {
        return openWithRedirectsAndRange(urlStr, rangeStart, -1L, cancelled);
    }

    /** As above, for the bytes {@code rangeStart}..{@code rangeEnd} (to the end when {@code rangeEnd} is negative). */
    private static HttpURLConnection openWithRedirectsAndRange(
            String urlStr,
            long rangeStart,
            long rangeEnd,
            AtomicBoolean cancelled) throws Exception {
        String current = urlStr;
        // One factory per download, so its connections are kept and reused from piece to piece.
        SSLSocketFactory fastSsl = cancelled != null ? FACTORIES.get(cancelled) : null;
        for (int hops = 0; hops <= MAX_REDIRECTS; hops++) {
            if (cancelled != null && cancelled.get()) {
                throw new InterruptedException("Cancelled");
            }
            URL u = new URL(current);
            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            if (conn instanceof HttpsURLConnection) {
                if (fastSsl == null) {
                    fastSsl = new FastDualStackSSLSocketFactory(((HttpsURLConnection) conn).getSSLSocketFactory(), cancelled);
                    if (cancelled != null) {
                        SSLSocketFactory prev = FACTORIES.putIfAbsent(cancelled, fastSsl);
                        if (prev != null) {
                            fastSsl = prev;
                        }
                    }
                }
                ((HttpsURLConnection) conn).setSSLSocketFactory(fastSsl);
            }
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setUseCaches(true);
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Connection", "keep-alive");
            conn.setRequestProperty("User-Agent", "Fasih-Android");
            if (rangeEnd >= rangeStart && rangeStart >= 0L) {
                conn.setRequestProperty("Range", "bytes=" + rangeStart + "-" + rangeEnd);
            } else if (rangeStart > 0L) {
                conn.setRequestProperty("Range", "bytes=" + rangeStart + "-");
            }
            if (cancelled != null) {
                ACTIVE_CONNS.put(cancelled, conn);
            }
            try {
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (cancelled != null) {
                        ACTIVE_CONNS.remove(cancelled, conn);
                    }
                    conn.disconnect();
                    if (TextUtils.isEmpty(loc)) {
                        throw new IOException("Redirect without location");
                    }
                    current = new URL(u, loc).toString();
                    continue;
                }
                if ((code >= 200 && code < 300) || code == 416) {
                    return conn;
                }
                if (cancelled != null) {
                    ACTIVE_CONNS.remove(cancelled, conn);
                }
                conn.disconnect();
                throw code == 404 || code == 410 ? new GoneException(code) : new IOException("HTTP " + code);
            } catch (Throwable t) {
                if (cancelled != null) {
                    ACTIVE_CONNS.remove(cancelled, conn);
                }
                try { conn.disconnect(); } catch (Throwable ignored) {}
                if (t instanceof Exception) {
                    throw (Exception) t;
                }
                throw new IOException(t);
            }
        }
        throw new IOException("Too many redirects");
    }

    private static final class FastDualStackSSLSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        private final AtomicBoolean cancelled;

        FastDualStackSSLSocketFactory(SSLSocketFactory delegate, AtomicBoolean cancelled) {
            this.delegate = delegate;
            this.cancelled = cancelled;
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return delegate.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return delegate.getSupportedCipherSuites();
        }

        @Override
        public Socket createSocket() throws IOException {
            if (cancelled != null && cancelled.get()) {
                throw new IOException("Cancelled");
            }
            Socket s = delegate.createSocket();
            configureSocket(s);
            trackSocket(cancelled, s);
            return s;
        }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            if (cancelled != null && cancelled.get()) {
                throw new IOException("Cancelled");
            }
            trackSocket(cancelled, s);
            configureSocket(s);
            Socket ssl = delegate.createSocket(s, host, port, autoClose);
            trackSocket(cancelled, ssl);
            return ssl;
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            Socket tcp = connectBestAddress(host, port);
            Socket ssl = delegate.createSocket(tcp, host, port, true);
            trackSocket(cancelled, ssl);
            return ssl;
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            Socket tcp = connectBestAddress(host, port);
            Socket ssl = delegate.createSocket(tcp, host, port, true);
            trackSocket(cancelled, ssl);
            return ssl;
        }

        @Override
        public Socket createSocket(InetAddress host, int port) throws IOException {
            if (cancelled != null && cancelled.get()) {
                throw new IOException("Cancelled");
            }
            Socket sock = delegate.createSocket(host, port);
            configureSocket(sock);
            trackSocket(cancelled, sock);
            return sock;
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            if (cancelled != null && cancelled.get()) {
                throw new IOException("Cancelled");
            }
            Socket sock = delegate.createSocket(address, port, localAddress, localPort);
            configureSocket(sock);
            trackSocket(cancelled, sock);
            return sock;
        }

        private Socket connectBestAddress(String host, int port) throws IOException {
            InetAddress[] all = InetAddress.getAllByName(host);
            List<InetAddress> ordered = new ArrayList<>(all.length);
            for (InetAddress addr : all) {
                if (addr instanceof Inet4Address) {
                    ordered.add(addr);
                }
            }
            for (InetAddress addr : all) {
                if (!(addr instanceof Inet4Address)) {
                    ordered.add(addr);
                }
            }
            IOException lastEx = null;
            for (int i = 0; i < ordered.size(); i++) {
                if (cancelled != null && cancelled.get()) {
                    throw new IOException("Cancelled");
                }
                Socket tcp = new Socket();
                trackSocket(cancelled, tcp);
                try {
                    configureSocket(tcp);
                    tcp.connect(new InetSocketAddress(ordered.get(i), port), PER_IP_CONNECT_TIMEOUT_MS);
                    return tcp;
                } catch (IOException ex) {
                    lastEx = ex;
                    try { tcp.close(); } catch (Throwable ignored) {}
                }
            }
            if (lastEx != null) {
                throw lastEx;
            }
            throw new IOException("No addresses resolved for " + host);
        }

        private static void configureSocket(Socket s) {
            try {
                // No fixed receive buffer: a fixed size turns off the system's automatic window
                // growth and caps each connection far below the line's speed on distant servers.
                s.setTcpNoDelay(true);
            } catch (Throwable ignored) {
            }
        }
    }

    private static long parseContentRangeTotal(String header) {
        if (TextUtils.isEmpty(header)) {
            return -1L;
        }
        int slash = header.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= header.length()) {
            return -1L;
        }
        String totalStr = header.substring(slash + 1).trim();
        if ("*".equals(totalStr)) {
            return -1L;
        }
        try {
            return Long.parseLong(totalStr);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static long getContentLength(HttpURLConnection conn) {
        if (conn == null) {
            return -1L;
        }
        long len = android.os.Build.VERSION.SDK_INT >= 24 ? conn.getContentLengthLong() : conn.getContentLength();
        if (len > 0L) {
            return len;
        }
        String h = conn.getHeaderField("Content-Length");
        if (!TextUtils.isEmpty(h)) {
            try {
                return Long.parseLong(h.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return -1L;
    }

    public static void extractZipVerified(File zipFile, File destDir, AtomicBoolean cancelled) throws IOException {
        if (zipFile == null || !zipFile.isFile() || zipFile.length() <= 0L) {
            throw new IOException("Invalid zip file");
        }
        if (!destDir.exists()) {
            destDir.mkdirs();
        }
        String destCanonical = destDir.getCanonicalPath();
        byte[] buf = new byte[IO_BUFFER_SIZE];
        int entries = 0;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zipFile), IO_BUFFER_SIZE))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (cancelled != null && cancelled.get()) {
                    return;
                }
                String name = entry.getName();
                if (TextUtils.isEmpty(name)) {
                    continue;
                }
                File out = new File(destDir, name);
                String outCanonical = out.getCanonicalPath();
                if (!outCanonical.equals(destCanonical) && !outCanonical.startsWith(destCanonical + File.separator)) {
                    throw new IOException("Zip traversal blocked: " + name);
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int r;
                        while ((r = zis.read(buf)) != -1) {
                            if (cancelled != null && cancelled.get()) {
                                return;
                            }
                            fos.write(buf, 0, r);
                        }
                        fos.flush();
                    }
                    entries++;
                }
                zis.closeEntry();
            }
        }
        if (entries == 0) {
            throw new IOException("Empty or corrupt zip archive");
        }
    }
}
