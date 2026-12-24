package app.bitchord.patches

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import java.util.logging.Logger

/**
 * Checks what the extensions use of the app. An app build only keeps the methods the app itself
 * calls, so one that exists today can be missing from the next release. The patch would still
 * apply, and the app would crash with a NoSuchMethodError at the first use.
 */
internal object HostReferences {
    private const val FORMAT = "Landroidx/media3/common/Format;"
    private const val FORMAT_BUILDER = "Landroidx/media3/common/Format\$Builder;"
    private const val PUBLIC_OR_PROTECTED = 0x1 or 0x4

    private val logger = Logger.getLogger("BitChord")

    fun complete(patchName: String, context: BytecodePatchContext) {
        val extension = mutableListOf<ClassDef>()
        context.classDefForEach { if (it.type.startsWith("Lapp/bitchord/")) extension += it }

        val missing = LinkedHashMap<String, () -> Unit>()
        val seen = HashSet<String>()
        extension.forEach { classDef ->
            classDef.methods.forEach { method ->
                method.implementation?.instructions?.forEach { instruction ->
                    instruction.methodRef?.let { reference ->
                        if (seen.add(reference.descriptor())) check(context, reference, instruction, missing)
                    }
                    instruction.fieldRef?.let { reference ->
                        if (seen.add(reference.descriptor())) check(context, reference, instruction, missing)
                    }
                }
            }
        }
        missing.forEach { (description, add) ->
            add()
            logger.warning("$patchName: this app version has no $description, so what needs it is limited")
        }
    }

    /** The class and what it inherits from. Null stands for a class of Android, which is not checked. */
    private fun BytecodePatchContext.hierarchy(type: String): Sequence<ClassDef?> = sequence {
        val classDef = classDefByOrNull(type)
        yield(classDef)
        if (classDef != null) {
            classDef.superclass?.let { if (it != "Ljava/lang/Object;") yieldAll(hierarchy(it)) }
            classDef.interfaces.forEach { yieldAll(hierarchy(it)) }
        }
    }

    private fun isPlatform(type: String) = type.startsWith("[") || type.startsWith("Ljava/") || type.startsWith("Ljavax/") ||
        type.startsWith("Landroid/") || type.startsWith("Lorg/json/") || type.startsWith("Lorg/w3c/") ||
        type.startsWith("Lorg/xml/") || type.startsWith("Ldalvik/")

    private fun check(
        context: BytecodePatchContext, reference: MethodReference, instruction: Instruction, missing: MutableMap<String, () -> Unit>
    ) {
        val type = reference.definingClass
        if (isPlatform(type)) return
        val owner = context.classDefByOrNull(type) ?: throw missingFromApp(type)
        val found = context.hierarchy(type).firstNotNullOfOrNull { classDef ->
            if (classDef == null) null else classDef.methods.firstOrNull { it.matches(reference) }?.let { classDef to it }
        }
        if (found != null) {
            val (holder, method) = found
            if (!holder.type.startsWith("Lapp/bitchord/") && method.accessFlags and PUBLIC_OR_PROTECTED == 0) {
                context.mutableClassDefBy(holder.type).methods.single { it.matches(reference) }.let {
                    it.accessFlags = it.accessFlags and AccessFlags.PRIVATE.value.inv() or AccessFlags.PUBLIC.value
                }
            }
            return
        }
        if (reference.name in OBJECT_METHODS || context.hierarchy(type).any { it == null }) return
        if (reference.name == "<init>" || AccessFlags.INTERFACE.isSet(owner.accessFlags)) throw missingFromApp(reference.descriptor())

        val static = instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE
        val inlined = reference.definingClass == FORMAT_BUILDER && reference.name == "build" &&
            context.classDefBy(FORMAT).methods.any { it.name == "<init>" && it.parameterTypes.map(Any::toString) == listOf(FORMAT_BUILDER) }
        val add = {
            val code = if (inlined) """
                new-instance v0, $FORMAT
                invoke-direct { v0, p0 }, $FORMAT-><init>($FORMAT_BUILDER)V
                return-object v0
            """ else inert(reference.returnType)
            val words = reference.parameters.sumOf { if (it == "J" || it == "D") 2L else 1L }.toInt() + if (static) 0 else 1
            context.mutableClassDefBy(type).methods.add(
                ImmutableMethod(
                    type, reference.name, reference.parameters.map { ImmutableMethodParameter(it, null, null) }, reference.returnType,
                    AccessFlags.PUBLIC.value or if (static) AccessFlags.STATIC.value else 0, null, null, MutableMethodImplementation(2 + words)
                ).toMutable().apply { addInstructions(0, code) }
            )
            Unit
        }
        if (inlined) add() else missing[reference.descriptor()] = add
    }

    private fun check(
        context: BytecodePatchContext, reference: FieldReference, instruction: Instruction, missing: MutableMap<String, () -> Unit>
    ) {
        val type = reference.definingClass
        if (isPlatform(type)) return
        val owner = context.classDefByOrNull(type) ?: throw missingFromApp(type)
        val found = context.hierarchy(type).firstNotNullOfOrNull { classDef ->
            if (classDef == null) null else classDef.fields.firstOrNull { it.matches(reference) }?.let { classDef to it }
        }
        if (found != null) {
            val (holder, field) = found
            if (!holder.type.startsWith("Lapp/bitchord/") && field.accessFlags and PUBLIC_OR_PROTECTED == 0) {
                context.mutableClassDefBy(holder.type).fields.single { it.matches(reference) }.let {
                    it.accessFlags = it.accessFlags and AccessFlags.PRIVATE.value.inv() or AccessFlags.PUBLIC.value
                }
            }
            return
        }
        if (context.hierarchy(type).any { it == null }) return
        if (AccessFlags.INTERFACE.isSet(owner.accessFlags)) throw missingFromApp(reference.descriptor())
        val static = instruction.opcode.name.startsWith("s")
        missing[reference.descriptor()] = {
            context.mutableClassDefBy(type).fields.add(
                ImmutableField(
                    type, reference.name, reference.type,
                    AccessFlags.PUBLIC.value or if (static) AccessFlags.STATIC.value else 0, null, null, null
                ).toMutable()
            )
        }
    }

    private fun missingFromApp(what: String) =
        PatchException("This BitChord version no longer has $what, which the patch cannot work without. The patch needs an update.")

    private fun inert(returnType: String) = when (returnType) {
        "V" -> "return-void"
        "J", "D" -> "const-wide/16 v0, 0x0\nreturn-wide v0"
        "Z", "B", "S", "C", "I", "F" -> "const/4 v0, 0x0\nreturn v0"
        else -> "const/4 v0, 0x0\nreturn-object v0"
    }

    private fun Method.matches(reference: MethodReference) = name == reference.name && returnType == reference.returnType &&
        parameterTypes.map(Any::toString) == reference.parameters

    private fun Field.matches(reference: FieldReference) = name == reference.name && type == reference.type

    private val OBJECT_METHODS = setOf("getClass", "hashCode", "equals", "toString", "notify", "notifyAll", "wait", "clone", "finalize")
}
