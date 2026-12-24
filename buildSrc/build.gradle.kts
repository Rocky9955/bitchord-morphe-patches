plugins { `kotlin-dsl` }

repositories {
    mavenCentral()
    google()
}

dependencies {
    implementation("org.ow2.asm:asm-tree:9.9")
    implementation("com.android.tools:r8:8.13.23")
}
