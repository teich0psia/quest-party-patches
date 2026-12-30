package app.questparty.extension.disney;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the ids of a video from the text form of the app's lookup object. */
final class VideoIds {
    private static final int MAX_REMEMBERED = 200;
    /** The description of a video contains much more text, including the ids of other videos. */
    private static final Pattern LOOKUP = Pattern.compile(
            "ExploreApi\\(resourceId=.*?, startFromBeginning=", Pattern.DOTALL);
    private static final Pattern DEEPLINK_ID = Pattern.compile("deeplinkId=([A-Za-z0-9_-]+)");
    private static final Pattern AVAIL_ID = Pattern.compile("availId=([A-Za-z0-9_-]+)");
    private static final Pattern CONTENT_TYPE = Pattern.compile("contentType=([\\w-]+)");
    /** The internal title of an episode looks like "Some Show - s1e2 - Title". */
    private static final Pattern EPISODE = Pattern.compile("\\bs\\d+\\s*[:.-]?\\s*e\\d+\\b", Pattern.CASE_INSENSITIVE);

    /**
     * Entering or leaving an immersive environment restarts playback with a lookup that has no deeplink id.
     * The availability id is in both, so it leads back to what was seen before.
     */
    private static final Map<String, VideoIds> SEEN_BY_AVAIL_ID = new LinkedHashMap<>();

    /** The id in https://www.disneyplus.com/play/ID, or null. */
    final String deeplinkId;
    final String type;
    /** True for a trailer or a looping background video, which is not something to watch together. */
    final boolean isPromotion;

    private VideoIds(String deeplinkId, String type, boolean isPromotion) {
        this.deeplinkId = deeplinkId;
        this.type = type;
        this.isPromotion = isPromotion;
    }

    /** @param descriptions The text forms of the video and of the request for it, in order of preference. */
    static VideoIds parse(String... descriptions) {
        String deeplinkId = null;
        String availId = null;
        String type = "feature";
        boolean isPromotion = false;
        for (String description : descriptions) {
            Matcher matcher = LOOKUP.matcher(description == null ? "" : description);
            if (!matcher.find()) continue;
            String lookup = matcher.group();
            if (deeplinkId == null) deeplinkId = find(DEEPLINK_ID, lookup);
            if (availId == null) availId = find(AVAIL_ID, lookup);
            String contentType = String.valueOf(find(CONTENT_TYPE, lookup)).toLowerCase(Locale.ROOT);
            if (contentType.matches("trailer|video[_-]art")) isPromotion = true;
            if (contentType.matches("live|linear")) type = "live";
            else if (EPISODE.matcher(lookup).find()) type = "episode";
        }

        VideoIds ids = new VideoIds(
                deeplinkId == null ? null : deeplinkId.toLowerCase(Locale.ROOT), type, isPromotion);
        if (availId == null) return ids;
        synchronized (SEEN_BY_AVAIL_ID) {
            if (deeplinkId == null) {
                VideoIds seen = SEEN_BY_AVAIL_ID.get(availId);
                return seen == null ? ids : seen;
            }
            SEEN_BY_AVAIL_ID.put(availId, ids);
            if (SEEN_BY_AVAIL_ID.size() > MAX_REMEMBERED) {
                SEEN_BY_AVAIL_ID.remove(SEEN_BY_AVAIL_ID.keySet().iterator().next());
            }
        }
        return ids;
    }

    /** @return The last match, because a title in front of the ids can contain anything. */
    private static String find(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        String value = null;
        while (matcher.find()) value = matcher.group(1);
        return "null".equals(value) ? null : value;
    }
}
