import app.questparty.extension.net.WsClient;
import app.questparty.extension.teleparty.*;

import org.json.JSONObject;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Runs real Party objects with simulated players against mock-server.mjs. */
public class PartyTest {
    static final String A = "aaaaaaaa-1111-4111-8111-111111111111", B = "bbbbbbbb-2222-4222-8222-222222222222";
    static String url;

    static class Loop implements Scheduler {
        final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
        final Map<Runnable, List<Future<?>>> pending = new HashMap<>();
        public void post(Runnable r) { executor.execute(() -> safe(r)); }
        public synchronized void postDelayed(Runnable r, long ms) { pending.computeIfAbsent(r, k -> new ArrayList<>()).add(executor.schedule(() -> safe(r), ms, TimeUnit.MILLISECONDS)); }
        public synchronized void cancel(Runnable r) { List<Future<?>> f = pending.remove(r); if (f != null) f.forEach(x -> x.cancel(false)); }
        static void safe(Runnable r) { try { r.run(); } catch (Throwable t) { t.printStackTrace(); System.exit(2); } }
        <T> T call(Callable<T> c) { try { return executor.submit(c).get(); } catch (Exception e) { throw new RuntimeException(e); } }
        void run(Runnable r) { call(() -> { r.run(); return null; }); }
    }

    /** Buffers for 600 ms after every seek and takes 300 ms to open a video. */
    static class FakePlayer implements PlayerPort {
        String id; boolean ready, playing, ad; double base; long at, bufferingUntil; int seeks, opens; volatile long bufferMs = 600;
        long now() { return System.currentTimeMillis(); }
        void settle() { if (playing && !ad && now() > bufferingUntil) base = Math.min(durationMs(), base + now() - Math.max(at, bufferingUntil)); at = now(); }
        /** The position of the content stands still during an ad. */
        void setAd(boolean on) { settle(); ad = on; }
        public boolean isReady() { return ready; }
        public String videoId() { return ready ? id : null; }
        public String videoType() { return "episode"; }
        public long durationMs() { return 1_400_000; }
        public long positionMs() { settle(); return (long) base; }
        public boolean isPlaying() { return playing; }
        public boolean isBuffering() { return now() <= bufferingUntil; }
        public boolean isPlayingAd() { return ad; }
        public void play() { settle(); playing = true; }
        public void pause() { settle(); playing = false; }
        public void seekTo(long ms) { settle(); base = Math.min(ms, durationMs() - 5_000); seeks++; bufferingUntil = now() + bufferMs; }
        public void openVideo(String v) { opens++; open(v); }
        void open(String v) { ready = true; id = v; base = 0; at = now(); playing = true; bufferingUntil = now() + 300; }
    }

