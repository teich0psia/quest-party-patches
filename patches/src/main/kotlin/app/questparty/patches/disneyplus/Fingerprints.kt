package app.questparty.patches.disneyplus

import app.morphe.patcher.Fingerprint
import com.android.tools.smali.dexlib2.AccessFlags

internal const val PLAYBACK_VIEW_CLASS = "Lcom/bamtechmedia/dominguez/player/api/PlaybackExperienceView;"

internal object ApplicationOnCreateFingerprint : Fingerprint(
    definingClass = "Lcom/bamtechmedia/dominguez/app/DominguezMobileApplication;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf(),
)

/** Walks from the view to the loaded player state, and reads the position from it. */
internal object GetPlayheadInfoFingerprint : Fingerprint(
    definingClass = PLAYBACK_VIEW_CLASS,
    name = "getPlayheadInfo",
    parameters = listOf(),
)

internal object LoadedStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf("Loaded(request=", ", content=", ", session="),
)

internal object PlayheadInfoToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf("PlayheadInfo(timelineType=", ", playheadPosition=", ", duration="),
)

/** The ids of a video, including the one in https://www.disneyplus.com/play/ID. */
internal object LookupToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    strings = listOf("ExploreApi(resourceId=", ", deeplinkId="),
)

/** Only the class of this method is used. It controls playback. */
internal object SessionThreadCheckFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "V",
    parameters = listOf(),
    strings = listOf("ExoPlaybackSession is accessed on the wrong thread: "),
)

private const val IMMERSIVE_ACTIVITY_CLASS =
    "Lcom/bamtechmedia/dominguez/viewingenvironment/meta/MetaSpatialActivity;"

internal object HeadsetOffFingerprint : Fingerprint(
    definingClass = IMMERSIVE_ACTIVITY_CLASS,
    name = "onHMDUnmounted",
    returnType = "V",
    parameters = listOf(),
)

internal object HeadsetOnFingerprint : Fingerprint(
    definingClass = IMMERSIVE_ACTIVITY_CLASS,
    name = "onHMDMounted",
    returnType = "V",
    parameters = listOf(),
)
