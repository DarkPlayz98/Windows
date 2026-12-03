package com.movtery.zalithlauncher.setting;
import com.movtery.zalithlauncher.setting.enums.ResolutionRule; import com.movtery.zalithlauncher.setting.unit.*;
public final class RendererSettings { public static final RendererSettings INSTANCE = new RendererSettings(); private RendererSettings(){}
 public final StringSettingUnit getRenderer(){return null;}
 public final StringSettingUnit getVulkanDriver(){return null;}
 public final IntSettingUnit getResolutionRatio(){return null;}
 public final EnumSettingUnit<ResolutionRule> getResolutionRule(){return null;}
 public final BooleanSettingUnit getSustainedPerformance(){return null;}
 public final BooleanSettingUnit getRequestMaxRefreshRate(){return null;} }
