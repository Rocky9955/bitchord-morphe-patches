package app.bitchord.patches

import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File

/** The code of an APK, or of any zip with DEX files. */
class App(file: File) {
    val classes: Map<String, ClassDef> = DexFileFactory.loadDexContainer(file, Opcodes.getDefault()).let { container ->
        container.dexEntryNames.flatMap { container.getEntry(it)!!.dexFile.classes }.associateBy { it.type }
    }

    /** Every method as its instructions without registers, which is what patches are compared by. */
    val code: Map<String, List<String>> by lazy {
        classes.values.flatMap { classDef ->
            classDef.methods.map { method -> "${classDef.type}->${method.key}" to method.implementation?.instructions?.map(::describe).orEmpty() }
        }.toMap()
    }

    /** App methods that call [owner], with the methods they call. */
    fun callsInto(owner: String): Map<String, List<String>> = classes.values
        .filter { !it.type.startsWith("Lapp/bitchord/") }
        .flatMap { classDef -> classDef.methods.map { "${classDef.type}->${it.name}" to it } }
        .mapNotNull { (name, method) ->
            val calls = method.implementation?.instructions?.mapNotNull {
                ((it as? ReferenceInstruction)?.reference as? MethodReference)?.takeIf { call -> call.definingClass == owner }?.name
            }.orEmpty()
            if (calls.isEmpty()) null else name to calls
        }.toMap()

    /** Methods and fields used that do not exist, as far as the classes that would have them are in the app. */
    val unresolved: Set<String> by lazy {
        val known = HashMap<String, Boolean>()
        classes.values.asSequence().flatMap { it.methods }.flatMap { it.implementation?.instructions ?: emptyList() }
            .mapNotNull { (it as? ReferenceInstruction)?.reference }
            .filter { reference ->
                !known.getOrPut(reference.toString()) {
                    when (reference) {
                        is MethodReference -> reference.definingClass !in classes || reference.name in OBJECT_METHODS ||
                            hierarchy(reference.definingClass).any { c -> c == null || c.methods.any { it.key == reference.key } }
                        is FieldReference -> reference.definingClass !in classes ||
                            hierarchy(reference.definingClass).any { c -> c == null || c.fields.any { it.name == reference.name && it.type == reference.type } }
                        else -> true
                    }
                }
            }.map { it.toString() }.toSortedSet()
    }

    private fun hierarchy(type: String): Sequence<ClassDef?> = sequence {
        val classDef = classes[type]
        yield(classDef)
        if (classDef != null) {
            classDef.superclass?.let { if (it != "Ljava/lang/Object;") yieldAll(hierarchy(it)) }
            classDef.interfaces.forEach { yieldAll(hierarchy(it)) }
        }
    }

    private fun describe(instruction: Instruction): String {
        // Different encodings of the same operation.
        val name = instruction.opcode.name.substringBefore('/').removeSuffix("-jumbo")
        return when (instruction) {
            is ReferenceInstruction -> "$name ${instruction.reference}"
            is WideLiteralInstruction -> "$name #${instruction.wideLiteral}"
            else -> name
        }
    }

    private companion object {
        val OBJECT_METHODS = setOf("getClass", "hashCode", "equals", "toString", "notify", "notifyAll", "wait", "clone", "finalize", "<init>")
        val Method.key get() = "$name(${parameterTypes.joinToString("")})$returnType"
        val MethodReference.key get() = "$name(${parameterTypes.joinToString("")})$returnType"
    }
}
