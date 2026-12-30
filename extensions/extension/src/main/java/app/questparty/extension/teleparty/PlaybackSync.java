package app.questparty.extension.teleparty;

/**
 * Keeps the player and the party at the same position, using the same rules as the browser extension:
 * the player follows if it is more than 2.5 seconds away, and a local action is sent if it changes
 * play/pause or moves the position by a second or more.
 */
final class PlaybackSync {

    interface Output {
        void sendState(PartyState state);

        void sendVideoChange(String videoId);

        void sendWatchingAds(boolean watching);

        void sendBuffering(boolean buffering);
    }

    static final long TICK_MS = 250;
    private static final long SYNC_INTERVAL_MS = 5_000;
    private static final long FOLLOW_TOLERANCE_MS = 2_500;
    private static final long LOCAL_CHANGE_MS = 1_000;
    private static final long COMMAND_TIMEOUT_MS = 10_000;
    /** Opening a video can include a profile or PIN screen. */
    private static final long OPEN_VIDEO_TIMEOUT_MS = 90_000;
    /** How long to wait for the member who changed the video to send its state. */
    private static final long NEW_VIDEO_STATE_TIMEOUT_MS = 20_000;
    private static final long BUFFERED_STATE_TIMEOUT_MS = 20_000;
    /** After a longer gap between ticks the last sample says nothing about what the user did. */
    private static final long MAX_SAMPLE_AGE_MS = 2_000;
    /** The app does not seek into the last five seconds. */
    private static final long END_MARGIN_MS = 5_000;
    private static final long CONFIRM_TIMEOUT_MS = 5_000;
    private static final long SETTLE_MS = 2_000;
    private static final long AFTER_AD_MS = 1_500;

    private final PlayerPort player;
    private final ServerClock clock;
    private final Output output;

    private String videoId;
    private PartyState party;
    /** What the server last sent or accepted. It is restored if the server refuses a change. */
    private String acceptedVideoId;
    private PartyState acceptedState;
    private boolean locked;
    private boolean othersWatchingAds;

    private boolean alone;

    /** A member that joins must not send its own position before it has followed the party once. */
    private boolean mayBroadcast;

    private boolean hasSample;
    private long samplePositionMs;
    private long sampleTimeMs;
    private boolean samplePlaying;
    private boolean sampleBuffering;

    private boolean commandPending;
    private long commandDeadlineMs;
    private boolean commandPlaying;

    private long openDeadlineMs;
    private long newVideoStateDeadlineMs;
    /** The own state must be sent as soon as the player has stopped buffering. */
    private long broadcastWhenReadyDeadlineMs;
    private boolean broadcastOnlyIfDifferent;

    /** The last state sent, until the server has sent it back. */
    private PartyState unconfirmedState;
    private long unconfirmedDeadlineMs;
    /** The player did what the pending command asked for, so a pause after that comes from the user. */
    private boolean commandSeenPlaying;
    /** After the player was gone, the app itself can start or stop playback for a moment. */
    private boolean playerWasGone;
    private long settleDeadlineMs;
    /** Where the user was when an ad began, or -1. The app carries out a seek across an ad after the ad. */
    private long positionBeforeAdMs = -1;
    private long afterAdDeadlineMs;

    private long nextSyncMs;
    private boolean reportedAd;
    private boolean reportedBuffering;

    PlaybackSync(PlayerPort player, ServerClock clock, Output output) {
        this.player = player;
        this.clock = clock;
        this.output = output;
    }

    void startAsHost(String videoId, long nowMs) {
        this.videoId = videoId;
        acceptedVideoId = videoId;
        party = acceptedState = new PartyState(false, 0, clock.now());
        mayBroadcast = true;
        broadcastWhenReadyDeadlineMs = nowMs + BUFFERED_STATE_TIMEOUT_MS;
    }

    /** @param openIfClosed False for a member that is back after a lost connection and may have closed the player. */
    void startAsGuest(String videoId, PartyState state, boolean locked, boolean openIfClosed, long nowMs) {
        this.locked = locked;
        party = acceptedState = state;
        acceptedVideoId = videoId;
        if (openIfClosed || player.videoId() != null) setVideo(videoId, nowMs);
        else this.videoId = videoId;
    }

