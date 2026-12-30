package app.questparty.extension.disney;

import android.view.View;

/**
 * Access to the obfuscated player of the app. The patch replaces the body of every method here
 * with code for the app version that is being patched, see PlayerAccessPatch.kt.
 * All methods must be called on the main thread.
 */
@SuppressWarnings("unused")
final class PlayerAccess {

    private PlayerAccess() {
    }

    /** @return The state of a PlaybackExperienceView that has a video loaded, otherwise null. */
    static Object loadedState(View playbackView) {
        throw notPatched();
    }

    /** @return The request that opened the video. Its toString() contains the ids of the video. */
    static Object request(Object loadedState) {
        throw notPatched();
    }

    /** @return The video as described by the server. Its toString() contains the ids of the video too. */
    static Object content(Object loadedState) {
        throw notPatched();
    }

    /** @return The object that controls playback, or null. */
    static Object session(Object loadedState) {
        throw notPatched();
    }

    /** @return The position without ads in milliseconds, or -1. */
    static long position(View playbackView) {
        throw notPatched();
    }

    /** @return The duration in milliseconds, or null if it is not known. */
    static Long duration(View playbackView) {
        throw notPatched();
    }

    /** @return The androidx.media3 player, or null. */
    static Object exoPlayer(Object session) {
        throw notPatched();
    }

    static boolean playWhenReady(Object exoPlayer) {
        throw notPatched();
    }

    /** @return One of the androidx.media3 Player.STATE_ values. */
    static int playbackState(Object exoPlayer) {
        throw notPatched();
    }

    static boolean isPlayingAd(Object session) {
        throw notPatched();
    }

    static void pause(Object session) {
        throw notPatched();
    }

    static void resume(Object session) {
        throw notPatched();
    }

    static void seek(Object session, long positionMs, boolean playAfterSeek) {
        throw notPatched();
    }

    private static IllegalStateException notPatched() {
        return new IllegalStateException("Not patched");
    }
}
