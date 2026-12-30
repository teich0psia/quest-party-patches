package app.questparty.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.IdentityHashMap;
import java.util.Map;

import app.questparty.extension.disney.DisneyPlayer;
import app.questparty.extension.net.SessionApi;
import app.questparty.extension.teleparty.ChatMessage;
import app.questparty.extension.teleparty.Party;
import app.questparty.extension.teleparty.PartySettings;
import app.questparty.extension.teleparty.Scheduler;
import app.questparty.extension.ui.PartyOverlay;
import app.questparty.extension.ui.Texts;

/**
 * Connects the party, the player and the screens. There is one instance per process, because an immersive
 * environment replaces the activities and the player, and the party has to survive that.
 */
public final class QuestParty implements Party.Listener, PartySettings {
    public static final String TAG = "QuestParty";

    private static final String PLAYBACK_ACTIVITY_PACKAGE = "com.bamtechmedia.dominguez.player.ui.playback.";
    private static final String IMMERSIVE_ACTIVITY =
            "com.bamtechmedia.dominguez.viewingenvironment.meta.MetaSpatialActivity";
    private static final String MAIN_ACTIVITY = "com.bamtechmedia.dominguez.main.MainActivity";
    private static final String KEY_PERM_ID = "perm_id";
    private static final String KEY_NICKNAME = "nickname";
    private static final int MAX_NICKNAME_LENGTH = 19;

    /** The app closes the player itself after 15 seconds in the background. */
    private static final long PLAYER_CLOSED_AFTER_MS = 14_000;
    /** Time for the app to open a video by itself, for example from a link. */
    private static final long REOPEN_DELAY_MS = 3_000;

    private static QuestParty instance;

    private final SharedPreferences preferences;
    private final DisneyPlayer player;
    private final Party party;
    private final Map<Activity, PartyOverlay> overlays = new IdentityHashMap<>();

    /** Called by the patch from Application.onCreate(). A failure here must never stop the app. */
    @SuppressWarnings("unused")
    public static void install(Application application) {
        try {
            if (instance == null) instance = new QuestParty(application);
        } catch (Throwable t) {
            Log.e(TAG, "Could not start", t);
        }
    }

    /** Called by the patch from the immersive activity, before the app reacts to it. */
    @SuppressWarnings("unused")
    public static void onHeadsetOff() {
        if (instance != null) instance.player.setHeadsetOff(true);
    }

    @SuppressWarnings("unused")
    public static void onHeadsetOn() {
        if (instance != null) instance.player.setHeadsetOff(false);
    }

    private QuestParty(Application application) {
        preferences = application.getSharedPreferences("quest_party", Context.MODE_PRIVATE);
        player = new DisneyPlayer(application);
        MainThread mainThread = new MainThread();
        party = new Party(Party.SERVER_URL, mainThread, player, this, new SessionApi(mainThread), this);
        application.registerActivityLifecycleCallbacks(new Screens());
    }

    public Party party() {
        return party;
    }

    @Override
    public String permId() {
        return preferences.getString(KEY_PERM_ID, null);
    }

    @Override
    public void savePermId(String permId) {
        preferences.edit().putString(KEY_PERM_ID, permId).apply();
    }

    @Override
    public String nickname() {
        return preferences.getString(KEY_NICKNAME, "");
    }

    public void saveNickname(String nickname) {
        String trimmed = nickname.trim();
        if (trimmed.length() > MAX_NICKNAME_LENGTH) trimmed = trimmed.substring(0, MAX_NICKNAME_LENGTH);
        preferences.edit().putString(KEY_NICKNAME, trimmed).apply();
    }

    @Override
    public void onPartyChanged() {
        Log.i(TAG, "Party " + party.status() + ", members " + party.memberCount());
        for (PartyOverlay overlay : overlays.values()) overlay.refresh();
    }

