package app.questparty.extension.net;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

import app.questparty.extension.teleparty.Party;
import app.questparty.extension.teleparty.Scheduler;

/** Asks Teleparty which video a session is for. */
public final class SessionApi implements Party.SessionLookup {
    private static final String URL_PREFIX = "https://api.teleparty.com/video?session=";
    private static final int TIMEOUT_MS = 10_000;
    private static final int MAX_BYTES = 256 * 1024;

    private final Scheduler scheduler;

    public SessionApi(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Override
    public void find(String sessionId, Callback callback) {
        Thread thread = new Thread(() -> {
            JSONObject session = null;
            try {
                session = new JSONObject(get(URL_PREFIX + URLEncoder.encode(sessionId, "UTF-8")));
            } catch (IOException | JSONException | RuntimeException ignored) {
                // Reported as "not found".
            }
            JSONObject result = session;
            scheduler.post(() -> callback.onResult(result));
        }, "tp-session-api");
        thread.setDaemon(true);
        thread.start();
    }

    private static String get(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int count = in.read(buffer); count != -1; count = in.read(buffer)) {
                    body.write(buffer, 0, count);
                    if (body.size() > MAX_BYTES) throw new IOException("Response too large");
                }
                return body.toString("UTF-8");
            }
        } finally {
            connection.disconnect();
        }
    }
}