    /** Only the host may control playback. Go back to where the party really is. */
    void onChangeRefused() {
        locked = true;
        videoId = acceptedVideoId;
        party = acceptedState;
        unconfirmedState = null;
        broadcastWhenReadyDeadlineMs = 0;
        nextSyncMs = 0;
    }

    void setAlone(boolean alone) {
        this.alone = alone;
    }

    void openVideo(long nowMs) {
        setVideo(videoId, nowMs);
    }

    void onStateAccepted(PartyState state) {
        acceptedState = state;
    }

    /** The connection was replaced. Messages that were sent in the meantime are lost. */
    void onReconnected() {
        reportedAd = false;
        reportedBuffering = false;
        othersWatchingAds = false;
        unconfirmedState = null;
        if (!alone) broadcastWhenReadyDeadlineMs = 0;
    }

    PartyState state() {
        return party;
    }

    String videoId() {
        return videoId;
    }

    void onPartyState(PartyState state) {
        acceptedState = state;
        newVideoStateDeadlineMs = 0;
        if (unconfirmedState != null) {
            // The server handled this before the own update, so the own update is the newer one.
            if (state.equals(unconfirmedState)) unconfirmedState = null;
            return;
        }
        // Another member acted. Do not override that when this player has finished loading.
        broadcastWhenReadyDeadlineMs = 0;
        party = state;
        nextSyncMs = 0;
    }

    void onPartyVideo(String newVideoId, long nowMs) {
        acceptedVideoId = newVideoId;
        unconfirmedState = null;
        if (newVideoId.equals(videoId)) {
            // This member changed the video. The server has reset the position, so send the own one again.
            broadcastWhenReadyDeadlineMs = nowMs + BUFFERED_STATE_TIMEOUT_MS;
            broadcastOnlyIfDifferent = false;
            return;
        }
        party = acceptedState = new PartyState(false, 0, clock.now());
        newVideoStateDeadlineMs = nowMs + NEW_VIDEO_STATE_TIMEOUT_MS;
        setVideo(newVideoId, nowMs);
    }

    void onOthersWatchingAds(boolean watching) {
        if (othersWatchingAds == watching) return;
        othersWatchingAds = watching;
        nextSyncMs = 0;
    }

    private void setVideo(String newVideoId, long nowMs) {
        videoId = newVideoId;
        hasSample = false;
        commandPending = false;
        unconfirmedState = null;
        positionBeforeAdMs = -1;
        broadcastWhenReadyDeadlineMs = 0;
        broadcastOnlyIfDifferent = false;
        if (!newVideoId.equals(player.videoId())) {
            openDeadlineMs = nowMs + OPEN_VIDEO_TIMEOUT_MS;
            player.openVideo(newVideoId);
        }
    }

