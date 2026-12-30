package app.questparty.extension.teleparty;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads and builds invite links. */
public final class PartyLink {
    /** Links with a title in them, such as https://www.teleparty.com/disney/some-movie?sessionId=ID */
    private static final Pattern QUERY = Pattern.compile("[?&]sessionId=([A-Za-z0-9_-]{8,64})");
    private static final Pattern PATH = Pattern.compile("/join/([A-Za-z0-9_-]{8,64})");
    private static final Pattern BARE_ID = Pattern.compile("[A-Za-z0-9_-]{8,64}");

    private PartyLink() {
    }

    /** @return The session id in the text, or null if there is none. */
    public static String parse(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        Matcher query = QUERY.matcher(trimmed);
        if (query.find()) return query.group(1);
        Matcher path = PATH.matcher(trimmed);
        if (path.find()) return path.group(1);
        return BARE_ID.matcher(trimmed).matches() ? trimmed : null;
    }

    public static String build(String sessionId) {
        return "https://www.teleparty.com/join/" + sessionId;
    }
}
