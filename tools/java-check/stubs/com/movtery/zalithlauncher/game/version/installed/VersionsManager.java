package com.movtery.zalithlauncher.game.version.installed;
import kotlinx.coroutines.flow.StateFlow; import java.util.List;
public final class VersionsManager { public static final VersionsManager INSTANCE = new VersionsManager();
 public StateFlow<List<Version>> getVersions(){return null;} public StateFlow<Version> getCurrentVersion(){return null;}
 public void saveCurrentVersion(String n, boolean refresh){} }