    @Override
    public void onChatMessage(ChatMessage message) {
        for (PartyOverlay overlay : overlays.values()) overlay.showMessage(message);
    }

    @Override
    public void onProblem(Party.Problem problem, String detail) {
        Log.w(TAG, "Party ended: " + problem + (detail == null ? "" : ", " + detail));
        for (PartyOverlay overlay : overlays.values()) overlay.showNotice(Texts.problem(problem, detail));
    }

    private final class Screens implements Application.ActivityLifecycleCallbacks {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private int startedActivities;
        /** When the app went to the background with a party video open, or 0. */
        private long leftVideoAtMs;

        /**
         * Someone who takes the headset off for a break has to open the video again by hand otherwise.
         * The app shows the player for a moment and closes it then, so what is open is checked later.
         */
        private void reopenVideoAfterBreak() {
            boolean wasClosed = leftVideoAtMs != 0
                    && SystemClock.elapsedRealtime() - leftVideoAtMs >= PLAYER_CLOSED_AFTER_MS;
            leftVideoAtMs = 0;
            if (!wasClosed) return;
            handler.postDelayed(() -> {
                if (player.playbackActivity() == null && startedActivities > 0) party.openVideo();
            }, REOPEN_DELAY_MS);
        }

        @Override
        public void onActivityStarted(Activity activity) {
            startedActivities++;
            String name = activity.getClass().getName();
            boolean isPlayback = name.startsWith(PLAYBACK_ACTIVITY_PACKAGE);
            if (!isPlayback && !name.equals(MAIN_ACTIVITY)) return;
            try {
                player.setVisibleActivity(activity);
                if (isPlayback) player.setPlaybackActivity(activity);
                reopenVideoAfterBreak();
                if (!overlays.containsKey(activity)) {
                    overlays.put(activity, new PartyOverlay(activity, QuestParty.this, isPlayback));
                }
            } catch (Throwable t) {
                Log.e(TAG, "Could not add the party button", t);
            }
        }

        @Override
        public void onActivityResumed(Activity activity) {
            // When returning from another screen its onStop() comes after this activity was started.
            if (overlays.containsKey(activity)) player.setVisibleActivity(activity);
        }

        @Override
        public void onActivityStopped(Activity activity) {
            startedActivities--;
            if (player.playbackActivity() != activity) return;
            player.setPlaybackActivity(null);
            boolean isInBackground = startedActivities == 0;
            if (isInBackground && party.status() != Party.Status.IDLE) leftVideoAtMs = SystemClock.elapsedRealtime();
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
            if (activity.getClass().getName().equals(IMMERSIVE_ACTIVITY)) player.setHeadsetOff(false);
            player.clearVisibleActivity(activity);
            PartyOverlay overlay = overlays.remove(activity);
            if (overlay != null) overlay.detach();
        }

        @Override
        public void onActivityCreated(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
            if (player.playbackActivity() != activity) return;
            try {
                // Remembers the id, because switching to or from an environment loses it.
                player.videoId();
            } catch (RuntimeException | LinkageError e) {
                Log.e(TAG, "Could not read the video id", e);
            }
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }
    }

    private static final class MainThread implements Scheduler {
        private final Handler handler = new Handler(Looper.getMainLooper());

        @Override
        public void post(Runnable task) {
            handler.post(guard(task));
        }

        @Override
        public void postDelayed(Runnable task, long delayMs) {
            // The task is the token, so that cancel() finds the wrapped runs.
            handler.postDelayed(guard(task), task, delayMs);
        }

        @Override
        public void cancel(Runnable task) {
            handler.removeCallbacksAndMessages(task);
        }

        /** An unexpected change in the app must not turn into a crash of the video. */
        private static Runnable guard(Runnable task) {
            return () -> {
                try {
                    task.run();
                } catch (RuntimeException | LinkageError e) {
                    Log.e(TAG, "Party task failed", e);
                }
            };
        }
    }
}
