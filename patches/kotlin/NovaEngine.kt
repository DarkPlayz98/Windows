/*
 * NovaLauncher engine helpers (copied into nova/ by patches/apply_novalauncher.py).
 * Licensed under GPL-3.0, like Zalith Launcher 2.
 *
 * Small, Java-friendly wrappers around upstream Kotlin APIs that the Nova home
 * (NovaModMenu.java) needs: the bundled newer Mesa Turnip driver, MobileGlues
 * tuning values, version facts for Modrinth installs, and the control-layout folder.
 * Nothing here touches accounts, sign-in, ownership, demo or licence logic.
 */
package com.movtery.zalithlauncher.nova

import android.content.Context
import android.os.Build
import android.util.Log
import com.movtery.zalithlauncher.game.control.ControlManager
import com.movtery.zalithlauncher.game.renderer.config.ConfigScalar
import com.movtery.zalithlauncher.game.renderer.config.GlobalRendererConfigStore
import com.movtery.zalithlauncher.game.renderer.renderers.MobileGluesRenderer
import com.movtery.zalithlauncher.game.version.installed.Version
import com.movtery.zalithlauncher.path.PathManager
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Mesa Turnip 26.2.3 ("Stable Turnip v2" by whitebelyash, MIT), shipped unmodified in
 * assets/nova_drivers/turnip-26.2.3/ and offered next to upstream's bundled Turnip 24.3.4.
 *
 * Upstream loads a Vulkan driver from a directory (DRIVER_PATH) through its own linker
 * namespace: it dlopens liblinkerhook.so and libvulkan_freedreno.so from that directory.
 * So the driver is copied out of the APK into a private directory together with a copy of
 * upstream's liblinkerhook.so, and registered as one more entry in DriverPluginManager.
 * Upstream's loader still checks for an Adreno GPU before it loads any Turnip.
 */
object NovaDrivers {
    private const val TAG = "NovaDrivers"
    const val TURNIP_ID = "nova turnip 26.2.3"
    const val TURNIP_NAME = "Turnip 26.2.3 (Mesa)"
    const val TURNIP_SUMMARY = "Newer Mesa Turnip bundled by NovaLauncher (MIT). Adreno only; used with Zink."
    private const val ASSET_DIR = "nova_drivers/turnip-26.2.3"
    private const val DRIVER_LIB = "libvulkan_freedreno.so"
    private const val LINKER_HOOK = "liblinkerhook.so"
    private const val MARKER = ".nova-installed"

    /** GPU vendor the Nova home detected (written by NovaModMenu: "adreno", "mali", ...). */
    private const val PREFS = "nova_launcher_prefs"
    private const val KEY_GPU_VENDOR = "gpu_vendor"

    @JvmStatic
    fun installDir(context: Context): File = File(context.filesDir, "nova_drivers/turnip-26.2.3")

    /**
     * Returns the directory holding the ready-to-load driver, copying it out of the APK
     * first when needed (first run, or after an app update). Null when this device can't
     * use it (not arm64, not Adreno, asset missing) or the copy failed.
     */
    @JvmStatic
    @Synchronized
    fun bundledTurnipDir(context: Context): File? = runCatching {
        if (!android.os.Process.is64Bit() || Build.SUPPORTED_64_BIT_ABIS.none { it == "arm64-v8a" }) return null
        if (!isAdrenoOrUnknown(context)) return null
        val assets = context.assets
        val names = assets.list(ASSET_DIR) ?: return null
        if (DRIVER_LIB !in names) return null

        val dir = installDir(context)
        val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
        val stamp = "${pkg.lastUpdateTime}:${File(context.applicationInfo.sourceDir).length()}"
        val marker = File(dir, MARKER)
        val lib = File(dir, DRIVER_LIB)
        val hook = File(dir, LINKER_HOOK)
        if (marker.isFile && lib.isFile && hook.isFile &&
            runCatching { marker.readText() }.getOrNull() == stamp
        ) return dir

        val hookSrc = File(context.applicationInfo.nativeLibraryDir, LINKER_HOOK)
        if (!hookSrc.isFile) {
            Log.w(TAG, "upstream $LINKER_HOOK not found in ${hookSrc.parent}; not offering the bundled Turnip")
            return null
        }
        if (!dir.isDirectory && !dir.mkdirs()) return null
        marker.delete()
        copyAtomically(dir, DRIVER_LIB) { out -> assets.open("$ASSET_DIR/$DRIVER_LIB").use { it.copyTo(out) } }
        copyAtomically(dir, LINKER_HOOK) { out -> hookSrc.inputStream().use { it.copyTo(out) } }
        lib.setReadable(true, true)
        hook.setReadable(true, true)
        marker.writeText(stamp)
        Log.i(TAG, "Installed bundled Turnip into $dir")
        dir
    }.onFailure { Log.w(TAG, "Bundled Turnip unavailable", it) }.getOrNull()

