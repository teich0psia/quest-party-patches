package app.questparty.extension.teleparty;

import org.json.JSONObject;

/** The shared playback state: a position, the server time it was measured at, and whether it advances. */
public final class PartyState {
    static final String PLAYING = "playing";
    static final String PAUSED = "paused";

    public final boolean playing;
    public final long positionMs;
    public final long serverTimeMs;

    public PartyState(boolean playing, long positionMs, long serverTimeMs) {
        this.playing = playing;
        this.positionMs = positionMs;
        this.serverTimeMs = serverTimeMs;
    }

    /** @return Null if the message has no complete state. The server may send numbers as strings. */
    static PartyState from(JSONObject data) {
        String state = data.optString("state", "");
        double position = data.optDouble("lastKnownTime", Double.NaN);
        double updatedAt = data.optDouble("lastKnownTimeUpdatedAt", Double.NaN);
        if (Double.isNaN(position) || Double.isNaN(updatedAt)) return null;
        if (!state.equals(PLAYING) && !state.equals(PAUSED)) return null;
        return new PartyState(state.equals(PLAYING), Math.round(position), Math.round(updatedAt));
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof PartyState)) return false;
        PartyState state = (PartyState) other;
        return playing == state.playing && positionMs == state.positionMs && serverTimeMs == state.serverTimeMs;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(positionMs) * 31 + Long.hashCode(serverTimeMs);
    }

    public long expectedPositionMs(long serverNowMs) {
        return playing ? positionMs + Math.max(0, serverNowMs - serverTimeMs) : positionMs;
    }
}
