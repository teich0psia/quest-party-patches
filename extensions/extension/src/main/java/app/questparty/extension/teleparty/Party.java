package app.questparty.extension.teleparty;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * A Teleparty session, compatible with the browser extension (checked against version 5.9.4).
 * Use it on the {@link Scheduler} thread only.
 */
public final class Party {

    public enum Status {IDLE, CONNECTING, ACTIVE, RECONNECTING}

    /** Why a party could not be started or has ended. The UI turns this into text. */
    public enum Problem {NO_VIDEO, OTHER_SERVICE, NOT_FOUND, NO_CONNECTION, REFUSED}

    public interface Listener {
        /** The status, the members or the chat changed. */
        void onPartyChanged();

        void onChatMessage(ChatMessage message);

        /** @param detail The message of the server, or null. */
        void onProblem(Problem problem, String detail);
    }

    /** Finds the video of a session. Runs on its own thread and must call back on the {@link Scheduler}. */
    public interface SessionLookup {
        interface Callback {
            /** @param session The session, or null if it was not found. */
            void onResult(JSONObject session);
        }

        void find(String sessionId, Callback callback);
    }

    public static final String SERVER_URL = "wss://ws.teleparty.com";

    private static final String SERVICE = "disney";
    private static final String SERVICE_DOMAIN = "www.disneyplus.com";
    private static final String USER_ICON = "General/Alien.svg";
    private static final long REQUEST_TIMEOUT_MS = 15_000;
    private static final long LEAVE_TIMEOUT_MS = 2_000;
    private static final long CLOCK_INTERVAL_MS = 12_500;
    private static final int MAX_CHAT_MESSAGES = 200;
    private static final int MAX_CHAT_LENGTH = 1_500;

    private final String serverUrl;
    private final Scheduler scheduler;
    private final PlayerPort player;
    private final PartySettings settings;
    private final SessionLookup lookup;
    private final Listener listener;

    private Status status = Status.IDLE;
    private TelepartyConnection connection;
    private ServerClock clock;
    private PlaybackSync sync;
    private JSONObject session;
    private String sessionId;
    private String joinVideoId;
    private boolean hosting;
    private int memberCount;
    /** The id of this connection in the presence lists. */
    private String ownConnectionId = "";
    private final List<ChatMessage> chat = new ArrayList<>();

    private final Runnable tickTask = this::tick;
    private final Runnable clockTask = this::updateClock;

    public Party(String serverUrl, Scheduler scheduler, PlayerPort player, PartySettings settings,
                 SessionLookup lookup, Listener listener) {
        this.serverUrl = serverUrl;
        this.scheduler = scheduler;
        this.player = player;
        this.settings = settings;
        this.lookup = lookup;
        this.listener = listener;
    }

    public Status status() {
        return status;
    }

    /** @return The invite link, or null outside of a party. */
    public String link() {
        return sessionId == null || session == null ? null : PartyLink.build(sessionId);
    }

    public int memberCount() {
        return memberCount;
    }

    public List<ChatMessage> chat() {
        return Collections.unmodifiableList(chat);
    }

    /** Starts a party for the video that is open in the player. */
    public void host() {
        if (status != Status.IDLE) return;
        if (!player.isReady() || player.videoId() == null) {
            listener.onProblem(Problem.NO_VIDEO, null);
            return;
        }
        hosting = true;
        connect();
    }

    public void join(String newSessionId) {
        if (status != Status.IDLE) return;
        hosting = false;
        sessionId = newSessionId;
        setStatus(Status.CONNECTING);
        lookup.find(newSessionId, found -> {
            if (status != Status.CONNECTING || !newSessionId.equals(sessionId) || connection != null) return;
            String videoId = found == null ? "" : string(found, "videoId");
            if (videoId.isEmpty()) {
                fail(Problem.NOT_FOUND, null);
            } else if (!SERVICE.equalsIgnoreCase(string(found, "videoService"))) {
                fail(Problem.OTHER_SERVICE, string(found, "videoService"));
            } else {
                joinVideoId = videoId;
                connect();
            }
        });
    }

    public void leave() {
        if (status == Status.IDLE) return;
        if (connection != null) connection.send("leaveSession", new JSONObject());
        end();
    }

