package app.questparty.extension.teleparty;

/** What the party needs from a video player. Every method is called on the {@link Scheduler} thread. */
public interface PlayerPort {

    /** @return False if no video is open, or the app is in the background. */
    boolean isReady();

    /** @return The id used in https://www.disneyplus.com/play/ID, or null if it is not known. */
    String videoId();

    /** @return "episode", "feature" or "live". */
    String videoType();

    long durationMs();

    /** @return The position in the content, without ads. */
    long positionMs();

    /** @return True if the player plays, or will play as soon as it has buffered. */
    boolean isPlaying();

    boolean isBuffering();

    boolean isPlayingAd();

    void play();

    void pause();

    void seekTo(long positionMs);

    void openVideo(String videoId);
}
