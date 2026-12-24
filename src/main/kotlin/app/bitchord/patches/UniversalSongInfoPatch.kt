package app.bitchord.patches

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import java.util.logging.Logger

private const val HOOKS = "Lapp/bitchord/songinfo/ComposeHooks;"
private const val SONG_INFO = "Lapp/bitchord/songinfo/SongInfoCopy;"
private const val SONG = "Lcom/music/bitchord/data/model/Song;"
private const val DETAIL_PAGE = "Lcom/music/bitchord/data/model/DetailPage;"
private const val COMPOSER = "Landroidx/compose/runtime/ComposerImpl;"
private const val MODIFIER = "Landroidx/compose/ui/Modifier;"
private const val FUNCTION0 = "Lkotlin/jvm/functions/Function0;"
private const val FUNCTION1 = "Lkotlin/jvm/functions/Function1;"
private const val STRING = "Ljava/lang/String;"

private const val NAME = "Copy song info on long press (Universal / Future versions)"

/**
 * The same long presses as the pinned patch. That one computes its code around the registers one
 * release happens to use. This one only swaps single calls and leaves the rest to ComposeHooks, so
 * it needs the app to still have the screens, not to be compiled the same way.
 */
@Suppress("unused")
val universalSongInfoPatch = bytecodePatch(
    name = NAME,
    description = "For BitChord versions the pinned 'Copy song info on long press' patch does not list yet. " +
        "Does nothing if the pinned patch is also selected.",
    default = false,
) {
    compatibleWith(BitChordTargets.universal)
    extendWith("extensions/songinfo.mpe")
    extendWith("extensions/songinfo-universal.mpe")

    execute {
        // Patches run in order of their name, so the pinned one ran before.
        if (songInfoInstalled()) {
            Logger.getLogger("BitChord").info("$NAME: already added by the pinned patch")
            return@execute
        }

        linkComposeHooks()

        val hooks = OptionalHooks(NAME, this)
        val installed = listOf(
            hooks.run("Song Info dialog header", ::hookDialogHeader),
            hooks.run("Song Info dialog album row", ::hookAlbumRow),
            hooks.run("Album page title and artist", ::hookReleaseHeader),
            hooks.run("Now Playing title and artist", ::hookNowPlaying),
        )
        if (installed.none { it }) throw PatchException("None of the song info screens were found in this app version")
        HostReferences.complete(NAME, this)
    }
}

/** Whether a class of the app, not of the extension, already calls the copy helper. */
private fun BytecodePatchContext.songInfoInstalled(): Boolean {
    val row = appMethods("SongInfoRow").firstOrNull() ?: return false
    return row.code.any { it.methodRef?.definingClass == SONG_INFO }
}

private fun BytecodePatchContext.appMethods(name: String): List<Method> {
    val methods = mutableListOf<Method>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith("Lcom/music/bitchord/")) classDef.methods.filterTo(methods) { it.name == name }
    }
    return methods
}

private fun BytecodePatchContext.mutable(method: Method): MutableMethod =
    mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.returnType == method.returnType &&
            it.parameterTypes.map(Any::toString) == method.parameterTypes.map(Any::toString)
    }

// region Links to Compose, whose methods the compiler moves between classes and strips parameters of

