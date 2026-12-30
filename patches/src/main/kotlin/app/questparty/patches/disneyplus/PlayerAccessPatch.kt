package app.questparty.patches.disneyplus

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

private const val ACCESS_CLASS = "Lapp/questparty/extension/disney/PlayerAccess;"
private const val MEDIA3_PLAYER = "Landroidx/media3/common/Player;"
private const val PAUSED_CAUSE = "Lcom/dss/sdk/pqoe/models/PlaybackPausedCause;"
private const val RESUMED_CAUSE = "Lcom/dss/sdk/pqoe/models/PlaybackResumedCause;"

/** Fills in the methods of the extension class PlayerAccess with the obfuscated names of this app version. */
internal val playerAccessPatch = patch(
    description = "Gives the extension access to the video player.",
) {
    extendWith("extensions/extension.mpe")

    execute {
        val playheadInfoMethod = GetPlayheadInfoFingerprint.method
        val playheadInfoClass = playheadInfoMethod.returnType

        // view.stream.stateHolder.stateFlow.getValue() as? Loaded
        val stateWalk = playheadInfoMethod.fieldsRead()
        val streamField = stateWalk[0]
        val stateFlowField = stateWalk[1]
        val getStateFlowValue = playheadInfoMethod.references<MethodReference>()
            .single { it.name == "getValue" && it.parameterTypes.isEmpty() }
        val streamGetter = GetPlayheadInfoFingerprint.classDef.methods.single {
            it.name == "getPlayerStateStream" && it.parameterTypes.isEmpty()
        }

        val loadedClass = LoadedStateToStringFingerprint.originalClassDef.type
        // The order of the text: request, content, session.
        val (requestField, contentField, appSessionField) = LoadedStateToStringFingerprint.originalMethod.fieldsRead()
        val videoField = classDefBy(contentField.type).instanceFields.single { it.type == "Ljava/lang/Object;" }

        val sessionClass = SessionThreadCheckFingerprint.originalClassDef
        val sessionType = sessionClass.type
        val sessionField = classDefBy(appSessionField.type).instanceFields.single { it.type in sessionClass.interfaces }

        val isPlayingAd = sessionClass.methods.single { method ->
            method.returnType == "Z" && method.parameterTypes.isEmpty() &&
                    method.references<MethodReference>().any { it.name == "isPlayingAd" }
        }
        val (playerHolderField, exoPlayerField) = isPlayingAd.fieldsRead()
        val pause = sessionClass.methods.single { it.returnType == "V" && it.parameterTypes == listOf(PAUSED_CAUSE) }
        val resume = sessionClass.methods.single { it.returnType == "V" && it.parameterTypes == listOf(RESUMED_CAUSE) }
        val seek = sessionClass.methods.single {
            val types = it.parameterTypes.map(CharSequence::toString)
            types.size == 3 && types[0] == "J" && types[2] == "Z" &&
                    classDefBy(types[1]).staticFields.any { field -> field.name == "SkipInsertedContent" }
        }
        val seekType = seek.parameterTypes[1]

        // The order of the text: type, position, is live, duration.
        val playheadFields = PlayheadInfoToStringFingerprint.originalMethod.fieldsRead()
        val positionField = playheadFields[1]
        val durationField = playheadFields[3]
        if (positionField.type != "J" || durationField.type != "Ljava/lang/Long;" ||
            positionField.definingClass != playheadInfoClass
        ) {
            throw PatchException("The playhead information has an unknown structure")
        }

        replaceAccessor("loadedState", 2, """
            check-cast p0, $PLAYBACK_VIEW_CLASS
            invoke-virtual { p0 }, $streamGetter
            move-result-object v0
            check-cast v0, ${streamField.definingClass}
            iget-object v0, v0, $streamField
            iget-object v0, v0, $stateFlowField
            invoke-interface { v0 }, $getStateFlowValue
            move-result-object v0
            instance-of v1, v0, $loadedClass
            if-nez v1, :loaded
            const/4 v0, 0x0
            :loaded
            return-object v0
        """)

        replaceAccessor("request", 0, """
            check-cast p0, $loadedClass
            iget-object p0, p0, $requestField
            return-object p0
        """)

        replaceAccessor("content", 0, """
            check-cast p0, $loadedClass
            iget-object p0, p0, $contentField
            iget-object p0, p0, $videoField
            return-object p0
        """)

        replaceAccessor("session", 1, """
            check-cast p0, $loadedClass
            iget-object p0, p0, $appSessionField
            iget-object p0, p0, $sessionField
            instance-of v0, p0, $sessionType
            if-nez v0, :known
            const/4 p0, 0x0
            :known
            return-object p0
        """)

        replaceAccessor("position", 2, """
            check-cast p0, $PLAYBACK_VIEW_CLASS
            invoke-virtual { p0 }, $playheadInfoMethod
            move-result-object p0
            if-eqz p0, :none
            iget-wide v0, p0, $positionField
            return-wide v0
            :none
            const-wide/16 v0, -0x1
            return-wide v0
        """)

        replaceAccessor("duration", 0, """
            check-cast p0, $PLAYBACK_VIEW_CLASS
            invoke-virtual { p0 }, $playheadInfoMethod
            move-result-object p0
            if-eqz p0, :none
            iget-object p0, p0, $durationField
            return-object p0
            :none
            # ART does not accept the playhead object as a Long, even though it is null here.
            const/4 p0, 0x0
            return-object p0
        """)

        replaceAccessor("exoPlayer", 0, """
            check-cast p0, $sessionType
            iget-object p0, p0, $playerHolderField
            iget-object p0, p0, $exoPlayerField
            return-object p0
        """)

        replaceAccessor("playWhenReady", 0, """
            check-cast p0, $MEDIA3_PLAYER
            invoke-interface { p0 }, $MEDIA3_PLAYER->getPlayWhenReady()Z
            move-result p0
            return p0
        """)

        replaceAccessor("playbackState", 0, """
            check-cast p0, $MEDIA3_PLAYER
            invoke-interface { p0 }, $MEDIA3_PLAYER->getPlaybackState()I
            move-result p0
            return p0
        """)

        replaceAccessor("isPlayingAd", 0, """
            check-cast p0, $sessionType
            invoke-virtual { p0 }, $isPlayingAd
            move-result p0
            return p0
        """)

        replaceAccessor("pause", 1, """
            check-cast p0, $sessionType
            sget-object v0, $PAUSED_CAUSE->player:$PAUSED_CAUSE
            invoke-virtual { p0, v0 }, $pause
            return-void
        """)

        replaceAccessor("resume", 1, """
            check-cast p0, $sessionType
            sget-object v0, $RESUMED_CAUSE->player:$RESUMED_CAUSE
            invoke-virtual { p0, v0 }, $resume
            return-void
        """)

        replaceAccessor("seek", 1, """
            check-cast p0, $sessionType
            sget-object v0, $seekType->Seek:$seekType
            invoke-virtual { p0, p1, p2, v0, p3 }, $seek
            return-void
        """)
    }
}

