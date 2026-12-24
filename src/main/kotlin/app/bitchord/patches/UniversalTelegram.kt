package app.bitchord.patches

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.ResourcePatchBuilder
import app.morphe.patcher.patch.ResourcePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import org.w3c.dom.Element
import java.util.logging.Logger

/**
 * The version-independent Telegram patch: the hooks Telegram cannot work without, which are found
 * here, and the v2.1 hooks for everything else, each of which may be missing in an app version.
 */
object UniversalTelegram {
    private const val NAME = "Unofficial Telegram music (Universal / Future versions)"
    private const val ANDROID = "http://schemas.android.com/apk/res/android"
    private const val ACTIVITY = "app.bitchord.telegram.TelegramActivity"
    private const val BRIDGE = "Lapp/bitchord/telegram/TelegramBridge;"
    private const val APPLICATION = "Lcom/music/bitchord/BitChordApplication;"
    private const val ADDON_CLIENT = "Lcom/music/bitchord/data/sources/addon/AddonClient;"
    private const val DATA_SOURCE = "Landroidx/media3/datasource/DataSource;"
    private const val STRING = "Ljava/lang/String;"
    private const val OBJECT = "Ljava/lang/Object;"

    private val logger = Logger.getLogger("BitChord")

    /** Set by [install] for [addFallbackEntry], which runs after it. */
    private var settingsRowMissing = false

    @JvmStatic
    fun resourcesInstalled(context: ResourcePatchContext): Boolean = context.document("AndroidManifest.xml").use { document ->
        val activities = document.getElementsByTagName("activity")
        (0 until activities.length).any { (activities.item(it) as Element).getAttributeNS(ANDROID, "name") == ACTIVITY }
    }

    @JvmStatic
    fun install(context: BytecodePatchContext) {
        settingsRowMissing = false
        val startup = context.startupMethod()
        // Patches run in order of their name, so the pinned one ran before.
        if (startup.code.any { it.methodRef?.definingClass == BRIDGE }) {
            logger.info("$NAME: already added by the pinned patch")
            return
        }

        context.hookAddonRequests()
        context.hookDataSource()
        hookStartup(startup)

        val hooks = OptionalHooks(NAME, context)
        hooks.run("Direct downloads") { LegacyHooks.directDownloads(context) }
        settingsRowMissing = !hooks.run("Settings row") {
            context.checkSettingsRow()
            LegacyHooks.settingsRow(context)
        }
        hooks.run("Sources row") { LegacyHooks.sourcesRow(context) }
        hooks.run("Addon update check") { LegacyHooks.addonUpdateCheck(context) }
        hooks.run("Playback policy") { LegacyHooks.playbackPolicy(context) }
        hooks.run("Playback statistics") { LegacyHooks.playbackStatistics(context) }
        hooks.run("Surround downmix") { LegacyHooks.surroundDownmix(context) }
        hooks.run("Smooth quality upgrade") { LegacyHooks.smoothUpgrade(context) }
        hooks.run("Format legend") { LegacyHooks.formatLegend(context) }
        hooks.run("Stricter title match") { LegacyHooks.stricterMatch(context) }

        HostReferences.complete(NAME, context)
    }

    /** Without the row in the settings there is no way to log in, so the screen gets its own icon. */
    @JvmStatic
    fun addFallbackEntry(builder: ResourcePatchBuilder) = builder.finalize {
        if (!settingsRowMissing) return@finalize
        logger.warning("$NAME: added a separate \"Telegram for BitChord\" icon, as the settings row could not be added")
        document("AndroidManifest.xml").use { document ->
            val application = document.getElementsByTagName("application").item(0) as Element
            application.appendChild(document.createElement("activity-alias").apply {
                setAttributeNS(ANDROID, "android:name", "app.bitchord.telegram.TelegramLauncher")
                setAttributeNS(ANDROID, "android:targetActivity", ACTIVITY)
                setAttributeNS(ANDROID, "android:exported", "true")
                setAttributeNS(ANDROID, "android:label", "Telegram for BitChord")
                appendChild(document.createElement("intent-filter").apply {
                    appendChild(document.createElement("action").apply {
                        setAttributeNS(ANDROID, "android:name", "android.intent.action.MAIN")
                    })
                    appendChild(document.createElement("category").apply {
                        setAttributeNS(ANDROID, "android:name", "android.intent.category.LAUNCHER")
                    })
                })
            })
        }
    }

    // region Startup

    /** The extension calls the app's SettingsRow itself, so what the hook checks is not enough. */
    private fun BytecodePatchContext.checkSettingsRow() {
        val row = classDefBy("Lapp/bitchord/telegram/TelegramUi;").methods.firstNotNullOf { method ->
            method.code.firstNotNullOfOrNull { it.methodRef?.takeIf { call -> call.name == "SettingsRow" } }
        }
        val exists = classDefBy(row.definingClass).methods.any {
            it.name == row.name && it.returnType == row.returnType && it.parameterTypes.map(Any::toString) == row.parameters
        }
        check(exists) { "the app's settings rows changed" }
    }

    private fun BytecodePatchContext.startupMethod(): MutableMethod =
        mutableClassDefBy(APPLICATION).methods.single { it.name == "onCreate" && it.parameterTypes.isEmpty() }

    private fun hookStartup(method: MutableMethod) {
        val returns = method.code.withIndex().filter { it.value.opcode == Opcode.RETURN_VOID }.map { it.index }
        if (returns.isEmpty()) throw PatchException("BitChordApplication.onCreate does not return")
        returns.reversed().forEach {
            method.addInstruction(it, "invoke-static/range { p0 .. p0 }, $BRIDGE->init(Landroid/content/Context;)V")
        }
    }

