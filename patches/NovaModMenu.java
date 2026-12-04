/*
 * NovaLauncher home UI for the Zalith Launcher 2 engine.
 *
 * This file is copied into ZalithLauncher/src/main/java/com/movtery/zalithlauncher/nova/
 * by patches/apply_novalauncher.py and hooked into MainActivity.onCreate.
 *
 * Design rules:
 *  - Nova is the launcher's home screen. It covers upstream's own home screen
 *    (NormalNavKey.LauncherMain) and is shown whenever upstream's navigation is on
 *    that screen. Deeper engine screens (version installer, Microsoft login,
 *    Modrinth/CurseForge browser, advanced settings) stay upstream's own and are
 *    re-themed by the patcher; when the user backs out of them, Nova returns.
 *  - It never touches accounts, sign-in, ownership or demo checks. Play sends the
 *    same Launch.Game event that upstream's own Play button sends, and a saved server's
 *    Join sends upstream's own Launch.PlayServer event (upstream adds --quickPlayMultiplayer
 *    or --server/--port), so upstream's account / ownership handling applies as normal.
 *    Signing in always goes through upstream's Microsoft login screen.
 *  - Home: Minecraft news (Mojang's public launcher feeds), Sodium/Iris update checks
 *    (Modrinth, by file hash) and quick-join for the saved servers of the selected version
 *    (servers.dat). See NovaFeeds.java. Nothing refreshes while the game runs.
 *  - Music: the songs already on the phone (MediaStore), played by NovaMusicService with a
 *    MediaSession and a media notification, so they keep playing during the game. The audio
 *    permission is asked for only when the Music tab is opened. No streaming of any kind.
 *  - Button clicks: the game's own click from assets the user already downloaded,
 *    else Nova's original synthesised click. No Mojang asset ships in the APK.
 *  - Visual style: a static dark grainy teal-to-mist background (original art,
 *    assets/nova_art/nova_bg.webp), the original NOVA wordmark (heavy rounded letters with
 *    an ink-blot melt), a thin blue-to-purple announcement bar with the latest news, clean
 *    geometric headlines (Space Grotesk, OFL) whose second line carries a blue-to-purple
 *    gradient, Inter (OFL) body text, and small rectangular navy / white buttons with an
 *    arrow. Cards are a static translucent teal fill; nothing blurs or animates live.
 *  - Performance: GPU vendor detection (GL_RENDERER via a 1x1 EGL pbuffer, falling back to
 *    Build.SOC_MANUFACTURER) picks per-vendor defaults. Battery / Balanced / Shaders presets
 *    change the resolution scale (and RAM for Shaders) through upstream's own settings;
 *    everything else stays at upstream's defaults. One-tap Modrinth installs (Sodium, Iris,
 *    light shader packs) download at runtime and are hash-checked; nothing is bundled.
 *
 * Licensed under GPL-3.0, like Zalith Launcher 2.
 */
package com.movtery.zalithlauncher.nova;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModelStoreOwner;
import androidx.savedstate.SavedStateRegistry;

import com.movtery.zalithlauncher.game.account.Account;
import com.movtery.zalithlauncher.game.account.AccountUtilsKt;
import com.movtery.zalithlauncher.game.account.AccountsManager;
import com.movtery.zalithlauncher.game.multirt.Runtime;
import com.movtery.zalithlauncher.game.path.GamePathHomeKt;
import com.movtery.zalithlauncher.game.multirt.RuntimesManager;
import com.movtery.zalithlauncher.game.plugin.driver.Driver;
import com.movtery.zalithlauncher.game.plugin.driver.DriverPluginManager;
import com.movtery.zalithlauncher.game.renderer.RendererInterface;
import com.movtery.zalithlauncher.game.renderer.Renderers;
import com.movtery.zalithlauncher.game.version.installed.Version;
import com.movtery.zalithlauncher.game.version.installed.VersionsManager;
import com.movtery.zalithlauncher.game.version.installed.utils.VersionCompareKt;
import com.movtery.zalithlauncher.setting.ControlSettings;
import com.movtery.zalithlauncher.setting.GameSettings;
import com.movtery.zalithlauncher.setting.RendererSettings;
import com.movtery.zalithlauncher.setting.enums.MouseControlMode;
import com.movtery.zalithlauncher.setting.enums.ResolutionRule;
import com.movtery.zalithlauncher.setting.unit.NullableIntSettingUnit;
import com.movtery.zalithlauncher.setting.unit._NumbersKt;
import com.movtery.zalithlauncher.ui.screens.NestedNavKey;
import com.movtery.zalithlauncher.ui.screens.NormalNavKey;
import com.movtery.zalithlauncher.ui.screens.TitledNavKey;
import com.movtery.zalithlauncher.ui.screens.content.DownloadScreenKt;
import com.movtery.zalithlauncher.ui.screens.content.FirstLoginMenu;
import com.movtery.zalithlauncher.utils.platform.MemoryUtilsKt;
import com.movtery.zalithlauncher.viewmodel.EventViewModel;
import com.movtery.zalithlauncher.viewmodel.ScreenBackStackViewModel;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import kotlin.reflect.KClass;

public final class NovaModMenu {
    private static final String TAG = "NovaLauncher";
    private static final String PREFS = "nova_launcher_prefs";
    private static final String STATE_KEY = "nova_dashboard";
    /** Where this build's corresponding source lives (GPL-3.0 source offer). */
    static final String SOURCE_URL = "https://github.com/sniff-yt/Windows";
    private static final String UPSTREAM_URL = "https://github.com/ZalithLauncher/ZalithLauncher2";
    private static final String LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html";
    private static final String DISPLAY_FONT_ASSET = "nova_fonts/SpaceGrotesk-Variable.ttf";
    private static final String BODY_FONT_ASSET = "nova_fonts/Inter-Variable.ttf";
    static final String BG_ASSET = "nova_art/nova_bg.webp";
    static final String WORDMARK_ASSET = "nova_art/nova_wordmark.png";
    /** Minecraft release the renderer picker marks support for (from each renderer's own version range). */
    static final String MC_HINT_VERSION = "26.3";

    // ------------------------------------------------------------------
    // Theme: grainy dark teal, white type, one blue-to-purple accent, navy / white buttons.
    // ------------------------------------------------------------------
    static final int INK = 0xFF07141A;          // text on white buttons
    static final int WHITE = 0xFFFFFFFF;
    static final int NAVY = 0xFF101C40;         // primary button
    static final int BLUE = 0xFF5B8CFF;         // gradient start
    static final int PURPLE = 0xFFA66BFF;       // gradient end
    static final int ACCENT = 0xFFB4C8FF;       // values, selected states (light periwinkle)
    static final int CARD = 0xB8061A1D;         // translucent dark teal card
    static final int CARD_HI = 0xE00B2A2F;      // selected / pressed card
    static final int GLASS = 0x1FFFFFFF;        // light chip on dark
    static final int STROKE = 0x2EFFFFFF;
    static final int TEXT = 0xFFF4F7F6;
    static final int TEXT_2 = 0xD1F4F7F6;
    static final int TEXT_3 = 0xA3F4F7F6;
    static final int INK_2 = 0xA607141A;
    static final int DANGER = 0xFFFF7A70;

    // Type scale (sp)
    static final float T_PAGE = 30f;      // Space Grotesk page titles
    static final float T_CARD = 16f;      // Space Grotesk card titles
    static final float T_TITLE = 15f;
    static final float T_BODY = 14f;
    static final float T_LABEL = 13f;
    static final float T_CAPTION = 11.5f;
    static final float T_OVERLINE = 10.5f;

    private static Typeface displayFont, displayMedium, bodyFont, bodyMedium, bodySemi;

    private NovaModMenu() {}

    /** Entry point, called from MainActivity.onCreate right after super.onCreate. */
    public static void attach(Activity activity) {
        if (!(activity instanceof ComponentActivity)) {
            Log.w(TAG, "attach: not a ComponentActivity, Nova home disabled");
            return;
        }
        try {
            new Dashboard((ComponentActivity) activity).install();
        } catch (Throwable t) {
            // Never take the launcher down with the home UI; upstream's screens still work.
            Log.e(TAG, "Failed to install the Nova home", t);
        }
    }

