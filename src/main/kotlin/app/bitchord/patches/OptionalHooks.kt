package app.bitchord.patches

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import java.util.logging.Logger

/**
 * Runs hooks an app version may not have a place for. A hook that fails is skipped and everything
 * it changed until then is put back, since half a hook can break the app where none would not.
 */
internal class OptionalHooks(private val patchName: String, private val context: BytecodePatchContext) {
    private val logger = Logger.getLogger("BitChord")

    /** Names of the hooks that were skipped. */
    val skipped = mutableListOf<String>()

    fun run(name: String, hook: () -> Unit): Boolean {
        val before = Snapshot()
        return try {
            hook()
            true
        } catch (exception: Exception) {
            before.restore()
            skipped += name
            logger.warning("$patchName: skipped \"$name\", which this app version has no place for (${exception.message ?: exception})")
            false
        }
    }

    private inner class Snapshot {
        private val classes = HashMap<String, ClassDef>()
        private val changed = HashMap<String, Contents>()

        init {
            context.classDefForEach { classDef ->
                classes[classDef.type] = classDef
                // Classes that are not mutable yet cannot have changed, and stay readable as they are.
                if (classDef is MutableClass) changed[classDef.type] = Contents(classDef)
            }
        }

        fun restore() {
            val mutable = mutableListOf<MutableClass>()
            context.classDefForEach { if (it is MutableClass) mutable += it }
            mutable.forEach { classDef ->
                val contents = changed[classDef.type] ?: classes[classDef.type]?.let(::Contents) ?: return@forEach
                contents.restoreTo(classDef)
            }
        }
    }

    private class Contents(classDef: ClassDef) {
        private val interfaces = classDef.interfaces.toList()
        private val fields = classDef.fields.map { ImmutableField.of(it) }
        private val methods = classDef.methods.map { ImmutableMethod.of(it) }

        fun restoreTo(classDef: MutableClass) {
            classDef.interfaces.apply { clear(); addAll(interfaces) }
            classDef.fields.apply { clear(); addAll(this@Contents.fields.map { it.toMutable() }) }
            classDef.methods.apply { clear(); addAll(this@Contents.methods.map { it.toMutable() }) }
        }
    }
}
