package app.bitchord.patches

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals

/**
 * Has Android's own verifier check the patched code, if -PartVerifier names a script that runs
 * dex2oat for a file and prints its log, see scripts/art-verify.sh.
 */
object Art {
    private val script = System.getProperty("artVerifier")?.takeIf { it.isNotBlank() }

    fun verify(label: String, code: File) {
        if (script == null) return
        val log = File.createTempFile("art", ".log")
        val process = ProcessBuilder(script, code.path, label.replace('.', '_')).redirectErrorStream(true).redirectOutput(log).start()
        check(process.waitFor(5, TimeUnit.MINUTES) && process.exitValue() == 0) { "$script failed: ${log.readText().takeLast(2000)}" }
        val output = log.readText()
        // Proves that the log is the one of a complete run and not empty for some other reason.
        check("dex2oat took" in output) { "dex2oat did not finish: ${output.takeLast(2000)}" }
        assertEquals(emptyList(), output.lines().filter { "Verification error" in it || "failed to verify" in it || "Rejecting" in it })
    }
}
