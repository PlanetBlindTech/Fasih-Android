package org.pbt.fasih;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Convert text to audio, the work itself: Fasih reads the text piece by piece into WAV files, which are joined into
 * one WAV, M4A or Opus file. Runs in {@link BackgroundJobService}, so it goes on when the page is left.
 */
final class AudioConverter {
    /**
     * The silence between sentences and between paragraphs is chosen on the page. VOICE_PAUSE leaves the
     * pauses the voice makes when it speaks (its own silence at the end, nothing added); a number of milliseconds is
     * the whole silence heard there: the voice's own trailing silence is trimmed and exactly that much is put in its
     * place.
     */
    static final int VOICE_PAUSE = -1;
    static final int[] PAUSE_CHOICES = {VOICE_PAUSE, 100, 200, 300, 400, 500, 600, 750, 1000, 1500, 2000, 3000};
    static final String PREF_SENTENCE_PAUSE = "convert_sentence_pause_ms";
    static final String PREF_PARAGRAPH_PAUSE = "convert_paragraph_pause_ms";
    static final int DEFAULT_SENTENCE_PAUSE = VOICE_PAUSE;
    static final int DEFAULT_PARAGRAPH_PAUSE = 600;
    /** Samples this close to zero at the end of a piece are its silence (about -50 dB). */
    private static final int QUIET = 96;
    /** Kept of that silence, so the voice's last sound fades out as it does when it speaks. */
    private static final int KEEP_MS = 20;
    private static final int PIECE_CHARS = 320;
    private static final int PIECE_ATTEMPTS = 4;
    /**
     * The same for a Phonon voice, which takes a third of its speech's time to make it: the screen reader would wait ten
     * seconds for a piece of the usual length.
     */
    private static final int SLOW_PIECE_CHARS = 120;
    /** The kind of a piece after which its sentence or paragraph goes on: the pause of its last mark is in its sound. */
    static final String GOES_ON = "c";

    private AudioConverter() {
    }

    /**
     * The folder of the converted file (shared through the FileProvider as "converted"). Not in the cache: Android
     * empties an app's cache when storage runs low, and the file was gone while its page still offered to play it.
     */
    static File folder(Context context) {
        return new File(context.getFilesDir(), "converted");
    }

    /** A file name from the first three words of the text, without punctuation; else the plain default name. */
    static String nameFor(Context context, String text) {
        StringBuilder out = new StringBuilder();
        int words = 0;
        // Only the beginning is looked at: a whole book would be cut into its words here, on the main thread.
        for (String w : text.substring(0, Math.min(text.length(), 2000)).split("\\s+")) {
            String clean = w.replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
            if (clean.isEmpty()) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(clean);
            if (++words == 3) {
                break;
            }
        }
        String name = out.toString().trim();
        if (name.length() > 60) {
            name = name.substring(0, 60).trim();
        }
        return name.isEmpty() ? context.getString(R.string.convert_default_name) : name;
    }

    /** Converts {@code text} into {@code out}; false when it failed or was cancelled (nothing is then left). */
    static boolean run(Context app, String text, String format, ConvertSettings own, File out,
                       BackgroundJobService.Job job) throws Exception {
        // One conversion at a time in the whole app: a second one could never share the engine or the folder.
        if (!RUNNING.tryLock()) {
            throw new IOException("another conversion is running");
        }
        try {
            return runLocked(app, text, format, own, out, job);
        } finally {
            RUNNING.unlock();
        }
    }

    private static final java.util.concurrent.locks.ReentrantLock RUNNING = new java.util.concurrent.locks.ReentrantLock();