private fun BytecodePatchContext.linkComposeHooks() {
    val clickables = mutableListOf<Method>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith("Landroidx/compose/foundation/")) {
            classDef.methods.filterTo(clickables) {
                it.name.startsWith("combinedClickable") && it.returnType == MODIFIER && AccessFlags.STATIC.isSet(it.accessFlags) &&
                    it.parameterTypes.count { type -> type.toString() == FUNCTION0 } == 2 &&
                    it.parameterTypes.count { type -> type.toString() == MODIFIER } == 1
            }
        }
    }
    val clickable = clickables.minByOrNull { it.parameterTypes.size }
        ?: throw PatchException("Compose combinedClickable not found")

    // onLongClick is declared before onClick. What the app has no value for is null, or true for "enabled".
    val call = StringBuilder()
    var register = 0
    var function = 0
    clickable.parameterTypes.map(Any::toString).forEach { type ->
        call.appendLine(
            when (type) {
                MODIFIER -> "move-object/from16 v$register, p0"
                FUNCTION0 -> "move-object/from16 v$register, p${1 + function++}"
                "Z" -> "const/16 v$register, 0x1"
                "I", "F" -> "const/16 v$register, 0x0"
                "J", "D" -> "const-wide/16 v$register, 0x0"
                else -> "const/16 v$register, 0x0"
            }
        )
        register += if (type == "J" || type == "D") 2 else 1
    }
    link(
        "hostClickable", register,
        """
            $call
            invoke-static/range { v0 .. v${register - 1} }, ${clickable.descriptor()}
            move-result-object v0
            return-object v0
        """
    )

    val localContext = classDefBy("Landroidx/compose/ui/platform/AndroidCompositionLocals_androidKt;")
        .fields.single { it.name == "LocalContext" }
    val consume = classDefBy(COMPOSER).methods.single { it.name == "consume" && it.parameterTypes.size == 1 }
    link(
        "hostContext", 1,
        """
            sget-object v0, ${localContext.descriptor()}
            invoke-virtual { p0, v0 }, ${consume.descriptor()}
            move-result-object v0
            check-cast v0, Landroid/content/Context;
            return-object v0
        """
    )

    val companion = classDefBy("Landroidx/compose/ui/Modifier\$Companion;")
        .fields.single { it.type == "Landroidx/compose/ui/Modifier\$Companion;" && AccessFlags.STATIC.isSet(it.accessFlags) }
    link("hostEmptyModifier", 1, "sget-object v0, ${companion.descriptor()}\nreturn-object v0")
}

private fun BytecodePatchContext.link(name: String, locals: Int, code: String) {
    val hooks = mutableClassDefBy(HOOKS)
    val stub = hooks.methods.single { it.name == name }
    hooks.methods.remove(stub)
    hooks.methods.add(newStaticMethod(name, stub.parameterTypes.map(Any::toString), stub.returnType, locals, code))
}

private fun newStaticMethod(name: String, parameters: List<String>, returnType: String, locals: Int, code: String): MutableMethod {
    val words = parameters.sumOf { if (it == "J" || it == "D") 2L else 1L }.toInt()
    return ImmutableMethod(
        HOOKS, name, parameters.map { ImmutableMethodParameter(it, null, null) }, returnType,
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(locals + words)
    ).toMutable().apply { addInstructionsWithLabels(0, code) }
}

/**
 * Replaces the call at [index] with one of the same signature that asks [hook] first, which gets
 * the [passed] parameters, and does the original call if the answer is null.
 */
private fun BytecodePatchContext.wrapCall(method: MutableMethod, index: Int, name: String, hook: String, passed: List<Int>) {
    val instruction = method.code[index]
    val original = instruction.methodRef!!
    val parameters = original.parameters
    val offsets = parameters.runningFold(0) { sum, type -> sum + if (type == "J" || type == "D") 2 else 1 }
    val hooks = mutableClassDefBy(HOOKS)
    val arguments = passed.joinToString { "p${offsets[it]}" }
    // The wrapper has the wrapped method's parameters, so the call site keeps its registers.
    val wrapper = "$HOOKS->$name(${parameters.joinToString("")})${original.returnType}"
    val opcode = if (instruction.opcode == Opcode.INVOKE_STATIC_RANGE) "invoke-static/range" else "invoke-static"
    val registers = instruction.argumentRegisters.let {
        if (instruction.opcode == Opcode.INVOKE_STATIC_RANGE) "v${it.first()} .. v${it.last()}" else it.joinToString { r -> "v$r" }
    }
    if (hooks.methods.none { it.name == name && it.parameterTypes.map(Any::toString) == parameters }) {
        hooks.methods.add(
            newStaticMethod(
                name, parameters, original.returnType, 1,
                """
                    invoke-static { $arguments }, $HOOKS->$hook(${passed.joinToString("") { parameters[it] }})$MODIFIER
                    move-result-object v0
                    if-eqz v0, :original
                    return-object v0
                    :original
                    invoke-static/range { p0 .. p${offsets.last() - 1} }, ${original.descriptor()}
                    move-result-object v0
                    return-object v0
                """
            )
        )
    }
    method.replaceInstruction(index, "$opcode { $registers }, $wrapper")
}

