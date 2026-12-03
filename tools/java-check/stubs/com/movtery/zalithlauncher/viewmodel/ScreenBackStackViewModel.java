package com.movtery.zalithlauncher.viewmodel;
import androidx.lifecycle.ViewModel; import com.movtery.zalithlauncher.ui.screens.*; import kotlin.reflect.KClass; import java.util.List;
public final class ScreenBackStackViewModel extends ViewModel {
 public final NestedNavKey.Main getMainScreen(){return null;}
 public final NestedNavKey.Settings getSettingsScreen(){return null;}
 public final NestedNavKey.Download getDownloadScreen(){return null;}
 public final NestedNavKey.DownloadGame getDownloadGameScreen(){return null;}
 public final NestedNavKey.DownloadModPack getDownloadModPackScreen(){return null;}
 public final NestedNavKey.DownloadMod getDownloadModScreen(){return null;}
 public final NestedNavKey.DownloadResourcePack getDownloadResourcePackScreen(){return null;}
 public final NestedNavKey.DownloadShaders getDownloadShadersScreen(){return null;}
 public final List<KClass<? extends TitledNavKey>> getClearBeforeNavKeys(){return null;} }
