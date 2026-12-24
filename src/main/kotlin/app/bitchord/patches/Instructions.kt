package app.bitchord.patches

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

internal val Instruction.methodRef get() = (this as? ReferenceInstruction)?.reference as? MethodReference
internal val Instruction.fieldRef get() = (this as? ReferenceInstruction)?.reference as? FieldReference
internal val Instruction.string get() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string
internal val Instruction.typeRef get() = ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type
internal val Instruction.registerA get() = (this as OneRegisterInstruction).registerA

internal val MethodReference.parameters get() = parameterTypes.map { it.toString() }

internal fun MethodReference.descriptor() = "$definingClass->$name(${parameters.joinToString("")})$returnType"
internal fun FieldReference.descriptor() = "$definingClass->$name:$type"

internal val Method.code: List<Instruction> get() = implementation?.instructions?.toList().orEmpty()

internal fun Instruction.reads(definingClass: String, name: String) =
    opcode == Opcode.IGET_OBJECT && fieldRef?.let { it.definingClass == definingClass && it.name == name } == true

/** The registers an invoke instruction passes, wide values as two registers. */
internal val Instruction.argumentRegisters: List<Int>
    get() = when (this) {
        is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
        is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
        else -> emptyList()
    }

/** The register in which a static call passes its only parameter of [type], or null. */
internal fun Instruction.staticArgument(type: String): Int? {
    val parameters = methodRef?.parameters ?: return null
    if (parameters.count { it == type } != 1) return null
    val offset = parameters.takeWhile { it != type }.sumOf { if (it == "J" || it == "D") 2L else 1L }.toInt()
    return argumentRegisters.getOrNull(offset)
}

/** Smali of a static call passing [registers], which are any registers if they are consecutive. */
internal fun invokeStatic(method: String, vararg registers: Int): String {
    if (registers.all { it < 16 } && registers.size <= 5) {
        return "invoke-static { ${registers.joinToString { "v$it" }} }, $method"
    }
    require(registers.toList().zipWithNext().all { (a, b) -> b == a + 1 }) {
        "Registers ${registers.toList()} cannot be passed to $method"
    }
    return "invoke-static/range { v${registers.first()} .. v${registers.last()} }, $method"
}
