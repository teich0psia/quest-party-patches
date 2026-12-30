package app.questparty.patches.disneyplus

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch

private const val EXTENSION_CLASS = "Lapp/questparty/extension/QuestParty;"

@Suppress("unused")
val telepartyPatch = patch(
    name = "Teleparty",
    description = "Adds Teleparty watch parties. Start or join a party from the headset and stay in sync " +
            "with people who use the Teleparty browser extension, with text chat.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_DISNEY_PLUS_QUEST)

    dependsOn(playerAccessPatch)

    execute {
        ApplicationOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->install(Landroid/app/Application;)V",
        )

        // At the start of the methods, because the app pauses the player from there.
        HeadsetOffFingerprint.method.addInstruction(0, "invoke-static { }, $EXTENSION_CLASS->onHeadsetOff()V")
        HeadsetOnFingerprint.method.addInstruction(0, "invoke-static { }, $EXTENSION_CLASS->onHeadsetOn()V")
    }
}