    /** Opens the video of the party, for a member that has left the player. */
    public void openVideo() {
        if (sync != null) sync.openVideo(System.currentTimeMillis());
    }

    /** @return False if there is no connection right now and the message was not sent. */
    public boolean sendChat(String text) {
        String body = text.trim();
        if (body.isEmpty()) return true;
        if (status != Status.ACTIVE || !connection.isReady()) return false;
        if (body.length() > MAX_CHAT_LENGTH) body = body.substring(0, MAX_CHAT_LENGTH);
        connection.send("sendMessage", object("body", body));
        return true;
    }

    private void connect() {
        clock = new ServerClock();
        TelepartyConnection[] holder = new TelepartyConnection[1];
        holder[0] = new TelepartyConnection(serverUrl, "https://www.teleparty.com", scheduler,
                new TelepartyConnection.Listener() {
                    @Override
                    public void onConnected(String userId) {
                        if (connection != holder[0]) return;
                        ownConnectionId = userId;
                        if (settings.permId() == null) settings.savePermId(userId);
                        if (session == null) startSession();
                        else resumeSession(userId);
                    }

                    @Override
                    public void onMessage(String type, JSONObject message) {
                        if (connection == holder[0]) Party.this.onMessage(type, message);
                    }

                    @Override
                    public void onLost() {
                        if (connection == holder[0]) fail(Problem.NO_CONNECTION, null);
                    }
                });
        connection = holder[0];
        setStatus(Status.CONNECTING);
        connection.open();
        scheduler.postDelayed(tickTask, PlaybackSync.TICK_MS);
    }

    private void startSession() {
        TelepartyConnection current = connection;
        scheduler.cancel(clockTask);
        updateClock();
        // The browser extension does this before every create and join.
        current.request("leaveSession", new JSONObject(), LEAVE_TIMEOUT_MS, ignored -> {
            if (connection != current || session != null) return;
            if (hosting) createSession(current);
            else joinSession(current, joinVideoId);
        });
    }

    private void createSession(TelepartyConnection current) {
        String videoId = player.isReady() ? player.videoId() : null;
        if (videoId == null) {
            fail(Problem.NO_VIDEO, null);
            return;
        }
        String videoType = player.videoType();
        JSONObject request = object(
                "controlLock", false,
                "reactionsDisabled", false,
                "videoId", videoId,
                "videoDuration", player.durationMs(),
                "videoType", videoType,
                "serviceDomain", SERVICE_DOMAIN,
                "videoService", SERVICE,
                "syncFromEnd", false,
                "permId", settings.permId(),
                "userSettings", userSettings());
        current.request("createSession", request, REQUEST_TIMEOUT_MS, response -> {
            if (connection != current || session != null || refused(response)) return;
            put(response, "videoType", videoType);
            enterSession(response, videoId);
            sync.startAsHost(videoId, System.currentTimeMillis());
        });
    }

    private void joinSession(TelepartyConnection current, String videoId) {
        JSONObject request = object(
                "videoId", videoId,
                "sessionId", sessionId,
                "videoService", SERVICE,
                "permId", settings.permId(),
                "userSettings", userSettings());
        current.request("joinSession", request, REQUEST_TIMEOUT_MS, response -> {
            if (connection != current || refused(response)) return;
            boolean isRejoin = session != null;
            enterSession(response, videoId);
            PartyState state = PartyState.from(response);
            if (state == null) state = new PartyState(false, 0, clock.now());
            sync.startAsGuest(videoId, state, isLocked(response), !isRejoin, System.currentTimeMillis());
        });
    }

    /** @return True if the request failed, in which case the party has been ended. */
    private boolean refused(JSONObject response) {
        if (response == null) {
            fail(Problem.NO_CONNECTION, null);
            return true;
        }
        String error = string(response, "errorMessage");
        if (error.isEmpty() && (sessionId != null || !string(response, "sessionId").isEmpty())) return false;
        fail(Problem.REFUSED, error.isEmpty() ? null : error);
        return true;
    }