    void tick(long nowMs) {
        if (party == null) return;
        if (!player.isReady() || player.videoId() == null) {
            onPlayerGone(nowMs);
            return;
        }
        if (!player.videoId().equals(videoId)) {
            hasSample = false;
            onOtherVideoPlaying(nowMs);
            return;
        }
        openDeadlineMs = 0;
        if (playerWasGone) {
            playerWasGone = false;
            settleDeadlineMs = nowMs + SETTLE_MS;
        }
        if (unconfirmedState != null && nowMs > unconfirmedDeadlineMs) {
            unconfirmedState = null;
            party = acceptedState;
            nextSyncMs = 0;
        }

        boolean ad = player.isPlayingAd();
        if (ad != reportedAd) {
            reportedAd = ad;
            output.sendWatchingAds(ad);
            nextSyncMs = 0;
            if (ad) positionBeforeAdMs = hasSample && mayBroadcast && !commandPending && !locked ? samplePositionMs : -1;
            else if (positionBeforeAdMs >= 0) afterAdDeadlineMs = nowMs + AFTER_AD_MS;
        }
        if (ad) {
            hasSample = false;
            commandPending = false;
            return;
        }

        boolean playing = player.isPlaying();
        boolean buffering = player.isBuffering();
        long position = player.positionMs();
        if (buffering != reportedBuffering) {
            reportedBuffering = buffering;
            output.sendBuffering(buffering);
        }

        if (!isAdOver(playing, position, nowMs)) {
            saveSample(playing, position, buffering, nowMs);
            return;
        }

        if (broadcastWhenReadyDeadlineMs != 0) {
            if (!buffering || nowMs > broadcastWhenReadyDeadlineMs) {
                broadcastWhenReadyDeadlineMs = 0;
                boolean intended = othersWatchingAds ? party.playing : playing;
                if (!broadcastOnlyIfDifferent || differsFromParty(intended, position)) {
                    broadcast(intended, position, nowMs);
                }
                broadcastOnlyIfDifferent = false;
            }
        } else if (commandPending) {
            boolean arrived = !buffering && playing == commandPlaying
                    && (othersWatchingAds
                    || arrivedAtTarget(position)
                    || isAtEnd(position));
            if (playing) commandSeenPlaying = true;
            if (commandPlaying && commandSeenPlaying && !playing && !isAtEnd(position)) {
                commandPending = false;
                if (locked) follow(false, position, nowMs);
                else broadcast(false, arrivedAtTarget(position) ? position : targetPosition(), nowMs);
            } else if (arrived || nowMs > commandDeadlineMs) {
                commandPending = false;
            } else if (nowMs >= nextSyncMs && !buffering) {
                // The party can move on while this player is still on its way to the previous position.
                follow(playing, position, nowMs);
            }
        } else if (newVideoStateDeadlineMs > nowMs) {
            // Another member changed the video and has not sent its position yet.
            hasSample = false;
            return;
        } else {
            boolean changed = isLocalChange(playing, position, nowMs);
            if (changed && nowMs >= settleDeadlineMs) onLocalChange(playing, position, buffering, nowMs);
            else if ((changed || nowMs >= nextSyncMs) && !buffering) follow(playing, position, nowMs);
        }
        saveSample(playing, position, buffering, nowMs);
    }

    /**
     * The headset was taken off, the player was closed, or an environment is being opened. The party goes on.
     * Afterwards this member has to catch up, and must not pull the others back to where it was.
     */
    private void onPlayerGone(long nowMs) {
        positionBeforeAdMs = -1;
        hasSample = false;
        commandPending = false;
        if (alone) {
            // Nobody to catch up with. Continue where the player continues.
            broadcastWhenReadyDeadlineMs = nowMs + BUFFERED_STATE_TIMEOUT_MS;
            broadcastOnlyIfDifferent = false;
        } else if (nowMs > broadcastWhenReadyDeadlineMs) {
            broadcastWhenReadyDeadlineMs = 0;
            mayBroadcast = false;
            playerWasGone = true;
            nextSyncMs = 0;
        }
    }

    private void onOtherVideoPlaying(long nowMs) {
        if (nowMs < openDeadlineMs) return; // The party video is still opening.

        if (locked) {
            setVideo(videoId, nowMs);
            return;
        }
        videoId = player.videoId();
        mayBroadcast = true;
        party = new PartyState(false, 0, clock.now());
        output.sendVideoChange(videoId);
        broadcastWhenReadyDeadlineMs = nowMs + BUFFERED_STATE_TIMEOUT_MS;
        broadcastOnlyIfDifferent = false;
    }

    private boolean isLocalChange(boolean playing, long position, long nowMs) {
        if (!hasSample || !mayBroadcast) return false;
        long age = nowMs - sampleTimeMs;
        if (age > MAX_SAMPLE_AGE_MS) return false;
        if (playing != samplePlaying) return true;

        long predicted = samplePositionMs + (samplePlaying && !sampleBuffering ? age : 0);
        return Math.abs(position - predicted) >= LOCAL_CHANGE_MS;
    }

