package app.bitchord.telegram;

import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import org.json.JSONObject;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Times are a tenth of the real ones: quick 250, rest 300, wait 1400 ms; young is 150, for slow timers. */
public class HeadStartTest {
    static int n;

    static synchronized void ok(boolean b, String s) {
        if (!b) throw new AssertionError(s);
        n++;
    }

    static JSONObject row(int f, long size) throws Exception {
        return new JSONObject().put("id", "-1_2").put("file", f).put("size", size).put("title", "Song" + f);
    }

    static Player at(String id) {
        return () -> id == null ? null : new MediaItem(id);
    }

    static ExecutorService pool = Executors.newCachedThreadPool();

    static Future<Object> run(TelegramBridge b, int f) {
        return pool.submit(() -> {
            try {
                HeadStart.ready(b, row(f, 30_000_000), null);
                return "answered";
            } catch (Exception e) {
                return e;
            } finally {
                ok(!Thread.currentThread().isInterrupted(), "thread handed back interrupted");
            }
        });
    }

    /** A file that needs this much download time in all, kept between tries like TDLib does. */
    static TelegramStreams.Fake needs(int millis, List<String> log) {
        return needs(millis, log, null);
    }

    static TelegramStreams.Fake needs(int millis, List<String> log, TelegramStreamCoordinator c) {
        java.util.Map<Integer, Integer> had = new ConcurrentHashMap<>();
        AtomicInteger active = new AtomicInteger();
        return (r, t) -> {
            // One that was just stopped may take a moment to end.
            for (int i = 0; i < 20 && active.get() > 0; i++) Thread.sleep(5);
            if (active.incrementAndGet() > 1) log.add("TWO AT ONCE");
            log.add("load " + r.fileId);
            try {
                int left = millis - had.getOrDefault(r.fileId, 0);
                long s = System.nanoTime();
                int before = had.getOrDefault(r.fileId, 0);
                // Telegram reports as it goes, and what has arrived stays.
                for (long gone = 0; gone < Math.min(left, t); gone = (System.nanoTime() - s) / 1000000) {
                    had.put(r.fileId, before + (int) gone);
                    if (c != null) c.states.put(r.fileId, new TelegramStreamCoordinator.State(r.limit * had.get(r.fileId) / millis));
                    Thread.sleep(5);
                }
                if (left > t) throw new SocketTimeoutException("x");
            } finally {
                active.decrementAndGet();
            }
        };
    }

    static long ms(long from) {
        return (System.nanoTime() - from) / 1000000;
    }


    interface Try { void run() throws Exception; }

    static long held(String video, kotlinx.coroutines.Job lookup) {
        long s = System.nanoTime();
        HeadStart.hold(video, lookup);
        return ms(s);
    }

    static kotlinx.coroutines.Job until(long millis) {
        long end = System.nanoTime() + millis * 1000000;
        return () -> System.nanoTime() < end;
    }

    /** The next song waits for Telegram, the chosen one doesn't, and nobody waits for long. */
    static void waiting() throws Exception {
        HeadStart.HOLD_MS = 1200; HeadStart.UNSURE_MS = 400; HeadStart.CHOSEN_MS = 200;
        HeadStart.state(at("now"), true);
        long t = held("next", until(300));
        ok(t >= 290 && t < 500, "next song: until the lookup ends: " + t);
        t = held("next", until(9000));
        ok(t >= 1190 && t < 1500, "but not for ever: " + t);
        ok(held("next", until(-1)) < 60, "lookup already over");
        HeadStart.speed = 1e6;
        t = held("now", until(9000));
        ok(t >= 190 && t < 400, "the chosen song: a moment: " + t);
        ok(held("now", until(50)) < 150, "or less, when Telegram is quick");
        HeadStart.speed = 1e5;
        ok(held("now", until(9000)) < 60, "slow connection: first answer wins");
        Future<Long> f = pool.submit(() -> held("chosen", until(9000)));
        Thread.sleep(150);
        HeadStart.state(at("chosen"), false);
        ok(f.get() < 350, "chosen meanwhile: no more waiting: " + f.get());
        t = held("other", until(9000));
        ok(t >= 390 && t < 700, "nothing plays: a short while: " + t);
        HeadStart.state(at("chosen"), true);
        Future<Long> swap = pool.submit(() -> held("later", until(900)));
        Thread.sleep(600); // longer than UNSURE_MS
        HeadStart.state(at("chosen"), false);
        Thread.sleep(60);
        HeadStart.state(at("chosen"), true);
        ok(swap.get() >= 890, "a short stop, as in a swap, doesn't end the wait: " + swap.get());
        HeadStart.hold(null, until(9000));
        HeadStart.hold("x", "not a job");
        Future<Boolean> stopped = pool.submit(() -> {
            Thread.currentThread().interrupt();
            try {
                held("other", until(9000));
                return false;
            } catch (Throwable e) {
                return e instanceof java.io.InterruptedIOException && Thread.interrupted();
            }
        });
        ok(stopped.get(), "an interruption is passed on");
    }