    /** Space Grotesk (SIL OFL 1.1, variable): 700 for headlines, 500 for small display text. */
    static Typeface display(Context c, int weight) {
        if (displayFont == null) {
            displayFont = variable(c, DISPLAY_FONT_ASSET, "'wght' 700", Typeface.create("sans-serif", Typeface.BOLD));
            displayMedium = variable(c, DISPLAY_FONT_ASSET, "'wght' 500", Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return weight >= 600 ? displayFont : displayMedium;
    }

    /** Inter (SIL OFL 1.1, variable): 400 regular, 500 medium, 600 semibold. */
    static Typeface body(Context c, int weight) {
        if (bodyFont == null) {
            bodyFont = variable(c, BODY_FONT_ASSET, "'wght' 400, 'opsz' 14", Typeface.DEFAULT);
            bodyMedium = variable(c, BODY_FONT_ASSET, "'wght' 500, 'opsz' 14", Typeface.create("sans-serif-medium", Typeface.NORMAL));
            bodySemi = variable(c, BODY_FONT_ASSET, "'wght' 600, 'opsz' 14", Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return weight >= 600 ? bodySemi : weight >= 500 ? bodyMedium : bodyFont;
    }

    private static Typeface variable(Context c, String asset, String settings, Typeface fallback) {
        try {
            return new Typeface.Builder(c.getAssets(), asset).setFontVariationSettings(settings).build();
        } catch (Throwable t) {
            Log.w(TAG, "Font missing: " + asset + ", using the system sans", t);
            return fallback;
        }
    }

    // ==================================================================
    // Home UI (one per MainActivity instance)
    // ==================================================================
    private static final class Dashboard {
        private final ComponentActivity activity;
        private final SharedPreferences prefs;
        private final Handler handler = new Handler(Looper.getMainLooper());

        private Backdrop root;
        private FrameLayout pageHost;
        private final List<TextView> tabs = new ArrayList<>();
        private int currentPage = PAGE_HOME;
        private boolean visible = false;
        private Boolean compact = null;
        private int heroSp = 0;                 // headline size, fitted to the screen
        private boolean homeTight = false;      // landscape phone: fewer rows so Servers stays on screen
        private int sizedW = 0, sizedH = 0;
        private ScreenBackStackViewModel navVm;

        // Auto show/hide bookkeeping (see tick()).
        private long upstreamHomeSince = 0L;
        private long suppressAutoUntil = 0L;
        private int ticks = 0;

        // Views refreshed from upstream state
        private TextView announceText;
        private TextView heroLine1, heroLine2, heroBody, statusText, playLabel, versionButtonText, engineLine;
        private TextView accountButtonText;
        private View signInButton;
        private LinearLayout newsList, modsList, serverList;
        private TextView serversHeader;
        private LinearLayout versionList, accountList, settingsBody, kitList;
        private TextView kitHeader;
        // Music page
        private TextView npTitle, npSub, shuffleLabel;
        private NovaIcon npPlayIcon;
        private LinearLayout musicGate;
        private ListView songList;
        private SongAdapter songAdapter;
        private String versionSig = "", accountSig = "", serversSig = "";

        private ActivityResultLauncher<String> audioPermission;
        private Application.ActivityLifecycleCallbacks lifecycle;
        private final NovaMusicService.Listener musicListener = this::refreshMusicViews;
        private final NovaFeeds.Listener feedsListener = this::refreshFeeds;
        private final Runnable kitListener = this::refreshKit;
        private Dialog activeDialog;
        private boolean disposed = false;
        private boolean paused = false;

        static final int PAGE_HOME = 0, PAGE_VERSIONS = 1, PAGE_ACCOUNTS = 2, PAGE_MODS = 3,
                PAGE_MUSIC = 4, PAGE_SETTINGS = 5;
        static final String[] PAGE_NAMES = {"Home", "Versions", "Accounts", "Mods", "Music", "Settings"};

        private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (currentPage != PAGE_HOME) {
                    showPage(PAGE_HOME);
                } else {
                    // Nova is the home screen: Back leaves the app like a home screen would.
                    activity.moveTaskToBack(true);
                }
            }
        };

        Dashboard(ComponentActivity activity) {
            this.activity = activity;
            this.prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }

        void install() {
            SavedStateRegistry registry = activity.getSavedStateRegistry();
            final Bundle restored = registry.consumeRestoredStateForKey(STATE_KEY);
            registry.registerSavedStateProvider(STATE_KEY, this::saveState);
            if (restored != null) {
                currentPage = restored.getInt("page", PAGE_HOME);
                if (currentPage < PAGE_HOME || currentPage > PAGE_SETTINGS) currentPage = PAGE_HOME;
            }

            Context app = activity.getApplicationContext();
            NovaMusicService.Player.init(app);
            Sfx.init(app);
            Perf.init(app);
            Kit.init(app);
            NovaFeeds.init(app, Kit.userAgent());
            ControlsSetup.addNovaLayoutOnce(app);
            ControlsSetup.applyTapToClickOnce(app);
            audioPermission = activity.getActivityResultRegistry().register(
                    "nova_audio_permission",
                    new ActivityResultContracts.RequestPermission(),
                    granted -> {
                        if (disposed) return;
                        if (granted) NovaMusicService.Player.loadLibrary();
                        else prefs.edit().putBoolean("music_permission_asked", true).apply();
                        refreshMusicViews();
                    });
            registerLifecycle();

            // Let upstream finish setContent first, then layer on top of it.
            activity.getWindow().getDecorView().post(() -> {
                if (disposed || activity.isFinishing()) return;
                try {
                    build();
                    show();
                } catch (Throwable t) {
                    Log.e(TAG, "Failed to build the Nova home", t);
                }
            });
        }

        private Bundle saveState() {
            Bundle b = new Bundle();
            b.putInt("page", currentPage);
            return b;
        }

        private void registerLifecycle() {
            lifecycle = new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityCreated(Activity a, Bundle b) {}
                @Override public void onActivityStarted(Activity a) {}
                @Override public void onActivityResumed(Activity a) {
                    if (a != activity) return;
                    paused = false;
                    Sfx.refresh(); // pick up the game's click once its assets are downloaded
                    if (visible) {
                        refreshState();
                        refreshFeedSources(false);
                    }
                    startTicking();
                }
                @Override public void onActivityPaused(Activity a) {
                    // Covers launching the game (VMActivity) and leaving the app. Music keeps
                    // playing (it lives in NovaMusicService); the home stops all of its own work.
                    if (a != activity) return;
                    paused = true;
                    handler.removeCallbacks(tickRunnable);
                }
                @Override public void onActivityStopped(Activity a) {}
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
                @Override public void onActivityDestroyed(Activity a) {
                    if (a == activity) dispose();
                }
            };
            activity.getApplication().registerActivityLifecycleCallbacks(lifecycle);
        }

        private void dispose() {
            if (disposed) return;
            disposed = true;
            handler.removeCallbacksAndMessages(null);
            NovaMusicService.Player.removeListener(musicListener);
            NovaFeeds.removeListener(feedsListener);
            Kit.removeListener(kitListener);
            Perf.removeListener(perfListener);
            dismissDialog();
            if (audioPermission != null) audioPermission.unregister();
            backCallback.remove();
            try {
                activity.getSavedStateRegistry().unregisterSavedStateProvider(STATE_KEY);
            } catch (Throwable ignored) {}
            if (lifecycle != null) activity.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
            if (root != null) root.releaseArt();
            // The music player is process-wide and owned by NovaMusicService, so songs keep
            // playing after the launcher activity finishes (it does when the game starts).
        }

        private final Runnable perfListener = () -> {
            if (disposed) return;
            refreshState();
            if (currentPage == PAGE_SETTINGS && visible) rebuildSettings();
        };

        // ------------------------------------------------------------------
        // Visibility: Nova stands in for upstream's home screen
        // ------------------------------------------------------------------
        void show() {
            if (root == null || disposed) return;
            boolean wasVisible = visible;
            visible = true;
            refreshState();
            refreshFeedSources(false);
            root.setVisibility(View.VISIBLE);
            root.requestApplyInsets();
            if (!wasVisible) {
                root.setAlpha(0f);
                root.animate().alpha(1f).setDuration(160).start();
            }
            // Re-register so this callback is the most recent one and wins over
            // upstream's Compose BackHandlers while Nova is on top.
            backCallback.remove();
            activity.getOnBackPressedDispatcher().addCallback(activity, backCallback);
            backCallback.setEnabled(true);
            if (currentPage != PAGE_HOME) showPage(currentPage, false);
            startTicking();
        }

        void hide() {
            if (root == null) return;
            visible = false;
            backCallback.setEnabled(false);
            dismissDialog();
            root.animate().alpha(0f).setDuration(120).withEndAction(() -> {
                if (!visible && root != null) root.setVisibility(View.GONE);
            }).start();
        }

        private void startTicking() {
            handler.removeCallbacks(tickRunnable);
            if (!paused && !disposed) handler.postDelayed(tickRunnable, 300);
        }

        private final Runnable tickRunnable = new Runnable() {
            @Override public void run() {
                if (paused || disposed) return;
                tick();
                handler.postDelayed(this, 300);
            }
        };

        /**
         * Nova is visible exactly when upstream's navigation sits on its own home screen.
         * Upstream sets its current key from a LaunchedEffect, so a key change shows up a
         * frame or two after a navigation; the dwell time and the suppress window absorb that.
         */
        private void tick() {
            long now = SystemClock.uptimeMillis();
            boolean onUpstreamHome = isUpstreamHome();
            if (!visible) {
                if (onUpstreamHome) {
                    if (upstreamHomeSince == 0L) upstreamHomeSince = now;
                    if (now - upstreamHomeSince >= 450 && now >= suppressAutoUntil) show();
                } else {
                    upstreamHomeSince = 0L;
                }
            } else {
                upstreamHomeSince = 0L;
                if (!onUpstreamHome && now >= suppressAutoUntil) {
                    // Upstream navigated by itself (e.g. the launch flow opened the account screen).
                    hide();
                    return;
                }
                if (++ticks % 5 == 0) refreshState();
            }
        }

        private boolean isUpstreamHome() {
            try {
                Object key = nav().getMainScreen().getCurrentKey();
                return key == null || key instanceof NormalNavKey.LauncherMain;
            } catch (Throwable t) {
                return true;
            }
        }

        // ------------------------------------------------------------------
        // Build
        // ------------------------------------------------------------------
        @SuppressWarnings("deprecation") // getSystemWindowInset*() only on API < 30
        private void build() {
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content == null) throw new IllegalStateException("no android.R.id.content");

            root = new Backdrop(activity, this::onRootSizeChanged);
            root.setVisibility(View.GONE);
            root.setClickable(true);   // swallow touches so they don't reach upstream underneath
            root.setFocusable(true);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int l, t, r, b;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets in = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    l = in.left; t = in.top; r = in.right; b = in.bottom;
                } else {
                    l = insets.getSystemWindowInsetLeft(); t = insets.getSystemWindowInsetTop();
                    r = insets.getSystemWindowInsetRight(); b = insets.getSystemWindowInsetBottom();
                }
                v.setPadding(dp(22) + l, dp(8) + t, dp(22) + r, dp(10) + b);
                return insets;
            });
            content.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.requestApplyInsets();

            NovaMusicService.Player.addListener(musicListener);
            NovaFeeds.addListener(feedsListener);
            Kit.addListener(kitListener);
            Perf.addListener(perfListener);
            rebuildContent();
        }

        /** Wide vs compact by width; the headline size by the space that is left. */
        private void onRootSizeChanged(int widthPx, int heightPx) {
            if (disposed || root == null) return;
            // The soft keyboard shrinks the height at the same width: don't rebuild for that.
            if (widthPx == sizedW && heightPx < sizedH) return;
            sizedW = widthPx;
            sizedH = heightPx;
            float d = activity.getResources().getDisplayMetrics().density;
            float fs = Math.max(1f, activity.getResources().getConfiguration().fontScale);
            boolean nowCompact = widthPx / d < 720;
            float hDp = (heightPx - root.getPaddingTop() - root.getPaddingBottom()) / d;
            float wDp = (widthPx - root.getPaddingLeft() - root.getPaddingRight()) / d;
            // Two headline lines plus copy, buttons and the status lines must fit beside the cards on a
            // phone in landscape: bars 74 + paddings 24 + overline/body/buttons/status about 186 dp,
            // and each Space Grotesk line is about 1.28x its size (checked on a rendered 873x393 preview).
            float byHeight = (hDp - 284f) / (2.56f * fs);
            float byWidth = (nowCompact ? wDp : wDp * 0.54f) / (11.5f * fs) * 1.0f;
            int size = Math.round(Math.min(byHeight, byWidth) / 2f) * 2;
            size = Math.max(24, Math.min(nowCompact ? 40 : 52, size));
            boolean tight = !nowCompact && hDp < 440f;
            if (compact == null || compact != nowCompact || size != heroSp || tight != homeTight) {
                compact = nowCompact;
                heroSp = size;
                homeTight = tight;
                rebuildContent();
            }
        }

        private void rebuildContent() {
            if (root == null) return;
            boolean isCompact = compact != null && compact;
            dismissDialog();
            root.removeAllViews();
            tabs.clear();
            versionSig = "";
            accountSig = "";
            serversSig = "";

            LinearLayout col = vCol();
            root.addView(col, matchParent());
            col.addView(buildAnnouncementBar(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(26)));
            col.addView(buildTopBar(isCompact), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

            pageHost = new FrameLayout(activity);
            col.addView(pageHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            pageHost.addView(buildHomePage(isCompact), matchParent());
            pageHost.addView(buildVersionsPage(), matchParent());
            pageHost.addView(buildAccountsPage(), matchParent());
            pageHost.addView(buildModsPage(isCompact), matchParent());
            pageHost.addView(buildMusicPage(), matchParent());
            pageHost.addView(buildSettingsPage(), matchParent());

            showPage(currentPage, false);
            refreshState();
            refreshFeeds();
            refreshMusicViews();
        }

        // ---------------- Announcement bar: the latest Minecraft headline ----------------
        private View buildAnnouncementBar() {
            LinearLayout bar = hRow();
            bar.setGravity(Gravity.CENTER);
            bar.setPadding(dp(12), 0, dp(12), 0);
            // Deeper ends of the accent pair so the white caption stays above 4.5:1.
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFF3A63D8, 0xFF7A45D6});
            g.setCornerRadius(dp(2));
            bar.setBackground(pressable(g, 2));
            announceText = bodyText("Minecraft news", T_CAPTION, WHITE, 600);
            announceText.setSingleLine(true);
            announceText.setEllipsize(TextUtils.TruncateAt.END);
            bar.addView(announceText, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 0f));
            onTap(bar, v -> {
                NovaFeeds.Item h = NovaFeeds.headline();
                openUrl(h != null && h.url != null ? h.url : NovaFeeds.NEWS_PAGE);
            });
            return bar;
        }

        // ---------------- Top bar: wordmark, text nav, account button ----------------
        private View buildTopBar(boolean isCompact) {
            LinearLayout bar = hRow();
            bar.setGravity(Gravity.CENTER_VERTICAL);

            Wordmark mark = new Wordmark(activity);
            onTap(mark, v -> showPage(PAGE_HOME));
            bar.addView(mark, new LinearLayout.LayoutParams(dp(isCompact ? 78 : 96), dp(28)));
            bar.addView(space(isCompact ? 10 : 22, 0));

            // Text navigation (scrolls if the screen is very narrow).
            HorizontalScrollView hs = new HorizontalScrollView(activity);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout nav = hRow();
            nav.setGravity(Gravity.CENTER_VERTICAL);
            for (int i = 0; i < PAGE_NAMES.length; i++) {
                final int page = i;
                TextView tab = bodyText(PAGE_NAMES[i], isCompact ? 12.5f : 13.5f, TEXT_2, 500);
                tab.setGravity(Gravity.CENTER);
                tab.setPadding(dp(isCompact ? 8 : 11), 0, dp(isCompact ? 8 : 11), 0);
                tab.setTag(page);
                onTap(tab, v -> showPage(page));
                tabs.add(tab);
                nav.addView(tab, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
            }
            hs.addView(nav);
            bar.addView(hs, new LinearLayout.LayoutParams(0, dp(40), 1f));
            bar.addView(space(8, 0));

            // Outlined rectangle account button, opens Accounts.
            LinearLayout acct = hRow();
            acct.setGravity(Gravity.CENTER);
            acct.setPadding(dp(12), 0, dp(12), 0);
            acct.setBackground(pressable(rounded(0x14FFFFFF, 0x80FFFFFF, 3), 3));
            accountButtonText = bodyText("Sign in", T_LABEL, WHITE, 600);
            accountButtonText.setSingleLine(true);
            accountButtonText.setMaxWidth(dp(isCompact ? 90 : 140));
            accountButtonText.setEllipsize(TextUtils.TruncateAt.END);
            acct.addView(accountButtonText);
            onTap(acct, v -> showPage(PAGE_ACCOUNTS));
            bar.addView(acct, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
            return bar;
        }

        private void showPage(int page) { showPage(page, true); }

        private void showPage(int page, boolean animate) {
            currentPage = page;
            if (pageHost == null) return;
            if (root != null) root.setDimmed(page != PAGE_HOME);
            for (int i = 0; i < pageHost.getChildCount(); i++) {
                View child = pageHost.getChildAt(i);
                boolean on = i == page;
                if (on && child.getVisibility() != View.VISIBLE && animate) {
                    child.setAlpha(0f);
                    child.animate().alpha(1f).setDuration(140).start();
                }
                child.setVisibility(on ? View.VISIBLE : View.GONE);
            }
            for (TextView tab : tabs) {
                boolean active = ((Integer) tab.getTag()) == page;
                tab.setTextColor(active ? WHITE : TEXT_3);
                tab.setTypeface(body(activity, active ? 600 : 500));
                tab.setBackground(active ? new UnderlineDrawable(dp(2), dp(10)) : pressable(new ColorDrawable(Color.TRANSPARENT), 3));
            }
            switch (page) {
                case PAGE_VERSIONS: versionSig = ""; refreshVersionList(); break;
                case PAGE_ACCOUNTS: accountSig = ""; refreshAccountList(); break;
                case PAGE_MODS: refreshKit(); break;
                case PAGE_MUSIC: onMusicOpened(); break;
                case PAGE_SETTINGS: rebuildSettings(); break;
                default: break;
            }
        }

        // ---------------- Home: two-tone headline, CTAs, news + servers cards ----------------
        private View buildHomePage(boolean isCompact) {
            ScrollView scroll = scroller();
            LinearLayout outer = isCompact ? vCol() : hRow();
            scroll.addView(outer);

            // Left: the pitch and the buttons.
            LinearLayout hero = vCol();
            hero.setGravity(Gravity.CENTER_VERTICAL);
            hero.setPadding(0, dp(isCompact ? 6 : 14), 0, dp(8));
            hero.addView(overline("Minecraft: Java Edition launcher"));
            hero.addView(space(0, 10));
            float big = heroSp > 0 ? heroSp : (isCompact ? 30f : 44f);
            heroLine1 = displayText("Ready when you are.", big, WHITE);
            hero.addView(heroLine1);
            heroLine2 = new GradientText(activity);
            styleDisplay(heroLine2, "Java, in your pocket.", big);
            hero.addView(heroLine2);
            hero.addView(space(0, 12));
            heroBody = bodyText("", T_BODY, TEXT_2, 400);
            heroBody.setMaxLines(3);
            heroBody.setEllipsize(TextUtils.TruncateAt.END);
            hero.addView(heroBody, new LinearLayout.LayoutParams(dp(isCompact ? 520 : 440), ViewGroup.LayoutParams.WRAP_CONTENT));
            hero.addView(space(0, 16));

            LinearLayout ctas = hRow();
            ctas.setGravity(Gravity.CENTER_VERTICAL);
            View play = rectButton("Play", NAVY, WHITE, this::play);
            playLabel = (TextView) ((LinearLayout) play).getChildAt(0);
            ctas.addView(play, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            ctas.addView(space(10, 0));
            View ver = rectButton("Version", WHITE, NAVY, this::showVersionPicker);
            versionButtonText = (TextView) ((LinearLayout) ver).getChildAt(0);
            versionButtonText.setMaxWidth(dp(isCompact ? 130 : 170));
            versionButtonText.setSingleLine(true);
            versionButtonText.setEllipsize(TextUtils.TruncateAt.END);
            ctas.addView(ver, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
            hero.addView(ctas);

            signInButton = rectButton("Sign in with Microsoft", WHITE, NAVY, this::openMicrosoftLogin);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
            slp.topMargin = dp(10);
            hero.addView(signInButton, slp);

            hero.addView(space(0, 14));
            statusText = bodyText("", T_CAPTION, TEXT_3, 500);
            statusText.setSingleLine(true);
            statusText.setEllipsize(TextUtils.TruncateAt.END);
            hero.addView(statusText);
            hero.addView(space(0, 4));
            engineLine = bodyText("", T_CAPTION, ACCENT, 600);
            engineLine.setSingleLine(true);
            engineLine.setEllipsize(TextUtils.TruncateAt.END);
            onTap(engineLine, v -> showPage(PAGE_SETTINGS));
            hero.addView(engineLine);

            // Right: saved servers first (one tap to join), then news + mod updates.
            LinearLayout cards = vCol();
            cards.addView(buildServersCard());
            cards.addView(space(0, 10));
            cards.addView(buildNewsCard());

            if (isCompact) {
                outer.addView(hero);
                outer.addView(space(0, 12));
                outer.addView(cards);
                outer.addView(space(0, 8));
            } else {
                outer.addView(hero, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
                outer.addView(space(20, 0));
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                cl.topMargin = dp(10);
                outer.addView(cards, cl);
            }
            return scroll;
        }

        /** Minecraft news + Sodium / Iris updates (NovaFeeds). */
        private View buildNewsCard() {
            LinearLayout card = vCol();
            card.setPadding(dp(16), dp(12), dp(16), dp(10));
            card.setBackground(frosted());
            LinearLayout head = hRow();
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(displayText("What's new", T_CARD, WHITE), new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView src = bodyText("minecraft.net  \u2197", T_CAPTION, TEXT_3, 500);
            onTap(src, v -> openUrl(NovaFeeds.NEWS_PAGE));
            head.addView(src);
            card.addView(head);
            card.addView(space(0, 6));
            newsList = vCol();
            card.addView(newsList);
            card.addView(space(0, 6));
            card.addView(divider());
            card.addView(space(0, 6));
            card.addView(bodyText("MOD UPDATES", T_OVERLINE, TEXT_3, 600));
            card.addView(space(0, 4));
            modsList = vCol();
            card.addView(modsList);
            return card;
        }

        /** Saved servers of the selected version, one tap to join (upstream's quick play). */
        private View buildServersCard() {
            LinearLayout card = vCol();
            card.setPadding(dp(16), dp(12), dp(16), dp(10));
            card.setBackground(frosted());
            LinearLayout head = hRow();
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.addView(displayText("Servers", T_CARD, WHITE), new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            serversHeader = bodyText("", T_CAPTION, TEXT_3, 500);
            head.addView(serversHeader);
            card.addView(head);
            card.addView(space(0, 6));
            serverList = vCol();
            card.addView(serverList);
            return card;
        }

        /** Asks the feeds for fresh data (cheap when nothing is due). Only while Nova is on screen. */
        private void refreshFeedSources(boolean force) {
            if (!visible || paused || disposed) return;
            NovaFeeds.refreshNews(force);
            Version v = currentVersion();
            if (v != null) {
                try {
                    File gameDir = NovaTuning.gameDir(v);
                    NovaFeeds.loadServers(gameDir);
                    Map<String, String[]> pre = new HashMap<>();
                    pre.put("sodium", new String[]{"sodium-fabric", "sodium-neoforge", "sodium-quilt", "sodium-mc", "sodium-"});
                    pre.put("iris", new String[]{"iris-fabric", "iris-neoforge", "iris-mc", "iris-"});
                    NovaFeeds.checkMods(v.getVersionName(), new File(gameDir, "mods"), Kit.mcVersion(v), Kit.loader(v), pre, force);
                } catch (Throwable t) {
                    Log.w(TAG, "feeds", t);
                }
            }
        }

        private void refreshFeeds() {
            if (newsList == null || disposed) return;
            NovaFeeds.Item h = NovaFeeds.headline();
            announceText.setText(h != null ? "Latest  \u00b7  " + h.title + "   \u2197" : "Minecraft news   \u2197");

            newsList.removeAllViews();
            List<NovaFeeds.Item> items = NovaFeeds.news();
            if (items.isEmpty()) {
                String msg = NovaFeeds.newsLoading() ? "Loading the latest news\u2026"
                        : NovaFeeds.newsError() != null ? NovaFeeds.newsError() : "No news yet.";
                newsList.addView(bodyText(msg, T_LABEL, TEXT_2, 400));
            }
            int maxNews = homeTight ? 2 : 3;
            for (int i = 0; i < items.size() && i < maxNews; i++) {
                NovaFeeds.Item it = items.get(i);
                LinearLayout r = hRow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(0, dp(5), 0, dp(5));
                TextView kind = bodyText(it.kind.toUpperCase(Locale.ROOT), 9.5f, it.kind.equals("news") ? ACCENT : TEXT_3, 600);
                kind.setLetterSpacing(0.08f);
                r.addView(kind, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView t = bodyText(it.title, T_LABEL, TEXT, 500);
                t.setSingleLine(true);
                t.setEllipsize(TextUtils.TruncateAt.END);
                r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                r.addView(space(8, 0));
                r.addView(bodyText(it.date.length() >= 10 ? it.date.substring(5) : it.date, T_CAPTION, TEXT_3, 400));
                if (it.url != null) onTap(r, v -> openUrl(it.url));
                newsList.addView(r);
            }

            modsList.removeAllViews();
            List<NovaFeeds.ModUpdate> mods = NovaFeeds.mods();
            if (mods.isEmpty()) {
                String note = NovaFeeds.modsLoading() ? "Checking Modrinth\u2026"
                        : NovaFeeds.modsNote() != null ? NovaFeeds.modsNote()
                        : currentVersion() == null ? "Pick a version to check Sodium and Iris." : "\u2014";
                modsList.addView(bodyText(note, T_CAPTION, TEXT_2, 400));
            }
            boolean irisThere = false;
            for (NovaFeeds.ModUpdate m : mods) if ("Iris".equals(m.name)) irisThere = true;
            for (NovaFeeds.ModUpdate m : mods) {
                // With Iris installed, Sodium stays at the exact version Iris requires.
                boolean pinnedByIris = irisThere && "Sodium".equals(m.name) && !m.upToDate;
                LinearLayout r = hRow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(0, dp(3), 0, dp(3));
                r.addView(bodyText(m.name, T_LABEL, TEXT, 600), new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
                boolean quiet = m.upToDate || pinnedByIris;
                TextView s = bodyText(m.upToDate ? "Up to date" : pinnedByIris ? "Kept at the version Iris needs"
                        : "Update: " + m.latest, T_CAPTION, quiet ? TEXT_2 : ACCENT, quiet ? 400 : 600);
                s.setSingleLine(true);
                s.setEllipsize(TextUtils.TruncateAt.END);
                r.addView(s, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (!quiet) {
                    r.addView(smallButton("Modrinth  \u2197", () -> openUrl(m.url)));
                }
                modsList.addView(r);
            }
            refreshServers();
        }

        private void refreshServers() {
            if (serverList == null) return;
            List<NovaFeeds.Server> servers = NovaFeeds.servers();
            Version v = currentVersion();
            StringBuilder sig = new StringBuilder(v != null ? v.getVersionName() : "-");
            for (NovaFeeds.Server s : servers) sig.append('|').append(s.name).append('@').append(s.address);
            if (sig.toString().equals(serversSig)) return;
            serversSig = sig.toString();
            serverList.removeAllViews();
            serversHeader.setText(v != null ? v.getVersionName() : "");
            if (v == null) {
                serverList.addView(bodyText("Pick a version to see its saved servers.", T_LABEL, TEXT_2, 400));
                return;
            }
            if (servers.isEmpty()) {
                serverList.addView(bodyText("No saved servers yet. Add one under Multiplayer in game and it shows up here.",
                        T_LABEL, TEXT_2, 400));
                return;
            }
            int maxServers = homeTight ? 2 : 4;
            for (int i = 0; i < servers.size() && i < maxServers; i++) {
                NovaFeeds.Server s = servers.get(i);
                LinearLayout r = hRow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(0, dp(5), 0, dp(5));
                LinearLayout w = vCol();
                TextView name = bodyText(s.name, T_LABEL, TEXT, 600);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(name);
                TextView addr = bodyText(s.address, T_CAPTION, TEXT_3, 400);
                addr.setSingleLine(true);
                addr.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(addr);
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                r.addView(space(8, 0));
                r.addView(smallButton("Join  \u2197", () -> joinServer(s)));
                serverList.addView(r);
            }
            if (servers.size() > maxServers) {
                serverList.addView(bodyText("+" + (servers.size() - maxServers) + " more in the game's server list",
                        T_CAPTION, TEXT_3, 400));
            }
        }

        // ---------------- Versions ----------------
        private View buildVersionsPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("Installed", "Versions",
                    "Pick the version Play starts. Installing uses the launcher's own installer "
                            + "(vanilla, Fabric, Forge, NeoForge, Quilt, OptiFine).",
                    rectButton("Install new", WHITE, NAVY, this::openInstaller),
                    outlineButton("Manage", this::openVersions)));
            versionList = vCol();
            col.addView(versionList);
            return scroll;
        }

        private void refreshVersionList() {
            if (versionList == null) return;
            List<Version> versions = installedVersions();
            Version cur = currentVersion();
            StringBuilder sig = new StringBuilder(cur != null ? cur.getVersionName() : "-");
            for (Version v : versions) sig.append('|').append(v.getVersionName()).append(v.isValid());
            if (sig.toString().equals(versionSig)) return;
            versionSig = sig.toString();

            versionList.removeAllViews();
            if (versions.isEmpty()) {
                versionList.addView(emptyCard("No versions installed yet. Tap Install new to add one."));
                return;
            }
            for (Version v : versions) {
                final String name = v.getVersionName();
                boolean sel = cur != null && name.equals(cur.getVersionName());
                LinearLayout r = listRow(sel);
                r.addView(iconBadge(NovaIcon.CUBE, sel), new LinearLayout.LayoutParams(dp(38), dp(38)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = bodyText(name, T_BODY, TEXT, 600);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                w.addView(bodyText(!v.isValid() ? "Needs repair - open its settings"
                        : sel ? "Selected - Play starts this version" : "Tap to select", T_CAPTION,
                        !v.isValid() ? DANGER : TEXT_3, 400));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (sel) r.addView(tag("Selected", ACCENT));
                r.addView(space(10, 0));
                r.addView(smallButton("Settings", () -> openVersionSettings(v)));
                onTap(r, x -> {
                    if (!v.isValid()) { openVersionSettings(v); return; }
                    selectVersion(name);
                });
                versionList.addView(r);
                versionList.addView(space(0, 8));
            }
        }

        // ---------------- Accounts ----------------
        private View buildAccountsPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("Profile", "Accounts",
                    "Playing needs a Microsoft account that owns Minecraft: Java Edition "
                            + "(included with Java & Bedrock Edition for PC). Sign-in uses the "
                            + "official Microsoft login.",
                    rectButton("Add Microsoft account", WHITE, NAVY, this::openMicrosoftLogin),
                    outlineButton("Skins & more", this::openAccounts)));
            accountList = vCol();
            col.addView(accountList);
            return scroll;
        }

        private void refreshAccountList() {
            if (accountList == null) return;
            List<Account> accounts = allAccounts();
            Account cur = currentAccount();
            StringBuilder sig = new StringBuilder(cur != null ? cur.getUniqueUUID() : "-");
            for (Account a : accounts) sig.append('|').append(a.getUniqueUUID()).append(a.getUsername());
            if (sig.toString().equals(accountSig)) return;
            accountSig = sig.toString();

            accountList.removeAllViews();
            if (accounts.isEmpty()) {
                accountList.addView(emptyCard("No account yet. Tap Add Microsoft account to sign in."));
                return;
            }
            for (Account a : accounts) {
                boolean sel = cur != null && cur.getUniqueUUID().equals(a.getUniqueUUID());
                LinearLayout r = listRow(sel);
                String name = a.getUsername();
                TextView av = displayText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT), 18f,
                        sel ? NAVY : WHITE);
                av.setGravity(Gravity.CENTER);
                av.setBackground(rounded(sel ? WHITE : GLASS, 0, 4));
                r.addView(av, new LinearLayout.LayoutParams(dp(38), dp(38)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = bodyText(name, T_BODY, TEXT, 600);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                w.addView(bodyText(accountKind(a) + (sel ? " - in use" : " - tap to use"), T_CAPTION, TEXT_3, 400));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (sel) r.addView(tag("In use", ACCENT));
                r.addView(space(10, 0));
                r.addView(smallButton("Sign out", () -> confirmSignOut(a)));
                onTap(r, x -> {
                    try {
                        AccountsManager.INSTANCE.setCurrentAccount(a);
                    } catch (Throwable t) {
                        Log.e(TAG, "setCurrentAccount failed", t);
                    }
                    handler.postDelayed(this::refreshState, 150);
                });
                accountList.addView(r);
                accountList.addView(space(0, 8));
            }
        }

        private void confirmSignOut(Account a) {
            showConfirm("Sign out?",
                    "Remove " + a.getUsername() + " from this launcher? You can sign in again any time.",
                    "Sign out", () -> {
                        try {
                            AccountsManager.INSTANCE.deleteAccount(a);
                        } catch (Throwable t) {
                            Log.e(TAG, "deleteAccount failed", t);
                            toast("Couldn't sign out");
                        }
                        handler.postDelayed(this::refreshState, 400);
                    });
        }

        // ---------------- Mods: shader kit (one-tap Modrinth) + browsers ----------------
        private View buildModsPage(boolean isCompact) {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("Modrinth & CurseForge", "Mods",
                    "One-tap performance and shader kit from Modrinth, or browse everything with the "
                            + "launcher's built-in Modrinth and CurseForge browser.", null, null));

            col.addView(sectionLabel("Shader kit - one tap, from Modrinth"));
            LinearLayout kit = vCol();
            kit.setPadding(dp(16), dp(12), dp(16), dp(8));
            kit.setBackground(frosted());
            kitHeader = bodyText("", T_CAPTION, TEXT_2, 400);
            kit.addView(kitHeader);
            kit.addView(space(0, 6));
            kitList = vCol();
            kit.addView(kitList);
            TextView note = bodyText("Downloaded at install time from Modrinth (modrinth.com) and checked against "
                    + "Modrinth's SHA-512. Nothing here is bundled with NovaLauncher. Each project keeps its own "
                    + "licence; see its Modrinth page.", T_CAPTION, TEXT_3, 400);
            note.setPadding(0, dp(6), 0, dp(4));
            kit.addView(note);
            col.addView(kit);

            col.addView(sectionLabel("Browse"));
            View[] cards = {
                    modCard(NovaIcon.PUZZLE, "Mods", "Fabric, Forge, Quilt & NeoForge",
                            () -> openDownload(nav().getDownloadModScreen())),
                    modCard(NovaIcon.GRID, "Modpacks", "Ready-made packs",
                            () -> openDownload(nav().getDownloadModPackScreen())),
                    modCard(NovaIcon.CUBE, "Resource packs", "Textures, sounds & fonts",
                            () -> openDownload(nav().getDownloadResourcePackScreen())),
                    modCard(NovaIcon.SPARK, "Shaders", "Iris / OptiFine packs",
                            () -> openDownload(nav().getDownloadShadersScreen())),
            };
            int perRow = isCompact ? 2 : 4;
            for (int i = 0; i < cards.length; i += perRow) {
                LinearLayout r = hRow();
                for (int j = 0; j < perRow; j++) {
                    if (j > 0) r.addView(space(10, 0));
                    View c = i + j < cards.length ? cards[i + j] : new View(activity);
                    r.addView(c, new LinearLayout.LayoutParams(0, dp(118), 1f));
                }
                if (i > 0) col.addView(space(0, 10));
                col.addView(r);
            }
            col.addView(space(0, 10));
            return scroll;
        }

        private View modCard(int icon, String title, String sub, Runnable onClick) {
            LinearLayout c = vCol();
            c.setPadding(dp(16), dp(14), dp(16), dp(14));
            c.setBackground(pressable(frosted(), 6));
            c.addView(iconBadge(icon, false), new LinearLayout.LayoutParams(dp(36), dp(36)));
            View filler = new View(activity);
            c.addView(filler, new LinearLayout.LayoutParams(1, 0, 1f));
            c.addView(displayText(title + "  \u2197", 16f, WHITE));
            TextView s = bodyText(sub, T_CAPTION, TEXT_3, 400);
            s.setMaxLines(2);
            s.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(s);
            onTap(c, v -> onClick.run());
            return c;
        }

        /** Rebuilds the shader-kit rows for the selected version (cheap; called on Kit changes). */
        private void refreshKit() {
            if (kitList == null || kitHeader == null) return;
            kitList.removeAllViews();
            Version v = currentVersion();
            if (v == null) {
                kitHeader.setText("Select or install a version first. The kit installs into the selected version.");
                return;
            }
            String mc = Kit.mcVersion(v);
            String loader = Kit.loader(v);
            kitHeader.setText("Installs into " + v.getVersionName()
                    + (mc != null ? "  \u00b7  Minecraft " + mc : "")
                    + "  \u00b7  " + (loader != null ? Kit.loaderLabel(loader) : "no mod loader"));
            for (Kit.Item item : Kit.ITEMS) {
                LinearLayout r = hRow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(0, dp(9), 0, dp(9));
                r.addView(iconBadge(item.shader ? NovaIcon.SPARK : NovaIcon.PUZZLE, false),
                        new LinearLayout.LayoutParams(dp(34), dp(34)));
                r.addView(space(12, 0));
                LinearLayout w = vCol();
                w.addView(bodyText(item.title, T_BODY, TEXT, 600));
                TextView sub = bodyText(item.subtitle, T_CAPTION, TEXT_3, 400);
                sub.setMaxLines(2);
                w.addView(sub);
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                r.addView(space(10, 0));
                Kit.State st = Kit.state(v, item);
                if (st.busy) {
                    r.addView(tag(st.label, ACCENT));
                } else if (st.installed) {
                    r.addView(tag("Installed", ACCENT));
                    r.addView(space(6, 0));
                    r.addView(smallButton("Page  \u2197", () -> openUrl("https://modrinth.com/" + (item.shader ? "shader/" : "mod/") + item.slug)));
                } else if (!item.shader && loader == null) {
                    r.addView(smallButton("Install Fabric", this::openInstaller));
                } else {
                    View btn = whiteSmallButton(st.label != null ? st.label : "Install", () -> Kit.install(v, item));
                    r.addView(btn);
                }
                kitList.addView(r);
                kitList.addView(divider());
            }
            if (kitList.getChildCount() > 0) kitList.removeViewAt(kitList.getChildCount() - 1);
        }

        // ---------------- Music: the songs on this phone ----------------
        private View buildMusicPage() {
            LinearLayout col = vCol();
            col.setPadding(0, dp(10), 0, 0);
            if (homeTight) {
                // Landscape phone: one-line header so the song list keeps most of the height.
                LinearLayout h = hRow();
                h.setGravity(Gravity.BOTTOM);
                h.setPadding(0, dp(2), 0, dp(10));
                h.addView(displayText("Music", 22f, WHITE));
                h.addView(space(14, 0));
                TextView sub = bodyText("Songs on this phone. They keep playing in game; pause or skip from the notification.",
                        T_CAPTION, TEXT_2, 400);
                sub.setSingleLine(true);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                sub.setPadding(0, 0, 0, dp(3));
                h.addView(sub, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                col.addView(h);
            } else {
                col.addView(pageHeader("On this phone", "Music",
                        "Songs saved on your phone. They keep playing while you play; pause or skip from the notification.",
                        null, null));
            }

            // Now playing + controls.
            LinearLayout np = hRow();
            np.setGravity(Gravity.CENTER_VERTICAL);
            np.setPadding(dp(16), dp(10), dp(12), dp(10));
            np.setBackground(frosted());
            LinearLayout words = vCol();
            npTitle = bodyText("Nothing playing", T_TITLE, TEXT, 600);
            npTitle.setSingleLine(true);
            npTitle.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(npTitle);
            npSub = bodyText("", T_CAPTION, TEXT_3, 400);
            npSub.setSingleLine(true);
            npSub.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(npSub);
            np.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            np.addView(space(10, 0));
            View shuffle = smallButton("Shuffle", () -> NovaMusicService.Player.setShuffle(!NovaMusicService.Player.isShuffle()));
            shuffleLabel = (TextView) shuffle;
            np.addView(shuffle);
            np.addView(space(8, 0));
            np.addView(iconButton(NovaIcon.PREV, GLASS, WHITE, 38, NovaMusicService.Player::prev));
            np.addView(space(6, 0));
            FrameLayout playBtn = iconButton(NovaIcon.PLAY, WHITE, NAVY, 42, NovaMusicService.Player::toggle);
            npPlayIcon = (NovaIcon) playBtn.getChildAt(0);
            np.addView(playBtn);
            np.addView(space(6, 0));
            np.addView(iconButton(NovaIcon.NEXT, GLASS, WHITE, 38, NovaMusicService.Player::next));
            col.addView(np);
            col.addView(space(0, 10));

            // Permission / empty / loading message.
            musicGate = vCol();
            col.addView(musicGate);

            // Song list (recycled rows, so big libraries stay cheap).
            songList = new ListView(activity);
            songList.setDivider(new ColorDrawable(STROKE));
            songList.setDividerHeight(1);
            songList.setSelector(new ColorDrawable(Color.TRANSPARENT));
            songList.setVerticalScrollBarEnabled(false);
            songList.setOverScrollMode(View.OVER_SCROLL_NEVER);
            songList.setCacheColorHint(Color.TRANSPARENT);
            songList.setBackground(frosted());
            songList.setPadding(dp(14), dp(4), dp(14), dp(4));
            songList.setClipToPadding(false);
            songAdapter = new SongAdapter();
            songList.setAdapter(songAdapter);
            songList.setOnItemClickListener((parent, view, position, id) -> {
                Sfx.click();
                NovaMusicService.Player.playIndex(position);
            });
            songList.setSoundEffectsEnabled(false);
            col.addView(songList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            return col;
        }

        private String audioPermissionName() {
            return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        }

        private boolean hasAudioPermission() {
            return activity.checkSelfPermission(audioPermissionName()) == PackageManager.PERMISSION_GRANTED;
        }

        /** The Music tab opened: ask for the audio permission now (and only now), then scan. */
        private void onMusicOpened() {
            if (hasAudioPermission()) {
                if (!NovaMusicService.Player.isLoaded() && !NovaMusicService.Player.isLoading()) {
                    NovaMusicService.Player.loadLibrary();
                }
            } else if (!prefs.getBoolean("music_permission_asked", false)) {
                requestAudioPermission();
            }
            refreshMusicViews();
        }

        private void requestAudioPermission() {
            try {
                audioPermission.launch(audioPermissionName());
            } catch (Throwable t) {
                Log.w(TAG, "permission request failed", t);
            }
        }

        private void openAppSettings() {
            try {
                activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", activity.getPackageName(), null)));
            } catch (Throwable t) {
                toast("Open Settings > Apps > NovaLauncher > Permissions");
            }
        }

        private void refreshMusicViews() {
            if (npTitle == null || disposed) return;
            NovaMusicService.Song s = NovaMusicService.Player.current();
            npTitle.setText(s != null ? s.title : "Nothing playing");
            npSub.setText(s != null ? s.artist : "Tap a song to play it");
            npPlayIcon.setType(NovaMusicService.Player.isPlaying() ? NovaIcon.PAUSE : NovaIcon.PLAY);
            boolean sh = NovaMusicService.Player.isShuffle();
            shuffleLabel.setText(sh ? "Shuffle on" : "Shuffle");
            shuffleLabel.setTextColor(sh ? NAVY : TEXT);
            shuffleLabel.setBackground(pressable(rounded(sh ? WHITE : GLASS, 0, 3), 3));

            musicGate.removeAllViews();
            List<NovaMusicService.Song> songs = NovaMusicService.Player.songs();
            if (!hasAudioPermission()) {
                LinearLayout c = vCol();
                c.setPadding(dp(16), dp(14), dp(16), dp(14));
                c.setBackground(frosted());
                c.addView(bodyText("NovaLauncher needs access to the music on this phone to list your songs. "
                        + "It only reads audio files, nothing else.", T_LABEL, TEXT_2, 400));
                c.addView(space(0, 10));
                boolean asked = prefs.getBoolean("music_permission_asked", false);
                c.addView(rectButton(asked ? "Allow in Settings" : "Allow access to music", WHITE, NAVY,
                        () -> {
                            if (asked && !activity.shouldShowRequestPermissionRationale(audioPermissionName())) openAppSettings();
                            else requestAudioPermission();
                        }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
                musicGate.addView(c);
                songList.setVisibility(View.GONE);
            } else if (NovaMusicService.Player.isLoading() && songs.isEmpty()) {
                musicGate.addView(emptyCard("Looking for songs\u2026"));
                songList.setVisibility(View.GONE);
            } else if (NovaMusicService.Player.loadError() != null) {
                musicGate.addView(emptyCard(NovaMusicService.Player.loadError()));
                songList.setVisibility(View.GONE);
            } else if (songs.isEmpty()) {
                musicGate.addView(emptyCard("No songs found on this phone. Songs you download or copy into Music show up here."));
                songList.setVisibility(View.GONE);
            } else {
                songList.setVisibility(View.VISIBLE);
            }
            if (songAdapter != null) songAdapter.notifyDataSetChanged();
        }

        /** Recycled song rows for the ListView. */
        private final class SongAdapter extends BaseAdapter {
            @Override public int getCount() { return NovaMusicService.Player.songs().size(); }
            @Override public Object getItem(int i) { return NovaMusicService.Player.songs().get(i); }
            @Override public long getItemId(int i) { return NovaMusicService.Player.songs().get(i).id; }

            @Override
            public View getView(int i, View convert, ViewGroup parent) {
                LinearLayout r;
                TextView title, sub, dur;
                if (convert instanceof LinearLayout) {
                    r = (LinearLayout) convert;
                    LinearLayout w = (LinearLayout) r.getChildAt(0);
                    title = (TextView) w.getChildAt(0);
                    sub = (TextView) w.getChildAt(1);
                    dur = (TextView) r.getChildAt(1);
                } else {
                    r = hRow();
                    r.setGravity(Gravity.CENTER_VERTICAL);
                    r.setPadding(0, dp(9), 0, dp(9));
                    LinearLayout w = vCol();
                    title = bodyText("", T_LABEL, TEXT, 600);
                    title.setSingleLine(true);
                    title.setEllipsize(TextUtils.TruncateAt.END);
                    w.addView(title);
                    sub = bodyText("", T_CAPTION, TEXT_3, 400);
                    sub.setSingleLine(true);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    w.addView(sub);
                    r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    dur = bodyText("", T_CAPTION, TEXT_3, 500);
                    r.addView(dur);
                }
                NovaMusicService.Song s = NovaMusicService.Player.songs().get(i);
                NovaMusicService.Song cur = NovaMusicService.Player.current();
                boolean on = cur != null && cur.id == s.id;
                title.setText(s.title);
                title.setTextColor(on ? ACCENT : TEXT);
                sub.setText(s.artist);
                long sec = Math.max(0, s.durationMs / 1000);
                dur.setText(String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60));
                return r;
            }
        }

        // ---------------- Settings ----------------
        private View buildSettingsPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("Engine", "Settings",
                    "Performance presets and the settings that matter most. Everything else is under Advanced.",
                    null, null));
            settingsBody = vCol();
            col.addView(settingsBody);
            return scroll;
        }

        /** Rebuilt every time the page opens so it always shows the engine's current values. */
        private void rebuildSettings() {
            if (settingsBody == null) return;
            settingsBody.removeAllViews();

            // PERFORMANCE
            settingsBody.addView(sectionLabel("Performance"));
            LinearLayout perf = card();
            perf.setPadding(dp(18), dp(14), dp(14), dp(14));
            Perf.Gpu gpu = Perf.gpu();
            perf.addView(bodyText(gpu.describe(), T_BODY, TEXT, 600));
            perf.addView(space(0, 2));
            perf.addView(bodyText(gpu.adviceLine(), T_CAPTION, TEXT_3, 400));
            perf.addView(space(0, 12));
            LinearLayout seg = hRow();
            seg.setPadding(dp(4), dp(4), dp(4), dp(4));
            seg.setBackground(rounded(GLASS, 0, 4));
            int cur = Perf.currentPreset();
            for (int p = 0; p < Perf.PRESETS.length; p++) {
                final int preset = p;
                boolean on = p == cur;
                TextView b = bodyText(Perf.PRESETS[p], T_LABEL, on ? NAVY : TEXT, 600);
                b.setGravity(Gravity.CENTER);
                b.setBackground(on ? rounded(WHITE, 0, 3) : pressable(rounded(Color.TRANSPARENT, 0, 3), 3));
                onTap(b, v -> applyPreset(preset));
                seg.addView(b, new LinearLayout.LayoutParams(0, dp(36), 1f));
            }
            perf.addView(seg);
            perf.addView(space(0, 8));
            perf.addView(bodyText(cur >= 0 ? Perf.summary(activity, cur) : "Custom: you changed a value after picking a preset.",
                    T_CAPTION, TEXT_2, 400));
            settingsBody.addView(perf);

            // GAME
            settingsBody.addView(sectionLabel("Game"));
            LinearLayout game = card();
            game.addView(memorySlider());
            game.addView(divider());
            game.addView(valueRow("Java runtime", "Used when auto-pick is off or can't decide",
                    javaRuntimeLabel(), this::showJavaPicker));
            game.addView(divider());
            game.addView(switchRow("Auto-pick Java per version",
                    "Choose the Java a Minecraft version needs automatically",
                    readBool(true), v -> {
                        try {
                            GameSettings.INSTANCE.getAutoPickJavaRuntime().save(v);
                        } catch (Throwable t) {
                            Log.e(TAG, "save autoPickJavaRuntime failed", t);
                        }
                    }));
            settingsBody.addView(game);

            // GRAPHICS
            settingsBody.addView(sectionLabel("Graphics"));
            LinearLayout gfx = card();
            gfx.addView(valueRow("Renderer", "Global default; a version can override it. "
                            + MC_HINT_VERSION + "+ marks renderers that run Minecraft " + MC_HINT_VERSION,
                    rendererLabel(), this::showRendererPicker));
            if (gpu.vendor == Perf.VENDOR_ADRENO) {
                gfx.addView(divider());
                gfx.addView(valueRow("Vulkan driver (Zink)", "Turnip for Kopper Zink on Adreno. "
                                + "MobileGlues uses the phone's own GLES driver.",
                        driverLabel(), this::showDriverPicker));
            }
            gfx.addView(divider());
            gfx.addView(resolutionSlider());
            gfx.addView(divider());
            gfx.addView(valueRow("Shader cache (MobileGlues)", "Keeps translated shaders between launches; "
                            + "bigger means fewer stutters with shader packs",
                    shaderCacheLabel(), this::showShaderCachePicker));
            gfx.addView(divider());
            gfx.addView(valueRow("ANGLE (MobileGlues)", "Run MobileGlues on Vulkan through ANGLE. Can fix "
                            + "shader glitches on some GPUs; test it per device",
                    angleLabel(), this::showAnglePicker));
            settingsBody.addView(gfx);

            // CONTROLS
            settingsBody.addView(sectionLabel("Controls"));
            LinearLayout ctl = card();
            ctl.addView(linkRow("Nova Phone layout", ControlsSetup.statusLine(activity),
                    () -> {
                        ControlsSetup.addNovaLayoutNow(activity.getApplicationContext());
                        openSettings(NormalNavKey.Settings.Control.INSTANCE);
                    }));
            ctl.addView(divider());
            ctl.addView(switchRow("Tap to click in menus",
                    "In inventories, chests and chat, a tap moves the cursor there and clicks (upstream's click mode). "
                    + "Off: drag the cursor like a touchpad",
                    ControlsSetup.tapToClick(), ControlsSetup::setTapToClick));
            ctl.addView(divider());
            ctl.addView(linkRow("Controls & gamepad", "Pick a layout, open the control editor, gamepad mapping",
                    () -> openSettings(NormalNavKey.Settings.Control.INSTANCE)));
            settingsBody.addView(ctl);

            // SOUND
            settingsBody.addView(sectionLabel("Sound"));
            LinearLayout snd = card();
            snd.addView(switchRow("Button sounds",
                    Sfx.usingGameSound()
                            ? "A click on every launcher button, using your game's own click sound"
                            : "A click on every launcher button. Uses the game's click once its sounds are downloaded",
                    Sfx.enabled(), Sfx::setEnabled));
            settingsBody.addView(snd);

            // MORE
            settingsBody.addView(sectionLabel("More"));
            LinearLayout more = card();
            more.addView(linkRow("Java runtimes", "Install or remove Java runtimes",
                    () -> openSettings(NormalNavKey.Settings.JavaManager.INSTANCE)));
            more.addView(divider());
            more.addView(linkRow("Advanced settings", "Every engine option: renderer tuning, launcher, game",
                    () -> openSettings(null)));
            settingsBody.addView(more);

            // ABOUT (Appropriate Legal Notices, GPL-3.0 section 5(d))
            settingsBody.addView(sectionLabel("About"));
            LinearLayout about = card();
            about.setPadding(dp(18), dp(16), dp(18), dp(16));
            LinearLayout top = hRow();
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(new Wordmark(activity), new LinearLayout.LayoutParams(dp(110), dp(32)));
            about.addView(top);
            about.addView(bodyText("Version " + appVersion(), T_CAPTION, TEXT_3, 400));
            about.addView(space(0, 10));
            about.addView(bodyText("Built on ZalithLauncher2 (GPL-3.0) by MovTery and contributors. "
                    + "NovaLauncher is a modified version, also licensed under the GNU GPL v3, and "
                    + "comes with no warranty.", T_LABEL, TEXT_2, 400));
            about.addView(space(0, 6));
            about.addView(bodyText("Fonts: Space Grotesk (The Space Grotesk Project Authors) and Inter (The Inter Project Authors), "
                    + "both SIL Open Font License 1.1; licence texts ship in the app. "
                    + "Bundled Vulkan driver: Mesa Turnip 26.2.3 (MIT), build by whitebelyash. "
                    + "MobileGlues (LGPL-2.1) and the other engine libraries are listed under Open source licenses. "
                    + "News: Mojang's public launcher feeds. Mod updates: Modrinth API. "
                    + "Background, NOVA wordmark and icon are original NovaLauncher artwork.", T_CAPTION, TEXT_3, 400));
            about.addView(space(0, 6));
            about.addView(bodyText("Minecraft is a trademark of Mojang Studios. NovaLauncher is not "
                    + "affiliated with Mojang or Microsoft.", T_CAPTION, TEXT_3, 400));
            about.addView(space(0, 12));
            LinearLayout links = hRow();
            links.addView(smallButton("Source code", () -> openUrl(SOURCE_URL)));
            links.addView(space(8, 0));
            links.addView(smallButton("GPL-3.0", () -> openUrl(LICENSE_URL)));
            links.addView(space(8, 0));
            links.addView(smallButton("Open source licenses",
                    () -> openSettings(NormalNavKey.Settings.AboutInfo.INSTANCE)));
            links.addView(space(8, 0));
            links.addView(smallButton("Turnip source", () -> openUrl(Perf.TURNIP_SOURCE_URL)));
            HorizontalScrollView hs = new HorizontalScrollView(activity);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(links);
            about.addView(hs);
            about.addView(space(0, 8));
            TextView upstream = bodyText("Upstream project: " + UPSTREAM_URL, T_CAPTION, TEXT_3, 400);
            onTap(upstream, v -> openUrl(UPSTREAM_URL));
            about.addView(upstream);
            settingsBody.addView(about);
            settingsBody.addView(space(0, 12));
        }

        private void applyPreset(int preset) {
            Perf.applyPreset(activity, preset);
            toast(Perf.PRESETS[preset] + " preset applied");
            rebuildSettings();
            refreshState();
        }

        private void showPresetPicker() {
            List<String> labels = new ArrayList<>();
            for (int p = 0; p < Perf.PRESETS.length; p++) labels.add(Perf.PRESETS[p] + "  \u00b7  " + Perf.tagline(p));
            showPicker("Performance", labels, Perf.currentPreset(), this::applyPreset);
        }

        private boolean readBool(boolean def) {
            try {
                Boolean b = GameSettings.INSTANCE.getAutoPickJavaRuntime().getValue();
                return b != null ? b : def;
            } catch (Throwable t) {
                return def;
            }
        }

        private View memorySlider() {
            int min = 256, max = 4096, value = 2048;
            try {
                NullableIntSettingUnit unit = GameSettings.INSTANCE.getRamAllocation();
                min = _NumbersKt.getMin(unit);
                max = Math.max(min, MemoryUtilsKt.getMaxMemoryForSettings(activity));
                value = _NumbersKt.getOrMin(unit);
            } catch (Throwable t) {
                Log.w(TAG, "Could not read memory settings", t);
            }
            final int fMin = min, step = 64;
            return sliderRow("Memory", "RAM given to Minecraft. Leave room for your phone.",
                    (max - min) / step, (Math.min(Math.max(value, min), max) - min) / step,
                    p -> (fMin + p * step) + " MB",
                    p -> {
                        try {
                            GameSettings.INSTANCE.getRamAllocation().save(fMin + p * step);
                            Perf.markCustom();
                            refreshState();
                        } catch (Throwable t) {
                            Log.e(TAG, "save ramAllocation failed", t);
                        }
                    });
        }

        private View resolutionSlider() {
            int value = 100;
            try {
                value = RendererSettings.INSTANCE.getResolutionRatio().getValue();
            } catch (Throwable t) {
                Log.w(TAG, "Could not read resolution", t);
            }
            final int min = 25, step = 5;
            return sliderRow("Resolution scale", "Lower is faster, higher is sharper. 70-80% suits shaders on mid-range GPUs",
                    (300 - min) / step, (Math.min(Math.max(value, min), 300) - min) / step,
                    p -> (min + p * step) + "%",
                    p -> {
                        try {
                            RendererSettings.INSTANCE.getResolutionRule().save(ResolutionRule.PERCENTAGE);
                            RendererSettings.INSTANCE.getResolutionRatio().save(min + p * step);
                            Perf.markCustom();
                        } catch (Throwable t) {
                            Log.e(TAG, "save resolution failed", t);
                        }
                    });
        }

        private String shaderCacheLabel() {
            Integer mb = Perf.mgInt("maxGlslCacheSize");
            if (mb == null) return "Default (32 MB)";
            if (mb < 0) return "Off";
            return mb + " MB";
        }

        private void showShaderCachePicker() {
            final int[] sizes = {32, 64, 128, 256, 512};
            List<String> labels = new ArrayList<>();
            Integer cur = Perf.mgInt("maxGlslCacheSize");
            int sel = -1;
            for (int i = 0; i < sizes.length; i++) {
                labels.add(sizes[i] + " MB" + (sizes[i] == 32 ? "  (MobileGlues default)" : ""));
                if (cur != null && cur == sizes[i]) sel = i;
            }
            showPicker("Shader cache", labels, sel, i -> {
                Perf.putMgInt("maxGlslCacheSize", sizes[i]);
                Perf.markCustom();
                rebuildSettings();
            });
        }

        private String angleLabel() {
            Integer v = Perf.mgInt("enableANGLE");
            if (v == null || v == 0) return "Auto (off when possible)";
            if (v == 1) return "Prefer ANGLE";
            if (v == 2) return "Never";
            return "Always";
        }

        private void showAnglePicker() {
            final String[] labels = {"Auto (off when possible) - MobileGlues default", "Prefer ANGLE when possible",
                    "Never use ANGLE", "Always use ANGLE"};
            Integer cur = Perf.mgInt("enableANGLE");
            List<String> l = new ArrayList<>();
            for (String s : labels) l.add(s);
            showPicker("ANGLE", l, cur == null ? 0 : cur, i -> {
                Perf.putMgInt("enableANGLE", i);
                rebuildSettings();
            });
        }

        private String rendererLabel() {
            try {
                String id = RendererSettings.INSTANCE.getRenderer().getValue();
                for (RendererInterface r : Renderers.INSTANCE.getRenderers()) {
                    if (r.getUniqueIdentifier().equals(id)) return r.getRendererName();
                }
                List<RendererInterface> all = Renderers.INSTANCE.getRenderers();
                if (!all.isEmpty()) return all.get(0).getRendererName();
            } catch (Throwable t) {
                Log.w(TAG, "Could not read renderer", t);
            }
            return "Default";
        }

        private void showRendererPicker() {
            List<RendererInterface> all;
            String current;
            try {
                all = new ArrayList<>(Renderers.INSTANCE.getRenderers());
                current = RendererSettings.INSTANCE.getRenderer().getValue();
            } catch (Throwable t) {
                toast("Renderers aren't loaded yet");
                return;
            }
            // Vendor filter: the Adreno-only (Freedreno) and Mali-only (Panfrost) Mesa drivers are
            // shown only on their own GPU. Upstream's Advanced settings still list every renderer.
            Perf.Gpu gpu = Perf.gpu();
            List<RendererInterface> list = new ArrayList<>();
            for (RendererInterface r : all) {
                if (Perf.rendererFitsVendor(r, gpu)) list.add(r);
            }
            if (list.isEmpty()) {
                toast("No renderers found");
                return;
            }
            List<String> labels = new ArrayList<>();
            List<String> badges = new ArrayList<>();
            int sel = -1;
            for (int i = 0; i < list.size(); i++) {
                RendererInterface r = list.get(i);
                labels.add(r.getRendererName() + Perf.rendererNote(r, gpu));
                badges.add(supportsHintVersion(r) ? MC_HINT_VERSION + "+" : null);
                if (r.getUniqueIdentifier().equals(current)) sel = i;
            }
            showPicker("Renderer", labels, badges, sel, i -> {
                try {
                    RendererSettings.INSTANCE.getRenderer().save(list.get(i).getUniqueIdentifier());
                } catch (Throwable t) {
                    Log.e(TAG, "save renderer failed", t);
                }
                rebuildSettings();
                refreshState();
            });
        }

        private String driverLabel() {
            try {
                String id = RendererSettings.INSTANCE.getVulkanDriver().getValue();
                for (Driver d : DriverPluginManager.INSTANCE.getDriverList()) {
                    if (d.getId().equals(id)) return d.getName();
                }
                List<Driver> all = DriverPluginManager.INSTANCE.getDriverList();
                if (!all.isEmpty()) return all.get(0).getName();
            } catch (Throwable t) {
                Log.w(TAG, "Could not read the Vulkan driver", t);
            }
            return "Default";
        }

        private void showDriverPicker() {
            List<Driver> drivers;
            String current;
            try {
                drivers = new ArrayList<>(DriverPluginManager.INSTANCE.getDriverList());
                current = RendererSettings.INSTANCE.getVulkanDriver().getValue();
            } catch (Throwable t) {
                toast("Drivers aren't loaded yet");
                return;
            }
            if (drivers.isEmpty()) {
                toast("No Vulkan drivers found");
                return;
            }
            List<String> labels = new ArrayList<>();
            List<String> badges = new ArrayList<>();
            int sel = -1;
            for (int i = 0; i < drivers.size(); i++) {
                Driver d = drivers.get(i);
                labels.add(d.getName());
                badges.add(NovaDrivers.TURNIP_ID.equals(d.getId()) ? "NEWER" : null);
                if (d.getId().equals(current)) sel = i;
            }
            showPicker("Vulkan driver", labels, badges, sel, i -> {
                try {
                    RendererSettings.INSTANCE.getVulkanDriver().save(drivers.get(i).getId());
                } catch (Throwable t) {
                    Log.e(TAG, "save vulkanDriver failed", t);
                }
                rebuildSettings();
                refreshState();
            });
        }

        /**
         * Display hint only: true when MC_HINT_VERSION lies inside the renderer's own declared
         * range, compared with upstream's version comparator, the same check upstream's launch
         * flow uses to warn about an unsupported renderer. Engine logic is untouched.
         */
        private boolean supportsHintVersion(RendererInterface r) {
            try {
                String max = r.getMaxMCVersion();
                if (max != null && VersionCompareKt.isBiggerVer(MC_HINT_VERSION, max)) return false;
                String min = r.getMinMCVersion();
                return min == null || !VersionCompareKt.isLowerVer(MC_HINT_VERSION, min);
            } catch (Throwable t) {
                return false;
            }
        }

        private List<Runtime> compatibleRuntimes() {
            List<Runtime> out = new ArrayList<>();
            try {
                for (Runtime r : RuntimesManager.INSTANCE.getRuntimes(false)) {
                    if (r.isCompatible()) out.add(r);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Could not list runtimes", t);
            }
            return out;
        }

        private String javaRuntimeLabel() {
            try {
                String name = GameSettings.INSTANCE.getJavaRuntime().getValue();
                if (name == null || name.isEmpty()) return "Default";
                return name;
            } catch (Throwable t) {
                return "Default";
            }
        }

        private void showJavaPicker() {
            List<Runtime> rts = compatibleRuntimes();
            if (rts.isEmpty()) {
                toast("No Java runtimes installed yet");
                openSettings(NormalNavKey.Settings.JavaManager.INSTANCE);
                return;
            }
            String current = javaRuntimeLabel();
            List<String> labels = new ArrayList<>();
            int sel = -1;
            for (int i = 0; i < rts.size(); i++) {
                Runtime r = rts.get(i);
                labels.add(r.getName() + (r.getJavaVersion() > 0 ? "  (Java " + r.getJavaVersion() + ")" : ""));
                if (r.getName().equals(current)) sel = i;
            }
            showPicker("Java runtime", labels, sel, i -> {
                try {
                    GameSettings.INSTANCE.getJavaRuntime().save(rts.get(i).getName());
                } catch (Throwable t) {
                    Log.e(TAG, "save javaRuntime failed", t);
                }
                rebuildSettings();
            });
        }

        // ------------------------------------------------------------------
        // State from upstream (read-only)
        // ------------------------------------------------------------------
        private void refreshState() {
            if (heroLine1 == null) return;
            Account acc = currentAccount();
            Version v = currentVersion();
            int count = installedVersions().size();

            if (acc != null) {
                accountButtonText.setText(acc.getUsername());
                signInButton.setVisibility(View.GONE);
            } else {
                accountButtonText.setText("Sign in");
                signInButton.setVisibility(View.VISIBLE);
            }

            if (v == null) {
                heroLine1.setText("Pick a version,");
                heroLine2.setText("then jump in.");
                heroBody.setText("Install a Minecraft version to get started. Vanilla, Fabric, Forge, "
                        + "NeoForge and Quilt are all one tap away.");
                playLabel.setText(count > 0 ? "Choose version" : "Install a version");
                versionButtonText.setText(count > 0 ? "Choose" : "None yet");
            } else if (acc == null) {
                heroLine1.setText("Sign in once.");
                heroLine2.setText("Then play anywhere.");
                heroBody.setText("Sign in with the Microsoft account that owns Minecraft: Java Edition, then hit Play.");
                playLabel.setText("Play");
                versionButtonText.setText(v.getVersionName());
            } else {
                heroLine1.setText("Ready when you are.");
                heroLine2.setText("Java, in your pocket.");
                heroBody.setText("Pick a version, add a shader kit, or jump straight into a saved server.");
                playLabel.setText("Play");
                versionButtonText.setText(v.getVersionName());
            }

            StringBuilder st = new StringBuilder();
            st.append(acc != null ? accountKind(acc) + " as " + acc.getUsername() : "Not signed in");
            st.append("  \u00b7  ").append(count).append(count == 1 ? " version" : " versions");
            statusText.setText(st.toString());

            int preset = Perf.currentPreset();
            String mem;
            try {
                mem = _NumbersKt.getOrMin(GameSettings.INSTANCE.getRamAllocation()) + " MB";
            } catch (Throwable t) {
                mem = "-";
            }
            engineLine.setText((preset >= 0 ? Perf.PRESETS[preset] : "Custom") + "  \u00b7  " + resolutionPercent()
                    + "% resolution  \u00b7  " + rendererLabel() + "  \u00b7  " + mem + "   \u2197");

            if (currentPage == PAGE_VERSIONS) refreshVersionList();
            if (currentPage == PAGE_ACCOUNTS) refreshAccountList();
        }

        private int resolutionPercent() {
            try {
                return RendererSettings.INSTANCE.getResolutionRatio().getValue();
            } catch (Throwable t) {
                return 100;
            }
        }

        private Account currentAccount() {
            try {
                return AccountsManager.INSTANCE.getCurrentAccountFlow().getValue();
            } catch (Throwable t) {
                Log.w(TAG, "Could not read current account", t);
                return null;
            }
        }

        private List<Account> allAccounts() {
            try {
                return new ArrayList<>(AccountsManager.INSTANCE.getAccountsFlow().getValue());
            } catch (Throwable t) {
                return new ArrayList<>();
            }
        }

        private String accountKind(Account acc) {
            try {
                if (AccountUtilsKt.isMicrosoftAccount(acc)) return "Microsoft";
                if (AccountUtilsKt.isAuthServerAccount(acc)) return "Auth server";
                if (AccountUtilsKt.isLocalAccount(acc)) return "Local";
            } catch (Throwable ignored) {}
            return "Account";
        }

        private Version currentVersion() {
            try {
                Version v = VersionsManager.INSTANCE.getCurrentVersion().getValue();
                return v != null && v.isValid() ? v : null;
            } catch (Throwable t) {
                Log.w(TAG, "Could not read current version", t);
                return null;
            }
        }

        private List<Version> installedVersions() {
            try {
                return new ArrayList<>(VersionsManager.INSTANCE.getVersions().getValue());
            } catch (Throwable t) {
                return new ArrayList<>();
            }
        }

        private void selectVersion(String name) {
            try {
                VersionsManager.INSTANCE.saveCurrentVersion(name, true);
            } catch (Throwable t) {
                Log.e(TAG, "saveCurrentVersion failed", t);
            }
            handler.postDelayed(() -> {
                refreshState();
                refreshKit();
                refreshFeedSources(false);
            }, 200);
        }

        // ------------------------------------------------------------------
        // Actions: all go through upstream's own events / navigation
        // ------------------------------------------------------------------
        private void play() {
            Version v = currentVersion();
            if (v == null) {
                if (installedVersions().isEmpty()) {
                    openInstaller();
                } else {
                    showVersionPicker();
                }
                return;
            }
            try {
                EventViewModel events = new ViewModelProvider((ViewModelStoreOwner) activity).get(EventViewModel.class);
                // Same event upstream's Play button sends; upstream handles account checks.
                events.sendEvent(new EventViewModel.Event.Launch.Game(v));
            } catch (Throwable t) {
                Log.e(TAG, "Launch event failed", t);
                toast("Couldn't start the game");
            }
        }

        /**
         * Joins a saved server: upstream's own Launch.PlayServer event (the one its server list
         * uses). Upstream adds --quickPlayMultiplayer host:port, or --server/--port on versions
         * without Quick Play, and runs its usual account checks first.
         */
        private void joinServer(NovaFeeds.Server s) {
            Version v = currentVersion();
            if (v == null) {
                showVersionPicker();
                return;
            }
            try {
                EventViewModel events = new ViewModelProvider((ViewModelStoreOwner) activity).get(EventViewModel.class);
                events.sendEvent(new EventViewModel.Event.Launch.PlayServer(v, s.address));
            } catch (Throwable t) {
                Log.e(TAG, "PlayServer event failed", t);
                toast("Couldn't start the game");
            }
        }

        private ScreenBackStackViewModel nav() {
            if (navVm == null) {
                navVm = new ViewModelProvider((ViewModelStoreOwner) activity).get(ScreenBackStackViewModel.class);
            }
            return navVm;
        }

        private void openAccounts() {
            navigate(() -> nav().getMainScreen().navigateTo(
                    new NormalNavKey.AccountManager(FirstLoginMenu.NONE), false));
        }

        /** Upstream's account screen with its Microsoft login menu open (the real login flow). */
        private void openMicrosoftLogin() {
            navigate(() -> nav().getMainScreen().navigateTo(
                    new NormalNavKey.AccountManager(FirstLoginMenu.MICROSOFT), false));
        }

        private void openVersions() {
            navigate(() -> nav().getMainScreen().navigateTo(NormalNavKey.VersionsManager.INSTANCE, false));
        }

        private void openVersionSettings(Version v) {
            navigate(() -> nav().getMainScreen().navigateTo(new NestedNavKey.VersionSettings(v), true));
        }

        private void openInstaller() {
            openDownload(nav().getDownloadGameScreen());
        }

        private void openDownload(TitledNavKey target) {
            navigate(() -> DownloadScreenKt.navigateToDownload(nav(), target));
        }

        /** Upstream settings, optionally opened on one tab. */
        private void openSettings(TitledNavKey tab) {
            navigate(() -> {
                ScreenBackStackViewModel vm = nav();
                if (tab != null) vm.getSettingsScreen().clearWith(tab);
                List<KClass<?>> removes = new ArrayList<>(vm.getClearBeforeNavKeys());
                vm.getMainScreen().removeAndNavigateTo(removes, vm.getSettingsScreen(), false);
            });
        }

        /** Navigate upstream, then reveal it. Nova comes back when upstream returns home. */
        private void navigate(Runnable r) {
            suppressAutoUntil = SystemClock.uptimeMillis() + 900;
            try {
                r.run();
            } catch (Throwable t) {
                Log.e(TAG, "Navigation failed", t);
                toast("Couldn't open that screen");
                return;
            }
            hide();
        }

        private void showVersionPicker() {
            List<Version> versions = installedVersions();
            if (versions.isEmpty()) {
                toast("No versions installed yet");
                openInstaller();
                return;
            }
            Version current = currentVersion();
            List<String> labels = new ArrayList<>();
            int sel = -1;
            for (int i = 0; i < versions.size(); i++) {
                Version v = versions.get(i);
                labels.add(v.getVersionName() + (v.isValid() ? "" : "  (needs repair)"));
                if (current != null && v.getVersionName().equals(current.getVersionName())) sel = i;
            }
            showPicker("Choose version", labels, sel, i -> {
                Version v = versions.get(i);
                if (!v.isValid()) openVersionSettings(v); else selectVersion(v.getVersionName());
            });
        }

        // ------------------------------------------------------------------
        // Dialogs (dark frosted, rounded)
        // ------------------------------------------------------------------
        interface IntPick { void onPick(int index); }

        private void dismissDialog() {
            if (activeDialog != null) {
                try { activeDialog.dismiss(); } catch (Throwable ignored) {}
                activeDialog = null;
            }
        }

        private Dialog newDialog(View content, int widthDp) {
            dismissDialog();
            final Dialog d = new Dialog(activity);
            activeDialog = d;
            d.setOnDismissListener(x -> { if (activeDialog == d) activeDialog = null; });
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);
            d.setContentView(content);
            Window w = d.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                int max = activity.getResources().getDisplayMetrics().widthPixels - dp(32);
                w.setLayout(Math.min(dp(widthDp), Math.max(dp(240), max)), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            return d;
        }

        private void showPicker(String title, List<String> labels, int selected, IntPick onPick) {
            showPicker(title, labels, null, selected, onPick);
        }

        /** badges: optional per-row tag shown at the right (null entries for none). */
        private void showPicker(String title, List<String> labels, List<String> badges, int selected, IntPick onPick) {
            if (disposed || activity.isFinishing()) return;
            LinearLayout box = vCol();
            box.setBackground(rounded(0xF5071B1F, STROKE, 6));
            box.setPadding(dp(18), dp(18), dp(18), dp(14));
            box.addView(displayText(title, 20f, WHITE));
            box.addView(space(0, 12));
            LinearLayout list = vCol();
            final Dialog[] holder = new Dialog[1];
            for (int i = 0; i < labels.size(); i++) {
                final int idx = i;
                boolean sel = i == selected;
                LinearLayout r = hRow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(16), 0, dp(14), 0);
                r.setMinimumHeight(dp(46));
                r.setBackground(pressable(rounded(sel ? WHITE : GLASS, 0, 3), 3));
                TextView tv = bodyText(labels.get(i), T_BODY, sel ? NAVY : TEXT, sel ? 600 : 500);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                r.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String badge = badges != null && i < badges.size() ? badges.get(i) : null;
                if (badge != null) {
                    r.addView(space(8, 0));
                    r.addView(tag(badge, sel ? NAVY : ACCENT));
                    r.addView(space(8, 0));
                }
                if (sel) r.addView(new NovaIcon(activity, NovaIcon.CHECK, NAVY), new LinearLayout.LayoutParams(dp(16), dp(16)));
                onTap(r, x -> {
                    if (holder[0] != null) holder[0].dismiss();
                    onPick.onPick(idx);
                });
                list.addView(r);
                list.addView(space(0, 6));
            }
            ScrollView sv = new ScrollView(activity);
            sv.setVerticalScrollBarEnabled(false);
            sv.addView(list);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.min(dp(52) * labels.size(), dp(250))));
            holder[0] = newDialog(box, 440);
            holder[0].show();
        }

        private void showConfirm(String title, String message, String confirm, Runnable onConfirm) {
            if (disposed || activity.isFinishing()) return;
            LinearLayout box = vCol();
            box.setBackground(rounded(0xF5071B1F, STROKE, 6));
            box.setPadding(dp(20), dp(20), dp(20), dp(16));
            box.addView(displayText(title, 20f, WHITE));
            box.addView(space(0, 10));
            box.addView(bodyText(message, T_BODY, TEXT_2, 400));
            box.addView(space(0, 18));
            LinearLayout foot = hRow();
            foot.setGravity(Gravity.END);
            final Dialog[] holder = new Dialog[1];
            foot.addView(smallButton("Cancel", () -> { if (holder[0] != null) holder[0].dismiss(); }));
            foot.addView(space(8, 0));
            TextView ok = bodyText(confirm, T_LABEL, WHITE, 600);
            ok.setGravity(Gravity.CENTER);
            ok.setPadding(dp(16), 0, dp(16), 0);
            ok.setBackground(pressable(rounded(DANGER, 0, 3), 3));
            ok.setTextColor(0xFF2A0505);
            onTap(ok, v -> { if (holder[0] != null) holder[0].dismiss(); onConfirm.run(); });
            foot.addView(ok, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
            box.addView(foot);
            holder[0] = newDialog(box, 400);
            holder[0].show();
        }

        private void openUrl(String url) {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Throwable t) {
                toast("No browser found");
            }
        }

        private String appVersion() {
            try {
                return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
            } catch (Throwable t) {
                return "?";
            }
        }

        private void toast(String s) {
            Toast.makeText(activity, s, Toast.LENGTH_SHORT).show();
        }

        // ------------------------------------------------------------------
        // Building blocks
        // ------------------------------------------------------------------
        int dp(float v) {
            return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                    activity.getResources().getDisplayMetrics()));
        }

        private FrameLayout.LayoutParams matchParent() {
            return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }

        private LinearLayout hRow() {
            LinearLayout l = new LinearLayout(activity);
            l.setOrientation(LinearLayout.HORIZONTAL);
            return l;
        }

        private LinearLayout vCol() {
            LinearLayout l = new LinearLayout(activity);
            l.setOrientation(LinearLayout.VERTICAL);
            return l;
        }

        private View space(int wDp, int hDp) {
            View v = new View(activity);
            v.setLayoutParams(new LinearLayout.LayoutParams(dp(wDp), dp(hDp)));
            return v;
        }

        private ScrollView scroller() {
            ScrollView s = new ScrollView(activity);
            s.setVerticalScrollBarEnabled(false);
            s.setOverScrollMode(View.OVER_SCROLL_NEVER);
            s.setFillViewport(true);
            s.setClipToPadding(false);
            s.setPadding(0, dp(10), 0, dp(4));
            return s;
        }

        /** Inter body text at a weight (400 / 500 / 600). */
        private TextView bodyText(String s, float sp, int color, int weight) {
            TextView t = new TextView(activity);
            t.setText(s);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            t.setTextColor(color);
            t.setTypeface(body(activity, weight));
            t.setIncludeFontPadding(false);
            t.setLineSpacing(dp(3), 1f);
            return t;
        }

        /** Space Grotesk bold: headlines and titles, sentence case. */
        private TextView displayText(String s, float sp, int color) {
            TextView t = new TextView(activity);
            styleDisplay(t, s, sp);
            t.setTextColor(color);
            return t;
        }

        private void styleDisplay(TextView t, String s, float sp) {
            t.setText(s);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            t.setTypeface(display(activity, 700));
            t.setIncludeFontPadding(false);
            t.setLetterSpacing(-0.015f);
            t.setLineSpacing(0, 1.02f);
        }

        private View pageHeader(String overline, String title, String body, View primary, View secondary) {
            LinearLayout h = vCol();
            h.setPadding(0, dp(2), 0, dp(14));
            h.addView(overline(overline));
            h.addView(space(0, 6));
            LinearLayout row = hRow();
            row.setGravity(Gravity.BOTTOM);
            LinearLayout words = vCol();
            words.addView(displayText(title, T_PAGE, WHITE));
            words.addView(space(0, 8));
            TextView b = bodyText(body, T_LABEL, TEXT_2, 400);
            words.addView(b);
            row.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (primary != null) {
                row.addView(space(14, 0));
                row.addView(primary, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
            }
            if (secondary != null) {
                row.addView(space(8, 0));
                row.addView(secondary, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
            }
            h.addView(row);
            return h;
        }

        /** Small spaced-out label in the accent colour, used above titles and sections. */
        private View overline(String s) {
            TextView t = bodyText(s.toUpperCase(Locale.ROOT), T_OVERLINE, ACCENT, 600);
            t.setLetterSpacing(0.14f);
            return t;
        }

        /** Rectangular button with an up-right arrow (navy on the hero, white elsewhere). */
        private View rectButton(String label, int bg, int fg, Runnable onClick) {
            LinearLayout b = hRow();
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(dp(16), 0, dp(14), 0);
            b.addView(bodyText(label, T_LABEL, fg, 600));
            b.addView(space(10, 0));
            b.addView(new NovaIcon(activity, NovaIcon.ARROW_UR, fg), new LinearLayout.LayoutParams(dp(12), dp(12)));
            int edge = bg == NAVY ? 0x66B4C8FF : 0;
            b.setBackground(pressable(rounded(bg, edge, 3), 3));
            onTap(b, v -> onClick.run());
            return b;
        }

        private View outlineButton(String label, Runnable onClick) {
            LinearLayout b = hRow();
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(dp(16), 0, dp(14), 0);
            b.addView(bodyText(label, T_LABEL, WHITE, 600));
            b.addView(space(10, 0));
            b.addView(new NovaIcon(activity, NovaIcon.ARROW_UR, WHITE), new LinearLayout.LayoutParams(dp(12), dp(12)));
            b.setBackground(pressable(rounded(0x14FFFFFF, 0x80FFFFFF, 3), 3));
            onTap(b, v -> onClick.run());
            return b;
        }

        private View whiteSmallButton(String label, Runnable onClick) {
            TextView b = bodyText(label, 12f, NAVY, 600);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(12), 0, dp(12), 0);
            b.setMinHeight(dp(30));
            b.setBackground(pressable(rounded(WHITE, 0, 3), 3));
            onTap(b, v -> onClick.run());
            b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            return b;
        }

        private View smallButton(String label, Runnable onClick) {
            TextView b = bodyText(label, 12f, TEXT, 600);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(11), 0, dp(11), 0);
            b.setMinHeight(dp(30));
            b.setBackground(pressable(rounded(GLASS, STROKE, 3), 3));
            onTap(b, v -> onClick.run());
            b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            return b;
        }

        private TextView tag(String label, int color) {
            TextView t = bodyText(label, 11f, color, 600);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(10), dp(5), dp(10), dp(5));
            t.setBackground(rounded(Color.TRANSPARENT, color, 3));
            return t;
        }

        private FrameLayout iconButton(int icon, int bg, int fg, int sizeDp, Runnable onClick) {
            FrameLayout f = new FrameLayout(activity);
            f.setBackground(pressable(rounded(bg, 0, 4), 4));
            int is = Math.round(sizeDp * 0.40f);
            f.addView(new NovaIcon(activity, icon, fg), new FrameLayout.LayoutParams(dp(is), dp(is), Gravity.CENTER));
            f.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
            onTap(f, v -> onClick.run());
            return f;
        }

        private FrameLayout iconBadge(int icon, boolean active) {
            FrameLayout badge = new FrameLayout(activity);
            badge.setBackground(rounded(active ? WHITE : GLASS, 0, 4));
            badge.addView(new NovaIcon(activity, icon, active ? NAVY : WHITE),
                    new FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER));
            return badge;
        }

        private LinearLayout listRow(boolean selected) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(12), dp(10), dp(12), dp(10));
            r.setBackground(pressable(rounded(selected ? CARD_HI : CARD, selected ? 0x99B4C8FF : STROKE, 6), 6));
            return r;
        }

        private View emptyCard(String msg) {
            LinearLayout c = vCol();
            c.setPadding(dp(18), dp(18), dp(18), dp(18));
            c.setBackground(frosted());
            c.addView(bodyText(msg, T_BODY, TEXT_2, 400));
            return c;
        }

        private LinearLayout card() {
            LinearLayout c = vCol();
            c.setBackground(frosted());
            c.setPadding(dp(18), dp(4), dp(14), dp(4));
            return c;
        }

        private View sectionLabel(String s) {
            View o = overline(s);
            o.setPadding(0, dp(16), 0, dp(10));
            return o;
        }

        private View divider() {
            View div = new View(activity);
            div.setBackgroundColor(STROKE);
            div.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            return div;
        }

        private LinearLayout labelBlock(String title, String sub) {
            LinearLayout w = vCol();
            w.addView(bodyText(title, T_BODY, TEXT, 600));
            w.addView(space(0, 3));
            w.addView(bodyText(sub, T_CAPTION, TEXT_3, 400));
            return w;
        }

        private View valueRow(String title, String sub, String value, Runnable onClick) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(12), 0, dp(12));
            r.addView(labelBlock(title, sub), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView v = bodyText(value, T_LABEL, ACCENT, 600);
            v.setSingleLine(true);
            v.setMaxWidth(dp(220));
            v.setEllipsize(TextUtils.TruncateAt.END);
            r.addView(space(10, 0));
            r.addView(v);
            r.addView(space(8, 0));
            r.addView(new NovaIcon(activity, NovaIcon.DOWN, TEXT_2), new LinearLayout.LayoutParams(dp(12), dp(12)));
            r.setBackground(pressable(new ColorDrawable(Color.TRANSPARENT), 0));
            onTap(r, x -> onClick.run());
            return r;
        }

        private View linkRow(String title, String sub, Runnable onClick) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(12), 0, dp(12));
            r.addView(labelBlock(title, sub), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            r.addView(new NovaIcon(activity, NovaIcon.ARROW, TEXT_2), new LinearLayout.LayoutParams(dp(14), dp(14)));
            r.setBackground(pressable(new ColorDrawable(Color.TRANSPARENT), 0));
            onTap(r, x -> onClick.run());
            return r;
        }

        interface BoolChange { void onChange(boolean v); }

        private View switchRow(String title, String sub, boolean checked, BoolChange onChange) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(10), 0, dp(10));
            r.addView(labelBlock(title, sub), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Switch sw = new Switch(activity);
            sw.setChecked(checked);
            int[][] states = {{android.R.attr.state_checked}, {}};
            sw.setThumbTintList(new ColorStateList(states, new int[]{WHITE, 0xFFC9D2D0}));
            sw.setTrackTintList(new ColorStateList(states, new int[]{BLUE, 0x40FFFFFF}));
            sw.setOnCheckedChangeListener((b, c) -> onChange.onChange(c));
            // Click after the toggle, so turning "Button sounds" off is silent.
            onTap(sw, v -> {});
            r.addView(sw);
            r.setSoundEffectsEnabled(false);
            r.setOnClickListener(v -> sw.performClick());
            return r;
        }

        interface ProgressLabel { String label(int progress); }
        interface ProgressCommit { void commit(int progress); }

        private View sliderRow(String title, String sub, int max, int progress,
                               ProgressLabel label, ProgressCommit commit) {
            LinearLayout c = vCol();
            c.setPadding(0, dp(12), 0, dp(10));
            LinearLayout top = hRow();
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(labelBlock(title, sub), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView value = displayText(label.label(progress), 18f, ACCENT);
            top.addView(value);
            c.addView(top);
            SeekBar sb = new SeekBar(activity);
            sb.setMax(Math.max(1, max));
            sb.setProgress(progress);
            sb.setProgressTintList(ColorStateList.valueOf(WHITE));
            sb.setProgressBackgroundTintList(ColorStateList.valueOf(0x40FFFFFF));
            GradientDrawable thumb = new GradientDrawable();
            thumb.setShape(GradientDrawable.OVAL);
            thumb.setColor(WHITE);
            thumb.setStroke(dp(4), NAVY);
            thumb.setSize(dp(22), dp(22));
            sb.setThumb(thumb);
            sb.setSplitTrack(false);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    value.setText(label.label(p));
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {
                    commit.commit(s.getProgress());
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
            lp.topMargin = dp(6);
            c.addView(sb, lp);
            return c;
        }

        /** Rounded fill with an optional 1dp stroke (stroke 0 = none); radius 999 = pill. */
        GradientDrawable rounded(int color, int stroke, int radiusDp) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.RECTANGLE);
            g.setColor(color);
            g.setCornerRadius(radiusDp >= 999 ? 9999f : dp(radiusDp));
            if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
            return g;
        }

        /** Translucent dark teal card with a faint light edge: static, no live blur. */
        private Drawable frosted() {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xC2071C20, 0xA6051316});
            g.setCornerRadius(dp(6));
            g.setStroke(Math.max(1, dp(1)), STROKE);
            return g;
        }

        /** Ripple clipped to the same rounded shape. */
        private Drawable pressable(Drawable content, int radiusDp) {
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(Color.WHITE);
            mask.setCornerRadius(radiusDp >= 999 ? 9999f : dp(radiusDp));
            return new RippleDrawable(ColorStateList.valueOf(0x2E7F7F7F), content, mask);
        }
    }


    // ==================================================================
    // Button click sound (process-wide)
    // ==================================================================
    /**
     * Plays a short click on Nova button and tab presses.
     *
     * Nothing from Mojang ships in the APK. Nova first looks for the click in the
     * game assets the user already downloaded through the launcher: the newest
     * assets/indexes/*.json under the current game directory maps a sound name to a
     * hashed file in assets/objects/xx/hash, which is checked against its SHA-1
     * before use. If none is there, Nova plays its own original click, which
     * patches/sounds/make_click.py synthesises (bundled as assets/nova_sounds/).
     */
    static final class Sfx {
        static final String KEY_ENABLED = "button_sounds";
        static final String FALLBACK_ASSET = "nova_sounds/nova_click.ogg";
        /** Sound names in the asset index, best first. ui.button.click plays random/click_stereo. */
        private static final String[] GAME_CLICK_KEYS = {
                "minecraft/sounds/random/click_stereo.ogg",
                "minecraft/sounds/random/click.ogg",
                "sounds/random/click.ogg",   // legacy / pre-1.6 indexes
        };

        private static Context app;
        private static SharedPreferences prefs;
        private static SoundPool pool;
        private static int soundId = 0;
        private static boolean ready = false;
        private static boolean fromGame = false;
        private static long lastScan = 0L;
        private static boolean scanning = false;
        private static final Handler main = new Handler(Looper.getMainLooper());

        static void init(Context c) {
            if (app != null) return;
            app = c.getApplicationContext();
            prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            pool = new SoundPool.Builder()
                    .setMaxStreams(3)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .build();
            pool.setOnLoadCompleteListener((p, id, status) -> {
                if (status == 0 && id == soundId) ready = true;
            });
            refresh();
        }

        static boolean enabled() {
            return prefs == null || prefs.getBoolean(KEY_ENABLED, true);
        }

        static void setEnabled(boolean on) {
            if (prefs != null) prefs.edit().putBoolean(KEY_ENABLED, on).apply();
        }

        static boolean usingGameSound() { return fromGame; }

        static void click() {
            if (pool == null || !ready || !enabled()) return;
            try {
                pool.play(soundId, 0.55f, 0.55f, 1, 0, 1f);
            } catch (Throwable ignored) {}
        }

        /**
         * Looks for the game's click again (at most once a minute) while Nova is still on its
         * own sound, e.g. after the user's first game download finished.
         */
        static void refresh() {
            if (app == null || fromGame || scanning) return;
            long now = SystemClock.uptimeMillis();
            if (lastScan != 0L && now - lastScan < 60_000L) return;
            lastScan = now;
            scanning = true;
            Thread th = new Thread(() -> {
                File found = null;
                try {
                    found = findGameClick();
                } catch (Throwable t) {
                    Log.w(TAG, "Click sound: could not read game assets", t);
                }
                final File f = found;
                main.post(() -> {
                    scanning = false;
                    load(f);
                });
            }, "NovaClickScan");
            th.setDaemon(true);
            th.start();
        }

        private static void load(File gameFile) {
            if (pool == null) return;
            if (gameFile == null && soundId != 0) return; // already on the fallback
            int old = soundId;
            int id = 0;
            try {
                if (gameFile != null) {
                    id = pool.load(gameFile.getAbsolutePath(), 1);
                    fromGame = id != 0;
                }
                if (id == 0) {
                    try (AssetFileDescriptor fd = app.getAssets().openFd(FALLBACK_ASSET)) {
                        id = pool.load(fd, 1);
                    }
                    fromGame = false;
                }
            } catch (Throwable t) {
                Log.w(TAG, "Click sound unavailable", t);
            }
            if (id == 0) return;
            ready = false;
            soundId = id;
            if (old != 0 && old != id) pool.unload(old);
        }

        /** Newest asset index first; returns the verified hashed object of the click, or null. */
        private static File findGameClick() throws Exception {
            String home = GamePathHomeKt.getGameHome();
            if (home == null || home.isEmpty()) return null;
            File assets = new File(home, "assets");
            File[] indexes = new File(assets, "indexes").listFiles(
                    (d, n) -> n.endsWith(".json"));
            if (indexes == null || indexes.length == 0) return null;
            java.util.Arrays.sort(indexes, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File index : indexes) {
                if (index.length() > 16L * 1024 * 1024) continue;
                JSONObject objects;
                try {
                    objects = new JSONObject(readText(index)).optJSONObject("objects");
                } catch (Throwable t) {
                    continue;
                }
                if (objects == null) continue;
                for (String key : GAME_CLICK_KEYS) {
                    JSONObject o = objects.optJSONObject(key);
                    if (o == null) continue;
                    String hash = o.optString("hash", "");
                    if (!hash.matches("[0-9a-f]{40}")) continue;
                    File f = new File(assets, "objects" + File.separator + hash.substring(0, 2)
                            + File.separator + hash);
                    if (f.isFile() && f.length() > 0 && f.length() < 1024 * 1024 && hash.equals(sha1(f))) {
                        Log.i(TAG, "Click sound: using the game's " + key + " from " + index.getName());
                        return f;
                    }
                }
            }
            return null;
        }

        private static String readText(File f) throws Exception {
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream((int) f.length());
                byte[] buf = new byte[16384];
                int r;
                while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
                return new String(bo.toByteArray(), StandardCharsets.UTF_8);
            }
        }

        private static String sha1(File f) throws Exception {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        }
    }

    /** Click listener that plays the Nova click first. Every Nova button and tab goes through this. */
    static void onTap(View v, View.OnClickListener l) {
        v.setSoundEffectsEnabled(false); // no second, system click on top of ours
        v.setOnClickListener(x -> {
            Sfx.click();
            l.onClick(x);
        });
    }


    // ==================================================================
    // GPU detection + performance presets (process-wide, main thread except detection)
    // ==================================================================
    /**
     * Detects the GPU once per system build (GL_RENDERER from a throwaway 1x1 EGL pbuffer
     * context on a background thread; Build.SOC_MANUFACTURER / HARDWARE as fallback) and
     * maps it to a vendor and a rough tier. Presets only write upstream's own resolution
     * scale (and, for Shaders, the RAM allocation). Everything else (GC flags, sustained
     * performance mode, refresh rate, MobileGlues' shader cache, the Vulkan driver) stays at
     * upstream's defaults; values that build #18 changed are put back once (see migrateV2).
     */
    static final class Perf {
        static final int VENDOR_UNKNOWN = 0, VENDOR_ADRENO = 1, VENDOR_MALI = 2, VENDOR_OTHER = 3;
        static final int TIER_LOW = 0, TIER_MID = 1, TIER_HIGH = 2;
        static final int BATTERY = 0, BALANCED = 1, SHADERS = 2;
        static final String[] PRESETS = {"Battery", "Balanced", "Shaders"};
        static final String TURNIP_SOURCE_URL = "https://github.com/whitebelyash/mesa-unified/tree/turnip/26.2";

        private static final String KEY_RENDERER = "gpu_renderer";
        private static final String KEY_VENDOR = "gpu_vendor";      // read by NovaDrivers.kt too
        private static final String KEY_FP = "gpu_fingerprint";
        private static final String KEY_PRESET = "perf_preset";     // -1 = custom
        private static final String KEY_DEFAULTS = "perf_first_run_defaults_v1";
        private static final String KEY_MIGRATED = "perf_upstream_defaults_v2";
        private static final String KEY_NOVA_JVM = "perf_nova_jvm_args";   // written by build #18

        // Resolution % by [preset][tier]. Balanced is upstream's defaults plus about 80%.
        private static final int[][] RES = {{50, 60, 65}, {70, 80, 80}, {60, 70, 75}};
        /** Upstream's MobileGlues default shader cache (MobileGluesRenderer: maxGlslCacheSize = 32). */
        private static final int UPSTREAM_GLSL_CACHE = 32;
        /** Values build #18's presets wrote, so they can be told apart from the user's own. */
        private static final int[] OLD_GLSL_CACHE = {64, 128, 256};

        static final class Gpu {
            final int vendor;
            final String renderer;
            final int tier;
            final long ramMb;

            Gpu(int vendor, String renderer, int tier, long ramMb) {
                this.vendor = vendor; this.renderer = renderer; this.tier = tier; this.ramMb = ramMb;
            }

            String shortName() {
                if (renderer != null && !renderer.isEmpty()) {
                    return renderer.replace("(TM)", "").replace("  ", " ").trim();
                }
                return vendor == VENDOR_ADRENO ? "Adreno" : vendor == VENDOR_MALI ? "Mali" : "GPU";
            }

            String describe() {
                String t = tier == TIER_HIGH ? "high tier" : tier == TIER_MID ? "mid tier" : "entry tier";
                return shortName() + "  \u00b7  " + t + "  \u00b7  " + Math.round(ramMb / 1024.0) + " GB RAM";
            }

            String adviceLine() {
                if (vendor == VENDOR_ADRENO) {
                    return "Snapdragon / Adreno: MobileGlues by default (the renderer that runs 26.3). "
                            + "The bundled Turnip 26.2.3 is optional, for Kopper Zink.";
                }
                if (vendor == VENDOR_MALI) {
                    return "MediaTek / Mali: MobileGlues by default. Turnip is Adreno-only, so it isn't offered here.";
                }
                return "MobileGlues by default.";
            }
        }

        private static Context app;
        private static SharedPreferences prefs;
        private static Gpu gpu;
        private static boolean detecting = false;
        private static final List<Runnable> listeners = new ArrayList<>();
        private static final Handler main = new Handler(Looper.getMainLooper());

        static void init(Context c) {
            if (app != null) return;
            app = c.getApplicationContext();
            prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String renderer = prefs.getString(KEY_RENDERER, null);
            boolean fresh = renderer != null && Build.FINGERPRINT.equals(prefs.getString(KEY_FP, null));
            gpu = classify(fresh ? renderer : "", app);
            // Settings are ready once MainActivity.onCreate has finished.
            main.post(Perf::migrateV2);
            if (fresh) {
                main.post(Perf::applyFirstRunDefaults);
            } else {
                detect();
            }
        }

        static void addListener(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }
        static void removeListener(Runnable r) { listeners.remove(r); }

        private static void notifyListeners() {
            for (Runnable r : new ArrayList<>(listeners)) {
                try { r.run(); } catch (Throwable t) { Log.w(TAG, "perf listener", t); }
            }
        }

        static Gpu gpu() {
            return gpu != null ? gpu : new Gpu(VENDOR_UNKNOWN, "", TIER_MID, 4096);
        }

        private static void detect() {
            if (detecting) return;
            detecting = true;
            Thread th = new Thread(() -> {
                String r = "";
                try {
                    r = probeGlRenderer();
                } catch (Throwable t) {
                    Log.w(TAG, "GPU probe failed; using SoC info", t);
                }
                final String renderer = r == null ? "" : r;
                main.post(() -> {
                    detecting = false;
                    gpu = classify(renderer, app);
                    prefs.edit()
                            .putString(KEY_RENDERER, renderer)
                            .putString(KEY_FP, Build.FINGERPRINT)
                            .putString(KEY_VENDOR, gpu.vendor == VENDOR_ADRENO ? "adreno"
                                    : gpu.vendor == VENDOR_MALI ? "mali" : "other")
                            .apply();
                    Log.i(TAG, "GPU: '" + renderer + "' -> " + gpu.describe());
                    applyFirstRunDefaults();
                    notifyListeners();
                });
            }, "NovaGpuProbe");
            th.setDaemon(true);
            th.start();
        }

        /** GL_RENDERER from a 1x1 pbuffer context, then everything is released again. */
        private static String probeGlRenderer() {
            EGLDisplay d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (d == EGL14.EGL_NO_DISPLAY) return "";
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(d, ver, 0, ver, 1)) return "";
            EGLContext ctx = EGL14.EGL_NO_CONTEXT;
            EGLSurface surf = EGL14.EGL_NO_SURFACE;
            try {
                int[] attrs = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE};
                EGLConfig[] cfg = new EGLConfig[1];
                int[] n = new int[1];
                if (!EGL14.eglChooseConfig(d, attrs, 0, cfg, 0, 1, n, 0) || n[0] < 1 || cfg[0] == null) return "";
                ctx = EGL14.eglCreateContext(d, cfg[0], EGL14.EGL_NO_CONTEXT,
                        new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
                if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) return "";
                surf = EGL14.eglCreatePbufferSurface(d, cfg[0],
                        new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
                if (surf == null || surf == EGL14.EGL_NO_SURFACE) return "";
                if (!EGL14.eglMakeCurrent(d, surf, surf, ctx)) return "";
                String r = GLES20.glGetString(GLES20.GL_RENDERER);
                return r != null ? r.trim() : "";
            } finally {
                EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (surf != null && surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(d, surf);
                if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(d, ctx);
                EGL14.eglReleaseThread();
                // The default display stays initialised: the UI toolkit shares it.
            }
        }

        static Gpu classify(String renderer, Context c) {
            String r = renderer == null ? "" : renderer;
            String lr = r.toLowerCase(Locale.ROOT);
            String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MANUFACTURER.toLowerCase(Locale.ROOT) : "";
            String hw = Build.HARDWARE.toLowerCase(Locale.ROOT);
            int vendor;
            if (lr.contains("adreno")) vendor = VENDOR_ADRENO;
            else if (lr.contains("mali") || lr.contains("immortalis")) vendor = VENDOR_MALI;
            else if (!lr.isEmpty()) vendor = VENDOR_OTHER;
            else if (soc.contains("qti") || soc.contains("qualcomm") || hw.startsWith("qcom")) vendor = VENDOR_ADRENO;
            else if (soc.contains("mediatek") || hw.startsWith("mt")) vendor = VENDOR_MALI; // most Dimensity/Helio are Mali
            else vendor = VENDOR_UNKNOWN;

            long ramMb = 4096;
            try {
                ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                ramMb = mi.totalMem / (1024L * 1024L);
            } catch (Throwable ignored) {}

            int tier = TIER_MID;
            int num = firstNumber(lr);
            if (vendor == VENDOR_ADRENO && num >= 100 && num < 1000) {
                // Adreno x-y-z: the first digit is the generation, the second the class inside
                // it (810 = Snapdragon 7-series, 830 = 8 Elite). Comparing the whole number would
                // put an 810 above a 740.
                int gen = num / 100, cls = (num / 10) % 10;
                if (gen >= 8) tier = cls >= 2 ? TIER_HIGH : TIER_MID;
                else if (gen == 7) tier = cls >= 3 ? TIER_HIGH : TIER_MID;
                else if (gen == 6) tier = cls >= 5 ? TIER_MID : TIER_LOW;
                else tier = TIER_LOW;
            } else if (vendor == VENDOR_MALI) {
                if (lr.contains("immortalis") || num >= 710) tier = TIER_HIGH;
                else if (num >= 610 || (num >= 68 && num < 100)) tier = TIER_MID;   // G610/G615/G710, G68/G76-G78
                else if (num > 0) tier = TIER_LOW;                                   // G57, G52, G51, G31...
            }
            if (ramMb < 4600) tier = Math.min(tier, TIER_LOW);
            else if (ramMb < 6600) tier = Math.min(tier, TIER_MID);
            return new Gpu(vendor, r, tier, ramMb);
        }

        private static int firstNumber(String s) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{2,4})").matcher(s);
            return m.find() ? Integer.parseInt(m.group(1)) : -1;
        }

        static int currentPreset() {
            return prefs == null ? -1 : prefs.getInt(KEY_PRESET, -1);
        }

        static void markCustom() {
            if (prefs != null) prefs.edit().putInt(KEY_PRESET, -1).apply();
        }

        static String tagline(int preset) {
            switch (preset) {
                case BATTERY: return "cooler, longer play";
                case SHADERS: return "lower resolution + more RAM for shader packs";
                default: return "upstream defaults at 80% resolution";
            }
        }

        /** RAM for a preset from total device RAM, capped by upstream's own maximum. */
        static int ramFor(Context c, int preset) {
            long total = gpu().ramMb;
            int[] row;
            if (total <= 3200) row = new int[]{768, 1024, 1024};
            else if (total <= 4600) row = new int[]{1024, 1536, 1536};
            else if (total <= 6600) row = new int[]{1536, 2048, 2560};
            else if (total <= 8800) row = new int[]{2048, 3072, 3584};
            else row = new int[]{2560, 3584, 4096};
            int want = row[preset];
            try {
                int max = MemoryUtilsKt.getMaxMemoryForSettings(c);
                int min = _NumbersKt.getMin(GameSettings.INSTANCE.getRamAllocation());
                want = Math.max(min, Math.min(want, max));
            } catch (Throwable ignored) {}
            return want;
        }

        static int resolutionFor(int preset) {
            return RES[preset][gpu().tier];
        }

        static String summary(Context c, int preset) {
            String ram = preset == SHADERS ? ramFor(c, preset) + " MB RAM" : "launcher's default RAM";
            return "Resolution " + resolutionFor(preset) + "%  \u00b7  " + ram
                    + "  \u00b7  everything else at the engine's defaults";
        }

        static void applyPreset(Context c, int preset) {
            if (preset < 0 || preset >= PRESETS.length) return;
            try {
                RendererSettings.INSTANCE.getResolutionRule().save(ResolutionRule.PERCENTAGE);
                RendererSettings.INSTANCE.getResolutionRatio().save(resolutionFor(preset));
            } catch (Throwable t) { Log.w(TAG, "preset: resolution", t); }
            try {
                // Shaders gets more RAM; the other presets go back to upstream's automatic amount.
                if (preset == SHADERS) GameSettings.INSTANCE.getRamAllocation().save(ramFor(c, preset));
                else GameSettings.INSTANCE.getRamAllocation().reset();
            } catch (Throwable t) { Log.w(TAG, "preset: memory", t); }
            prefs.edit().putInt(KEY_PRESET, preset).apply();
            notifyListeners();
        }

        /**
         * Once: puts back the engine values build #18 changed (sustained-performance mode, which
         * caps CPU/GPU clocks; the G1 GC flags; MobileGlues' bigger shader cache; the Vulkan
         * driver switch). A value is only reset when it still holds what Nova wrote.
         */
        static void migrateV2() {
            if (prefs == null || prefs.getBoolean(KEY_MIGRATED, false)) return;
            boolean touched = prefs.getBoolean(KEY_DEFAULTS, false) || prefs.getInt(KEY_PRESET, -1) >= 0;
            try {
                if (touched) {
                    RendererSettings.INSTANCE.getSustainedPerformance().reset();
                    String ours = prefs.getString(KEY_NOVA_JVM, null);
                    String cur = GameSettings.INSTANCE.getJvmArgs().getValue();
                    if (ours != null && cur != null && cur.trim().equals(ours)) GameSettings.INSTANCE.getJvmArgs().reset();
                    Integer cache = mgInt("maxGlslCacheSize");
                    if (cache != null) {
                        for (int v : OLD_GLSL_CACHE) {
                            if (cache == v) { putMgInt("maxGlslCacheSize", UPSTREAM_GLSL_CACHE); break; }
                        }
                    }
                    if (NovaDrivers.TURNIP_ID.equals(RendererSettings.INSTANCE.getVulkanDriver().getValue())) {
                        RendererSettings.INSTANCE.getVulkanDriver().reset();
                    }
                    int p = prefs.getInt(KEY_PRESET, -1);
                    if (p >= 0 && p < PRESETS.length) {
                        RendererSettings.INSTANCE.getResolutionRatio().save(resolutionFor(p));
                        if (p != SHADERS) GameSettings.INSTANCE.getRamAllocation().reset();
                    }
                }
                prefs.edit().putBoolean(KEY_MIGRATED, true).remove(KEY_NOVA_JVM).apply();
                Log.i(TAG, "Engine values from build #18 restored to upstream defaults");
            } catch (Throwable t) {
                Log.w(TAG, "migrateV2 skipped", t);
            }
        }

        static Integer mgInt(String entry) {
            try {
                return NovaTuning.getMobileGluesInt(entry);
            } catch (Throwable t) {
                return null;
            }
        }

        static void putMgInt(String entry, int value) {
            try {
                NovaTuning.putMobileGluesInt(entry, value);
            } catch (Throwable t) {
                Log.w(TAG, "MobileGlues setting " + entry, t);
            }
        }

        /**
         * Once per install: per-vendor defaults, touching only values still at upstream's
         * defaults (an existing user's choices are kept).
         */
        static void applyFirstRunDefaults() {
            if (prefs == null || prefs.getBoolean(KEY_DEFAULTS, false)) return;
            try {
                // Renderer: MobileGlues on every vendor (the renderer that runs 26.3).
                String renderer = RendererSettings.INSTANCE.getRenderer().getValue();
                String mg = NovaTuning.mobileGluesId();
                boolean hasMg = false;
                for (RendererInterface r : Renderers.INSTANCE.getRenderers()) {
                    if (r.getUniqueIdentifier().equals(mg)) { hasMg = true; break; }
                }
                if (!hasMg) return; // renderers not loaded yet; try again next start
                if (renderer == null || renderer.isEmpty()) RendererSettings.INSTANCE.getRenderer().save(mg);

                // The Vulkan driver stays upstream's default. The bundled Turnip 26.2.3 is offered
                // in the driver picker on Adreno; MobileGlues (the default renderer) doesn't use it.

                // Balanced preset (80% resolution), but only where upstream's default is still in place.
                boolean resDefault = RendererSettings.INSTANCE.getResolutionRatio().getValue() == 100
                        && RendererSettings.INSTANCE.getResolutionRule().getValue() == ResolutionRule.PERCENTAGE;
                if (resDefault) RendererSettings.INSTANCE.getResolutionRatio().save(resolutionFor(BALANCED));
                prefs.edit().putBoolean(KEY_DEFAULTS, true).putInt(KEY_PRESET, resDefault ? BALANCED : -1).apply();
                Log.i(TAG, "First-run defaults applied for " + gpu().describe());
                notifyListeners();
            } catch (Throwable t) {
                Log.w(TAG, "First-run defaults skipped", t);
            }
        }

        /** Freedreno (Adreno) and Panfrost (Mali) are Mesa drivers for one GPU family each. */
        static boolean rendererFitsVendor(RendererInterface r, Gpu g) {
            String n = r.getRendererName().toLowerCase(Locale.ROOT);
            if (g.vendor == VENDOR_MALI && n.contains("freedreno")) return false;
            if (g.vendor == VENDOR_ADRENO && n.contains("panfrost")) return false;
            return true;
        }

        static String rendererNote(RendererInterface r, Gpu g) {
            String n = r.getRendererName().toLowerCase(Locale.ROOT);
            if (n.contains("mobileglues")) return "  \u00b7  recommended";
            if (n.contains("zink")) return g.vendor == VENDOR_ADRENO ? "  \u00b7  + Turnip" : "  \u00b7  system Vulkan";
            return "";
        }
    }

    // ==================================================================
    // Shader kit: one-tap Modrinth installs (runtime download, hash-checked)
    // ==================================================================
    /**
     * Installs a few performance / shader projects from Modrinth's public API v2 into the
     * selected version: mods into <gameDir>/mods, shader packs into <gameDir>/shaderpacks.
     * Picks the newest release that matches the version's Minecraft version and mod loader,
     * follows required dependencies (Iris needs Sodium). A dependency that names an exact
     * Modrinth version_id is installed at that version (Iris 1.11.x for 26.3 requires Sodium
     * 0.9.2, not the newest Sodium); another build of that mod already in mods/ is renamed
     * to .disabled rather than deleted. Downloads only from
     * cdn.modrinth.com and checks Modrinth's SHA-512 before the file is moved into place.
     */
    static final class Kit {
        static final class Item {
            final String slug, title, subtitle;
            final boolean shader;
            final String[] filePrefixes;

            Item(String slug, String title, String subtitle, boolean shader, String... filePrefixes) {
                this.slug = slug; this.title = title; this.subtitle = subtitle; this.shader = shader;
                this.filePrefixes = filePrefixes;
            }
        }

        static final class State {
            final boolean installed, busy;
            final String label;

            State(boolean installed, boolean busy, String label) {
                this.installed = installed; this.busy = busy; this.label = label;
            }
        }

        static final Item[] ITEMS = {
                new Item("sodium", "Sodium", "Much faster chunk rendering. Needed by Iris.", false, "sodium-fabric", "sodium-neoforge", "sodium-quilt", "sodium-mc"),
                new Item("iris", "Iris Shaders", "Shader pack support. Installs Sodium too.", false, "iris-fabric", "iris-neoforge", "iris-mc", "iris-"),
                new Item("makeup-ultra-fast-shaders", "MakeUp Ultra Fast", "The lightest good-looking shader pack.", true, "makeup-ultrafast", "makeup"),
                new Item("complementary-reimagined", "Complementary Reimagined", "Pick the Potato profile in its shader settings on phones.", true, "complementaryreimagined"),
                new Item("potato-shaders", "Potato Shaders", "Very light pack for entry-level GPUs.", true, "potato"),
        };

        private static final String API = "https://api.modrinth.com/v2/";
        private static final String CDN_PREFIX = "https://cdn.modrinth.com/";
        private static final long MAX_BYTES = 256L * 1024 * 1024;
        private static Context app;
        private static String userAgent = "sniff-yt/NovaLauncher (github.com/sniff-yt/Windows)";
        private static final java.util.Map<String, String> busy = new java.util.HashMap<>();
        private static final List<Runnable> listeners = new ArrayList<>();
        private static final Handler main = new Handler(Looper.getMainLooper());
        private static final java.util.concurrent.ExecutorService io =
                java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "NovaKit");
                    t.setDaemon(true);
                    return t;
                });

        static void init(Context c) {
            if (app != null) return;
            app = c.getApplicationContext();
            try {
                String v = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
                userAgent = "sniff-yt/NovaLauncher/" + v + " (github.com/sniff-yt/Windows)";
            } catch (Throwable ignored) {}
        }

        static void addListener(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }
        static void removeListener(Runnable r) { listeners.remove(r); }

        static String userAgent() { return userAgent; }

        private static void changed() {
            for (Runnable r : new ArrayList<>(listeners)) {
                try { r.run(); } catch (Throwable t) { Log.w(TAG, "kit listener", t); }
            }
        }

        static String mcVersion(Version v) {
            try { return NovaTuning.minecraftVersion(v); } catch (Throwable t) { return null; }
        }

        static String loader(Version v) {
            try { return NovaTuning.modrinthLoader(v); } catch (Throwable t) { return null; }
        }

        static String loaderLabel(String loader) {
            switch (loader) {
                case "fabric": return "Fabric";
                case "quilt": return "Quilt";
                case "neoforge": return "NeoForge";
                case "forge": return "Forge";
                default: return loader;
            }
        }

        private static String key(Version v, String slug) {
            return v.getVersionName() + "|" + slug;
        }

        static State state(Version v, Item item) {
            String b = busy.get(key(v, item.slug));
            if (b != null) return new State(false, true, b);
            return new State(isInstalled(v, item.slug, item.filePrefixes), false, "Install");
        }

        private static String norm(String s) {
            return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]", "");
        }

        private static boolean isInstalled(Version v, String slug, String[] prefixes) {
            try {
                Item item = find(slug);
                File dir = new File(NovaTuning.gameDir(v), item != null && item.shader ? "shaderpacks" : "mods");
                String[] names = dir.list();
                if (names == null) return false;
                for (String n : names) {
                    if (n.toLowerCase(Locale.ROOT).endsWith(".disabled")) continue;
                    String ln = norm(n);
                    for (String p : prefixes) if (ln.startsWith(norm(p))) return true;
                }
            } catch (Throwable ignored) {}
            return false;
        }

        private static Item find(String slug) {
            for (Item i : ITEMS) if (i.slug.equals(slug)) return i;
            return null;
        }

        static void install(Version v, Item item) {
            final String k = key(v, item.slug);
            if (busy.containsKey(k)) return;
            final String mc = mcVersion(v);
            final String loader = loader(v);
            if (!item.shader && loader == null) {
                Toast.makeText(app, "Install Fabric, Quilt or NeoForge for this version first", Toast.LENGTH_LONG).show();
                return;
            }
            busy.put(k, "Finding\u2026");
            changed();
            io.execute(() -> {
                String error = null;
                List<String> installed = new ArrayList<>();
                try {
                    installProject(v, item.slug, null, item.shader, mc, loader, k, installed, 0);
                } catch (Throwable t) {
                    Log.w(TAG, "Kit install failed: " + item.slug, t);
                    error = t.getMessage() != null ? t.getMessage() : "download failed";
                }
                final String err = error;
                main.post(() -> {
                    busy.remove(k);
                    if (err != null) {
                        Toast.makeText(app, item.title + ": " + err, Toast.LENGTH_LONG).show();
                    } else {
                        String msg = "Installed " + TextUtils.join(", ", installed);
                        if (item.shader && !isInstalled(v, "iris", find("iris").filePrefixes)) {
                            msg += ". Install Iris too to use shader packs.";
                        }
                        Toast.makeText(app, msg, Toast.LENGTH_LONG).show();
                    }
                    changed();
                });
            });
        }

        /** A JSON string field, or "" when it is missing or JSON null (Android's optString gives "null"). */
        private static String str(JSONObject o, String key) {
            return o == null || o.isNull(key) ? "" : o.optString(key, "");
        }

        /**
         * Resolves and downloads one project (and its required dependencies for mods).
         * {@code pinned} is an exact Modrinth version a dependant asked for, or null for the
         * newest release matching {@code mc} / {@code loader}.
         */
        private static void installProject(Version v, String projectOrSlug, JSONObject pinned, boolean shader, String mc,
                                           String loader, String busyKey, List<String> done, int depth) throws Exception {
            if (depth > 3) return;
            JSONObject ver = pinned != null ? pinned : pickVersion(projectOrSlug, shader, mc, loader);
            if (ver == null) {
                throw new java.io.IOException("no build for " + (mc != null ? "Minecraft " + mc : "this version")
                        + (shader ? "" : " / " + loaderLabel(loader)) + " on Modrinth yet");
            }
            if (!shader) {
                JSONArray deps = ver.optJSONArray("dependencies");
                for (int i = 0; deps != null && i < deps.length(); i++) {
                    JSONObject dep = deps.optJSONObject(i);
                    if (dep == null || !"required".equals(dep.optString("dependency_type"))) continue;
                    String pid = str(dep, "project_id");
                    String vid = str(dep, "version_id");
                    JSONObject depVer = vid.isEmpty() ? null : getJson(API + "version/" + enc(vid));
                    if (pid.isEmpty()) pid = str(depVer, "project_id");
                    if (pid.isEmpty()) continue;
                    JSONObject proj = getJson(API + "project/" + enc(pid));
                    String depSlug = str(proj, "slug");
                    if (depSlug.isEmpty()) depSlug = pid;
                    Item known = find(depSlug);
                    if (depVer != null) {
                        // Exact version required (e.g. Iris -> Sodium 0.9.2): skip only if that very file is there.
                        JSONObject pf = primaryFile(depVer);
                        String want = pf != null ? new File(str(pf, "filename")).getName() : "";
                        if (!want.isEmpty() && new File(new File(NovaTuning.gameDir(v), "mods"), want).isFile()) continue;
                    } else if (known != null && isInstalled(v, depSlug, known.filePrefixes)) {
                        continue;
                    }
                    installProject(v, depSlug, depVer, false, mc, loader, busyKey, done, depth + 1);
                }
            }
            JSONObject file = primaryFile(ver);
            if (file == null) throw new java.io.IOException("no downloadable file");
            String url = file.optString("url", "");
            String name = new File(file.optString("filename", "download")).getName();
            String sha512 = file.optJSONObject("hashes") != null ? file.optJSONObject("hashes").optString("sha512", "") : "";
            long size = file.optLong("size", -1);
            if (!url.startsWith(CDN_PREFIX)) throw new java.io.IOException("unexpected download host");
            if (!sha512.matches("[0-9a-f]{128}")) throw new java.io.IOException("missing checksum");
            if (size > MAX_BYTES) throw new java.io.IOException("file too large");
            if (name.isEmpty() || name.startsWith(".")) throw new java.io.IOException("bad file name");
            File dir = new File(NovaTuning.gameDir(v), shader ? "shaderpacks" : "mods");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("can't create " + dir.getName());
            download(url, sha512, new File(dir, name), busyKey);
            if (pinned != null) disableOtherBuilds(dir, name, find(projectOrSlug));
            done.add(ver.optString("name", name));
        }

        /** After a pinned install: other builds of the same mod in mods/ are renamed to .disabled. */
        private static void disableOtherBuilds(File dir, String keep, Item item) {
            if (item == null) return;
            String[] names = dir.list();
            if (names == null) return;
            for (String n : names) {
                if (n.equals(keep) || !n.toLowerCase(Locale.ROOT).endsWith(".jar")) continue;
                String ln = norm(n);
                boolean same = false;
                for (String p : item.filePrefixes) if (ln.startsWith(norm(p))) { same = true; break; }
                if (!same) continue;
                File f = new File(dir, n);
                if (!f.renameTo(new File(dir, n + ".disabled"))) Log.w(TAG, "could not disable " + n);
                else Log.i(TAG, "Kit: disabled " + n + " (replaced by " + keep + ")");
            }
        }

        private static JSONObject pickVersion(String project, boolean shader, String mc, String loader) throws Exception {
            String loaders = shader ? "[\"iris\"]" : "[\"" + loader + "\"]";
            StringBuilder u = new StringBuilder(API).append("project/").append(enc(project)).append("/version?loaders=")
                    .append(enc(loaders));
            if (mc != null) u.append("&game_versions=").append(enc("[\"" + mc + "\"]"));
            JSONArray list = getJsonArray(u.toString());
            if ((list == null || list.length() == 0) && shader && mc != null) {
                // Shader packs often run on newer releases than they list; fall back to the newest.
                list = getJsonArray(API + "project/" + enc(project) + "/version?loaders=" + enc(loaders));
            }
            if (list == null || list.length() == 0) return null;
            for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                if (o != null && "release".equals(o.optString("version_type"))) return o;
            }
            return list.optJSONObject(0);
        }

        private static JSONObject primaryFile(JSONObject ver) {
            JSONArray files = ver.optJSONArray("files");
            if (files == null || files.length() == 0) return null;
            for (int i = 0; i < files.length(); i++) {
                JSONObject f = files.optJSONObject(i);
                if (f != null && f.optBoolean("primary")) return f;
            }
            return files.optJSONObject(0);
        }

        private static void download(String url, String sha512, File target, String busyKey) throws Exception {
            File part = new File(target.getParentFile(), "." + target.getName() + ".nova-part");
            java.net.HttpURLConnection c = open(url);
            try {
                int code = c.getResponseCode();
                if (code != 200) throw new java.io.IOException("HTTP " + code);
                long total = c.getContentLengthLong();
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-512");
                long got = 0;
                int lastPct = -1;
                try (java.io.InputStream in = c.getInputStream();
                     java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        got += r;
                        if (got > MAX_BYTES) throw new java.io.IOException("file too large");
                        md.update(buf, 0, r);
                        out.write(buf, 0, r);
                        int pct = total > 0 ? (int) (got * 100 / total) : -1;
                        if (pct >= 0 && pct / 10 != lastPct / 10) {
                            lastPct = pct;
                            final String label = "Downloading " + pct + "%";
                            main.post(() -> {
                                if (busy.containsKey(busyKey)) {
                                    busy.put(busyKey, label);
                                    changed();
                                }
                            });
                        }
                    }
                    out.getFD().sync();
                }
                StringBuilder hex = new StringBuilder();
                for (byte b : md.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
                if (!hex.toString().equals(sha512)) throw new java.io.IOException("checksum mismatch");
                if (target.exists() && !target.delete()) throw new java.io.IOException("can't replace " + target.getName());
                if (!part.renameTo(target)) throw new java.io.IOException("can't save " + target.getName());
            } finally {
                c.disconnect();
                if (part.exists()) part.delete();
            }
        }

        private static java.net.HttpURLConnection open(String url) throws Exception {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) java.net.URI.create(url).toURL().openConnection();
            c.setConnectTimeout(12_000);
            c.setReadTimeout(20_000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", userAgent);
            c.setRequestProperty("Accept", "application/json");
            return c;
        }

        private static String getText(String url) throws Exception {
            java.net.HttpURLConnection c = open(url);
            try {
                int code = c.getResponseCode();
                if (code == 404) return null;
                if (code != 200) throw new java.io.IOException("Modrinth HTTP " + code);
                try (java.io.InputStream in = c.getInputStream()) {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        bo.write(buf, 0, r);
                        if (bo.size() > 8 * 1024 * 1024) throw new java.io.IOException("response too large");
                    }
                    return new String(bo.toByteArray(), StandardCharsets.UTF_8);
                }
            } finally {
                c.disconnect();
            }
        }

        private static JSONObject getJson(String url) throws Exception {
            String s = getText(url);
            if (s == null) throw new java.io.IOException("not found on Modrinth");
            return new JSONObject(s);
        }

        private static JSONArray getJsonArray(String url) throws Exception {
            String s = getText(url);
            return s == null ? null : new JSONArray(s);
        }

        private static String enc(String s) throws java.io.UnsupportedEncodingException {
            return java.net.URLEncoder.encode(s, "UTF-8");
        }
    }

    // ==================================================================
    // Nova Phone control layout (added once; never changes the user's own layouts)
    // ==================================================================
    static final class ControlsSetup {
        static final String ASSET = "nova_controls/nova_phone.json";
        static final String FILE_NAME = "nova-phone.json";
        static final String MARKER_NAME = "\"Nova Phone\"";
        private static final String KEY_DONE = "controls_nova_phone_added_v1";
        private static final String KEY_UPGRADED = "controls_nova_phone_v2_upgrade";
        /** The exact Nova Phone file build #18 shipped (layout v1): SHA-256 and size. */
        private static final String BUILD18_SHA256 = "33988fb7f8406355331999aa1d85d85921ef719d137e53cab9732490f1ed71e8";
        private static final long BUILD18_SIZE = 26247L;
        private static volatile boolean running = false;

        /**
         * Existing installs: copies the layout into upstream's layout folder once, unselected.
         * Fresh installs get it from upstream's own first-run unpack (default_layout.json is
         * the Nova Phone layout in this build), so nothing is added twice. Also, once: a layout
         * file that is still byte-for-byte build #18's Nova Phone is replaced by the new
         * version; any file the user edited (or any other layout) is left alone.
         */
        static void addNovaLayoutOnce(Context app) {
            SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            final boolean added = p.getBoolean(KEY_DONE, false);
            final boolean upgraded = p.getBoolean(KEY_UPGRADED, false);
            if ((added && upgraded) || running) return;
            running = true;
            Thread th = new Thread(() -> {
                try {
                    if (!upgraded && upgradeBuild18Layouts(app) >= 0) p.edit().putBoolean(KEY_UPGRADED, true).apply();
                    if (!added && addIfMissing(app) >= 0) p.edit().putBoolean(KEY_DONE, true).apply();
                } finally {
                    running = false;
                }
            }, "NovaControls");
            th.setDaemon(true);
            th.start();
        }

        /** From Settings: make sure the layout is in the list (no-op when it already is). */
        static void addNovaLayoutNow(Context app) {
            Thread th = new Thread(() -> addIfMissing(app), "NovaControls");
            th.setDaemon(true);
            th.start();
        }

        /** -1: folder not ready (try later), otherwise the number of files replaced. */
        private static int upgradeBuild18Layouts(Context app) {
            try {
                File dir = NovaTuning.controlLayoutsDir();
                if (dir == null || !dir.isDirectory()) return -1;
                File[] files = dir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".json"));
                if (files == null) return -1;
                byte[] fresh = null;
                int replaced = 0;
                for (File f : files) {
                    if (f.length() != BUILD18_SIZE || !BUILD18_SHA256.equals(sha256(f))) continue;
                    if (fresh == null) {
                        try (java.io.InputStream in = app.getAssets().open(ASSET)) {
                            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                            byte[] buf = new byte[16384];
                            int r;
                            while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
                            fresh = bo.toByteArray();
                        }
                    }
                    File tmp = new File(dir, "." + f.getName() + ".nova-tmp");
                    try (java.io.FileOutputStream os = new java.io.FileOutputStream(tmp)) {
                        os.write(fresh);
                        os.getFD().sync();
                    }
                    if (tmp.renameTo(f)) {
                        replaced++;
                        Log.i(TAG, "Updated the unedited Nova Phone layout " + f.getName() + " to v2");
                    } else {
                        tmp.delete();
                    }
                }
                if (replaced > 0) NovaTuning.refreshControlLayouts();
                return replaced;
            } catch (Throwable t) {
                Log.w(TAG, "Could not update the Nova Phone layout", t);
                return -1;
            }
        }

        private static String sha256(File f) {
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[16384];
                int r;
                while ((r = in.read(buf)) > 0) md.update(buf, 0, r);
                StringBuilder hex = new StringBuilder();
                for (byte b : md.digest()) hex.append(String.format(Locale.ROOT, "%02x", b));
                return hex.toString();
            } catch (Throwable t) {
                return null;
            }
        }

        /** -1: folder not ready (try later), 0: already present, 1: added. */
        private static int addIfMissing(Context app) {
            try {
                File dir = NovaTuning.controlLayoutsDir();
                if (dir == null || !dir.isDirectory()) return -1;
                File[] files = dir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".json"));
                if (files == null || files.length == 0) return -1; // upstream unpacks its default (ours) first
                for (File f : files) {
                    if (f.length() > 2 * 1024 * 1024) continue;
                    String head;
                    try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                        byte[] buf = new byte[(int) Math.min(f.length(), 4096)];
                        int n = in.read(buf);
                        head = n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8) : "";
                    }
                    if (head.contains(MARKER_NAME)) return 0;
                }
                File out = new File(dir, FILE_NAME);
                if (out.exists()) return 0;
                File tmp = new File(dir, "." + FILE_NAME + ".tmp");
                try (java.io.InputStream in = app.getAssets().open(ASSET);
                     java.io.FileOutputStream os = new java.io.FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    int r;
                    while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                }
                if (!tmp.renameTo(out)) {
                    tmp.delete();
                    return -1;
                }
                NovaTuning.refreshControlLayouts();
                Log.i(TAG, "Added the Nova Phone control layout to " + dir);
                return 1;
            } catch (Throwable t) {
                Log.w(TAG, "Could not add the Nova Phone layout", t);
                return -1;
            }
        }

        private static final String KEY_TAP = "controls_tap_to_click_v1";

        /**
         * Once per install: menus use upstream's "click" mouse mode, so a tap in an inventory,
         * chest or chat moves the cursor there and clicks, and a press-and-drag drags items.
         * Upstream's default is "slide" (a touchpad: a tap clicks wherever the cursor already
         * is), which is why taps on slots seemed to do nothing. Only switched while it is still
         * upstream's default; the Settings switch changes it either way.
         */
        static void applyTapToClickOnce(Context app) {
            SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (p.getBoolean(KEY_TAP, false)) return;
            try {
                if (ControlSettings.INSTANCE.getMouseControlMode().getValue() == MouseControlMode.SLIDE) {
                    ControlSettings.INSTANCE.getMouseControlMode().save(MouseControlMode.CLICK);
                }
                p.edit().putBoolean(KEY_TAP, true).apply();
            } catch (Throwable t) {
                Log.w(TAG, "tap-to-click setup skipped", t);
            }
        }

        static boolean tapToClick() {
            try {
                return ControlSettings.INSTANCE.getMouseControlMode().getValue() == MouseControlMode.CLICK;
            } catch (Throwable t) {
                return false;
            }
        }

        static void setTapToClick(boolean on) {
            try {
                ControlSettings.INSTANCE.getMouseControlMode().save(on ? MouseControlMode.CLICK : MouseControlMode.SLIDE);
            } catch (Throwable t) {
                Log.w(TAG, "mouse mode", t);
            }
        }

        static String statusLine(Context c) {
            return "Analog stick, thumb-reach jump, sneak and inventory, controls kept below the status bar; buttons hide in menus. "
                    + "Select it in Controls; your own layouts are never changed.";
        }
    }

    // ==================================================================
    // Custom-drawn views (all static: decoded once, drawn as plain bitmaps and shapes)
    // ==================================================================

    /**
     * The launcher background: original grainy dark-teal art (assets/nova_art/nova_bg.webp),
     * decoded once off the main thread at a sample size that fits the screen, drawn
     * center-cropped, with a dark wash on the inner pages. No live blur, no animation.
     * Reports size changes so the layout can switch between compact and wide.
     */
    private static final class Backdrop extends FrameLayout {
        interface SizeListener { void onSize(int w, int h); }

        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Paint fill = new Paint();
        private final Rect src = new Rect();
        private final RectF dst = new RectF();
        private final SizeListener listener;
        private volatile Bitmap art;
        private boolean dimmed = false;
        private boolean loading = false;
        private Shader shade;
        private int shadeW = -1;

        Backdrop(Context c, SizeListener l) {
            super(c);
            listener = l;
            setWillNotDraw(false);
        }

        void setDimmed(boolean d) {
            if (dimmed != d) {
                dimmed = d;
                invalidate();
            }
        }

        void releaseArt() {
            art = null;
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w != ow || h != oh) post(() -> listener.onSize(w, h));
            if (w > 0 && h > 0 && art == null) loadArt(w, h);
        }

        private void loadArt(int w, int h) {
            if (loading) return;
            loading = true;
            final Context app = getContext().getApplicationContext();
            Thread th = new Thread(() -> {
                Bitmap b = null;
                try {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    try (java.io.InputStream in = app.getAssets().open(BG_ASSET)) {
                        BitmapFactory.decodeStream(in, null, o);
                    }
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2;
                    BitmapFactory.Options o2 = new BitmapFactory.Options();
                    o2.inSampleSize = sample;
                    try (java.io.InputStream in = app.getAssets().open(BG_ASSET)) {
                        b = BitmapFactory.decodeStream(in, null, o2);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Background art unavailable", t);
                }
                final Bitmap fb = b;
                post(() -> {
                    loading = false;
                    art = fb;
                    invalidate();
                });
            }, "NovaArt");
            th.setDaemon(true);
            th.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            Bitmap b = art;
            if (b == null) {
                c.drawColor(0xFF06171A);
            } else {
                float scale = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
                float sw = w / scale, sh = h / scale;
                int sx = Math.round((b.getWidth() - sw) / 2f), sy = Math.round((b.getHeight() - sh) / 2f);
                src.set(sx, sy, sx + Math.round(sw), sy + Math.round(sh));
                dst.set(0, 0, w, h);
                c.drawBitmap(b, src, dst, paint);
            }
            if (dimmed) {
                c.drawColor(0xB3041013);
            } else {
                // Keep the headline side dark enough for white type (left 55%).
                if (shadeW != w) {
                    shadeW = w;
                    shade = new LinearGradient(0, 0, w, 0, new int[]{0x99041013, 0x4D041013, 0x00041013},
                            new float[]{0f, 0.45f, 0.75f}, Shader.TileMode.CLAMP);
                }
                fill.setShader(shade);
                c.drawRect(0, 0, w, h, fill);
                fill.setShader(null);
            }
        }
    }

    /** The NOVA wordmark (original art, assets/nova_art/nova_wordmark.png), fitted to the view. */
    private static final class Wordmark extends View {
        private static Bitmap shared;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();

        Wordmark(Context c) {
            super(c);
            if (shared == null) {
                try (java.io.InputStream in = c.getAssets().open(WORDMARK_ASSET)) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 2;   // 870 px source; the bar shows it at about 100 dp
                    shared = BitmapFactory.decodeStream(in, null, o);
                } catch (Throwable t) {
                    Log.w(TAG, "Wordmark missing", t);
                }
            }
            setContentDescription("NovaLauncher");
        }

        @Override
        protected void onDraw(Canvas c) {
            Bitmap b = shared;
            if (b == null) return;
            float s = Math.min(getWidth() / (float) b.getWidth(), getHeight() / (float) b.getHeight());
            float dw = b.getWidth() * s, dh = b.getHeight() * s;
            float top = (getHeight() - dh) / 2f;
            dst.set(0, top, dw, top + dh);
            c.drawBitmap(b, null, dst, paint);
        }
    }

    /** A headline line filled with the blue-to-purple accent gradient (shader set once per size). */
    private static final class GradientText extends TextView {
        private int shaderW = -1;

        GradientText(Context c) {
            super(c);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            float tw = getPaint().measureText(getText().toString());
            int w = Math.max(1, Math.round(Math.min(tw, getWidth())));
            if (w != shaderW) {
                shaderW = w;
                getPaint().setShader(new LinearGradient(0, 0, w, 0, BLUE, PURPLE, Shader.TileMode.CLAMP));
                invalidate();
            }
        }

        @Override
        public void setText(CharSequence text, BufferType type) {
            super.setText(text, type);
            shaderW = -1;
            requestLayout();
        }
    }

    /** Active nav tab: a short gradient underline under the label. */
    private static final class UnderlineDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int thickness, inset;
        private int shaderW = -1;

        UnderlineDrawable(int thickness, int inset) {
            this.thickness = thickness;
            this.inset = inset;
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            int w = b.width() - 2 * inset;
            if (w <= 0) return;
            if (w != shaderW) {
                shaderW = w;
                p.setShader(new LinearGradient(b.left + inset, 0, b.right - inset, 0, BLUE, PURPLE, Shader.TileMode.CLAMP));
            }
            float y = b.bottom - thickness - b.height() * 0.12f;
            c.drawRect(b.left + inset, y, b.right - inset, y + thickness, p);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { p.setColorFilter(f); }
        @SuppressWarnings("deprecation") // still abstract on every API level
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** Clean outline icons on a 24-unit grid with round caps, drawn in one colour (original set). */
    static final class NovaIcon extends View {
        static final int HOME = 0, MUSIC = 1, INFO = 2, GRID = 3, USER = 4, CUBE = 5, PUZZLE = 6,
                GEAR = 7, PLAY = 8, PAUSE = 9, NEXT = 10, PREV = 11, CLOSE = 12, ARROW = 13,
                DOWN = 14, CHECK = 15, SPARK = 16, ARROW_UR = 17;

        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF oval = new RectF();
        private int type;

        NovaIcon(Context c, int type, int color) {
            super(c);
            this.type = type;
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        void setColor(int color) { p.setColor(color); invalidate(); }
        void setType(int t) { if (t != type) { type = t; invalidate(); } }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) / 24f;
            c.save();
            c.translate((getWidth() - 24 * s) / 2f, (getHeight() - 24 * s) / 2f);
            c.scale(s, s);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2f);
            path.reset();
            switch (type) {
                case HOME:
                    path.moveTo(3.5f, 11); path.lineTo(12, 4); path.lineTo(20.5f, 11);
                    path.moveTo(6, 9.5f); path.lineTo(6, 20); path.lineTo(18, 20); path.lineTo(18, 9.5f);
                    c.drawPath(path, p);
                    break;
                case MUSIC:
                    path.moveTo(9, 17.5f); path.lineTo(9, 5.5f); path.lineTo(19.5f, 3.5f); path.lineTo(19.5f, 15.5f);
                    c.drawPath(path, p);
                    c.drawCircle(6.5f, 17.5f, 2.5f, p);
                    c.drawCircle(17f, 15.5f, 2.5f, p);
                    break;
                case INFO:
                    c.drawCircle(12, 12, 9, p);
                    c.drawLine(12, 11, 12, 16.5f, p);
                    c.drawPoint(12, 7.8f, p);
                    break;
                case GRID:
                    oval.set(4, 4, 10.5f, 10.5f); c.drawRoundRect(oval, 2, 2, p);
                    oval.set(13.5f, 4, 20, 10.5f); c.drawRoundRect(oval, 2, 2, p);
                    oval.set(4, 13.5f, 10.5f, 20); c.drawRoundRect(oval, 2, 2, p);
                    oval.set(13.5f, 13.5f, 20, 20); c.drawRoundRect(oval, 2, 2, p);
                    break;
                case USER:
                    c.drawCircle(12, 8, 4, p);
                    oval.set(4.5f, 14, 19.5f, 26);
                    c.drawArc(oval, 180, 180, false, p);
                    break;
                case CUBE:
                    path.moveTo(12, 3); path.lineTo(20, 7.5f); path.lineTo(20, 16.5f);
                    path.lineTo(12, 21); path.lineTo(4, 16.5f); path.lineTo(4, 7.5f); path.close();
                    path.moveTo(4, 7.5f); path.lineTo(12, 12); path.lineTo(20, 7.5f);
                    path.moveTo(12, 12); path.lineTo(12, 21);
                    c.drawPath(path, p);
                    break;
                case PUZZLE:
                    path.moveTo(5, 8.5f); path.lineTo(9, 8.5f); path.cubicTo(8, 4.5f, 14, 4.5f, 13, 8.5f);
                    path.lineTo(17, 8.5f); path.lineTo(17, 11.5f); path.cubicTo(21, 10.5f, 21, 16.5f, 17, 15.5f);
                    path.lineTo(17, 19.5f); path.lineTo(5, 19.5f); path.close();
                    c.drawPath(path, p);
                    break;
                case GEAR:
                    c.drawCircle(12, 12, 3.2f, p);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI * i / 4;
                        c.drawLine(12 + (float) Math.cos(a) * 6.2f, 12 + (float) Math.sin(a) * 6.2f,
                                12 + (float) Math.cos(a) * 8.8f, 12 + (float) Math.sin(a) * 8.8f, p);
                    }
                    break;
                case PLAY:
                    p.setStyle(Paint.Style.FILL_AND_STROKE);
                    path.moveTo(8, 5); path.lineTo(19, 12); path.lineTo(8, 19); path.close();
                    c.drawPath(path, p);
                    break;
                case PAUSE:
                    p.setStrokeWidth(3f);
                    c.drawLine(8.5f, 5.5f, 8.5f, 18.5f, p);
                    c.drawLine(15.5f, 5.5f, 15.5f, 18.5f, p);
                    break;
                case NEXT:
                    p.setStyle(Paint.Style.FILL_AND_STROKE);
                    path.moveTo(6, 6); path.lineTo(15, 12); path.lineTo(6, 18); path.close();
                    c.drawPath(path, p);
                    c.drawLine(18.5f, 6, 18.5f, 18, p);
                    break;
                case PREV:
                    p.setStyle(Paint.Style.FILL_AND_STROKE);
                    path.moveTo(18, 6); path.lineTo(9, 12); path.lineTo(18, 18); path.close();
                    c.drawPath(path, p);
                    c.drawLine(5.5f, 6, 5.5f, 18, p);
                    break;
                case CLOSE:
                    c.drawLine(6.5f, 6.5f, 17.5f, 17.5f, p);
                    c.drawLine(17.5f, 6.5f, 6.5f, 17.5f, p);
                    break;
                case ARROW:
                    c.drawLine(4.5f, 12, 19, 12, p);
                    path.moveTo(13, 6); path.lineTo(19.5f, 12); path.lineTo(13, 18);
                    c.drawPath(path, p);
                    break;
                case DOWN:
                    path.moveTo(6, 9.5f); path.lineTo(12, 15.5f); path.lineTo(18, 9.5f);
                    c.drawPath(path, p);
                    break;
                case CHECK:
                    path.moveTo(5, 12.5f); path.lineTo(10, 17.5f); path.lineTo(19.5f, 7);
                    c.drawPath(path, p);
                    break;
                case ARROW_UR:
                    p.setStrokeWidth(2.6f);
                    c.drawLine(6, 18, 18, 6, p);
                    path.moveTo(8.5f, 6); path.lineTo(18, 6); path.lineTo(18, 15.5f);
                    c.drawPath(path, p);
                    break;
                case SPARK:
                    path.moveTo(12, 3); path.quadTo(13, 11, 21, 12); path.quadTo(13, 13, 12, 21);
                    path.quadTo(11, 13, 3, 12); path.quadTo(11, 11, 12, 3); path.close();
                    c.drawPath(path, p);
                    break;
            }
            c.restore();
        }
    }
}
