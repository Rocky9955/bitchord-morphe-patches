import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import java.io.File

object Dex {
    /** Compiles [inputs] (jars) to a single classes.dex in [outputDirectory]. */
    fun compile(inputs: Iterable<File>, classpath: Iterable<File>, outputDirectory: File) {
        outputDirectory.mkdirs()
        D8.run(
            D8Command.builder()
                .addProgramFiles(inputs.map { it.toPath() })
                .addClasspathFiles(classpath.filter { it.exists() && it.extension == "jar" }.map { it.toPath() })
                .setMinApiLevel(26)
                .setMode(com.android.tools.r8.CompilationMode.RELEASE)
                .setOutput(outputDirectory.toPath(), OutputMode.DexIndexed)
                .build()
        )
    }
}