    /** Turnip is offered on Adreno only. Unknown (not detected yet) still gets it: upstream's loader checks again. */
    private fun isAdrenoOrUnknown(context: Context): Boolean {
        val vendor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_GPU_VENDOR, null)
        if (vendor != null) return vendor == "adreno"
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER.lowercase() else ""
        val hw = Build.HARDWARE.lowercase()
        if (soc.contains("mediatek") || hw.startsWith("mt")) return false
        if (soc.contains("samsung") || soc.contains("google") || hw.contains("exynos")) return false
        return true
    }

    private inline fun copyAtomically(dir: File, name: String, write: (FileOutputStream) -> Unit) {
        val tmp = File(dir, "$name.${android.os.Process.myPid()}.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                write(out)
                out.fd.sync()
            }
            if (!tmp.renameTo(File(dir, name))) throw java.io.IOException("rename failed for $name")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** SHA-256 of a file, lower-case hex (used by the About card to show what ships). */
    @JvmStatic
    fun sha256(file: File): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

/** Java-friendly access to the few upstream values the Nova performance presets change. */
object NovaTuning {
    /** Upstream's id for the built-in MobileGlues renderer. */
    @JvmStatic
    fun mobileGluesId(): String = MobileGluesRenderer.getUniqueIdentifier()

    /** Global (all-versions) MobileGlues setting, e.g. "maxGlslCacheSize" or "enableANGLE". */
    @JvmStatic
    fun getMobileGluesInt(entryId: String): Int? =
        when (val v = GlobalRendererConfigStore.getValue(mobileGluesId(), entryId)) {
            is ConfigScalar.IntValue -> v.value
            is ConfigScalar.DoubleValue -> v.value.toInt()
            is ConfigScalar.StringValue -> v.value.toIntOrNull()
            else -> null
        }

    @JvmStatic
    fun putMobileGluesInt(entryId: String, value: Int) {
        GlobalRendererConfigStore.putValue(mobileGluesId(), entryId, ConfigScalar.IntValue(value))
    }

    /** Minecraft version of an installed version ("26.3"), or null when unknown. */
    @JvmStatic
    fun minecraftVersion(version: Version): String? =
        version.getVersionInfo()?.minecraftVersion?.takeIf { it.isNotBlank() }

    /** Modrinth loader name of the version's main mod loader ("fabric", "quilt", "neoforge", "forge"), or null. */
    @JvmStatic
    fun modrinthLoader(version: Version): String? =
        when (version.getVersionInfo()?.primaryLoader?.loader?.name) {
            "FABRIC" -> "fabric"
            "QUILT" -> "quilt"
            "NEOFORGE" -> "neoforge"
            "FORGE" -> "forge"
            else -> null
        }

    /** The version's game directory (respects version isolation). */
    @JvmStatic
    fun gameDir(version: Version): File = version.getGameDir()

    /** Upstream's control layout folder, or null before PathManager is initialised. */
    @JvmStatic
    fun controlLayoutsDir(): File? = runCatching { PathManager.DIR_CONTROL_LAYOUTS }.getOrNull()

    /** Re-reads the control layout folder (upstream's own refresh). */
    @JvmStatic
    fun refreshControlLayouts() {
        ControlManager.refresh()
    }
}