    static long starts(byte[] head, long here) throws Exception {
        java.io.File f = java.io.File.createTempFile("head", "");
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "rw")) {
            r.write(head);
            return HeadStart.musicStarts(r, here);
        } finally {
            f.delete();
        }
    }

    static byte[] bytes(Object... parts) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream d = new java.io.DataOutputStream(o);
        for (Object p : parts) if (p instanceof String) d.writeBytes((String) p); else if (p instanceof Integer) d.writeInt((Integer) p); else d.write(new byte[(int) (long) (Long) p]);
        return o.toByteArray();
    }

    static void covers() throws Exception {
        ok(starts(bytes("fLaC", 34, 34L, 0x06000000 | 5000, 5000L, 0x81000000 | 100, 100L, 0xfff8, 50L), 6000) == 4 + 38 + 5004 + 104, "FLAC with a cover");
        ok(starts(bytes("fLaC", 34, 34L, 0x06000000 | 3000000, 2000L), 2042) == 4 + 38 + 3000004, "cover not here yet: its length is known");
        ok(starts(bytes("fLaC", 34, 34L, 0x06000000 | 9000000, 2000L), 2042) == 0, "absurdly large: taken as it is");
        ok(starts(bytes(32, "ftyp", 24L, 5000, "moov", 4992L, 90000, "mdat", 100L), 5200) == 5032, "MP4");
        ok(starts(bytes(32, "ftyp", 24L, 700000, "moov", 2000L), 2040) == 700032, "MP4, cover not here yet");
        ok(starts(bytes("RIFF", 5, "WAVE", 90L), 100) == 0 && starts(bytes(0L), 0) == 0 && starts(bytes(5, "ftyp", 90L), 98) == 0, "others: nothing to tell");
        // a cover of 3 MB: asks for more than 2 MB before it answers
        java.io.File f = java.io.File.createTempFile("cover", "");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { o.write(bytes("fLaC", 34, 34L, 0x86000000 | 3000000, 100000L)); }
        TelegramBridge b = new TelegramBridge();
        List<Long> asked = Collections.synchronizedList(new ArrayList<>());
        b.streams.fake = (r, t) -> { asked.add(r.limit); Thread.sleep(60); TelegramStreamCoordinator.State s = new TelegramStreamCoordinator.State(r.limit); s.path = f.getPath(); b.streams.coordinator.states.put(r.fileId, s); };
        ok("answered".equals(run(b, 40).get()) && asked.equals(java.util.Arrays.asList(2097152L, 3000046L + 524288)), "large cover: " + asked);
        f.delete();
    }

    static void rates() {
        long mb = 1 << 20; // a song of 30 MB and 240 s plays 125 kB/s
        ok(!HeadStart.enough(mb / 2 - 1, 100, 30 * mb, 240), "too little");
        ok(HeadStart.enough(mb / 2, 1000, 30 * mb, 240), "512 kB in a second: go");
        ok(!HeadStart.enough(mb / 2, 2000, 30 * mb, 240), "256 kB/s: wait for 2 MB");
        ok(!HeadStart.enough(mb / 2, 1000, 180 * mb, 240), "192 kHz needs more speed");
        ok(HeadStart.enough(mb, 400, 180 * mb, 240), "and has it here");
        ok(!HeadStart.enough(mb, 400, 30 * mb, 0), "unknown length: wait for 2 MB");
        ok(HeadStart.sameSong("Koino Uta (feat. X)", "Koino Uta feat. X") && !HeadStart.sameSong("One", "Two") && !HeadStart.sameSong("", "Two") && HeadStart.sameSong("\u4e09\u539f\u8272", "\u4e09\u539f\u8272 (Live)"), "titles");
    }

    public static void main(String[] a) throws Exception {
        rates(); covers();
        HeadStart.QUICK_MS /= 10; HeadStart.REST_MS /= 10; HeadStart.WAIT_MS /= 10; HeadStart.YOUNG_MS = 150;
        TelegramBridge b = new TelegramBridge();
        JSONObject h = new JSONObject().put("codec", "alac");
        b.streams.fake = (r, t) -> b.formats.h = h;
        ok(HeadStart.ready(b, row(5, 30_000_000), null) == h, "header read meanwhile is used");
        ok(b.streams.last.limit == 2097152 && b.streams.last.offset == 0 && b.streams.last.fileId == 5, "asks for the first 2 MB");
        JSONObject known = new JSONObject();
        ok(HeadStart.ready(b, row(5, 30_000_000), known) == known, "known header kept");
        HeadStart.ready(b, row(5, 1000), null);
        ok(b.streams.last.limit == 1000, "small file: all of it");
        HeadStart.ready(b, row(0, 1000), null);
        ok(b.warmed == 1, "no file number: as before");
        b.streams.fake = (r, t) -> { throw new IOException("Telegram download failed"); };
        ok(run(b, 5).get() instanceof IOException, "failure passed on");
        b.streams.fake = (r, t) -> { throw new CancellationException("Telegram session changed"); };
        ok(run(b, 5).get() instanceof IOException, "cancellation becomes a failure");

        List<String> log = Collections.synchronizedList(new ArrayList<>());
        HeadStart.state(at("A"), false);
        // good connection
        b.streams.fake = needs(150, log);
        long s = System.nanoTime();
        Object first = run(b, 1).get();
        long quick = ms(s);
        ok("answered".equals(first) && log.size() == 1 && quick < 450, "good connection: answered at once: " + first + " " + quick + " " + log);
        // slow connection, YouTube starts after 0.4 (4 s): nothing is loaded in between
        log.clear();
        b.streams.fake = needs(700, log, b.streams.coordinator);
        s = System.nanoTime();
        Future<Object> f = run(b, 2);
        Thread.sleep(300);
        Thread.sleep(100);
        ok(log.size() == 1 && !f.isDone(), "slow: connection left to YouTube");
        HeadStart.state(at("A"), true);
        ok("answered".equals(f.get()) && log.size() == 2, "then loaded and answered");
        ok(ms(s) >= 780 && ms(s) < 1300, "right after the song plays: " + ms(s));
        // already playing (a second look, or the next song): no rest
        log.clear();
        s = System.nanoTime();
        ok("answered".equals(run(b, 3).get()) && log.size() == 1 && ms(s) < 1100, "while playing: no rest");
        // YouTube has nothing: goes on by itself
        HeadStart.state(at("A"), false);
        b.streams.fake = needs(900, log, b.streams.coordinator);
        s = System.nanoTime();
        ok("answered".equals(run(b, 4).get()) && ms(s) > 1120 && ms(s) < 1700, "no YouTube: goes on after the rest: " + ms(s));
        // more than half of it is here after the quick try: goes on without a rest
        log.clear();
        b.streams.fake = needs(400, log, b.streams.coordinator);
        s = System.nanoTime();
        ok("answered".equals(run(b, 10).get()) && log.size() == 2 && ms(s) < 690, "nearly there: no rest: " + ms(s));
        // hopeless connection: answers in the end, inside BitChord's 20 seconds
        b.streams.fake = needs(9000, log);
        s = System.nanoTime();
        ok("answered".equals(run(b, 5).get()) && ms(s) < 1900 && HostLog.last.contains("still loading"), "very slow: answers anyway: " + ms(s));
        // the next song waits its turn
        log.clear();
        b.streams.fake = needs(200, log);
        Future<Object> one = run(b, 6);
        Thread.sleep(20);
        Future<Object> two = run(b, 7);
        one.get(); two.get();
        ok(log.equals(java.util.Arrays.asList("load 6", "load 7")), "one at a time, in order: " + log);

        // skipping to another song: the old wait ends, the new one takes over
        for (boolean resting : new boolean[] {false, true}) {
            log.clear();
            HeadStart.state(at("A" + resting), false);
            b.streams.fake = needs(600, log);
            Future<Object> old = run(b, 8);
            Thread.sleep(resting ? 400 : 200);
            Future<Object> fresh = run(b, 9);
            Thread.sleep(10);
            HeadStart.state(at("A" + resting), false);
            HeadStart.state(at(null), false);
            HeadStart.state(null, false);
            Thread.sleep(10);
            ok(!old.isDone(), "same song (a swap) stops nothing");
            HeadStart.state(at("B" + resting), false);
            Object o = old.get(1, TimeUnit.SECONDS);
            ok(o instanceof IOException && ((IOException) o).getMessage().equals("Another song was chosen"), "old wait stopped: " + o);
            HeadStart.state(at("B" + resting), true);
            ok("answered".equals(fresh.get()), "new song answered");
        }
        // many at once while songs change
        b.streams.fake = needs(30, log);
        log.clear();
        List<Future<Object>> all = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            all.add(run(b, 100 + i));
            if (i % 5 == 0) HeadStart.state(at("s" + i), i % 2 == 0);
            Thread.sleep(3);
        }
        int stopped = 0;
        for (Future<Object> q : all) if (q.get() instanceof IOException) stopped++;
        ok(stopped > 0 && !log.contains("TWO AT ONCE"), "never two at once");
        ok("answered".equals(run(b, 999).get()), "still works after all that");
        waiting();
        pool.shutdown();
        System.out.println("ok, first answer " + quick + " ms, " + n + " checks, " + stopped + " of 200 stopped");
    }
}