    static class Member {
        final Loop loop = new Loop(); final FakePlayer player = new FakePlayer();
        final List<String> problems = new CopyOnWriteArrayList<>(), chat = new CopyOnWriteArrayList<>();
        volatile String perm; final Party party;
        Member(String name, SessionSource source) {
            party = new Party(url, loop, player, new PartySettings() {
                public String permId() { return perm; }
                public void savePermId(String p) { perm = p; }
                public String nickname() { return name; }
            }, (id, cb) -> loop.post(() -> cb.onResult(source.get(id))), new Party.Listener() {
                public void onPartyChanged() {}
                public void onChatMessage(ChatMessage m) { chat.add(m.nickname + ":" + m.body + ":" + m.isOwn); }
                public void onProblem(Party.Problem p, String d) { problems.add(p + "/" + d); }
            });
        }
        void act(Runnable r) { loop.run(r); }
        long pos() { return loop.call(player::positionMs); }
        boolean playing() { return loop.call(player::isPlaying); }
        Party.Status status() { return loop.call(party::status); }
        String video() { return loop.call(player::videoId); }
    }
    interface SessionSource { JSONObject get(String id); }

    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) System.exit(1); }
    static void await(String what, long ms, BooleanSupplier c) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) { if (c.getAsBoolean()) { check(true, what); return; } Thread.sleep(50); }
        check(false, what);
    }
    static boolean near(Member a, Member b, long ms) { return Math.abs(a.pos() - b.pos()) <= ms; }

    static JSONObject control(String type, Object... kv) throws Exception {
        CompletableFuture<JSONObject> result = new CompletableFuture<>();
        JSONObject data = new JSONObject(); for (int i = 0; i < kv.length; i += 2) data.put((String) kv[i], kv[i + 1]);
        WsClient ws = new WsClient(url, null, new WsClient.Listener() {
            public void onOpen(WsClient s) { try { s.send(new JSONObject().put("type", type).put("data", data).put("callbackId", "x").toString()); } catch (Exception e) { result.completeExceptionally(e); } }
            public void onText(WsClient s, String t) { try { JSONObject o = new JSONObject(t); if (o.optString("callbackId").equals("x")) result.complete(o.getJSONObject("data")); } catch (Exception e) { result.completeExceptionally(e); } }
            public void onClosed(WsClient s, int c, String r) {}
        });
        ws.connect(); try { return result.get(5, TimeUnit.SECONDS); } finally { ws.close(); }
    }

    public static void main(String[] args) throws Exception {
        url = args[0];
        switch (args[1]) { case "basic": basic(); break; case "episodes": episodes(); break; case "network": network(); break; case "ads": ads(); break; case "headset": headset(); break; case "races": races(); break; case "latency": latency(); break; case "resume": resume(); break; case "adhold": adHold(); break; case "links": links(); break; }
        System.out.println("PASS " + args[1]);
        System.exit(0);
    }

    static Member[] pair(long startMs) throws Exception {
        String[] video = {A};
        SessionSource source = id -> { try { return new JSONObject().put("videoId", video[0]).put("videoService", "disney"); } catch (Exception e) { throw new RuntimeException(e); } };
        Member host = new Member("Host", source), guest = new Member("Guest", source);
        host.act(() -> { host.player.open(A); host.player.base = startMs; });
        host.act(host.party::host);
        await("host is in the party", 5000, () -> host.status() == Party.Status.ACTIVE);
        String id = PartyLink.parse(host.party.link());
        await("host sent its position", 3000, () -> { try { return control("test.session", "sessionId", id).getInt("updates") >= 1; } catch (Exception e) { return false; } });
        guest.act(() -> guest.party.join(id));
        await("guest opened the video at the host position", 6000, () -> guest.status() == Party.Status.ACTIVE && A.equals(guest.video()) && near(host, guest, 700));
        Thread.sleep(1500);
        return new Member[]{host, guest};
    }

    static void basic() throws Exception {
        Member[] m = pair(100_000); Member host = m[0], guest = m[1];
        String id = PartyLink.parse(host.party.link());
        check(host.playing() && guest.playing(), "both play");
        int updates = control("test.session", "sessionId", id).getInt("updates");
        Thread.sleep(6000);
        check(control("test.session", "sessionId", id).getInt("updates") == updates, "steady playback sends nothing");
        check(guest.player.seeks == 1, "steady playback does not seek, seeks=" + guest.player.seeks);

        guest.act(guest.player::pause);
        await("host follows a pause of the guest", 2000, () -> !host.playing());
        Thread.sleep(700);
        guest.act(guest.player::play);
        await("host follows play", 2000, host::playing);
        Thread.sleep(700);
        host.act(() -> host.player.seekTo(700_000));
        await("guest follows a seek", 4000, () -> guest.pos() > 699_000 && near(host, guest, 1500));
        await("both play after the seek", 4000, () -> host.playing() && guest.playing());
        Thread.sleep(6000);
        check(near(host, guest, 2500) && host.playing() && guest.playing(), "still together");
        updates = control("test.session", "sessionId", id).getInt("updates");
        Thread.sleep(3000);
        check(control("test.session", "sessionId", id).getInt("updates") == updates, "no echo loop, updates=" + updates);

        guest.act(() -> guest.party.sendChat("  こんにちは \"x\" 🎬 "));
        await("chat arrives", 2000, () -> host.chat.contains("Guest:こんにちは \"x\" 🎬:false") && guest.chat.contains("Guest:こんにちは \"x\" 🎬:true"));
        check(host.loop.call(host.party::memberCount) == 2, "two members");
        guest.act(guest.party::leave);
        await("member count drops", 2000, () -> host.loop.call(host.party::memberCount) == 1);
        check(guest.status() == Party.Status.IDLE && guest.party.link() == null, "guest left");
    }

    static void episodes() throws Exception {
        Member[] m = pair(50_000); Member host = m[0], guest = m[1];
        host.act(() -> host.player.open(B));
        await("guest follows to the next episode", 5000, () -> B.equals(guest.video()));
        await("both play the new episode together", 5000, () -> host.playing() && guest.playing() && host.pos() > 800 && near(host, guest, 1500));
        Thread.sleep(6000);
        check(host.pos() > 5000 && near(host, guest, 2500) && host.playing() && guest.playing(), "no jump back to the start");
        host.act(() -> host.player.ready = false);
        Thread.sleep(1000);
        check(guest.playing(), "closing the player does not pause the others");
        guest.act(() -> guest.player.open(A));
        Thread.sleep(500);
        host.act(() -> host.player.open(A));
        await("host is back in sync", 8000, () -> A.equals(host.video()) && A.equals(guest.video()) && near(host, guest, 2500) && host.playing() && guest.playing());

        String id = PartyLink.parse(host.party.link());
        control("test.lock", "sessionId", id, "lock", true);
        long before = host.pos();
        guest.act(() -> guest.player.seekTo(900_000));
        await("a refused seek is undone", 9000, () -> guest.pos() < before + 20_000 && near(host, guest, 2500));
        check(host.pos() < before + 20_000, "the others are not moved");
    }

    static void network() throws Exception {
        Member[] m = pair(200_000); Member host = m[0], guest = m[1];
        String id = PartyLink.parse(host.party.link());
        control("test.drop", "sessionId", id);
        await("connection loss is noticed", 2000, () -> host.status() == Party.Status.RECONNECTING || guest.status() == Party.Status.RECONNECTING);
        await("both reconnect", 8000, () -> host.status() == Party.Status.ACTIVE && guest.status() == Party.Status.ACTIVE);
        Thread.sleep(1500);
        check(host.playing() && guest.playing() && host.pos() > 200_000 && near(host, guest, 2500), "playback went on");
        host.act(host.player::pause);
        await("sync works after the reconnect", 3000, () -> !guest.playing());
        control("test.refuseReboot", "sessionId", id);
        control("test.drop", "sessionId", id);
        Thread.sleep(300);
        await("both join again if the server refuses to resume", 8000, () -> host.status() == Party.Status.ACTIVE && guest.status() == Party.Status.ACTIVE);
        Thread.sleep(700); // A member that has just joined follows the party before it can control it.
        guest.act(guest.player::play);
        await("sync works after joining again", 4000, host::playing);
        Member lost = new Member("Lost", x -> null);
        lost.act(() -> lost.party.join("0000000000000000"));
        await("unknown session is reported", 2000, () -> lost.problems.contains("NOT_FOUND/null"));
        Member other = new Member("Other", x -> { try { return new JSONObject().put("videoId", "1").put("videoService", "netflix"); } catch (Exception e) { return null; } });
        other.act(() -> other.party.join("0000000000000000"));
        await("other service is reported", 2000, () -> other.problems.contains("OTHER_SERVICE/netflix"));
        Member stale = new Member("Stale", x -> { try { return new JSONObject().put("videoId", A).put("videoService", "disney"); } catch (Exception e) { return null; } });
        stale.act(() -> stale.party.join("0000000000000000"));
        await("server refusal is reported", 4000, () -> stale.problems.contains("REFUSED/Invalid session id."));
        check(stale.status() == Party.Status.IDLE, "failed join is cleaned up");
    }

    static void headset() throws Exception {
        Member[] m = pair(300_000); Member host = m[0], guest = m[1];
        // The app pauses, and resumes by itself a moment after it is back.
        host.act(() -> { host.player.pause(); host.player.ready = false; });
        Thread.sleep(5000);
        check(guest.playing() && guest.pos() > 305_000, "taking the headset off does not pause the others");
        host.act(() -> host.player.ready = true);
        Thread.sleep(600);
        host.act(host.player::play);
        await("the member catches up", 6000, () -> host.playing() && near(host, guest, 2500));
        check(guest.pos() > 305_000 && guest.playing(), "the others are not pulled back");

        guest.act(() -> guest.player.seekTo(1_397_000));
        await("a seek during the catching up is followed", 3000, () -> host.pos() > 1_394_000);
        int seeks = host.player.seeks;
        Thread.sleep(6000);
        check(host.player.seeks <= seeks + 1, "no seek loop at the end");

        guest.act(guest.party::leave);
        await("host is alone", 2000, () -> host.loop.call(host.party::memberCount) == 1);
        host.act(() -> { host.player.seekTo(500_000); host.player.play(); });
        Thread.sleep(1500);
        host.act(() -> { host.player.pause(); host.player.ready = false; });
        Thread.sleep(4000);
        host.act(() -> { host.player.ready = true; host.player.play(); });
        Thread.sleep(1500);
        check(host.pos() < 504_000 && host.playing(), "alone, playback goes on where it stopped, pos=" + host.pos());
    }

    static void races() throws Exception {
        Member[] m = pair(100_000); Member host = m[0], guest = m[1];
        host.player.bufferMs = 3000;
        host.act(() -> host.player.seekTo(400_000));
        Thread.sleep(1200);
        guest.act(guest.player::pause);
        Thread.sleep(4000);
        check(!host.playing() && !guest.playing(), "a pause is not overridden by a member that is still loading");

        guest.act(guest.player::play);
        await("both play", 5000, () -> host.playing() && guest.playing());
        Thread.sleep(3500);
        guest.act(() -> guest.player.seekTo(800_000));
        Thread.sleep(1500);
        host.act(host.player::pause);
        await("a pause while loading after a remote seek is sent", 2000, () -> !guest.playing());
        Thread.sleep(6000);
        check(!host.playing() && !guest.playing() && near(host, guest, 2500) && guest.pos() > 795_000, "and it is not undone, pos=" + guest.pos());

        // The party is paused, and the app resumes by itself after the headset is back on.
        host.player.bufferMs = 300;
        host.act(() -> host.player.ready = false);
        Thread.sleep(1000);
        host.act(() -> host.player.ready = true);
        Thread.sleep(400);
        host.act(host.player::play);
        Thread.sleep(1500);
        check(!host.playing() && !guest.playing(), "the app's own resume does not start a paused party");
    }

    static void latency() throws Exception {
        Member[] m = pair(100_000); Member host = m[0], guest = m[1];
        host.act(host.player::pause);
        await("both paused", 3000, () -> !guest.playing());
        Thread.sleep(1500);
        long start = host.pos();
        for (int i = 0; i < 5; i++) { host.act(() -> host.player.seekTo(host.player.positionMs() + 10_000)); Thread.sleep(370); }
        Thread.sleep(3500);
        check(host.pos() == start + 50_000, "five quick skips add up, moved " + (host.pos() - start));
        check(near(host, guest, 2500), "the guest is at the same position");
        host.act(host.player::play); Thread.sleep(300); host.act(host.player::pause); Thread.sleep(300); host.act(host.player::play);
        Thread.sleep(3000);
        check(host.playing() && guest.playing(), "quick play and pause end in the last state");
    }

    static void resume() throws Exception {
        Member[] m = pair(100_000); Member host = m[0], guest = m[1];
        String id = PartyLink.parse(host.party.link());
        host.act(() -> host.player.seekTo(700_000));
        await("guest follows", 4000, () -> guest.pos() > 699_000);
        Thread.sleep(1000);
        guest.act(() -> guest.player.setAd(true));
        await("host waits for the ad", 2000, () -> !host.playing());
        control("test.ignoreReboots", "sessionId", id, "count", 2);
        control("test.drop", "sessionId", id);
        guest.act(() -> guest.player.setAd(false));
        Thread.sleep(300);
        check(!host.loop.call(() -> host.party.sendChat("lost")), "a message without a connection is refused");
        await("both are back after two failed attempts", 12000, () -> host.status() == Party.Status.ACTIVE && guest.status() == Party.Status.ACTIVE);
        JSONObject reboot = control("test.session", "sessionId", id).getJSONObject("lastReboot");
        check(reboot.getLong("lastKnownTime") >= 699_000, "the current position is sent on reconnect, " + reboot.get("lastKnownTime"));
        await("a missed end of an ad does not block playback", 7000, () -> host.playing() && guest.playing());
        Thread.sleep(16_000);
        check(host.status() == Party.Status.ACTIVE && guest.status() == Party.Status.ACTIVE && host.problems.isEmpty() && guest.problems.isEmpty(), "old requests do not end the party");
    }

    static void adHold() throws Exception {
        Member[] m = pair(100_000); Member host = m[0], guest = m[1];
        guest.act(() -> guest.player.setAd(true));
        await("host waits for the ad", 2000, () -> !host.playing());
        Thread.sleep(800);
        host.act(() -> host.player.seekTo(500_000));
        Thread.sleep(1200);
        guest.act(() -> guest.player.setAd(false));
        await("a seek during the ad of another member keeps the party playing", 8000, () -> host.playing() && guest.playing() && host.pos() > 499_000 && near(host, guest, 2500));
        Thread.sleep(1500);

        // The user seeks across an ad break: the app shows the ad first and seeks afterwards.
        guest.act(() -> guest.player.setAd(true));
        Thread.sleep(3000);
        guest.act(() -> guest.player.setAd(false));
        Thread.sleep(400);
        guest.act(() -> guest.player.seekTo(900_000));
        await("a seek that was postponed by an ad reaches the others", 6000, () -> host.pos() > 899_000 && host.playing() && near(host, guest, 2500));
    }

    static void ads() throws Exception {
        Member[] m = pair(300_000); Member host = m[0], guest = m[1];
        guest.act(() -> guest.player.setAd(true));
        await("host waits during the ad of the guest", 3000, () -> !host.playing());
        Thread.sleep(1000);
        guest.act(() -> guest.player.setAd(false));
        await("both go on after the ad", 9000, () -> host.playing() && guest.playing() && near(host, guest, 2500));
        check(host.pos() > 299_000, "position kept");
    }

    static void links() {
        check("0123456789abcdef".equals(PartyLink.parse(" https://redirect.teleparty.com/join/0123456789abcdef\n")), "old link");
        check("0123456789abcdef".equals(PartyLink.parse("https://www.teleparty.com/join/0123456789abcdef?x=1")), "plain link");
        check("0123456789abcdef".equals(PartyLink.parse("https://www.teleparty.com/disney/a-movie-2024?sessionId=0123456789abcdef")), "title link");
        check("0123456789abcdef".equals(PartyLink.parse("見よう！ https://www.teleparty.com/join/0123456789abcdef 21時")), "link in a message");
        check(PartyLink.parse("https://www.disneyplus.com/play/" + A) == null, "not a party link");
        check(PartyLink.parse("hello") == null && PartyLink.parse(null) == null, "no link");
    }
}
