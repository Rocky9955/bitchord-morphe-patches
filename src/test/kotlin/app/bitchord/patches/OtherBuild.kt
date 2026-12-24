package app.bitchord.patches

import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.rewriter.DexRewriter
import com.android.tools.smali.dexlib2.rewriter.Rewriter
import com.android.tools.smali.dexlib2.rewriter.RewriterModule
import com.android.tools.smali.dexlib2.rewriter.Rewriters
import com.android.tools.smali.dexlib2.rewriter.MethodReferenceRewriter
import com.android.tools.smali.dexlib2.rewriter.MethodRewriter
import com.android.tools.smali.dexlib2.rewriter.TypeRewriter
import java.io.File
import java.util.zip.ZipFile

/** Rewrites an APK into what another build of the app could look like. */
object OtherBuild {
    /**
     * Everything the compiler names differs: the numbers of lambdas, the classes it merges others
     * into and the methods it moves there. The app itself is the same.
     */
    fun recompiled(apk: File): File = rewrite(apk, "recompiled", ::recompiledType, ::recompiledMethod)

    /** An app version in which the methods [names] are called something else, so patches cannot find them. */
    fun without(apk: File, vararg names: String): File = rewrite(apk, "without", { it }) { _, name -> if (name in names) "${name}Renamed" else name }

    private val merged = mapOf(
        "Lcom/music/bitchord/data/TopPicks\$freshStation\$2;" to "Lcom/music/bitchord/data/Other\$load\$7;",
        "Landroidx/compose/foundation/ImageKt;" to "Landroidx/compose/foundation/OtherKt;",
        "Landroidx/compose/foundation/layout/OffsetKt;" to "Landroidx/compose/foundation/layout/OtherKt;",
        "Lcom/music/bitchord/ui/components/QrCodeKt;" to "Lcom/music/bitchord/ui/components/OtherKt;",
        "Lcom/music/bitchord/ui/screens/KaraokeAlertKt;" to "Lcom/music/bitchord/ui/screens/OtherKt;",
        "Landroidx/compose/ui/ComposeUiFlags;" to "Landroidx/compose/ui/OtherFlags;",
        "Lcom/music/bitchord/data/backup/DriveApi\$put\$2;" to "Lcom/music/bitchord/data/backup/Other\$get\$3;",
    )
    private val lambda = Regex("(\\$\\\$ExternalSyntheticLambda)(\\d+);")

    private fun recompiledType(type: String): String {
        val array = type.takeWhile { it == '[' }
        val name = type.drop(array.length)
        return array + (merged[name] ?: lambda.replace(name) { "${it.groupValues[1]}${it.groupValues[2].toInt() + 1000};" })
    }

    private fun recompiledMethod(owner: String, name: String) =
        if (name.startsWith("invokeSuspend\$com\$music")) "invokeSuspend\$${Integer.toHexString(name.hashCode())}" else name

    private fun rewrite(apk: File, label: String, type: (String) -> String, method: (String, String) -> String): File {
        val rewriter = DexRewriter(object : RewriterModule() {
            override fun getTypeRewriter(rewriters: Rewriters) = object : TypeRewriter() {
                override fun rewrite(value: String) = if (value.length < 2) value else type(value)
            }

            override fun getMethodReferenceRewriter(rewriters: Rewriters): Rewriter<MethodReference> = object : MethodReferenceRewriter(rewriters) {
                override fun rewrite(reference: MethodReference): MethodReference = object : RewrittenMethodReference(reference) {
                    override fun getName() = method(reference.definingClass, reference.name)
                }
            }

            override fun getMethodRewriter(rewriters: Rewriters): Rewriter<Method> = object : MethodRewriter(rewriters) {
                override fun rewrite(value: Method): Method = object : RewrittenMethod(value) {
                    override fun getName() = method(value.definingClass, value.name)
                }
            }
        })
        val output = File.createTempFile(label, ".apk").apply { deleteOnExit() }
        val dex = HashMap<String, ByteArray>()
        val container = DexFileFactory.loadDexContainer(apk, Opcodes.getDefault())
        container.dexEntryNames.forEach { name ->
            val file = File.createTempFile("classes", ".dex")
            DexFileFactory.writeDexFile(file.path, rewriter.dexFileRewriter.rewrite(container.getEntry(name)!!.dexFile))
            dex[name] = file.readBytes()
            file.delete()
        }
        // The native libraries are not needed, only their names are.
        ZipFile(apk).use { zip ->
            writeZip(output, zip.entries().asSequence().filter { !it.isDirectory }.associate { entry ->
                entry.name to (dex[entry.name] ?: if (entry.name.startsWith("lib/")) ByteArray(0) else zip.getInputStream(entry).readBytes())
            })
        }
        return output
    }
}
