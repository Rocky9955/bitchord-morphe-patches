import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.AbstractInsnNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.FrameNode
import org.objectweb.asm.tree.InsnList
import org.objectweb.asm.tree.InsnNode
import org.objectweb.asm.tree.JumpInsnNode
import org.objectweb.asm.tree.LabelNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.VarInsnNode
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

/**
 * v2.1 only exists as a compiled bundle, so its patches are reused as they are and only the
 * instructions listed here are changed. Every edit fails the build if it does not find what it
 * expects, so a different input bundle cannot be half converted without anyone noticing.
 */
object LegacyTransform {
    private const val PKG = "app/bitchord/patches"
    private const val CONTEXT = "Lapp/morphe/patcher/patch/BytecodePatchContext;"
    private const val RESOURCE_CONTEXT = "Lapp/morphe/patcher/patch/ResourcePatchContext;"
    private const val SHIMS = "$PKG/LegacyShims"
    private const val OLD_NOW_PLAYING = "Lcom/music/bitchord/MainActivityKt\$\$ExternalSyntheticLambda9;"

    fun run(bundle: File, output: File) {
        output.parentFile.mkdirs()
        ZipFile(bundle).use { zip ->
            ZipOutputStream(output.outputStream()).use { out ->
                zip.entries().asSequence().filter { it.name.endsWith(".class") || it.name.endsWith(".kotlin_module") }.forEach { entry ->
                    val bytes = zip.getInputStream(entry).readBytes()
                    out.putNextEntry(ZipEntry(entry.name).apply { time = 0 })
                    out.write(if (entry.name.endsWith(".class")) transform(bytes) else bytes)
                    out.closeEntry()
                }
            }
        }
    }

    private fun transform(bytes: ByteArray): ByteArray {
        val node = ClassNode().also { ClassReader(bytes).accept(it, 0) }
        when (node.name) {
            "$PKG/CopySongInfoPatchKt" -> {
                node.replaceTargets("pinned")
                node.resolveNowPlayingLambda()
            }
            "$PKG/TelegramPatchKt" -> {
                node.replaceTargets("pinned")
                node.acceptUniversalApks()
            }
            "$PKG/UniversalTelegramPatchKt" -> {
                node.replaceTargets("anyVersion")
                node.delegateUniversalPatch()
            }
            else -> return bytes
        }
        return ClassWriter(ClassWriter.COMPUTE_MAXS).also(node::accept).toByteArray()
    }

    private fun MethodNode.calls(test: (MethodInsnNode) -> Boolean) =
        instructions.toArray().filterIsInstance<MethodInsnNode>().filter(test)

    /** listOf(AppTarget("1.11.1", experimental)) becomes the list declared in BitChordTargets. */
    private fun ClassNode.replaceTargets(name: String) {
        val clinit = methods.single { it.name == "<clinit>" }
        val init = clinit.calls { it.owner == "app/morphe/patcher/patch/AppTarget" && it.name == "<init>" }.single()
        val listOf = generateSequence<AbstractInsnNode>(init) { it.next }.filterIsInstance<MethodInsnNode>()
            .first { it.name == "listOf" && it.desc == "(Ljava/lang/Object;)Ljava/util/List;" }
        clinit.instructions.insert(listOf, InsnList().apply {
            add(InsnNode(Opcodes.POP))
            add(MethodInsnNode(Opcodes.INVOKESTATIC, "$PKG/BitChordTargets", name, "()Ljava/util/List;"))
        })
    }

    /** The compiler numbers its lambda classes anew in every release, so the class is looked up. */
    private fun ClassNode.resolveNowPlayingLambda() {
        val execute = methods.single { it.name == "copySongInfoPatch\$lambda\$0\$0" }
        check(execute.desc.startsWith("($CONTEXT)"))
        val constant = execute.instructions.toArray().filterIsInstance<LdcInsnNode>().single { it.cst == OLD_NOW_PLAYING }
        execute.instructions.insert(constant, MethodInsnNode(
            Opcodes.INVOKESTATIC, SHIMS, "nowPlayingLambda", "($CONTEXT)Ljava/lang/String;"
        ))
        execute.instructions.set(constant, VarInsnNode(Opcodes.ALOAD, 0))
    }

