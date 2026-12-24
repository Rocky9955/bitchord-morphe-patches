package app.bitchord.patches

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.PatchResult
import app.morphe.patcher.patch.loadPatchesFromJar
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

const val SONG_INFO = "Copy song info on long press"
const val TELEGRAM = "Unofficial Telegram music"
const val CLONE = "Install as Bitchord+"
const val UNIVERSAL = " (Universal / Future versions)"

val newBundle = File(System.getProperty("bundle"))
val oldBundle = File(System.getProperty("legacyBundle"))
private val apks = File(System.getProperty("apks"))

fun apk(name: String) = apks.resolve("BitChord-v$name.apk").also {
    check(it.isFile) { "$it is missing, run scripts/fetch-apks.sh" }
}

/** Patches are loaded anew for every run, as their options and state belong to one. */
fun patches(bundle: File): List<Patch<*>> = loadPatchesFromJar(setOf(bundle)).toList()

class Patched(
    val failures: Map<String, String>,
    val warnings: List<String>,
    /** The DEX files of the patched app. */
    val code: File,
    /** Decoded AndroidManifest.xml. */
    val manifest: String,
    val newEntries: Set<String>
) {
    val app by lazy { App(code) }
}

fun patch(apk: File, vararg names: String, bundle: File = newBundle, options: Map<String, Any> = emptyMap()): Patched {
    val directory = createTempDirectory("patching").toFile()
    val warnings = mutableListOf<String>()
    val logger = Logger.getLogger("BitChord")
    val handler = object : Handler() {
        override fun publish(record: LogRecord) { if (record.level.intValue() >= 900) synchronized(warnings) { warnings += record.message } }
        override fun flush() = Unit
        override fun close() = Unit
    }
    logger.addHandler(handler)
    try {
        val selected = patches(bundle).filter { it.name in names }
        check(selected.size == names.size) { "Patches missing from the bundle: ${names.toList()}" }
        selected.forEach { patch -> options.forEach { (key, value) -> if (key in patch.options) patch.options[key] = value } }

        Patcher(patcherConfig(apk, directory)).use { patcher ->
            patcher += selected.toSet()
            val failures = LinkedHashMap<String, String>()
            runBlocking {
                patcher.results().collect { result -> result.exception?.let { failures[result.patch.name.orEmpty()] = it.stackTraceToString() } }
            }
            val manifest = directory.walkTopDown().firstOrNull { it.name == "AndroidManifest.xml" }?.readText().orEmpty()
            val output = File.createTempFile("patched", ".zip").apply { deleteOnExit() }
            if (failures.isEmpty()) {
                val result = patcher.get()
                val dex = sortedMapOf<String, ByteArray>()
                ZipFile(apk).use { zip ->
                    zip.entries().asSequence().filter { it.name.matches(Regex("classes\\d*\\.dex")) }
                        .forEach { dex[it.name] = zip.getInputStream(it).readBytes() }
                }
                result.dexFiles.forEach { file -> dex[file.name] = file.stream.use { it.readBytes() } }
                writeZip(output, dex)
            }
            val libraries = directory.walkTopDown().filter { it.isFile && (it.extension == "so" || "telegram-native" in it.path) }
                .map { it.relativeTo(directory).invariantSeparatorsPath }.toSet()
            return Patched(failures, warnings, output, manifest, libraries)
        }
    } finally {
        logger.removeHandler(handler)
        directory.deleteRecursively()
    }
}

// The tests run with more than one Morphe Patcher, whose optional parameters differ.

private fun patcherConfig(apk: File, temporaryFiles: File): PatcherConfig {
    val constructor = PatcherConfig::class.java.declaredConstructors.single { it.isSynthetic }
    val mask = constructor.parameterTypes.size - 2
    val arguments = constructor.parameterTypes.mapIndexed { index, type ->
        when {
            index == 0 -> apk
            index == 1 -> temporaryFiles
            index == mask -> 0b11.inv() // Use the default of all but the first two.
            type == Boolean::class.java -> false
            else -> null
        }
    }
    return constructor.newInstance(*arguments.toTypedArray<Any?>()) as PatcherConfig
}

@Suppress("UNCHECKED_CAST")
private fun Patcher.results(): Flow<PatchResult> {
    val invoke = Patcher::class.java.methods.single { it.name == "invoke" }
    val nothing: (Any?) -> Unit = {}
    return (if (invoke.parameterCount == 0) invoke.invoke(this) else invoke.invoke(this, nothing)) as Flow<PatchResult>
}

fun writeZip(file: File, entries: Map<String, ByteArray>) = ZipOutputStream(file.outputStream()).use { zip ->
    zip.setLevel(1)
    entries.forEach { (name, bytes) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }
}