/** Passes the modifier the call at [index] returns through [hook]. */
private fun MutableMethod.wrapResult(index: Int, hook: String) {
    val result = code[index + 1]
    check(result.opcode == Opcode.MOVE_RESULT_OBJECT) { "The modifier in $name is not used" }
    val register = result.registerA
    addInstructions(
        index + 2,
        "${invokeStatic("$HOOKS->$hook($MODIFIER)$MODIFIER", register)}\nmove-result-object v$register"
    )
}

private val MethodReference?.returnsModifier get() = this?.returnType == MODIFIER

// endregion

private fun BytecodePatchContext.hookDialogHeader() {
    // The dialog's content is a lambda that captured the song and is as wide as an alert.
    val lambdas = mutableListOf<Pair<Method, String>>()
    classDefForEach { classDef ->
        if (!classDef.type.startsWith("Lcom/music/bitchord/ui/components/SongInfoDialogKt")) return@classDefForEach
        val song = classDef.fields.singleOrNull { it.type == SONG } ?: return@classDefForEach
        classDef.methods.filter { method ->
            method.name == "invoke" && method.parameterTypes.size == 2 && method.code.any { it.fieldRef?.name == "ALERT_WIDTH" }
        }.mapTo(lambdas) { it to song.descriptor() }
    }
    val (lambda, songField) = lambdas.singleOrNull() ?: error("dialog content not found, ${lambdas.size} candidates")
    val method = mutable(lambda)
    val code = method.code

    // The header is the first full width element with a padding. The compiler can merge a second
    // dialog into the same lambda, whose code comes first and does not open the rows of this one.
    val rows = code.indexOfFirst {
        it.methodRef?.let { call -> call.name == "<init>" && call.definingClass.startsWith("Lcom/music/bitchord/ui/components/SongInfoDialogKt") } == true
    }
    check(rows > 0) { "dialog rows not found" }
    val start = code.subList(0, rows).indexOfLast { it.fieldRef?.name == "ALERT_WIDTH" }
    check(start >= 0) { "dialog width not found" }
    val header = (start until rows).firstOrNull { index ->
        code[index].methodRef?.name == "fillMaxWidth" &&
            code.subList(index + 2, minOf(index + 10, rows)).any { it.methodRef?.name?.startsWith("padding-") == true }
    } ?: error("dialog header not found")

    method.wrapResult(header, "headerModifier")
    check(method.implementation!!.registerCount - 3 >= 2) { "no registers for the song" }
    method.addInstructions(
        0,
        """
            move-object/from16 v0, p1
            move-object/from16 v1, p0
            iget-object v1, v1, $songField
            invoke-static { v0, v1 }, $HOOKS->header(Ljava/lang/Object;$SONG)V
        """
    )
}

private fun BytecodePatchContext.hookAlbumRow() {
    val method = mutable(appMethods("SongInfoRow").single { it.parameterTypes.take(3).map(Any::toString) == listOf(STRING, STRING, COMPOSER) })
    val row = method.code.indexOfFirst { it.methodRef.returnsModifier && it.methodRef?.name == "fillMaxWidth" }
    check(row >= 0) { "row modifier not found" }
    method.wrapResult(row, "rowModifier")
    method.addInstructions(0, "invoke-static/range { p0 .. p2 }, $HOOKS->row($STRING$STRING$COMPOSER)V")
}