    private void enterSession(JSONObject response, String videoId) {
        session = response;
        String newSessionId = string(response, "sessionId");
        if (!newSessionId.isEmpty()) sessionId = newSessionId;
        put(session, "sessionId", sessionId);
        put(session, "videoId", videoId);
        put(session, "videoService", SERVICE);
        put(session, "serviceDomain", SERVICE_DOMAIN);
        put(session, "permId", settings.permId());
        put(session, "userSettings", userSettings());
        put(session, "created", false);

        sync = new PlaybackSync(player, clock, new SyncOutput());
        JSONArray users = response.optJSONArray("userList");
        setMemberCount(users == null ? 1 : users.length());
        chat.clear();
        JSONArray messages = response.optJSONArray("messages");
        for (int i = 0; messages != null && i < messages.length(); i++) addChat(messages.optJSONObject(i), false);
        setStatus(Status.ACTIVE);
    }

    /** The connection was replaced. Take up the same session again. */
    private void resumeSession(String userId) {
        TelepartyConnection current = connection;
        scheduler.cancel(clockTask);
        updateClock();
        put(session, "userId", userId);
        put(session, "socketConnectionId", userId);
        put(session, "videoId", sync.videoId());
        PartyState last = sync.state();
        put(session, "state", last.playing ? PartyState.PLAYING : PartyState.PAUSED);
        put(session, "lastKnownTime", last.positionMs);
        put(session, "lastKnownTimeUpdatedAt", last.serverTimeMs);
        current.request("reboot", session, REQUEST_TIMEOUT_MS, response -> {
            if (connection != current || session == null) return;
            if (response == null || !string(response, "errorMessage").isEmpty()) {
                // The browser extension also falls back to joining again.
                joinSession(current, sync.videoId());
                return;
            }
            sync.onReconnected();
            // The messages that were sent in the meantime.
            JSONArray messages = response.optJSONArray("messages");
            for (int i = 0; messages != null && i < messages.length(); i++) {
                JSONObject missed = messages.optJSONObject(i);
                if (missed != null && !string(missed, "messageId").isEmpty()) addChat(missed, true);
            }
            String videoId = string(response, "videoId");
            if (!videoId.isEmpty() && !videoId.equals(sync.videoId())) {
                sync.onPartyVideo(videoId, System.currentTimeMillis());
            }
            PartyState state = PartyState.from(response);
            if (state != null) sync.onPartyState(state);
            setStatus(Status.ACTIVE);
        });
    }

    private void onMessage(String type, JSONObject message) {
        if (session == null) return;
        if (type.equals("userList")) {
            JSONArray users = message.optJSONArray("data");
            if (users == null) return;
            setMemberCount(users.length());
            listener.onPartyChanged();
            return;
        }

        JSONObject data = message.optJSONObject("data");
        if (data == null) return;
        switch (type) {
            case "updateSession":
                PartyState state = PartyState.from(data);
                if (state != null) sync.onPartyState(state);
                break;
            case "jumpToNextEpisode":
                String videoId = string(data, "videoId");
                if (!videoId.isEmpty()) sync.onPartyVideo(videoId, System.currentTimeMillis());
                break;
            case "setAdsPresence":
                // The own ad is handled by the sync itself, so only other members count here.
                sync.onOthersWatchingAds(hasOthers(data.optJSONArray("usersWatchingAds")));
                break;
            case "sendMessage":
                addChat(data, true);
                break;
            default:
                break;
        }
    }

    private boolean hasOthers(JSONArray userIds) {
        for (int i = 0; userIds != null && i < userIds.length(); i++) {
            if (!ownConnectionId.equals(userIds.optString(i))) return true;
        }
        return false;
    }

    private void setMemberCount(int count) {
        memberCount = count;
        sync.setAlone(hosting && count <= 1);
    }

    private void addChat(JSONObject data, boolean isNew) {
        if (data == null || !data.has("body")) return;
        String id = string(data, "messageId");
        for (ChatMessage old : chat) {
            if (!id.isEmpty() && id.equals(old.id)) return;
        }
        JSONObject sender = data.optJSONObject("userSettings");
        String nickname = string(data, "userNickname");
        if (nickname.isEmpty() && sender != null) nickname = string(sender, "userNickname");
        ChatMessage message = new ChatMessage(id, nickname, string(data, "body"),
                data.optBoolean("isSystemMessage"),
                string(data, "permId").equals(settings.permId()));
        chat.add(message);
        if (chat.size() > MAX_CHAT_MESSAGES) chat.remove(0);
        if (isNew) listener.onChatMessage(message);
    }

