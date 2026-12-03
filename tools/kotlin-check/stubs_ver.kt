@file:Suppress("unused", "UNUSED_PARAMETER")
package com.movtery.zalithlauncher.game.version.installed
import com.movtery.zalithlauncher.game.addons.modloader.ModLoader
import java.io.File
class VersionInfo(val minecraftVersion: String) {
    data class LoaderInfo(val loader: ModLoader, val version: String)
    val primaryLoader: LoaderInfo? get() = null
}
class Version { fun getVersionInfo(): VersionInfo? = null; fun getGameDir(): File = File(".") }