private fun BytecodePatchContext.hookReleaseHeader() {
    val headers = mutableListOf<Method>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith("Lcom/music/bitchord/ui/screens/")) {
            classDef.methods.filterTo(headers) { it.name.startsWith("ReleaseHeader") && it.returnType == "V" }
        }
    }
    val method = mutable(headers.single { header -> header.code.any { it.methodRef?.name == "headerLines" } })
    val code = method.code

    val lines = code.indexOfFirst { it.methodRef?.name == "headerLines" }
    val composer = code[lines].staticArgument(COMPOSER) ?: error("composer not found")
    val page = code[lines].staticArgument(DETAIL_PAGE) ?: error("album not found")
    val artist = (lines + 1..lines + 24).firstOrNull { code[it].reads("Lkotlin/Pair;", "first") } ?: error("artist line not found")
    val artistRegister = code[artist].registerA

    val title = code.indexOfFirst { it.reads(DETAIL_PAGE, "title") }
    check(title > artist) { "title not found" }
    val titleText = (title until code.size).firstOrNull { code[it].isText } ?: error("title text not found")
    val titleModifier = (title until titleText).firstOrNull { code[it].methodRef.returnsModifier } ?: error("title modifier not found")

    val artistText = (titleText + 1 until code.size).firstOrNull { code[it].isText } ?: error("artist text not found")
    val artistClick = (titleText + 1 until artistText).firstOrNull {
        val call = code[it].methodRef
        call.returnsModifier && call!!.name.startsWith("clickable") && call.parameters.count { type -> type == FUNCTION0 } == 1
    } ?: error("artist link not found")

    // Last to first, so the indices stay valid.
    val parameters = code[artistClick].methodRef!!.parameters
    wrapCall(
        method, artistClick, "releaseArtist", "releaseArtistModifier",
        listOf(parameters.indexOf(MODIFIER), parameters.indexOf(FUNCTION0))
    )
    method.wrapResult(titleModifier, "releaseTitleModifier")
    val note = "$HOOKS->release($COMPOSER${DETAIL_PAGE}Ljava/lang/Object;)V"
    method.addInstructions(artist + 1, invokeStatic(note, composer, page, artistRegister))
}

private val Instruction.isText
    get() = methodRef?.let { it.definingClass == "Landroidx/compose/material3/TextKt;" && it.name.startsWith("Text-") } == true

private fun BytecodePatchContext.hookNowPlaying() {
    val lambdas = mutableListOf<Method>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith("Lcom/music/bitchord/")) {
            classDef.methods.filterTo(lambdas) { method -> method.name == "invoke" && method.code.any { it.opensPage } }
        }
    }
    check(lambdas.isNotEmpty()) { "title not found" }

    lambdas.forEach { lambda ->
        val method = mutable(lambda)
        // The compiler merges lambdas, so one method can hold several titles. Last to first again.
        method.code.indices.filter { method.code[it].opensPage }.reversed().forEach { link ->
            val code = method.code
            val song = (link downTo 0).firstOrNull { code[it].opcode == Opcode.CHECK_CAST && code[it].typeRef == SONG }
                ?: error("song not found")
            // The column around title and artist is the first element after the song.
            val column = (song until link).firstOrNull { index ->
                code[index].methodRef?.let { it.name == "materializeModifier" && it.parameters == listOf(COMPOSER, MODIFIER) } == true
            } ?: error("column not found")

            wrapCall(method, link, "nowPlayingTitle", "nowPlayingTitleModifier", listOf(0, 1))
            wrapColumn(method, column)
            method.addInstructions(song + 1, invokeStatic("$HOOKS->nowPlaying($SONG)V", code[song].registerA))
        }
    }
}

private val Instruction.opensPage
    get() = methodRef?.let { it.name == "opensPage" && it.parameters == listOf(STRING, FUNCTION1) && it.returnType == MODIFIER } == true

private fun BytecodePatchContext.wrapColumn(method: MutableMethod, index: Int) {
    val instruction = method.code[index]
    val original = instruction.methodRef!!
    val hooks = mutableClassDefBy(HOOKS)
    if (hooks.methods.none { it.name == "nowPlayingColumn" }) {
        hooks.methods.add(
            newStaticMethod(
                "nowPlayingColumn", original.parameters, original.returnType, 0,
                """
                    invoke-static { p0, p1 }, $HOOKS->nowPlayingModifier($COMPOSER$MODIFIER)$MODIFIER
                    move-result-object p1
                    invoke-static { p0, p1 }, ${original.descriptor()}
                    move-result-object p0
                    return-object p0
                """
            )
        )
    }
    method.replaceInstruction(index, invokeStatic("$HOOKS->nowPlayingColumn($COMPOSER$MODIFIER)$MODIFIER", *instruction.argumentRegisters.toIntArray()))
}
