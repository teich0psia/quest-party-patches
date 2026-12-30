package app.questparty.patches.disneyplus

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

internal val COMPATIBILITY_DISNEY_PLUS_QUEST = Compatibility(
    name = "Disney+ (Meta Quest)",
    packageName = "com.disney.disneyplus",
    apkFileType = ApkFileType.APK,
    appIconColor = 0x0B2A4A,
    targets = listOf(
        // The methods of the player are looked up while patching, so a version that is too different fails there.
        AppTarget(version = null, isExperimental = true),
        AppTarget(version = "26.23.1+rc1-2026.12.17"),
    ),
)
