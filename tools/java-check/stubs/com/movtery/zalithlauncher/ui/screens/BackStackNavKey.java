package com.movtery.zalithlauncher.ui.screens;
import kotlin.reflect.KClass; import java.util.List;
public abstract class BackStackNavKey<E extends TitledNavKey> implements TitledNavKey {
 public final E getCurrentKey(){return null;} public final void setCurrentKey(E key){}
 public final void navigateOnce(E key){}
 public final void navigateTo(E screenKey, boolean useClassEquality){}
 public final void removeAndNavigateTo(KClass<?> remove, E screenKey, boolean useClassEquality){}
 public final void removeAndNavigateTo(List<? extends KClass<?>> removes, E screenKey, boolean useClassEquality){}
 public final void clearWith(E navKey){} }
