package app.questparty.extension.disney;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.view.View;

import app.questparty.extension.QuestParty;
import app.questparty.extension.teleparty.PlayerPort;

/** The player of the visible playback screen. */
public final class DisneyPlayer implements PlayerPort {
    private static final String MAIN_ACTIVITY = "com.bamtechmedia.dominguez.main.MainActivity";
    private static final int STATE_IDLE = 1;
    private static final int STATE_BUFFERING = 2;

    private final Context appContext;
    private Activity visibleActivity;
    private Activity playbackActivity;
    private View playbackView;
    private boolean headsetOff;

    private Object idsOwner;
    private VideoIds ids;

    public DisneyPlayer(Context appContext) {
        this.appContext = appContext;
    }

    public void setVisibleActivity(Activity activity) {
        visibleActivity = activity;
    }

    public void clearVisibleActivity(Activity activity) {
        if (visibleActivity == activity) visibleActivity = null;
    }

    /** @param activity The playback screen that is on display, or null. */
    public void setPlaybackActivity(Activity activity) {
        playbackActivity = activity;
        playbackView = null;
        idsOwner = null;
        ids = null;
    }

    /**
     * In an immersive environment the app pauses when the headset is taken off, while the screen stays open.
     * That is not a pause for the others.
     */
    public void setHeadsetOff(boolean headsetOff) {
        this.headsetOff = headsetOff;
    }

    public Activity playbackActivity() {
        return playbackActivity;
    }

    private View view() {
        if (playbackView == null && playbackActivity != null) {
            int id = playbackActivity.getResources().getIdentifier(
                    "playback_view", "id", playbackActivity.getPackageName());
            if (id != 0) playbackView = playbackActivity.findViewById(id);
        }
        return playbackView;
    }

    private Object loadedState() {
        View view = view();
        return view == null ? null : PlayerAccess.loadedState(view);
    }

    private Object session() {
        Object state = loadedState();
        return state == null ? null : PlayerAccess.session(state);
    }

    private Object exoPlayer() {
        Object session = session();
        return session == null ? null : PlayerAccess.exoPlayer(session);
    }

    private VideoIds ids() {
        Object state = loadedState();
        if (state == null) return null;
        if (state != idsOwner) {
            idsOwner = state;
            ids = VideoIds.parse(
                    text(PlayerAccess.content(state)),
                    text(PlayerAccess.request(state)));
            Log.i(QuestParty.TAG, "Video " + ids.deeplinkId + ", " + ids.type + (ids.isPromotion ? ", promotion" : ""));
        }
        return ids;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    @Override
    public boolean isReady() {
        if (headsetOff) return false;
        Object player = exoPlayer();
        return player != null && PlayerAccess.playbackState(player) != STATE_IDLE;
    }

    @Override
    public String videoId() {
        VideoIds current = ids();
        return current == null || current.isPromotion ? null : current.deeplinkId;
    }

    @Override
    public String videoType() {
        VideoIds current = ids();
        return current == null ? "feature" : current.type;
    }

    @Override
    public long durationMs() {
        View view = view();
        Long duration = view == null ? null : PlayerAccess.duration(view);
        return duration == null ? 0 : Math.max(0, duration);
    }

    @Override
    public long positionMs() {
        View view = view();
        return view == null ? 0 : Math.max(0, PlayerAccess.position(view));
    }

    @Override
    public boolean isPlaying() {
        Object player = exoPlayer();
        return player != null && PlayerAccess.playWhenReady(player);
    }

    @Override
    public boolean isBuffering() {
        Object player = exoPlayer();
        return player != null && PlayerAccess.playbackState(player) == STATE_BUFFERING;
    }

    @Override
    public boolean isPlayingAd() {
        Object session = session();
        return session != null && PlayerAccess.isPlayingAd(session);
    }

    @Override
    public void play() {
        Object session = session();
        if (session == null) return;
        Log.i(QuestParty.TAG, "Play");
        PlayerAccess.resume(session);
    }

    @Override
    public void pause() {
        Object session = session();
        if (session == null) return;
        Log.i(QuestParty.TAG, "Pause");
        PlayerAccess.pause(session);
    }

    @Override
    public void seekTo(long positionMs) {
        Object session = session();
        if (session == null) return;
        Log.i(QuestParty.TAG, "Seek from " + positionMs() + " to " + positionMs);
        PlayerAccess.seek(session, positionMs, isPlaying());
    }

    @Override
    public void openVideo(String videoId) {
        Log.i(QuestParty.TAG, "Open " + videoId);
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.disneyplus.com/play/" + videoId))
                .setClassName(appContext, MAIN_ACTIVITY);
        // The visible activity keeps the new screen in the same window, which matters in an environment.
        if (visibleActivity != null) visibleActivity.startActivity(intent);
        else appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
