package com.movtery.zalithlauncher.ui.screens;
import com.movtery.zalithlauncher.ui.screens.content.FirstLoginMenu;
public interface NormalNavKey extends TitledNavKey {
 final class LauncherMain implements NormalNavKey { public static final LauncherMain INSTANCE = new LauncherMain(); private LauncherMain(){} }
 final class AccountManager implements NormalNavKey { public AccountManager(FirstLoginMenu m){} public AccountManager(){} }
 final class VersionsManager implements NormalNavKey { public static final VersionsManager INSTANCE = new VersionsManager(); private VersionsManager(){} }
 final class Multiplayer implements NormalNavKey { public static final Multiplayer INSTANCE = new Multiplayer(); private Multiplayer(){} }
 interface Settings extends NormalNavKey {
  final class Renderer implements Settings { public static final Renderer INSTANCE = new Renderer(); private Renderer(){} }
  final class Control implements Settings { public static final Control INSTANCE = new Control(); private Control(){} }
  final class JavaManager implements Settings { public static final JavaManager INSTANCE = new JavaManager(); private JavaManager(){} }
  final class AboutInfo implements Settings { public static final AboutInfo INSTANCE = new AboutInfo(); private AboutInfo(){} } } }