    private void onLocalChange(boolean playing, long position, boolean buffering, long nowMs) {
        if (locked) {
            follow(playing, position, nowMs);
            return;
        }
        // The player stops by itself at the end. The others reach the end on their own.
        if (!playing && isAtEnd(position)) return;
        if (othersWatchingAds) {
            if (playing) {
                follow(true, position, nowMs);
                return;
            }
            // Paused only because another member watches an ad. That must not become a pause of the party.
            playing = party.playing;
        }

        if (!differsFromParty(playing, position)) return;

        broadcast(playing, position, nowMs);
        // Loading can take long enough to fall behind the position that was just sent.
        if (buffering && playing) {
            broadcastWhenReadyDeadlineMs = nowMs + BUFFERED_STATE_TIMEOUT_MS;
            broadcastOnlyIfDifferent = true;
        }
    }

    private boolean differsFromParty(boolean playing, long position) {
        return playing != party.playing
                || Math.abs(position - party.expectedPositionMs(clock.now())) >= LOCAL_CHANGE_MS;
    }

    private void broadcast(boolean playing, long position, long nowMs) {
        party = new PartyState(playing, position, clock.now());
        unconfirmedState = party;
        unconfirmedDeadlineMs = nowMs + CONFIRM_TIMEOUT_MS;
        output.sendState(party);
        nextSyncMs = 0;
    }

    private void follow(boolean playing, long position, long nowMs) {
        if (player.durationMs() <= 0) return; // The app cannot seek yet.
        nextSyncMs = nowMs + SYNC_INTERVAL_MS;
        mayBroadcast = true;

        if (othersWatchingAds) {
            if (playing) {
                player.pause();
                expectCommand(false, nowMs);
            }
            return;
        }

        long expected = targetPosition();
        // Past the last position the app can seek to, everyone reaches the end on their own.
        if (isAtEnd(expected) && isAtEnd(position)) return;

        boolean acted = false;
        if (Math.abs(position - expected) > FOLLOW_TOLERANCE_MS) {
            player.seekTo(expected);
            acted = true;
        }
        if (playing != party.playing) {
            if (party.playing) player.play();
            else player.pause();
            acted = true;
        }
        if (acted) expectCommand(party.playing, nowMs);
        else commandPlaying = playing;
    }

    /** @return Where the player should be now, limited to what the app can seek to. */
    private long targetPosition() {
        long lastTarget = Math.max(0, player.durationMs() - END_MARGIN_MS);
        return Math.max(0, Math.min(party.expectedPositionMs(clock.now()), lastTarget));
    }

    private boolean arrivedAtTarget(long position) {
        return Math.abs(position - targetPosition()) <= FOLLOW_TOLERANCE_MS;
    }

    /**
     * After an ad, waits for a seek of the user that the app has postponed until the end of the ad.
     *
     * @return False while waiting.
     */
    private boolean isAdOver(boolean playing, long position, long nowMs) {
        if (positionBeforeAdMs < 0) return true;
        if (Math.abs(position - positionBeforeAdMs) > FOLLOW_TOLERANCE_MS) {
            positionBeforeAdMs = -1;
            broadcast(othersWatchingAds ? party.playing : playing, position, nowMs);
            return true;
        }
        if (nowMs < afterAdDeadlineMs) return false;
        positionBeforeAdMs = -1;
        return true;
    }

    private boolean isAtEnd(long position) {
        long duration = player.durationMs();
        return duration > 0 && position >= duration - END_MARGIN_MS - FOLLOW_TOLERANCE_MS;
    }

    /** Until the player has carried out the command, its changes are not taken for actions of the user. */
    private void expectCommand(boolean playing, long nowMs) {
        commandPending = true;
        commandPlaying = playing;
        commandSeenPlaying = false;
        commandDeadlineMs = nowMs + COMMAND_TIMEOUT_MS;
    }

    private void saveSample(boolean playing, long position, boolean buffering, long nowMs) {
        hasSample = true;
        samplePlaying = playing;
        samplePositionMs = position;
        sampleBuffering = buffering;
        sampleTimeMs = nowMs;
    }
}
