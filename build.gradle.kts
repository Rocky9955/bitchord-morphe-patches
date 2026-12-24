import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    kotlin("jvm") version "2.4.21"
}

// The patches are compiled against the Morphe Patcher the v2.1 bundle was built for, so that they
// load in every Morphe Manager v2.1 loads in, and tested with that one and the current one.
val declaredPatcher = "2.0.1"
val currentPatcher = "2.9.1"

repositories {
    mavenLocal()
    mavenCentral()
    google()
    maven("https://jitpack.io") {
        content { includeGroup("com.github.MorpheApp"); includeGroup("com.github.MorpheApp.smali") }
    }
    maven("https://maven.pkg.github.com/MorpheApp/registry") {
        content { includeGroup("app.morphe") }
        credentials {
            username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).orNull
            password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).orNull
        }
    }
}

val legacyBundle = layout.projectDirectory.file("legacy/bitchord-patches-v2.1.mpp")
val legacyJar = layout.buildDirectory.file("legacy/patches.jar")
val transformLegacy = tasks.register("transformLegacy") {
    description = "Applies the edits in LegacyTransform to the classes of the v2.1 bundle."
    inputs.file(legacyBundle)
    outputs.file(legacyJar)
    doLast { LegacyTransform.run(legacyBundle.asFile, legacyJar.get().asFile) }
}

val extensionDex = configurations.create("extensionDex") { isCanBeConsumed = false }

dependencies {
    compileOnly("app.morphe:morphe-patcher:$declaredPatcher")
    compileOnly("com.github.MorpheApp.smali:smali:ac700e1942")
    compileOnly(files(legacyJar).builtBy(transformLegacy))
    extensionDex(project(":extension", "extensionDex"))

    testImplementation(kotlin("test-junit5"))
    testImplementation("org.junit.jupiter:junit-jupiter-params:5.10.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    testCompileOnly("app.morphe:morphe-patcher:$declaredPatcher")
    testCompileOnly("com.github.MorpheApp.smali:smali:ac700e1942")
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }
java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

val patchesDex = tasks.register("patchesDex") {
    val classes = tasks.jar.flatMap { it.archiveFile }
    val classpath = sourceSets["main"].compileClasspath
    val output = layout.buildDirectory.dir("dex")
    inputs.files(classes, legacyJar, classpath)
    outputs.dir(output)
    dependsOn(transformLegacy)
    doLast { Dex.compile(listOf(classes.get().asFile, legacyJar.get().asFile), classpath, output.get().asFile) }
}

val bundle = layout.buildDirectory.file("bitchord-patches-$version.mpp")
/** Assembled but not tested yet. Use buildBundle for one to hand out. */
val assembleBundle = tasks.register("assembleBundle") {
    dependsOn(transformLegacy)
    val classes = tasks.jar.flatMap { it.archiveFile }
    inputs.files(classes, legacyJar, patchesDex, extensionDex, legacyBundle)
    outputs.file(bundle)
    val bundleVersion = version.toString()
    doLast {
        val files = sortedMapOf<String, ByteArray>()
        // Extensions, native libraries and licenses are those of v2.1.
        ZipFile(legacyBundle.asFile).use { zip ->
            zip.entries().asSequence().filter { it.name.startsWith("extensions/") || it.name.startsWith("lib/") || it.name.startsWith("licenses/") }
                .forEach { files[it.name] = zip.getInputStream(it).readBytes() }
        }
        listOf(legacyJar.get().asFile, classes.get().asFile).forEach { jar ->
            ZipFile(jar).use { zip ->
                zip.entries().asSequence().filter { it.name.endsWith(".class") }
                    .forEach { check(files.put(it.name, zip.getInputStream(it).readBytes()) == null) { "Duplicate ${it.name}" } }
            }
        }
        files["extensions/songinfo-universal.mpe"] = extensionDex.singleFile.resolve("classes.dex").readBytes()
        files["classes.dex"] = patchesDex.get().outputs.files.singleFile.resolve("classes.dex").readBytes()

        ZipOutputStream(bundle.get().asFile.outputStream()).use { out ->
            out.setLevel(9)
            fun add(name: String, bytes: ByteArray) {
                out.putNextEntry(ZipEntry(name).apply { time = 315619200000L })
                out.write(bytes)
                out.closeEntry()
            }
            add(
                "META-INF/MANIFEST.MF",
                "Manifest-Version: 1.0\r\nName: BitChord Morphe Patches\r\nVersion: $bundleVersion\r\nPatcher-Version: $declaredPatcher\r\n\r\n".toByteArray()
            )
            files.forEach(::add)
        }
    }
}

// region Tests

/** The bundle is tested as a file, as Morphe Manager loads it, with each supported Morphe Patcher. */
fun Test.withPatcher(notation: String) {
    description = "Tests the bundle with $notation"
    group = "verification"
    val patcher = configurations.detachedConfiguration(dependencies.create(notation))
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].output + configurations["testRuntimeClasspath"].minus(files(sourceSets["main"].output)) + patcher
    dependsOn(assembleBundle)
    inputs.file(bundle)
    useJUnitPlatform()
    maxHeapSize = "3g"
    maxParallelForks = 2
    systemProperty("bundle", bundle.get().asFile.path)
    systemProperty("legacyBundle", legacyBundle.asFile.path)
    systemProperty("apks", layout.projectDirectory.dir("test-apks").asFile.path)
    systemProperty("artVerifier", providers.gradleProperty("artVerifier").getOrElse(""))
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.test { withPatcher("io.github.morpheapp:morphe-patcher:$currentPatcher") }
val testDeclaredPatcher = tasks.register<Test>("testDeclaredPatcher") { withPatcher("app.morphe:morphe-patcher:$declaredPatcher") }
tasks.check { dependsOn(testDeclaredPatcher) }

tasks.register<Copy>("buildBundle") {
    description = "Builds the bundle and copies it to dist/ once all tests pass."
    group = "build"
    dependsOn(tasks.check)
    from(assembleBundle)
    into(layout.projectDirectory.dir("dist"))
}

// endregion
