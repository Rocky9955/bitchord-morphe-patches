package app.bitchord.patches

import app.morphe.patcher.patch.Patch
import com.android.tools.smali.dexlib2.DexFileFactory
import com.android.tools.smali.dexlib2.Opcodes
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What Morphe Manager reads from the bundle before anything is patched. */
class BundleTest {
    private val patches = patches(newBundle).associateBy { it.name }

    private fun versions(patch: Patch<*>) = patch.compatibility!!.single().let { app ->
        assertEquals("com.music.bitchord", app.packageName)
        app.targets.map { it.version }
    }

    @Test
    fun `holds every patch of v2_1 and the universal song info patch`() {
        assertEquals(
            setOf(SONG_INFO, TELEGRAM, CLONE, TELEGRAM + UNIVERSAL, SONG_INFO + UNIVERSAL),
            patches.keys
        )
        assertTrue(patches.keys.containsAll(patches(oldBundle).map { it.name }))
    }

    @Test
    fun `no version is experimental`() {
        // This was true for every target of v2.1 and is what the tag in Morphe Manager comes from.
        assertTrue(patches(oldBundle).all { patch -> patch.compatibility!!.all { app -> app.targets.all { it.isExperimental } } })
        patches.values.forEach { patch ->
            assertFalse(patch.compatibility!!.any { app -> app.targets.any { it.isExperimental } }, patch.name)
        }
    }

    @Test
    fun `pinned patches support 1_12 and 1_11_1 and universal ones any version`() {
        listOf(SONG_INFO, TELEGRAM, CLONE).forEach { assertEquals(listOf<String?>("1.12", "1.11.1"), versions(patches.getValue(it)), it) }
        listOf(SONG_INFO, TELEGRAM).forEach { assertEquals(listOf<String?>(null), versions(patches.getValue(it + UNIVERSAL)), it) }
    }

    @Test
    fun `defaults and options are those of v2_1`() {
        patches(oldBundle).forEach { old ->
            val new = patches.getValue(old.name)
            assertEquals(old.default, new.default, old.name)
            assertEquals(old.options.values.map { it.key to it.default }, new.options.values.map { it.key to it.default }, old.name)
        }
    }

    @Test
    fun `the DEX file Android loads has every class`() {
        ZipFile(newBundle).use { zip ->
            val classes = zip.entries().asSequence().map { it.name }.filter { it.endsWith(".class") }.map { "L${it.removeSuffix(".class")};" }.toSet()
            val dex = DexFileFactory.loadDexFile(newBundle, Opcodes.getDefault()).classes.map { it.type }.toSet()
            assertEquals(emptySet(), classes - dex)
            assertEquals("v2.2", zip.getInputStream(zip.getEntry("META-INF/MANIFEST.MF")).bufferedReader().readLines().single { it.startsWith("Version: ") }.substringAfter(": "))
        }
    }

    @Test
    fun `extensions, libraries and licenses of v2_1 are unchanged`() {
        ZipFile(oldBundle).use { old ->
            ZipFile(newBundle).use { new ->
                old.entries().asSequence().filter { it.name.startsWith("extensions/") || it.name.startsWith("lib/") || it.name.startsWith("licenses/") }
                    .forEach { assertEquals(it.crc, new.getEntry(it.name).crc, it.name) }
            }
        }
    }
}
