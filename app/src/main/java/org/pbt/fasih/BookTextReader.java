package org.pbt.fasih;

import android.content.Context;
import android.net.Uri;
import android.text.Html;
import android.util.Log;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The text of a book or document, for Convert text to audio (Fasih 2.2's book_text): plain text, Word (.docx),
 * OpenDocument (.odt), EPUB, FictionBook (.fb2), web pages, Markdown and RTF. Paragraphs end in a new line.
 */
final class BookTextReader {
    private static final String TAG = "Fasih.BookText";
    private static final long MAX_BYTES = 64L * 1024 * 1024;

    private BookTextReader() {
    }

    /** The text, or null when the file cannot be read or holds no text. */
    static String read(Context context, Uri uri, String name) throws Exception {
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".txt") || lower.endsWith(".docx") || lower.isEmpty() && !isZip(context, uri)) {
            return clean(DiacritizeActivity.readText(context, uri, name));
        }
        Source book = () -> context.getContentResolver().openInputStream(uri);
        if (lower.endsWith(".epub")) {
            return clean(epub(book));
        }
        if (lower.endsWith(".odt")) {
            return clean(odt(book));
        }
        byte[] raw = bytes(context, uri);
        if (raw == null) {
            return null;
        }
        boolean zip = raw.length > 4 && raw[0] == 'P' && raw[1] == 'K';
        String text;
        if (lower.endsWith(".fb2")) {
            text = fb2(raw);
        } else if (lower.endsWith(".htm") || lower.endsWith(".html") || lower.endsWith(".xhtml")) {
            text = html(decode(raw));
        } else if (lower.endsWith(".md") || lower.endsWith(".markdown")) {
            text = markdown(decode(raw));
        } else if (lower.endsWith(".rtf")) {
            text = rtf(new String(raw, StandardCharsets.ISO_8859_1));
        } else if (zip) {
            raw = null;                                    // read again below, a part at a time
            text = epub(book);
            if (text == null) {
                text = odt(book);
            }
            if (text == null) {
                text = DiacritizeActivity.readText(context, uri, name + ".docx");
            }
        } else {
            text = DiacritizeActivity.readText(context, uri, name);
        }
        return clean(text);
    }

    private static boolean isZip(Context context, Uri uri) {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            return in != null && in.read() == 'P' && in.read() == 'K';
        } catch (Throwable t) {
            return false;
        }
    }

    private static byte[] bytes(Context context, Uri uri) throws Exception {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            return in == null ? null : readAll(in);
        }
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[64 * 1024];
        int n;
        while ((n = in.read(b)) > 0) {
            buf.write(b, 0, n);
            if (buf.size() > MAX_BYTES) {
                return null;
            }
        }
        return buf.toByteArray();
    }

    private static String decode(byte[] raw) {
        return DiacritizeActivity.decodeText(raw);
    }

    /** Opens the book from its start; each reading of a zip goes through it once. */
    private interface Source {
        InputStream open() throws Exception;
    }

    /** What is done with one file of a zip. */
    private interface Part {
        void read(String name, byte[] data);
    }

    /**
     * Goes through a zip and reads only the files {@code wanted}, one at a time: a book's pictures and fonts, often
     * most of it, never come into memory.
     */
    private static void unzip(Source book, Set<String> wanted, Part part) throws Exception {
        Set<String> left = new HashSet<>(wanted);
        InputStream in = book.open();
        if (in == null) {
            return;
        }
        try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(in, 64 * 1024))) {
            ZipEntry e;
            while (!left.isEmpty() && (e = z.getNextEntry()) != null) {
                if (e.isDirectory() || !left.remove(e.getName())) {
                    continue;
                }
                byte[] data = readAll(z);
                if (data == null) {
                    Log.w(TAG, "A part of the book is too large to read");
                    continue;
                }
                part.read(e.getName(), data);
            }
        } catch (IOException e) {
            Log.w(TAG, "The book is damaged: what came before is read", e);
        }
    }

    private static byte[] unzipOne(Source book, String name) throws Exception {
        byte[][] found = new byte[1][];
        unzip(book, Collections.singleton(name), (n, data) -> found[0] = data);
        return found[0];
    }

    /** Paragraph and line ends of (X)HTML as new lines, the rest as text. */
    static String html(String html) {
        if (html == null) {
            return null;
        }
        // The page's own line breaks are only spaces: each new line is a paragraph of the audio.
        String s = html.replaceAll("(?is)<(script|style|head|noscript)\\b.*?</\\1>", " ")
                .replaceAll("(?is)<!--.*?-->", " ")
                .replaceAll("(?is)<a\\b[^>]*(noteref|footnote-ref|backlink|footnote-back)[^>]*>.*?</a>", "")
                .replaceAll("\\s+", " ")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</?(p|div|h[1-6]|li|tr|td|th|dt|dd|pre|table|ul|ol|blockquote|section|article|title"
                        + "|figcaption|caption)\\b[^>]*>|<hr\\b[^>]*>", "\n");
        s = s.replaceAll("<[^>]+>", "");
        return Html.fromHtml(s.replace("<", "&lt;").replace("\n", "<br>")).toString();
    }

    private static String epub(Source book) throws Exception {
        byte[] container = unzipOne(book, "META-INF/container.xml");
        if (container == null) {
            return null;
        }
        Matcher m = Pattern.compile("full-path=\"([^\"]+)\"").matcher(new String(container, StandardCharsets.UTF_8));
        if (!m.find()) {
            return null;
        }
        String opfPath = m.group(1);
        byte[] opfRaw = unzipOne(book, opfPath);
        if (opfRaw == null) {
            return null;
        }
        String opf = new String(opfRaw, StandardCharsets.UTF_8);
        String base = opfPath.contains("/") ? opfPath.substring(0, opfPath.lastIndexOf('/') + 1) : "";
        Map<String, String> items = new HashMap<>();
        Matcher it = Pattern.compile("<item\\b[^>]*>").matcher(opf);
        while (it.find()) {
            String tag = it.group();
            String id = attr(tag, "id");
            String href = attr(tag, "href");
            if (id != null && href != null) {
                int hash = href.indexOf('#');      // a place in the page: the whole page is read
                items.put(id, base + Uri.decode(hash >= 0 ? href.substring(0, hash) : href));
            }
        }
        List<String> order = new ArrayList<>();
        Matcher ref = Pattern.compile("<itemref\\b[^>]*idref=\"([^\"]+)\"").matcher(opf);
        while (ref.find()) {
            String path = items.get(ref.group(1));
            if (path != null) {
                order.add(normalize(path));
            }
        }
        // The pages in the order of the file, each kept as its text only, then read in the order of the book.
        Map<String, String> pages = new HashMap<>();
        unzip(book, new HashSet<>(order), (name, data) -> pages.put(name, html(new String(data, StandardCharsets.UTF_8))));
        StringBuilder out = new StringBuilder();
        for (String path : order) {
            String page = pages.get(path);
            if (page != null) {
                out.append(page).append('\n');
            }
        }
        return out.length() > 0 ? out.toString() : null;
    }

    private static String normalize(String path) {
        List<String> parts = new ArrayList<>();
        for (String p : path.split("/")) {
            if (p.equals("..")) {
                if (!parts.isEmpty()) {
                    parts.remove(parts.size() - 1);
                }
            } else if (!p.isEmpty() && !p.equals(".")) {
                parts.add(p);
            }
        }
        return android.text.TextUtils.join("/", parts);
    }

    private static String attr(String tag, String name) {
        Matcher m = Pattern.compile("\\b" + name + "=\"([^\"]*)\"").matcher(tag);
        return m.find() ? m.group(1) : null;
    }

    private static String odt(Source book) throws Exception {
        byte[] content = unzipOne(book, "content.xml");
        if (content == null) {
            return null;
        }
        // White space is one space, as in any XML text. Footnotes and comments sit inside the sentence they belong
        // to, and deleted text of tracked changes is kept apart: none of them is the text to read.
        String xml = new String(content, StandardCharsets.UTF_8)
                .replaceAll(">\\s*\\n\\s*<", "><").replaceAll("\\s+", " ")
                .replaceAll("(?s)<text:note\\b.*?</text:note>|<office:annotation\\b.*?</office:annotation>"
                        + "|<text:tracked-changes\\b.*?</text:tracked-changes>", "")
                .replaceAll("</text:(p|h)>", "\n").replace("<text:line-break/>", "\n").replace("<text:tab/>", "\t")
                .replaceAll("<text:s(?: text:c=\"\\d+\")?/>", " ");
        return Html.fromHtml(xml.replaceAll("<[^>]+>", "").replace("\n", "<br>")).toString();
    }

    private static String fb2(byte[] raw) {
        try {
            XmlPullParser p = XmlPullParserFactory.newInstance().newPullParser();
            p.setInput(new ByteArrayInputStream(raw), null);
            StringBuilder out = new StringBuilder();
            boolean body = false;
            for (int e = p.getEventType(); e != XmlPullParser.END_DOCUMENT; e = p.next()) {
                if (e == XmlPullParser.START_TAG && "body".equals(p.getName())) {
                    body = true;
                } else if (e == XmlPullParser.END_TAG && "body".equals(p.getName())) {
                    body = false;
                } else if (e == XmlPullParser.END_TAG && body && ("p".equals(p.getName()) || "title".equals(p.getName())
                        || "v".equals(p.getName()) || "subtitle".equals(p.getName()) || "td".equals(p.getName())
                        || "th".equals(p.getName()) || "text-author".equals(p.getName()))) {
                    out.append('\n');
                } else if (e == XmlPullParser.TEXT && body) {
                    out.append(p.getText());
                }
            }
            return out.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String markdown(String md) {
        if (md == null) {
            return null;
        }
        // A table's cells each on a line, like Word's; its |---| line and the footnote marks [^1] go.
        return md.replaceAll("(?m)^[ \\t]*\\|?[ \\t]*:?-{3,}:?[ \\t]*(\\|[ \\t]*:?-{3,}:?[ \\t]*)*\\|?[ \\t]*$", "")
                .replaceAll("(?m)^[ \\t]*\\|[ \\t]*|[ \\t]*\\|[ \\t]*$", "")
                .replaceAll("(?<!\\\\)[ \\t]*\\|[ \\t]*", "\n")
                .replaceAll("(?m)^\\[\\^[^\\]]+\\]:\\s*", "")
                .replaceAll("\\[\\^[^\\]]+\\]", "")
                .replaceAll("(?m)^\\s{0,3}#{1,6}\\s*", "")
                .replaceAll("(?m)^\\s*[-*+]\\s+", "")
                .replaceAll("(?m)^\\s*>\\s?", "")
                .replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1")
                .replaceAll("(\\*\\*|\\*|`{1,3}|~~)(?=\\S)(.+?)(?<=\\S)\\1", "$2")
                // an underscore inside a word (my_file_name) is part of it
                .replaceAll("(?<![\\p{L}\\p{N}_])(__|_)(?=\\S)(.+?)(?<=\\S)\\1(?![\\p{L}\\p{N}_])", "$2")
                .replaceAll("(?m)^\\s*(```|~~~).*$", "");
    }

    /** RTF: \par and \line are new lines, \'hh is a byte of the document's code page (Arabic Windows by default), \\uN a character. */
    private static String rtf(String rtf) {
        StringBuilder out = new StringBuilder();
        java.nio.charset.Charset cp = java.nio.charset.Charset.forName("windows-1256");
        Matcher cpm = Pattern.compile("\\\\ansicpg(\\d+)").matcher(rtf);
        if (cpm.find()) {
            try {
                cp = java.nio.charset.Charset.forName("windows-" + cpm.group(1));
            } catch (Throwable ignored) {
            }
        }
        ByteArrayOutputStream pending = new ByteArrayOutputStream();
        int depth = 0;
        int skipDepth = -1;
        int skipChars = 0;
        int uc = 1;
        int i = 0;
        int n = rtf.length();
        while (i < n) {
            char c = rtf.charAt(i);
            if (c == '{') {
                depth++;
                i++;
                if (i + 1 < n && rtf.charAt(i) == '\\' && rtf.charAt(i + 1) == '*' && skipDepth < 0) {
                    skipDepth = depth;
                }
                continue;
            }
            if (c == '}') {
                if (skipDepth == depth) {
                    skipDepth = -1;
                }
                depth--;
                i++;
                continue;
            }
            if (c == '\\' && i + 1 < n) {
                char d = rtf.charAt(i + 1);
                if (d == '\'' && i + 3 < n) {
                    if (skipDepth < 0 && skipChars-- <= 0) {
                        try {
                            pending.write(Integer.parseInt(rtf.substring(i + 2, i + 4), 16));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    i += 4;
                    continue;
                }
                flush(out, pending, cp);
                if (d == '\\' || d == '{' || d == '}') {
                    if (skipDepth < 0) {
                        out.append(d);
                    }
                    i += 2;
                    continue;
                }
                int j = i + 1;
                while (j < n && Character.isLetter(rtf.charAt(j))) {
                    j++;
                }
                String word = rtf.substring(i + 1, j);
                if (word.isEmpty()) {          // a control symbol: \~ a space that does not break, \<new line> a paragraph
                    if (skipDepth < 0 && d == '~') {
                        out.append(' ');
                    } else if (skipDepth < 0 && (d == '\n' || d == '\r')) {
                        out.append('\n');
                    }
                    i += 2;
                    continue;
                }
                int k = j;
                if (k < n && (rtf.charAt(k) == '-' || Character.isDigit(rtf.charAt(k)))) {
                    k++;
                    while (k < n && Character.isDigit(rtf.charAt(k))) {
                        k++;
                    }
                }
                String num = rtf.substring(j, k);
                if (k < n && rtf.charAt(k) == ' ') {
                    k++;
                }
                if (skipDepth < 0) {
                    if (word.equals("par") || word.equals("line") || word.equals("cell") || word.equals("row")
                            || word.equals("nestcell") || word.equals("page") || word.equals("sect")) {
                        out.append('\n');
                    } else if (word.equals("uc") && !num.isEmpty()) {
                        uc = Integer.parseInt(num);
                    } else if (word.equals("tab")) {
                        out.append('\t');
                    } else if (word.equals("u") && !num.isEmpty()) {
                        int code = Integer.parseInt(num);
                        out.append((char) (code < 0 ? code + 65536 : code));
                        skipChars = uc;
                    } else if (word.equals("fonttbl") || word.equals("colortbl") || word.equals("stylesheet")
                            || word.equals("info") || word.equals("pict")
                            || i > 0 && rtf.charAt(i - 1) == '{' && RTF_NOT_TEXT.contains(word)) {
                        skipDepth = depth;
                    }
                }
                i = k;
                continue;
            }
            if (c == '\r' || c == '\n') {
                i++;
                continue;
            }
            if (skipDepth < 0) {
                flush(out, pending, cp);
                if (skipChars > 0) {
                    skipChars--;
                } else {
                    out.append(c);
                }
            }
            i++;
        }
        flush(out, pending, cp);
        return out.toString();
    }

    /** Groups of an RTF that are not the body's text: footnotes, headers and footers. */
    private static final java.util.Set<String> RTF_NOT_TEXT = new java.util.HashSet<>(java.util.Arrays.asList(
            "footnote", "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf"));

    private static void flush(StringBuilder out, ByteArrayOutputStream pending, java.nio.charset.Charset cp) {
        if (pending.size() > 0) {
            out.append(new String(pending.toByteArray(), cp));
            pending.reset();
        }
    }

    private static String clean(String text) {
        if (text == null || binary(text)) {
            return null;
        }
        String t = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u00A0', ' ').replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "\n")
                .replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").trim();
        return t.isEmpty() ? null : t;
    }

    /** A file that is not text (a PDF, a picture, an old Word file...) read as text: control characters, or a PDF's start. */
    private static boolean binary(String text) {
        if (text.startsWith("%PDF-")) {
            return true;
        }
        int bad = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 && c != '\t' && c != '\n' && c != '\r' && c != '\f' && c != 0x0B) {
                bad++;
            }
        }
        return bad > 0 && bad * 100 > text.length();
    }
}