    private void tick() {
        if (connection == null) return;
        // Scheduled first, so that one failed run does not stop the party.
        scheduler.postDelayed(tickTask, PlaybackSync.TICK_MS);
        if (session != null) {
            if (connection.isReady()) {
                if (status == Status.ACTIVE) sync.tick(System.currentTimeMillis());
            } else {
                setStatus(Status.RECONNECTING);
            }
        }
    }

    private void updateClock() {
        TelepartyConnection current = connection;
        if (current == null) return;
        if (current.isReady()) {
            long sentAt = System.currentTimeMillis();
            ServerClock target = clock;
            current.request("getServerTime", new JSONObject(), CLOCK_INTERVAL_MS, response -> {
                if (response == null) {
                    // For example after the headset slept. Without this it takes a minute to notice.
                    if (connection == current) current.reconnect();
                    return;
                }
                double serverTime = response.optDouble("serverTime", Double.NaN);
                if (!Double.isNaN(serverTime)) {
                    target.addSample(sentAt, System.currentTimeMillis(), Math.round(serverTime));
                }
            });
        }
        scheduler.postDelayed(clockTask, CLOCK_INTERVAL_MS);
    }

    private void fail(Problem problem, String detail) {
        end();
        listener.onProblem(problem, detail);
    }

    private void end() {
        scheduler.cancel(tickTask);
        scheduler.cancel(clockTask);
        if (connection != null) connection.close();
        connection = null;
        session = null;
        sync = null;
        sessionId = null;
        joinVideoId = null;
        memberCount = 0;
        chat.clear();
        setStatus(Status.IDLE);
    }

    private void setStatus(Status newStatus) {
        if (status == newStatus) return;
        status = newStatus;
        listener.onPartyChanged();
    }

    /** The host may always control playback, whatever the server returns. */
    private boolean isLocked(JSONObject data) {
        return !hosting && data.optBoolean("controlLock");
    }

    private JSONObject userSettings() {
        return object(
                "userIcon", USER_ICON,
                "userIconFrame", "",
                "userNickname", settings.nickname(),
                "nameColor", "",
                "badge", "",
                "reactions", new JSONArray(Arrays.asList(
                        "heart", "angry", "fire", "laugh", "surprise", "cry")));
    }

    /** Android's optString() returns the text "null" for a JSON null. */
    private static String string(JSONObject object, String key) {
        return object.isNull(key) ? "" : object.optString(key);
    }

    private static JSONObject object(Object... keysAndValues) {
        JSONObject object = new JSONObject();
        for (int i = 0; i < keysAndValues.length; i += 2) put(object, (String) keysAndValues[i], keysAndValues[i + 1]);
        return object;
    }

    private static void put(JSONObject object, String key, Object value) {
        try {
            object.put(key, value);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private final class SyncOutput implements PlaybackSync.Output {
        @Override
        public void sendState(PartyState state) {
            TelepartyConnection current = connection;
            current.request("updateSession", object(
                    "state", state.playing ? PartyState.PLAYING : PartyState.PAUSED,
                    "lastKnownTime", state.positionMs,
                    "lastKnownTimeUpdatedAt", state.serverTimeMs,
                    "bufferingState", false), REQUEST_TIMEOUT_MS, response -> {
                if (connection != current || response == null) return;
                if (!checkRefused(response)) sync.onStateAccepted(state);
            });
        }

        @Override
        public void sendVideoChange(String videoId) {
            TelepartyConnection current = connection;
            current.request("nextEpisode", object("nextEpisode", videoId, "isNextEpisode", false),
                    REQUEST_TIMEOUT_MS, response -> {
                        if (connection == current && response != null) checkRefused(response);
                    });
        }

        @Override
        public void sendWatchingAds(boolean watching) {
            connection.send("setAdsPresence", object("watchingAds", watching));
        }

        @Override
        public void sendBuffering(boolean buffering) {
            connection.send("setBufferingPresence", object("buffering", buffering));
        }

        private boolean checkRefused(JSONObject response) {
            boolean refused = string(response, "errorMessage").equals("Locked Session");
            if (refused) sync.onChangeRefused();
            return refused;
        }
    }
}
