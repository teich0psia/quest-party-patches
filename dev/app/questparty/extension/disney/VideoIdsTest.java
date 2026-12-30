package app.questparty.extension.disney;

public class VideoIdsTest {
    static final String ID = "0A1b2c3d-1111-4111-8111-111111111111", OTHER = "99999999-1111-4111-8111-111111111111";

    static String lookup(String avail, String type, String title, String deeplink) {
        return "ExploreApi(resourceId=res==, availId=" + avail + ", contentType=" + type + ", liveRuntimeMillis=null, actionInfoBlock=eyJ=,"
                + " internalTitle=" + title + ", upNextId=null, deeplinkId=" + deeplink + ", startFromBeginning=false)";
    }

    static void check(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + " but was " + actual);
    }

    public static void main(String[] args) {
        String video = "ExploreApiVideo(lookupInfo=" + lookup("a1", "VOD", "Show - s1e2 - Odd, deeplinkId=x title", ID)
                + ", playerExperienceData=X(upNext=" + lookup("a2", "VOD", "Show - s1e3", OTHER) + "))";
        VideoIds ids = VideoIds.parse(video, "Lookup(lookupInfo=" + lookup("a1", "VOD", "t", "null") + ")");
        check(ID.toLowerCase(), ids.deeplinkId);
        check("episode", ids.type);
        check(ID.toLowerCase(), VideoIds.parse(null, "Lookup(lookupInfo=" + lookup("a1", "VOD", "t", "null") + ")").deeplinkId);
        check("episode", VideoIds.parse(null, "Lookup(lookupInfo=" + lookup("a1", "VOD", "t", "null") + ")").type);
        check(null, VideoIds.parse(null, "Lookup(lookupInfo=" + lookup("a3", "VOD", "t", "null") + ")").deeplinkId);
        check("feature", VideoIds.parse(lookup("a4", "VOD", "A Movie", OTHER)).type);
        check("live", VideoIds.parse(lookup("a5", "LIVE", "Game", OTHER)).type);
        check(true, VideoIds.parse(lookup("a6", "TRAILER", "A Movie", OTHER)).isPromotion);
        check(false, VideoIds.parse(lookup("a4", "VOD", "A Movie", OTHER)).isPromotion);
        check(null, VideoIds.parse(null, null).deeplinkId);
        System.out.println("PASS video ids");
    }
}
