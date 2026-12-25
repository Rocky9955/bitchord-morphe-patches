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
            if (active.incrementAndGet() > 1) log.add("TWO AT ONCE");
            log.add("load " + r.fileId);
            try {
                int left = millis - had.getOrDefault(r.fileId, 0);
                long s = System.nanoTime();
                try {
                    Thread.sleep(Math.min(left, t));
                } finally {
                    had.merge(r.fileId, (int) ((System.nanoTime() - s) / 1000000), Integer::sum);
                    if (c != null) c.states.put(r.fileId, new TelegramStreamCoordinator.State(r.limit * had.get(r.fileId) / millis));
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

    public static void main(String[] a) throws Exception {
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
        while (b.streams.coordinator.state(2) == null) Thread.sleep(5);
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
        s = System.nanoTime();
        ok("answered".equals(run(b, 4).get()) && ms(s) > 950 && ms(s) < 1400, "no YouTube: goes on after the rest: " + ms(s));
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
        pool.shutdown();
        System.out.println("ok, first answer " + quick + " ms, " + n + " checks, " + stopped + " of 200 stopped");
    }
}
