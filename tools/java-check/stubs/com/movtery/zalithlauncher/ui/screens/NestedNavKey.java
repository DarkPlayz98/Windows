package com.movtery.zalithlauncher.ui.screens;
import com.movtery.zalithlauncher.game.version.installed.Version;
public interface NestedNavKey {
 final class Main extends BackStackNavKey<TitledNavKey> {}
 final class Settings extends BackStackNavKey<TitledNavKey> {}
 final class VersionSettings extends BackStackNavKey<TitledNavKey> { public VersionSettings(Version version){} public final Version getVersion(){return null;} }
 final class Download extends BackStackNavKey<TitledNavKey> {}
 final class DownloadGame extends BackStackNavKey<TitledNavKey> {}
 final class DownloadModPack extends BackStackNavKey<TitledNavKey> {}
 final class DownloadMod extends BackStackNavKey<TitledNavKey> {}
 final class DownloadResourcePack extends BackStackNavKey<TitledNavKey> {}
 final class DownloadShaders extends BackStackNavKey<TitledNavKey> {} }