    private static boolean runLocked(Context app, String text, String format, ConvertSettings own, File out,
                                     BackgroundJobService.Job job) throws Exception {
        try {
            // The conversion's own thread: above ordinary background work.
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND);
        } catch (Throwable ignored) {
        }
        // A folder of its own for this conversion: nothing else ever writes to it or deletes it while it runs.
        File parentDir = new File(app.getCacheDir(), "convert");
        deleteAll(parentDir);           // what an earlier conversion left (only one conversion runs at a time)
        File dir = new File(parentDir, "run-" + System.nanoTime());
        if (!dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("could not make " + dir);
        }
        File tmp = new File(dir, "out." + format);
        final CountDownLatch[] ready = {new CountDownLatch(1)};
        final boolean[] readyOk = {false};
        final CountDownLatch[] pending = {null};
        final String[] expected = {null};
        final boolean[] pendingOk = {false};
        final String[] outcome = {null};
        TextToSpeech tts = new TextToSpeech(app, status -> {
            readyOk[0] = status == TextToSpeech.SUCCESS;
            ready[0].countDown();
        }, app.getPackageName());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
            }

            @Override
            public void onDone(String id) {
                finish(id, true);
            }

            @Override
            public void onError(String id) {
                finish(id, false, "error");
            }

            @Override
            public void onError(String id, int errorCode) {
                finish(id, false, "error " + errorCode);
            }

            @Override
            public void onStop(String id, boolean interrupted) {
                finish(id, false, STOPPED + " (interrupted " + interrupted + ")");
            }

            private void finish(String id, boolean ok) {
                finish(id, ok, "done");
            }

            private void finish(String id, boolean ok, String how) {
                // Only the piece being waited for: a late answer for an earlier attempt is ignored.
                CountDownLatch l = pending[0];
                if (l != null && id != null && id.equals(expected[0])) {
                    pendingOk[0] = ok;
                    outcome[0] = how;
                    l.countDown();
                }
            }
        });
        job.onCancel = () -> {
            try {
                tts.stop();
            } catch (Throwable ignored) {
            }
            CountDownLatch l = pending[0];
            if (l != null) {
                l.countDown();
            }
            ready[0].countDown();
        };
        AudioFileWriter writer = null;
        boolean ok = false;
        final int[] counter = {0};
        final StringBuilder leftOut = new StringBuilder();
        try {
            if (!ready[0].await(60, TimeUnit.SECONDS) || !readyOk[0]) {
                if (job.isCancelled()) {
                    return false;
                }
                throw new IOException("speech engine not ready (" + (readyOk[0] ? "timeout" : "init error") + ")");
            }
            if (job.isCancelled()) {
                return false;
            }
            // Short pieces (a sentence or two): the engine is shared with the screen reader, which waits at
            // most for one piece; and a piece that fails is asked again without losing much.
            android.content.SharedPreferences prefs = android.preference.PreferenceManager.getDefaultSharedPreferences(app);
            final int sentencePause = validPause(prefs.getInt(PREF_SENTENCE_PAUSE, DEFAULT_SENTENCE_PAUSE));
            final int paragraphPause = validPause(prefs.getInt(PREF_PARAGRAPH_PAUSE, DEFAULT_PARAGRAPH_PAUSE));
            // "Longest piece of a sentence" applies here too (0: a sentence is never cut)
            int limit = PieceLimit.get(app);
            List<String[]> parts = pieces(text, limit <= 0 ? PieceLimit.MAX : Math.max(PIECE_CHARS / 2, limit));
            if (sentencePause != VOICE_PAUSE) {
                parts = bySentence(parts);      // a chosen silence after every sentence: one sentence per request
            }
            if (isSlow(own != null ? own.primary : VoiceSelectorHelper.getDefaultPrimaryVoice(app))
                    || isSlow(own != null ? own.secondary : VoiceSelectorHelper.resolveSecondaryVoice(app))
                    || ScriptVoices.present(text) && anySlow(ScriptVoices.inUse(app))) {
                parts = shorter(parts, SLOW_PIECE_CHARS, sentencePause == VOICE_PAUSE);
            }
            long total = 0;
            for (String[] p : parts) {
                total += p[0].length();
            }
            final boolean[] goesOn = {false};
            final Synth synth = (piece, wav, attempts, stopsAllowed) -> {
                String why = null;
                int stops = 0;
                boolean stopped = false;
                for (int attempt = 1; (attempt <= attempts || stopped) && !job.isCancelled(); attempt++) {
                    if (stopped) {
                        // A screen reader stops the speech of every app when it goes on to the next item, this piece too.
                        // Nothing is wrong with the piece: it is asked for again, as often as it takes.
                        attempt--;
                        stopped = false;
                        if (++stops >= stopsAllowed) {
                            return why;
                        }
                        Thread.sleep(Math.min(1000L, 150L * stops));
                    } else if (attempt > 1) {
                        // Growing waits: an engine that is loading a voice again is ready by then.
                        Thread.sleep(Math.min(8000L, 1000L << (attempt - 2)));
                    }
                    wav.delete();
                    String id = "fasih-convert-" + (++counter[0]);
                    CountDownLatch latch = new CountDownLatch(1);
                    expected[0] = id;
                    pendingOk[0] = false;
                    outcome[0] = null;
                    pending[0] = latch;
                    Bundle params = new Bundle();
                    params.putBoolean(ConvertSettings.EXTRA_CONVERTING, true);
                    params.putBoolean(ConvertSettings.EXTRA_GOES_ON, goesOn[0]);
                    if (own != null) {
                        params.putBundle(ConvertSettings.EXTRA, own.toBundle());
                    }
                    RHVoiceService.takeLastFailure();
                    RHVoiceService.takePieceLost();
                    RHVoiceService.takePieceStopped();
                    if (tts.synthesizeToFile(piece, params, wav, id) != TextToSpeech.SUCCESS) {
                        pending[0] = null;
                        why = "refused by Android's speech service";
                        continue;
                    }
                    if (!latch.await(10, TimeUnit.MINUTES)) {
                        pending[0] = null;
                        tts.stop();
                        why = "no answer in 10 minutes";
                        continue;
                    }
                    pending[0] = null;
                    if (pendingOk[0]) {
                        boolean lost = RHVoiceService.takePieceLost();
                        if (wav.isFile() && !lost) {
                            return null;
                        }
                        if (lost) {
                            stopped = RHVoiceService.takePieceStopped();
                            why = "done, but its sound is missing";
                            continue;
                        }
                        // Reported done, yet the file is not there: asked again like any failed attempt.
                        why = "done, but no file (" + (dir.isDirectory() ? "folder there" : "folder missing") + ")";
                        dir.mkdirs();
                        continue;
                    }
                    String engine = RHVoiceService.takeLastFailure();
                    stopped = outcome[0] != null && outcome[0].startsWith(STOPPED);
                    why = outcome[0] + (engine != null ? "; engine: " + engine : "");
                }
                return why == null ? "cancelled" : why;
            };
            long done = 0;
            // The sound of each piece is added to the file on its own thread while the engine reads the next.
            final Encoder encoder = new Encoder(tmp, format);
            int seq = 0;
            try {
                for (int i = 0; i < parts.size() && !job.isCancelled(); i++) {
                    String piece = parts.get(i)[0];
                    File wav = new File(dir, "s.wav");
                    goesOn[0] = GOES_ON.equals(parts.get(i)[1]);
                    String why = synth.speak(piece, wav, PIECE_ATTEMPTS, STOPS_OF_A_PIECE);
                    if (why == null) {
                        encoder.add(handOver(wav, dir, ++seq));
                    } else if (!job.isCancelled()) {
                        // It was stopped again and again, or fails: its sentences one by one, which are soon said; one that
                        // fails without its symbols, then in halves, so at most a single word is left out and reported.
                        java.util.ArrayDeque<String> todo = new java.util.ArrayDeque<>(sentences(piece));
                        while (!todo.isEmpty() && !job.isCancelled()) {
                            String sentence = todo.poll();
                            String why2 = synth.speak(sentence, wav, 2, Integer.MAX_VALUE);
                            if (why2 != null && !job.isCancelled()) {
                                String plain = plain(sentence);
                                if (!plain.isEmpty() && !plain.equals(sentence)) {
                                    why2 = synth.speak(plain, wav, 2, Integer.MAX_VALUE) == null ? null : why2;
                                }
                            }
                            if (why2 == null) {
                                encoder.add(handOver(wav, dir, ++seq));
                            } else if (!job.isCancelled()) {
                                String[] halves = halves(sentence);
                                if (halves != null) {
                                    todo.addFirst(halves[1]);
                                    todo.addFirst(halves[0]);
                                } else {
                                    leftOut.append("- \"").append(sentence).append("\": ").append(why2).append('\n');
                                }
                            }
                        }
                    }
                    // No chosen silence after the last piece: the file ends as the voice ends.
                    encoder.pause(i == parts.size() - 1 || goesOn[0] ? VOICE_PAUSE
                            : "p".equals(parts.get(i)[1]) ? paragraphPause : sentencePause);
                    done += piece.length();
                    job.progress(total > 0 ? (double) done / total : 1);
                    encoder.check();
                }
                writer = encoder.finish();
            } finally {
                encoder.stop();
            }
            if (!job.isCancelled() && writer == null) {
                // Each piece was answered without sound: why, as far as the engine knows.
                String cadence = CadenceVoices.takeLastFailure();
                String neural = NeuralVoices.takeLastFailure();
                String engine = RHVoiceService.takeLastFailure();
                throw new IOException("the engine gave no sound for " + parts.size() + " pieces"
                        + (cadence != null ? "\nCadence: " + cadence : "")
                        + (neural != null ? "\nNeural: " + neural : "")
                        + (engine != null ? "\nengine: " + engine : "")
                        + (leftOut.length() > 0 ? "\nleft out:\n" + leftOut : ""));
            }
            if (!job.isCancelled() && writer != null) {
                writer.close();
                writer = null;
                File parent = out.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                out.delete();
                ok = tmp.renameTo(out) || copy(tmp, out);
                if (ok) {
                    // Only a file Android itself can read counts as converted.
                    String problem = check(out, format);
                    if (problem != null) {
                        throw new IOException(problem);
                    }
                }
                if (ok && leftOut.length() > 0) {
                    CrashReporter.reportProblem(app, "AudioConverter: parts left out (" + format + ")",
                            "The file was made without these parts:\n" + leftOut);
                }
            }
            return ok;
        } finally {
            pending[0] = null;
            job.onCancel = null;
            if (writer != null) {
                writer.abandon();
            }
            try {
                tts.stop();
                tts.shutdown();
            } catch (Throwable ignored) {
            }
            deleteAll(dir);
            if (!ok) {
                out.delete();
            }
        }
    }

    private static final String STOPPED = "stopped";
    /** After so many stops a piece is said sentence by sentence: a short one is ready before the next stop. */
    private static final int STOPS_OF_A_PIECE = 4;

    /** {@code text} cut at the space nearest its middle; null for a single word. */
    static String[] halves(String text) {
        String t = text.trim();
        int cut = -1;
        for (int i = 1; i < t.length() - 1; i++) {
            if (Character.isWhitespace(t.charAt(i)) && (cut < 0 || Math.abs(t.length() / 2 - i) < Math.abs(t.length() / 2 - cut))) {
                cut = i;
            }
        }
        return cut < 0 ? null : new String[]{t.substring(0, cut).trim(), t.substring(cut).trim()};
    }

    private interface Synth {
        /**
         * Null when {@code text} was spoken into {@code wav}; otherwise why it was not. {@code stopsAllowed}: how often it may be
         * stopped by the speech of another app, which is no failed attempt.
         */
        String speak(String text, File wav, int attempts, int stopsAllowed) throws Exception;
    }

    /** Moves a spoken piece aside for the encoder, so the engine can write the next one (copied if it cannot move). */
    private static File handOver(File wav, File dir, int seq) throws IOException {
        File mine = new File(dir, "e" + seq + ".wav");
        mine.delete();
        if (wav.renameTo(mine)) {
            return mine;
        }
        if (wav.isFile() && copy(wav, mine)) {
            wav.delete();
            return mine;
        }
        throw new IOException("could not keep piece " + seq + " (file " + (wav.isFile() ? wav.length() + " bytes" : "missing")
                + ", folder " + (dir.isDirectory() ? "there" : "missing") + ")");
    }

    /**
     * Adds the spoken pieces to the output file in order, on its own thread (opened at the first piece's sample
     * rate). Any failure is kept and thrown by {@link #check} or {@link #finish}.
     */
    private static final class Encoder {
        private final java.util.concurrent.ExecutorService exec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(() -> {
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_FOREGROUND);
                } catch (Throwable ignored) {
                }
                r.run();
            }, "Fasih-Convert-Encoder");
            t.setDaemon(true);
            return t;
        });
        private final File tmp;
        private final String format;
        private AudioFileWriter writer;
        private int rate;
        /** The last piece's sound, kept until the pause after it is known (its end may be trimmed). */
        private short[] held;
        private volatile Throwable failure;

        Encoder(File tmp, String format) {
            this.tmp = tmp;
            this.format = format;
        }

        void add(File wav) throws IOException {
            check();
            exec.execute(() -> {
                try {
                    if (failure == null && wav.length() > 44) {
                        Pcm pcm = readWav(wav);
                        if (pcm != null && pcm.samples.length > 0) {
                            if (writer == null) {
                                rate = pcm.rate;
                                writer = AudioFileWriter.open(tmp, format, rate);
                            }
                            short[] samples = pcm.rate == rate ? pcm.samples : resample(pcm.samples, pcm.rate, rate);
                            flushHeld();
                            held = samples;
                        }
                    }
                } catch (Throwable t) {
                    failure = t;
                } finally {
                    wav.delete();
                }
            });
        }

        /** The pause after a piece: VOICE_PAUSE keeps the voice's own; else its trailing silence becomes {@code ms}. */
        void pause(int ms) throws IOException {
            check();
            exec.execute(() -> {
                try {
                    if (failure == null && writer != null && ms != VOICE_PAUSE) {
                        if (held != null) {
                            held = trimTail(held, rate);
                        }
                        flushHeld();
                        short[] gap = new short[(int) ((long) rate * ms / 1000)];
                        writer.write(gap, gap.length);
                    }
                } catch (Throwable t) {
                    failure = t;
                }
            });
        }

        private void flushHeld() throws IOException {
            if (held != null && writer != null) {
                writer.write(held, held.length);
            }
            held = null;
        }

        void check() throws IOException {
            Throwable t = failure;
            if (t != null) {
                throw t instanceof IOException ? (IOException) t : new IOException(t);
            }
        }

        /** Waits for every piece; the writer (still open), or null when nothing was spoken. */
        AudioFileWriter finish() throws Exception {
            exec.execute(() -> {
                try {
                    if (failure == null) {
                        flushHeld();
                    }
                } catch (Throwable t) {
                    failure = t;
                }
            });
            exec.shutdown();
            if (!exec.awaitTermination(10, TimeUnit.MINUTES)) {
                throw new IOException("encoder did not finish");
            }
            check();
            AudioFileWriter w = writer;
            writer = null;
            return w;
        }

        /** After a failure or cancel: stops and drops what was written. */
        void stop() {
            exec.shutdownNow();
            try {
                exec.awaitTermination(30, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            if (writer != null) {
                writer.abandon();
                writer = null;
            }
        }
    }

    static int validPause(int ms) {
        for (int c : PAUSE_CHOICES) {
            if (c == ms) {
                return ms;
            }
        }
        return VOICE_PAUSE;
    }

    /** {@code s} without the silence after its last sound, but for KEEP_MS of it (as Fasih 2.22's trim_tail). */
    static short[] trimTail(short[] s, int rate) {
        int n = s.length;
        while (n > 0 && s[n - 1] >= -QUIET && s[n - 1] <= QUIET) {
            n--;
        }
        if (n == 0) {
            return new short[0];
        }
        int keep = Math.min(s.length - n, (int) ((long) rate * KEEP_MS / 1000));
        return java.util.Arrays.copyOf(s, n + keep);
    }

    /**
     * Each piece cut into its sentences; the last keeps the piece's end of paragraph. A full stop after one letter (د. أ.)
     * or a short capitalised Latin word (Dr. Mr.) does not end a sentence, so an abbreviation is read with its name.
     */
    static List<String[]> bySentence(List<String[]> parts) {
        List<String[]> out = new ArrayList<>();
        for (String[] part : parts) {
            List<String> ss = sentenceSplit(part[0]);
            if (ss.isEmpty()) {
                ss.add(part[0]);
            }
            for (int k = 0; k < ss.size(); k++) {
                out.add(new String[]{ss.get(k), k == ss.size() - 1 ? part[1] : ""});
            }
        }
        return out;
    }

    private static boolean anySlow(List<String> voices) {
        for (String voice : voices) {
            if (isSlow(voice)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSlow(String voice) {
        NeuralVoices.Spec s = NeuralVoices.find(voice);
        return s != null && s.phonon != null;
    }

    /**
     * Pieces of about {@code max} characters, cut only at marks where Fasih pauses anyway, so the sound is the same as
     * that of the longer ones. {@code open}: the pause between two pieces is the voice's own, so a piece that ended in the
     * middle of its paragraph also takes its last mark's.
     */
    static List<String[]> shorter(List<String[]> parts, int max, boolean open) {
        List<String[]> out = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            String[] part = parts.get(i);
            String last = open && part[1].isEmpty() && i < parts.size() - 1 ? GOES_ON : part[1];
            StringBuilder piece = new StringBuilder();
            for (String phrase : phrases(part[0])) {
                if (piece.length() > 0 && piece.length() + phrase.length() > max && isClosed(piece)) {
                    out.add(new String[]{piece.toString().trim(), GOES_ON});
                    piece.setLength(0);
                }
                piece.append(phrase);
            }
            if (piece.toString().trim().length() > 0) {
                out.add(new String[]{piece.toString().trim(), last});
            }
        }
        return out;
    }

    /** {@code text} cut after each mark where Fasih pauses; what has no letter stays with its neighbours, which say how it is read. */
    private static List<String> phrases(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (String sentence : sentenceSplit(text)) {
            int at = text.indexOf(sentence, start);
            int end = at + sentence.length();
            for (int i = at; i < end; i++) {
                char c = text.charAt(i);
                boolean atEnd = i == end - 1;
                String mark = c == ',' || c == '\u060C' ? PronunciationRules.COMMA : c == ';' || c == '\u061B' ? PronunciationRules.SEMICOLON
                        : !atEnd ? null : c == '.' || c == '\u06D4' ? PronunciationRules.PERIOD
                        : c == '?' || c == '\u061F' ? PronunciationRules.QUESTION : c == '!' ? PronunciationRules.EXCLAMATION : null;
                if (mark == null || i + 1 < text.length() && !Character.isWhitespace(text.charAt(i + 1))
                        || i > start && ".!?\u061F\u2026,\u060C".indexOf(text.charAt(i - 1)) >= 0
                        || PronunciationRules.MODE_CONNECT.equals(PronunciationRules.pauseMode(mark))) {
                    continue;
                }
                out.add(text.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < text.length()) {
            out.add(text.substring(start));
        }
        for (int i = 0; i < out.size(); i++) {
            if (!hasLetter(out.get(i)) && out.size() > 1) {
                int from = Math.max(0, i - 1);
                int to = Math.min(out.size(), i + 2);
                String all = String.join("", out.subList(from, to));
                out.subList(from, to).clear();
                out.add(from, all);
                i = from;
            }
        }
        return out;
    }

    /** True when {@code s} has no bracket or quotation still open: what is inside them is read together. */
    private static boolean isClosed(CharSequence s) {
        int open = 0;
        int quotes = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            open += "([{\u00AB\u201C".indexOf(c) >= 0 ? 1 : ")]}\u00BB\u201D".indexOf(c) >= 0 ? -1 : 0;
            quotes += c == '"' ? 1 : 0;
        }
        return open <= 0 && quotes % 2 == 0;
    }

    private static boolean hasLetter(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    static List<String> sentenceSplit(String text) {
        List<String> out = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length() - 1; i++) {
            char c = text.charAt(i);
            if (".!?\u061F\u06D4\u3002\u2026".indexOf(c) < 0 || !Character.isWhitespace(text.charAt(i + 1))) {
                continue;
            }
            if (c == '.' && i > start && Character.isDigit(text.charAt(i - 1))) {
                continue;           // a dot right after a digit: an ordinal's (21. století, 3. Oktober) or a number's
            }
            if (c == '.' && i + 1 < text.length()) {
                int w = i;
                int len = 0;          // letters only: a word's harakat (أيضًا.) do not make it an abbreviation
                while (w > start && (Character.isLetter(text.charAt(w - 1))
                        || Character.getType(text.charAt(w - 1)) == Character.NON_SPACING_MARK)) {
                    if (Character.isLetter(text.charAt(w - 1))) {
                        len++;
                    }
                    w--;
                }
                boolean shortLatin = len >= 2 && len <= 3 && text.charAt(w) >= 'A' && text.charAt(w) <= 'Z'
                        && text.charAt(i - 1) < 128;
                if ((len == 1 || shortLatin) && (w == start || !Character.isLetterOrDigit(text.charAt(w - 1)))) {
                    continue;       // an abbreviation: د. محمد، Dr. Smith
                }
            }
            String one = text.substring(start, i + 1).trim();
            if (!one.isEmpty()) {
                out.add(one);
            }
            start = i + 1;
        }
        String rest = text.substring(start).trim();
        if (!rest.isEmpty()) {
            out.add(rest);
        }
        return out;
    }

    /** A piece's sentences (or, for one long sentence, its comma-separated parts). */
    static List<String> sentences(String piece) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        String marks = ".!?\u061F\u06D4\u2026;\u061B,\u060C:";
        for (int i = 0; i < piece.length(); i++) {
            char c = piece.charAt(i);
            cur.append(c);
            boolean end = marks.indexOf(c) >= 0 && (i + 1 == piece.length() || Character.isWhitespace(piece.charAt(i + 1)));
            if (end && cur.toString().trim().length() > 0) {
                out.add(cur.toString().trim());
                cur.setLength(0);
            }
        }
        if (cur.toString().trim().length() > 0) {
            out.add(cur.toString().trim());
        }
        return out;
    }

    /** The words of a sentence without symbols and markup (letters, marks, digits, spaces and plain punctuation). */
    static String plain(String s) {
        return s.replaceAll("[^\\p{L}\\p{M}\\p{N}\\s.,!?\u061F\u060C\u061B'-]", " ").replaceAll("\\s+", " ").trim();
    }

    /** Null when the file is a sound Android can read; otherwise what is wrong with it. */
    static String check(File f, String format) {
        if (!f.isFile() || f.length() == 0) {
            return "no file";
        }
        if (AudioFileWriter.WAV.equals(format)) {
            String wav = MediaReport.wavProblem(f);
            if (wav != null) {
                return wav;
            }
            return null;            // read by Fasih's own WAV player when the system one declines
        }
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(f.getAbsolutePath());
            if (ex.getTrackCount() < 1) {
                return "no audio track";
            }
            android.media.MediaFormat mf = ex.getTrackFormat(0);
            String mime = mf.getString(android.media.MediaFormat.KEY_MIME);
            if (mime == null || !mime.startsWith("audio/")) {
                return "not audio: " + mime;
            }
            return null;
        } catch (Throwable t) {
            return "unreadable: " + t;
        } finally {
            ex.release();
        }
    }

    private static boolean copy(File from, File to) {
        try (FileInputStream in = new FileInputStream(from);
             java.io.FileOutputStream os = new java.io.FileOutputStream(to)) {
            byte[] b = new byte[256 * 1024];
            int n;
            while ((n = in.read(b)) > 0) {
                os.write(b, 0, n);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Pieces the engine takes in one request: paragraphs, long ones cut after a sentence (else after a comma,
     * else at a space). A mark counts only before a space, so "3.5" or "v1.2" is never cut.
     */
    static List<String[]> pieces(String text, int max) {
        List<String[]> out = new ArrayList<>();
        for (String para : text.split("\\n\\s*")) {
            String p = para.trim();
            while (p.length() > max) {
                int cut = lastBreak(p, max, ".!?\u061F\u06D4\u2026;\u061B");
                if (cut < 0) {
                    cut = lastBreak(p, max, ",\u060C:");
                }
                if (cut < 0) {
                    cut = p.lastIndexOf(' ', max);
                }
                if (cut <= 0) {
                    cut = max;
                }
                out.add(new String[]{p.substring(0, cut).trim(), ""});
                p = p.substring(cut).trim();
            }
            if (!p.isEmpty()) {
                out.add(new String[]{p, "p"});
            }
        }
        return out;
    }

    /** Just after the last of {@code marks} (followed by a space) within the first {@code max} characters; -1 if none past a third. */
    static int lastBreak(String p, int max, String marks) {
        for (int i = Math.min(max, p.length() - 1); i > max / 3; i--) {
            if (marks.indexOf(p.charAt(i - 1)) >= 0 && Character.isWhitespace(p.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static final class Pcm {
        int rate;
        short[] samples;
    }

    /** The 16-bit mono PCM of a WAV the engine wrote (its "data" chunk). */
    private static Pcm readWav(File f) throws IOException {
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new FileInputStream(f)))) {
            byte[] riff = new byte[12];
            in.readFully(riff);
            if (riff[0] != 'R' || riff[1] != 'I' || riff[2] != 'F' || riff[3] != 'F') {
                return null;
            }
            Pcm p = new Pcm();
            int channels = 1;
            while (true) {
                byte[] id = new byte[4];
                in.readFully(id);
                int size = Integer.reverseBytes(in.readInt());
                String tag = new String(id, java.nio.charset.StandardCharsets.US_ASCII);
                if ("fmt ".equals(tag)) {
                    byte[] fmt = new byte[size];
                    in.readFully(fmt);
                    channels = (fmt[2] & 0xFF) | ((fmt[3] & 0xFF) << 8);
                    p.rate = (fmt[4] & 0xFF) | ((fmt[5] & 0xFF) << 8) | ((fmt[6] & 0xFF) << 16) | ((fmt[7] & 0xFF) << 24);
                } else if ("data".equals(tag)) {
                    long len = size < 0 || size > f.length() ? f.length() - 44 : size;
                    byte[] data = new byte[(int) Math.max(0, len)];
                    int got = 0;
                    while (got < data.length) {
                        int n = in.read(data, got, data.length - got);
                        if (n <= 0) {
                            break;
                        }
                        got += n;
                    }
                    int frames = got / (2 * Math.max(1, channels));
                    p.samples = new short[frames];
                    for (int i = 0; i < frames; i++) {
                        int o = i * 2 * channels;
                        p.samples[i] = (short) ((data[o] & 0xFF) | (data[o + 1] << 8));
                    }
                    return p.rate > 0 ? p : null;
                } else {
                    in.skipBytes(size + (size & 1));
                }
            }
        } catch (java.io.EOFException e) {
            return null;
        }
    }

    private static short[] resample(short[] in, int from, int to) {
        int n = (int) ((long) in.length * to / from);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            double pos = (double) i * from / to;
            int k = (int) pos;
            double f = pos - k;
            int a = in[Math.min(k, in.length - 1)];
            int b = in[Math.min(k + 1, in.length - 1)];
            out[i] = (short) Math.round(a + (b - a) * f);
        }
        return out;
    }

    static void deleteAll(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                deleteAll(k);
            }
        }
        f.delete();
    }
}