private inline fun <reified T> Method.references() = implementation!!.instructions.mapNotNull {
    (it as? ReferenceInstruction)?.reference as? T
}

/** @return The instance fields that the method reads, in the order of the code. */
private fun Method.fieldsRead() = implementation!!.instructions.filter {
    it.opcode == Opcode.IGET_OBJECT || it.opcode == Opcode.IGET_WIDE ||
            it.opcode == Opcode.IGET_BOOLEAN || it.opcode == Opcode.IGET
}.map { (it as ReferenceInstruction).reference as FieldReference }

/** Replaces the placeholder body of a method of the extension class. */
private fun replaceAccessor(name: String, localRegisters: Int, smali: String) {
    val accessClass = mutableClassDefBy(ACCESS_CLASS)
    val placeholder = accessClass.methods.single { it.name == name }
    val parameterRegisters = placeholder.parameterTypes.sumOf {
        if (it.toString() == "J" || it.toString() == "D") 2 else 1
    }
    val replacement = with(placeholder) {
        ImmutableMethod(
            definingClass, this.name, parameters, returnType, accessFlags, annotations, hiddenApiRestrictions,
            MutableMethodImplementation(localRegisters + parameterRegisters),
        ).toMutable()
    }
    replacement.addInstructions(0, smali)
    accessClass.methods.remove(placeholder)
    accessClass.methods.add(replacement)
}
