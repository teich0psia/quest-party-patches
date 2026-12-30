import app.questparty.extension.net.SessionApi;
import app.questparty.extension.teleparty.*;

/**
 * Joins a real party with a simulated player, to test a headset without a second person.
 * -Dserver=ws://localhost:PORT goes through flaky-proxy.mjs, to test a lost connection.
 * Usage: LiveGuest <invite link> <step>...   Reads the steps from standard input, one per line, if there are none.
 * Steps: wait:SECONDS chat:TEXT pause play seek:+SECONDS seek:-SECONDS next:VIDEO_ID now
 */
public class LiveGuest {
    static final long START = System.currentTimeMillis();

    static void log(String text) { System.out.printf("%6.1f  %s%n", (System.currentTimeMillis() - START) / 1000.0, text); }

    public static void main(String[] args) throws Exception {
        String id = PartyLink.parse(args[0]);
        if (id == null) { System.out.println("No invite link"); System.exit(2); }

        PartyTest.Loop loop = new PartyTest.Loop();
        PartyTest.FakePlayer player = new PartyTest.FakePlayer() {
            @Override public void play() { log("party -> play at " + positionMs()); super.play(); }
            @Override public void pause() { log("party -> pause at " + positionMs()); super.pause(); }
            @Override public void seekTo(long ms) { log("party -> seek " + positionMs() + " to " + ms); super.seekTo(ms); }
            @Override public void openVideo(String video) { log("party -> open " + video); super.openVideo(video); }
            @Override public long durationMs() { return 4 * 3_600_000; }
        };
        Party[] party = new Party[1];
        party[0] = new Party(System.getProperty("server", Party.SERVER_URL), loop, player, new PartySettings() {
            String permId;
            public String permId() { return permId; }
            public void savePermId(String value) { permId = value; }
            public String nickname() { return "PC test"; }
        }, new SessionApi(loop), new Party.Listener() {
            public void onPartyChanged() { log("status " + party[0].status() + ", members " + party[0].memberCount()); }
            public void onChatMessage(ChatMessage m) { log("chat" + (m.isSystem ? " (system)" : m.isOwn ? " (own)" : "") + " " + m.nickname + ": " + m.body); }
            public void onProblem(Party.Problem p, String detail) { log("PROBLEM " + p + " " + detail); System.exit(1); }
        });
        loop.run(() -> party[0].join(id));
        for (int i = 0; i < 100 && loop.call(party[0]::status) != Party.Status.ACTIVE; i++) Thread.sleep(100);
        Thread.sleep(2500);

        java.util.Iterator<String> steps = args.length > 1
                ? java.util.Arrays.asList(args).subList(1, args.length).iterator()
                : new java.io.BufferedReader(new java.io.InputStreamReader(System.in, "UTF-8")).lines().iterator();
        while (steps.hasNext()) {
            String line = steps.next();
            String[] step = line.split(":", 2);
            if (!step[0].matches("wait|now")) log("me -> " + line);
            switch (step[0]) {
                case "wait": Thread.sleep((long) (Double.parseDouble(step[1]) * 1000)); break;
                case "chat": loop.run(() -> party[0].sendChat(step[1])); break;
                // The super methods, so that the log shows only what the party did.
                case "now": break;
                case "next": loop.run(() -> player.open(step[1])); break;
                case "pause": loop.run(() -> { player.settle(); player.playing = false; }); break;
                case "play": loop.run(() -> { player.settle(); player.playing = true; }); break;
                case "seek": loop.run(() -> { player.settle(); player.base = Math.max(0, player.base + Double.parseDouble(step[1]) * 1000); }); break;
                default: throw new IllegalArgumentException(line);
            }
            log("now " + loop.call(player::videoId) + " " + loop.call(player::positionMs) + (loop.call(player::isPlaying) ? " playing" : " paused"));
        }
        loop.run(party[0]::leave);
        Thread.sleep(500);
        System.exit(0);
    }
}