    // endregion

    // region Playback

    private fun BytecodePatchContext.hookDataSource() {
        val constructor = mutableClassDefBy("Landroidx/media3/datasource/ResolvingDataSource;").methods.single { it.name == "<init>" }
        val parameters = constructor.parameterTypes.map(Any::toString)
        val upstream = parameters.indexOf(DATA_SOURCE)
        if (upstream < 0) throw PatchException("ResolvingDataSource takes no DataSource: $parameters")
        val register = "p" + (1 + parameters.take(upstream).sumOf { if (it == "J" || it == "D") 2L else 1L })
        val superCall = constructor.code.indexOfFirst { it.methodRef?.let { call -> call.name == "<init>" && call.definingClass == OBJECT } == true }
        if (superCall < 0) throw PatchException("ResolvingDataSource constructor not understood")
        constructor.addInstructions(
            superCall + 1,
            """
                invoke-static/range { $register .. $register }, Lapp/bitchord/telegram/TelegramDataSource;->wrap($DATA_SOURCE)$DATA_SOURCE
                move-result-object $register
            """
        )
    }

    // endregion

    // region Addon requests

    /**
     * Requests to the Telegram addon are answered in the coroutine that would send them, which runs
     * off the main thread. The compiler merges that coroutine into another class under a name that
     * is different in each release, or into one method with the coroutines of other classes. What
     * stays is AddonClient.body, which creates it.
     */
    private fun BytecodePatchContext.hookAddonRequests() {
        val creator = classDefBy(ADDON_CLIENT).methods.singleOrNull { method ->
            method.name.substringAfter('$') == "body" && method.parameterTypes.count { it.toString() == STRING } == 1 &&
                method.code.any { it.methodRef?.name == "withContext" }
        } ?: throw PatchException("AddonClient.body not found")
        val code = creator.code
        val constructorIndex = code.indexOfFirst { it.methodRef?.name == "<init>" }
        val constructor = code.getOrNull(constructorIndex)?.methodRef ?: throw PatchException("AddonClient.body creates no coroutine")
        val arguments = code[constructorIndex].argumentRegisters.drop(1)

        val staticOffset = if (AccessFlags.STATIC.isSet(creator.accessFlags)) 0 else 1
        val urlRegister = creator.implementation!!.registerCount - MethodUtil.getParameterRegisterCount(creator) +
            staticOffset + creator.parameterTypes.map(Any::toString).takeWhile { it != STRING }.size
        val urlParameter = arguments.indexOf(urlRegister)
        if (urlParameter < 0) throw PatchException("The coroutine of AddonClient.body does not get the URL")

        val coroutine = mutableClassDefBy(constructor.definingClass)
        val body = coroutine.methods.single { it.name == "<init>" && it.parameterTypes.map(Any::toString) == constructor.parameters }
        val bodyCode = body.code
        val firstParameter = body.implementation!!.registerCount - constructor.parameters.size
        fun fieldSetFrom(parameter: Int): FieldReference? = bodyCode.firstOrNull {
            it.opcode.name.startsWith("iput") && it.registerA == firstParameter + parameter
        }?.fieldRef

        val url = fieldSetFrom(urlParameter) ?: throw PatchException("The coroutine of AddonClient.body does not keep the URL")

        // A class merged from several coroutines tells them apart by a number, which its constructor
        // either gets or, if only this coroutine uses that constructor, sets itself.
        val classId = coroutine.fields.firstOrNull { it.name == "\$r8\$classId" }?.let { field ->
            val set = bodyCode.indexOfFirst { it.opcode == Opcode.IPUT && it.fieldRef?.name == field.name }
            if (set < 0) return@let 0L // Zero is what a field that is not set holds.
            val register = bodyCode[set].registerA
            if (register >= firstParameter) literalBefore(code, constructorIndex, arguments[register - firstParameter])
            else literalBefore(bodyCode, set, register)
        }

        val invokeSuspend = coroutine.methods.single { it.name == "invokeSuspend" && it.parameterTypes.size == 1 }
        // The method of this coroutine alone, if the compiler kept it, is what the pinned patch hooks.
        val own = coroutine.methods.singleOrNull { it.name.startsWith("invokeSuspend\$") && it.name.endsWith("AddonClient\$body\$2") }
        val method = own ?: invokeSuspend
        val checksId = own == null && classId != null
        if (method.implementation!!.registerCount - 2 < (if (checksId) 3 else 1)) {
            throw PatchException("No registers for the addon request hook")
        }
        val idCheck = if (!checksId) "" else """
            iget v1, v0, ${coroutine.type}->${"\$r8\$classId"}:I
            const/16 v2, $classId
            if-ne v1, v2, :external_addon
        """
        method.addInstructionsWithLabels(
            0,
            """
                move-object/from16 v0, p0
                $idCheck
                iget-object v0, v0, ${url.descriptor()}
                ${if (url.type == STRING) "" else "check-cast v0, $STRING"}
                invoke-static { v0 }, Lapp/bitchord/telegram/InternalAddon;->bodyOrNull($STRING)$STRING
                move-result-object v0
                if-eqz v0, :external_addon
                return-object v0
            """,
            ExternalLabel("external_addon", method.implementation!!.instructions.first())
        )
    }

    private fun literalBefore(code: List<Instruction>, index: Int, register: Int): Long {
        val setter = code.subList(0, index).lastOrNull {
            it.opcode.setsRegister() && it is OneRegisterInstruction && it.registerA == register
        }
        return (setter as? WideLiteralInstruction)?.wideLiteral ?: throw PatchException("The number of the addon coroutine is not constant")
    }

    // endregion
}
