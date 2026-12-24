package app.bitchord.patches

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/** App versions the patches declare. None is experimental, which is what Morphe Manager tags. */
object BitChordTargets {
    /** Versions the pinned patches were checked against, newest first. */
    @JvmStatic
    fun pinned(): List<AppTarget> = listOf(
        AppTarget(version = "1.12", minSdk = 26),
        AppTarget(version = "1.11.1", minSdk = 26),
    )

    @JvmStatic
    fun anyVersion(): List<AppTarget> = listOf(AppTarget(version = null, minSdk = 26))

    internal val universal = Compatibility(
        packageName = "com.music.bitchord",
        name = "BitChord",
        apkFileType = ApkFileType.APK,
        appIconColor = 0xFF8944,
        targets = anyVersion(),
    )
}
