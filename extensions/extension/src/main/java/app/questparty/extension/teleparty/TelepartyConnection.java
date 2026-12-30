package app.questparty.extension.teleparty;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import app.questparty.extension.net.WsClient;

/**
 * One logical connection to the Teleparty server. It reconnects by itself and matches responses to requests.
 * All methods and callbacks run on the {@link Scheduler} thread.
 */
final class TelepartyConnection implements WsClient.Listener {

    interface Listener {
        /** The server accepted the connection. Also called after each reconnect. */
        void onConnected(String userId);

        void onMessage(String type, JSONObject message);

        /** Reconnecting was given up. */
        void onLost();
    }

    interface Callback {
        /** @param data The response, or null if none arrived in time. */
        void onResponse(JSONObject data);
    }

    private static final long PING_INTERVAL_MS = 15_000;
    private static final long USER_ID_TIMEOUT_MS = 20_000;
    /** About three minutes, enough for a router to restart. */
    private static final int MAX_ATTEMPTS = 45;
    private static final long FIRST_RETRY_DELAY_MS = 500;
    private static final long RETRY_DELAY_MS = 4_000;

    private final String url;
    private final String origin;
    private final Scheduler scheduler;
    private final Listener listener;
    private final Map<String, Callback> callbacks = new HashMap<>();
    private final Random random = new Random();

    private WsClient socket;
    private boolean ready;
    private boolean closed;
    private int attempts;

    private final Runnable pingTask = this::ping;
    private final Runnable openTask = this::open;
    private final Runnable userIdTimeout = () -> {
        if (socket != null) socket.close();
    };

    TelepartyConnection(String url, String origin, Scheduler scheduler, Listener listener) {
        this.url = url;
        this.origin = origin;
        this.scheduler = scheduler;
        this.listener = listener;
    }

    void open() {
        if (closed) return;
        socket = new WsClient(url, origin, this);
        socket.connect();
        scheduler.postDelayed(userIdTimeout, USER_ID_TIMEOUT_MS);
    }

    void close() {
        closed = true;
        ready = false;
        callbacks.clear();
        scheduler.cancel(pingTask);
        scheduler.cancel(openTask);
        scheduler.cancel(userIdTimeout);
        if (socket != null) socket.close();
    }

    /** Replaces a connection that no longer answers. */
    void reconnect() {
        if (socket != null) socket.close();
    }

    boolean isReady() {
        return ready;
    }

    void send(String type, JSONObject data) {
        sendFrame(type, data, "null");
    }

    void request(String type, JSONObject data, long timeoutMs, Callback callback) {
        String id = randomHex16();
        callbacks.put(id, callback);
        sendFrame(type, data, id);
        scheduler.postDelayed(() -> respond(id, null), timeoutMs);
    }

    private void sendFrame(String type, JSONObject data, String callbackId) {
        if (!ready) return;
        try {
            socket.send(new JSONObject()
                    .put("type", type)
                    .put("data", data)
                    .put("callbackId", callbackId)
                    .toString());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private void respond(String id, JSONObject data) {
        Callback callback = callbacks.remove(id);
        if (callback != null) callback.onResponse(data);
    }

    private void ping() {
        if (socket != null && socket.isOpen()) socket.send("{\"type\":\"ping\"}");
        scheduler.postDelayed(pingTask, PING_INTERVAL_MS);
    }

    @Override
    public void onOpen(WsClient source) {
        scheduler.post(() -> {
            if (closed || source != socket) return;
            scheduler.cancel(pingTask);
            scheduler.postDelayed(pingTask, PING_INTERVAL_MS);
        });
    }

    @Override
    public void onText(WsClient source, String text) {
        scheduler.post(() -> {
            if (closed || source != socket) return;
            JSONObject message;
            try {
                message = new JSONObject(text);
            } catch (JSONException e) {
                return; // Not a protocol message.
            }

            String type = message.optString("type");
            if (type.equals("userId")) {
                JSONObject data = message.optJSONObject("data");
                String userId = data == null ? "" : data.optString("userId");
                if (userId.isEmpty() || ready) return;
                scheduler.cancel(userIdTimeout);
                ready = true;
                attempts = 0;
                listener.onConnected(userId);
                return;
            }

            String callbackId = message.isNull("callbackId") ? "" : message.optString("callbackId");
            if (!callbackId.isEmpty() && !callbackId.equals("null")) {
                JSONObject data = message.optJSONObject("data");
                respond(callbackId, data == null ? new JSONObject() : data);
            } else {
                listener.onMessage(type, message);
            }
        });
    }

    @Override
    public void onClosed(WsClient source, int code, String reason) {
        scheduler.post(() -> {
            if (closed || source != socket) return;
            ready = false;
            // Nobody answers these any more. onConnected() starts over.
            callbacks.clear();
            scheduler.cancel(pingTask);
            scheduler.cancel(userIdTimeout);

            attempts++;
            if (attempts > MAX_ATTEMPTS) {
                closed = true;
                listener.onLost();
                return;
            }
            scheduler.postDelayed(openTask, attempts <= 2 ? FIRST_RETRY_DELAY_MS : RETRY_DELAY_MS);
        });
    }

    private String randomHex16() {
        StringBuilder id = new StringBuilder(16);
        for (int i = 0; i < 16; i++) id.append(Character.forDigit(random.nextInt(16), 16));
        return id.toString();
    }
}
