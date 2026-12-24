package app.bitchord.patches

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.ResourcePatchContext

/** Called from the v2.1 patches in place of what tied them to one release, see LegacyTransform. */
object LegacyShims {
    /**
     * The class of the lambda that shows title and artist on the portrait Now Playing screen. It
     * captures whether the title scrolls (Function0), which the landscape one does not.
     */
    @JvmStatic
    fun nowPlayingLambda(context: BytecodePatchContext): String {
        val classes = context.classDefByStrings("infoSong").filter { classDef ->
            classDef.methods.any { method ->
                val code = method.code
                val start = code.indexOfFirst { it.string == "infoSong" }
                start >= 0 && method.name == "invoke" && method.parameterTypes.size == 3 &&
                    code.subList(maxOf(0, start - 14), start).any { it.typeRef == "Lkotlin/jvm/functions/Function0;" } &&
                    code.drop(start).take(260).any { it.methodRef?.name == "opensPage" }
            }
        }
        return classes.singleOrNull()?.type
            ?: throw PatchException("Now Playing title lambda not found: ${classes.map { it.type }}")
    }

    /** Only the arm64 libraries exist for Telegram, so an APK with more ABIs is treated as an arm64 one. */
    @Suppress("DEPRECATION")
    @JvmStatic
    fun arm64Libraries(context: ResourcePatchContext, prefix: String): List<String> {
        val entries = context.listApkEntries(prefix).toList()
        return entries.filter { it.startsWith("lib/arm64-v8a/") }.ifEmpty { entries }
    }
}
