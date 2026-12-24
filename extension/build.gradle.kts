// Compiled to extensions/songinfo-universal.mpe. The stubs stand in for classes of the app.
plugins { java }

repositories {
    mavenCentral()
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

val stubs = sourceSets.create("stubs")

dependencies {
    "stubsCompileOnly"("com.google.android:android:4.1.1.4")
    "stubsCompileOnly"("org.jetbrains.kotlin:kotlin-stdlib:2.4.21")
    compileOnly("com.google.android:android:4.1.1.4")
    compileOnly("org.jetbrains.kotlin:kotlin-stdlib:2.4.21")
    compileOnly(stubs.output)
}

val dex = tasks.register("dex") {
    val classes = tasks.jar.flatMap { it.archiveFile }
    val libraries = sourceSets["main"].compileClasspath
    val output = layout.buildDirectory.dir("dex")
    inputs.files(classes, libraries)
    outputs.dir(output)
    doLast { Dex.compile(listOf(classes.get().asFile), libraries, output.get().asFile) }
}

configurations.create("extensionDex") { isCanBeResolved = false }
artifacts.add("extensionDex", layout.buildDirectory.dir("dex")) { builtBy(dex) }