    /** The patch refused APKs that carry other ABIs next to arm64-v8a, which every main download does. */
    private fun ClassNode.acceptUniversalApks() {
        val resources = methods.single { it.name == "telegramResources\$lambda\$0\$0" }
        val list = resources.calls { it.name == "listApkEntries" }.single()
        resources.instructions.set(list, MethodInsnNode(
            Opcodes.INVOKESTATIC, SHIMS, "arm64Libraries", list.desc.replace("(", "($RESOURCE_CONTEXT")
        ))
    }

    private fun ClassNode.delegateUniversalPatch() {
        val prefix = "universalTelegramPatch\$lambda\$0\$0"
        methods.filter { it.name.matches(Regex(Regex.escape(prefix) + "\\$\\d+")) }.forEach {
            it.access = it.access and (Opcodes.ACC_PRIVATE or Opcodes.ACC_SYNTHETIC).inv() or Opcodes.ACC_PUBLIC
        }
        methods.single { it.name == prefix }.apply {
            instructions.clear()
            tryCatchBlocks.clear()
            localVariables?.clear()
            instructions.add(VarInsnNode(Opcodes.ALOAD, 0))
            instructions.add(MethodInsnNode(Opcodes.INVOKESTATIC, "$PKG/UniversalTelegram", "install", "($CONTEXT)V"))
            instructions.add(FieldInsnNode(Opcodes.GETSTATIC, "kotlin/Unit", "INSTANCE", "Lkotlin/Unit;"))
            instructions.add(InsnNode(Opcodes.ARETURN))
        }
        // Nothing to add when the pinned patch already did, which would also reset its options.
        methods.single { it.name == "universalTelegramResources\$lambda\$0\$0" }.instructions.apply {
            val proceed = LabelNode()
            insert(InsnList().apply {
                add(VarInsnNode(Opcodes.ALOAD, 0))
                add(MethodInsnNode(Opcodes.INVOKESTATIC, "$PKG/UniversalTelegram", "resourcesInstalled", "($RESOURCE_CONTEXT)Z"))
                add(JumpInsnNode(Opcodes.IFEQ, proceed))
                add(FieldInsnNode(Opcodes.GETSTATIC, "kotlin/Unit", "INSTANCE", "Lkotlin/Unit;"))
                add(InsnNode(Opcodes.ARETURN))
                add(proceed)
                add(FrameNode(Opcodes.F_SAME, 0, null, 0, null))
            })
        }
        // The settings row is the only way into the Telegram screen, so add another one if it is missing.
        methods.single { it.name == "universalTelegramResources\$lambda\$0" }.apply {
            val execute = calls { it.name == "execute" }.single()
            instructions.insert(execute, InsnList().apply {
                add(VarInsnNode(Opcodes.ALOAD, 0))
                add(MethodInsnNode(
                    Opcodes.INVOKESTATIC, "$PKG/UniversalTelegram", "addFallbackEntry", "(Lapp/morphe/patcher/patch/ResourcePatchBuilder;)V"
                ))
            })
        }
        val description = "Version-independent Telegram music patch for upcoming BitChord releases (arm64-v8a). " +
            "Do not enable alongside the pinned 'Unofficial Telegram music' patch."
        methods.single { it.name == "<clinit>" }.instructions.toArray().filterIsInstance<LdcInsnNode>()
            .single { it.cst == description }.cst =
            "For BitChord versions the pinned 'Unofficial Telegram music' patch does not list yet (arm64-v8a). " +
                "Does nothing if the pinned patch is also selected."
    }
}
