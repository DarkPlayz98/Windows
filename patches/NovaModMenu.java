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
 *    same Launch.Game event that upstream's own Play button sends, so upstream's
 *    account / ownership handling applies as normal. Signing in always goes
 *    through upstream's Microsoft login screen.
 *  - Music is the original beats generated at build time, files the user picks with
 *    the system file picker, or the Jamendo radio: Creative Commons tracks streamed
 *    through Jamendo's official API, shown with artist and licence for attribution.
 *  - Button clicks: the game's own click from assets the user already downloaded,
 *    else Nova's original synthesised click. No Mojang asset ships in the APK.
 *  - Visual style ("editorial glass"): a full-bleed original voxel-landscape photo
 *    (generated art, no game textures), huge condensed uppercase headlines (Anton, OFL),
 *    Inter (OFL) body text, a white pill navigation bar, black pill call-to-action with a
 *    round arrow button, white square blocks with small orange dot accents, and dark
 *    translucent "frosted" cards over thin grid lines. Frosting is a static translucent
 *    fill plus a once-downscaled copy of the art; nothing blurs live.
 *  - Performance: GPU vendor detection (GL_RENDERER via a 1x1 EGL pbuffer, falling back to
 *    Build.SOC_MANUFACTURER) picks per-vendor defaults, and a Battery / Balanced / Shaders
 *    preset sets resolution scale, RAM, JVM GC flags and MobileGlues' shader cache through
 *    upstream's own settings. One-tap Modrinth installs (Sodium, Iris, light shader packs)
 *    download at runtime from Modrinth's API and are hash-checked; nothing is bundled.
 *
 * Licensed under GPL-3.0, like Zalith Launcher 2.
 */
package com.movtery.zalithlauncher.nova;

import android.app.ActivityManager;
import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.database.Cursor;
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
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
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
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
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

import com.movtery.zalithlauncher.BuildConfig;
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
import com.movtery.zalithlauncher.setting.GameSettings;
import com.movtery.zalithlauncher.setting.RendererSettings;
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

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import kotlin.reflect.KClass;

public final class NovaModMenu {
    private static final String TAG = "NovaLauncher";
    private static final String PREFS = "nova_launcher_prefs";
    private static final String KEY_USER_TRACKS = "user_tracks";
    private static final String STATE_KEY = "nova_dashboard";
    /** Where this build's corresponding source lives (GPL-3.0 source offer). */
    static final String SOURCE_URL = "https://github.com/sniff-yt/Windows";
    private static final String UPSTREAM_URL = "https://github.com/ZalithLauncher/ZalithLauncher2";
    private static final String LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html";
    private static final String DISPLAY_FONT_ASSET = "nova_fonts/Anton-Regular.ttf";
    private static final String BODY_FONT_ASSET = "nova_fonts/Inter-Variable.ttf";
    static final String HERO_ASSET = "nova_art/nova_hero.webp";
    /** Minecraft release the renderer picker marks support for (from each renderer's own version range). */
    static final String MC_HINT_VERSION = "26.3";

    // ------------------------------------------------------------------
    // Theme: photo hero, white pills, black CTA, orange dots, dark frosted cards.
    // ------------------------------------------------------------------
    static final int INK = 0xFF0E0E10;          // black pill / text on white
    static final int WHITE = 0xFFFFFFFF;
    static final int CREAM = 0xFFFBF7E6;
    static final int GLOW = 0xFFF4EE7A;         // soft yellow from the sky glow
    static final int ORANGE = 0xFFFF6A1A;       // small dot accents
    static final int CARD = 0xA6141416;         // dark translucent card (65%)
    static final int CARD_HI = 0xC21C1C20;      // selected / pressed card
    static final int GLASS = 0x29FFFFFF;        // light frosted chip on dark
    static final int STROKE = 0x29FFFFFF;
    static final int GRID = 0x1FFFFFFF;
    static final int TEXT = 0xFFF7F7F5;
    static final int TEXT_2 = 0xC7F7F7F5;
    static final int TEXT_3 = 0x8CF7F7F5;
    static final int INK_2 = 0x990E0E10;
    static final int DANGER = 0xFFFF6B5E;

    // Type scale (sp)
    static final float T_DISPLAY = 96f;   // Anton hero lines (wide screens)
    static final float T_PAGE = 44f;      // Anton page titles
    static final float T_CARD = 20f;      // Anton card titles
    static final float T_TITLE = 15f;
    static final float T_BODY = 14f;
    static final float T_LABEL = 13f;
    static final float T_CAPTION = 11.5f;
    static final float T_OVERLINE = 10.5f;

    private static Typeface displayFont, bodyFont, bodyMedium, bodySemi;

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

    /** Anton (SIL OFL 1.1): condensed display face for headlines. */
    static Typeface display(Context c) {
        if (displayFont == null) {
            try {
                displayFont = Typeface.createFromAsset(c.getAssets(), DISPLAY_FONT_ASSET);
            } catch (Throwable t) {
                Log.w(TAG, "Display font missing, falling back to condensed sans", t);
                displayFont = Typeface.create("sans-serif-condensed", Typeface.BOLD);
            }
        }
        return displayFont;
    }

    /** Inter (SIL OFL 1.1, variable): 400 regular, 500 medium, 600 semibold. */
    static Typeface body(Context c, int weight) {
        if (bodyFont == null) {
            bodyFont = inter(c, 400, Typeface.DEFAULT);
            bodyMedium = inter(c, 500, Typeface.create("sans-serif-medium", Typeface.NORMAL));
            bodySemi = inter(c, 600, Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return weight >= 600 ? bodySemi : weight >= 500 ? bodyMedium : bodyFont;
    }

    private static Typeface inter(Context c, int weight, Typeface fallback) {
        try {
            return new Typeface.Builder(c.getAssets(), BODY_FONT_ASSET)
                    .setFontVariationSettings("'wght' " + weight + ", 'opsz' 14")
                    .build();
        } catch (Throwable t) {
            Log.w(TAG, "Body font missing, using the system sans", t);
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
        private int heroSp = 0;                 // headline size, fitted to the screen height
        private int sizedW = 0, sizedH = 0;
        private ScreenBackStackViewModel navVm;

        // Auto show/hide bookkeeping (see tick()).
        private long upstreamHomeSince = 0L;
        private long suppressAutoUntil = 0L;
        private int ticks = 0;

        // Views refreshed from upstream state
        private TextView heroLine1, heroLine2, heroBody, statusText, playSub, versionBlockText;
        private TextView chipInitial, perfValue;
        private View signInButton;
        private TextView engineRenderer, engineDriver, engineMemory;
        private TextView npTitle, npSub;
        private NovaIcon npPlayIcon;
        private Visualizer npViz;
        private LinearLayout musicList, versionList, accountList, settingsBody, kitList;
        private TextView kitHeader;
        // Jamendo radio state (kept across layout rebuilds)
        private LinearLayout radioList;
        private TextView radioStatus;
        private EditText radioSearch;
        private final List<TextView> radioChips = new ArrayList<>();
        private List<Music.Track> radioResults = new ArrayList<>();
        private String radioChip = null;          // selected genre chip label, null for a search
        private String radioMessage = null;       // error / empty message
        private boolean radioLoading = false;
        private String versionSig = "", accountSig = "";

        private ActivityResultLauncher<String[]> pickMusic;
        private Application.ActivityLifecycleCallbacks lifecycle;
        private final Runnable musicListener = this::refreshMusicViews;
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
            Music.init(app);
            Sfx.init(app);
            Perf.init(app);
            Kit.init(app);
            ControlsSetup.addNovaLayoutOnce(app);
            pickMusic = activity.getActivityResultRegistry().register(
                    "nova_pick_music",
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    this::onMusicPicked);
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
                    if (visible) refreshState();
                    startTicking();
                }
                @Override public void onActivityPaused(Activity a) {
                    // Covers launching the game (VMActivity) and leaving the app.
                    if (a != activity) return;
                    paused = true;
                    handler.removeCallbacks(tickRunnable);
                    Music.pause();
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
            Music.removeListener(musicListener);
            Kit.removeListener(kitListener);
            Perf.removeListener(perfListener);
            dismissDialog();
            if (pickMusic != null) pickMusic.unregister();
            backCallback.remove();
            try {
                activity.getSavedStateRegistry().unregisterSavedStateProvider(STATE_KEY);
            } catch (Throwable ignored) {}
            if (lifecycle != null) activity.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
            if (root != null) root.releaseArt();
            // The player is process-wide so it survives a recreate; free it when the launcher
            // really goes away.
            if (activity.isFinishing() && !activity.isChangingConfigurations()) Music.shutdown();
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
            if (npViz != null) npViz.invalidate();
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
                v.setPadding(dp(22) + l, dp(12) + t, dp(22) + r, dp(12) + b);
                return insets;
            });
            content.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.requestApplyInsets();

            Music.addListener(musicListener);
            Kit.addListener(kitListener);
            Perf.addListener(perfListener);
            rebuildContent();
        }

        /**
         * Wide vs compact by width; the headline size by the height that is left once the
         * top bar, the action row and the cards are placed (so the home fits without scrolling).
         */
        private void onRootSizeChanged(int widthPx, int heightPx) {
            if (disposed || root == null) return;
            // The soft keyboard (radio search) shrinks the height at the same width: don't
            // rebuild for that, or the text field would lose focus mid-typing.
            if (widthPx == sizedW && heightPx < sizedH) return;
            sizedW = widthPx;
            sizedH = heightPx;
            float d = activity.getResources().getDisplayMetrics().density;
            float fs = activity.getResources().getConfiguration().fontScale;
            boolean nowCompact = widthPx / d < 820;
            float hDp = (heightPx - root.getPaddingTop() - root.getPaddingBottom()) / d;
            int size = Math.round((hDp - 250f) / (2.2f * Math.max(1f, fs)) / 4f) * 4;
            size = Math.max(44, Math.min(nowCompact ? 72 : 104, size));
            if (compact == null || compact != nowCompact || size != heroSp) {
                compact = nowCompact;
                heroSp = size;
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

            LinearLayout col = vCol();
            root.addView(col, matchParent());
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
            refreshMusicViews();
        }

        // ---------------- Top bar: wordmark, white pill nav, round account button ----------------
        private View buildTopBar(boolean isCompact) {
            LinearLayout bar = hRow();
            bar.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout brand = hRow();
            brand.setGravity(Gravity.CENTER_VERTICAL);
            brand.addView(new DotMark(activity, WHITE, ORANGE), new LinearLayout.LayoutParams(dp(14), dp(14)));
            brand.addView(space(8, 0));
            TextView word = displayText("NOVA", 24f, WHITE);
            brand.addView(word);
            onTap(brand, v -> showPage(PAGE_HOME));
            bar.addView(brand);
            bar.addView(space(isCompact ? 10 : 24, 0));

            View filler = new View(activity);
            bar.addView(filler, new LinearLayout.LayoutParams(0, 1, 1f));

            // White pill navigation (reference b). Scrolls if the screen is very narrow.
            HorizontalScrollView hs = new HorizontalScrollView(activity);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout pill = hRow();
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setPadding(dp(4), dp(4), dp(4), dp(4));
            pill.setBackground(rounded(WHITE, 0, 999));
            for (int i = 0; i < PAGE_NAMES.length; i++) {
                final int page = i;
                TextView tab = bodyText(PAGE_NAMES[i], isCompact ? 12f : 13f, INK, 600);
                tab.setGravity(Gravity.CENTER);
                tab.setPadding(dp(isCompact ? 10 : 14), 0, dp(isCompact ? 10 : 14), 0);
                tab.setTag(page);
                onTap(tab, v -> showPage(page));
                tabs.add(tab);
                pill.addView(tab, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
            }
            hs.addView(pill);
            bar.addView(hs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
            bar.addView(space(10, 0));

            // Round account button (initial), opens Accounts.
            FrameLayout acct = new FrameLayout(activity);
            acct.setBackground(pressable(rounded(WHITE, 0, 999), 999));
            chipInitial = bodyText("+", 15f, INK, 600);
            chipInitial.setGravity(Gravity.CENTER);
            acct.addView(chipInitial, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));
            onTap(acct, v -> showPage(PAGE_ACCOUNTS));
            bar.addView(acct, new LinearLayout.LayoutParams(dp(40), dp(40)));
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
                tab.setTextColor(active ? WHITE : INK);
                tab.setBackground(active ? rounded(INK, 0, 999) : pressable(rounded(Color.TRANSPARENT, 0, 999), 999));
            }
            switch (page) {
                case PAGE_VERSIONS: versionSig = ""; refreshVersionList(); break;
                case PAGE_ACCOUNTS: accountSig = ""; refreshAccountList(); break;
                case PAGE_MODS: refreshKit(); break;
                case PAGE_MUSIC: ensureRadioLoaded(); rebuildMusicList(); break;
                case PAGE_SETTINGS: rebuildSettings(); break;
                default: break;
            }
        }

        // ---------------- Home: split headline over the photo ----------------
        private View buildHomePage(boolean isCompact) {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);

            // Hero band: "READY" top-left, "TO PLAY." lower-right, performance tile top-right.
            FrameLayout hero = new FrameLayout(activity);
            float big = heroSp > 0 ? heroSp : (isCompact ? 56f : T_DISPLAY);
            heroLine1 = displayText("READY", big, WHITE);
            heroLine1.setShadowLayer(dp(18), 0, dp(2), 0x80000000);
            FrameLayout.LayoutParams l1 = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            l1.topMargin = dp(isCompact ? 6 : 14);
            hero.addView(heroLine1, l1);
            heroLine2 = displayText("TO PLAY.", big, WHITE);
            heroLine2.setShadowLayer(dp(18), 0, dp(2), 0x80000000);
            FrameLayout.LayoutParams l2 = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
            l2.rightMargin = dp(isCompact ? 0 : 24);
            hero.addView(heroLine2, l2);

            // Performance tile (reference a's "SUPPORT / Parts & repair" corner block).
            LinearLayout perf = vCol();
            perf.setPadding(dp(4), dp(2), dp(4), dp(2));
            TextView perfTitle = displayText("PERFORMANCE", 18f, WHITE);
            perfTitle.setShadowLayer(dp(8), 0, dp(1), 0x80000000);
            perf.addView(perfTitle);
            perfValue = bodyText("", T_CAPTION, TEXT, 500);
            perfValue.setShadowLayer(dp(6), 0, 0, 0x80000000);
            perf.addView(perfValue);
            View line = new View(activity);
            line.setBackgroundColor(0xB3FFFFFF);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(120), dp(2));
            lp.topMargin = dp(8);
            perf.addView(line, lp);
            onTap(perf, v -> showPresetPicker());
            FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            pl.topMargin = dp(isCompact ? 8 : 14);   // level with "READY"
            hero.addView(perf, pl);
            float fs = Math.max(1f, activity.getResources().getConfiguration().fontScale);
            int heroH = Math.round(big * fs * 2.1f) + (isCompact ? 10 : 22);
            perfValue.setText("Balanced  \u00b7  100% res");   // widest value, for measuring; refreshState sets the real one
            int heroPx = fitHeroAroundPerf(perf, pl, heroLine1, heroLine2, l2, dp(heroH));
            col.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heroPx));

            // Action row: copy + status on the left, version block + black PLAY pill + round arrow.
            LinearLayout action = hRow();
            action.setGravity(Gravity.BOTTOM);
            LinearLayout left = vCol();
            heroBody = bodyText("", T_LABEL, TEXT, 400);
            heroBody.setMaxLines(2);
            heroBody.setEllipsize(TextUtils.TruncateAt.END);
            heroBody.setShadowLayer(dp(8), 0, 0, 0x99000000);
            left.addView(heroBody);
            left.addView(space(0, 8));
            LinearLayout status = hRow();
            status.setGravity(Gravity.CENTER_VERTICAL);
            status.addView(new DotMark(activity, ORANGE, ORANGE), new LinearLayout.LayoutParams(dp(8), dp(8)));
            status.addView(space(8, 0));
            statusText = bodyText("", T_CAPTION, TEXT, 500);
            statusText.setSingleLine(true);
            statusText.setEllipsize(TextUtils.TruncateAt.END);
            statusText.setShadowLayer(dp(6), 0, 0, 0x99000000);
            status.addView(statusText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            left.addView(status);
            signInButton = whitePill("Sign in with Microsoft", this::openMicrosoftLogin);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            slp.topMargin = dp(8);
            left.addView(signInButton, slp);
            action.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            action.addView(space(12, 0));

            // White square block with orange dots (reference a's "See inventory" block): the version.
            LinearLayout vb = hRow();
            vb.setGravity(Gravity.CENTER_VERTICAL);
            vb.setPadding(dp(14), 0, dp(12), 0);
            vb.setBackground(pressable(rounded(WHITE, 0, 3), 3));
            LinearLayout vbText = vCol();
            vbText.addView(bodyText("VERSION", 9.5f, INK_2, 600));
            versionBlockText = bodyText("", T_LABEL, INK, 600);
            versionBlockText.setSingleLine(true);
            versionBlockText.setMaxWidth(dp(isCompact ? 110 : 170));
            versionBlockText.setEllipsize(TextUtils.TruncateAt.END);
            vbText.addView(versionBlockText);
            vb.addView(vbText);
            vb.addView(space(10, 0));
            vb.addView(new DotCluster(activity, ORANGE), new LinearLayout.LayoutParams(dp(9), dp(9)));
            onTap(vb, v -> showVersionPicker());
            action.addView(vb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)));
            action.addView(space(10, 0));

            // Black pill PLAY + round white arrow (reference b's CTA pair).
            LinearLayout play = hRow();
            play.setGravity(Gravity.CENTER_VERTICAL);
            play.setPadding(dp(22), 0, dp(22), 0);
            play.setBackground(pressable(rounded(INK, 0, 999), 999));
            LinearLayout pt = vCol();
            TextView playLabel = displayText("PLAY", 22f, WHITE);
            pt.addView(playLabel);
            playSub = bodyText("", 9.5f, TEXT_3, 500);
            playSub.setSingleLine(true);
            pt.addView(playSub);
            play.addView(pt);
            onTap(play, v -> play());
            action.addView(play, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)));
            action.addView(space(6, 0));
            FrameLayout arrow = roundButton(NovaIcon.ARROW, WHITE, INK, 52, this::play);
            action.addView(arrow);
            col.addView(action);
            col.addView(space(0, 12));

            // Bottom: dark frosted cards (reference a) - radio and engine.
            LinearLayout cards = hRow();
            cards.addView(buildRadioCard(isCompact), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f));
            cards.addView(space(10, 0));
            cards.addView(buildEngineCard(), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            col.addView(cards);
            col.addView(space(0, 6));
            return scroll;
        }

        /**
         * Keeps the second headline line clear of the performance tile (both sit on the right).
         * With small headlines the line's capitals reach up beside the tile. Then the line moves
         * left of the tile when it still clears the first line ("READY") with room to spare;
         * otherwise the band grows until the tile ends 10 dp above the capitals.
         * Returns the band height in px.
         */
        private int fitHeroAroundPerf(View perf, FrameLayout.LayoutParams perfLp, TextView line1,
                                      TextView line2, FrameLayout.LayoutParams line2Lp, int heroPx) {
            int unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            perf.measure(unspec, unspec);
            int perfBottom = perfLp.topMargin + perf.getMeasuredHeight();
            Rect ink = new Rect();
            int inkTop = Integer.MAX_VALUE, line2W = 0;
            for (String s : new String[]{"TO PLAY.", "VERSION."}) {   // every text the line can show
                line2.setText(s);
                line2.measure(unspec, unspec);
                line2W = Math.max(line2W, line2.getMeasuredWidth());
                line2.getPaint().getTextBounds(s, 0, s.length(), ink);
                inkTop = Math.min(inkTop, line2.getBaseline() + ink.top);
            }
            int gap = dp(10);
            if (heroPx - line2.getMeasuredHeight() + inkTop >= perfBottom + gap) return heroPx;   // already clear
            int line1W = 0;
            for (String s : new String[]{"READY", "SIGN IN", "PICK A"}) {
                line1.setText(s);
                line1.measure(unspec, unspec);
                line1W = Math.max(line1W, line1.getMeasuredWidth());
            }
            int contentW = sizedW - (root != null ? root.getPaddingLeft() + root.getPaddingRight() : 0);
            int shifted = perf.getMeasuredWidth() + dp(16);
            if (sizedW > 0 && contentW - shifted - line2W >= line1W + dp(32)) {
                line2Lp.rightMargin = shifted;
                return heroPx;
            }
            return perfBottom + gap + line2.getMeasuredHeight() - Math.max(0, inkTop);
        }

        /** Dark frosted card: Nova radio (the music player). */
        private View buildRadioCard(boolean isCompact) {
            LinearLayout card = hRow();
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(16), dp(12), dp(12), dp(12));
            card.setBackground(frosted());
            LinearLayout words = vCol();
            words.addView(displayText("NOVA RADIO", T_CARD, WHITE));
            words.addView(space(0, 4));
            npTitle = bodyText("", T_LABEL, TEXT, 600);
            npTitle.setSingleLine(true);
            npTitle.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(npTitle);
            npSub = bodyText("", T_CAPTION, TEXT_3, 400);
            npSub.setSingleLine(true);
            npSub.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(npSub);
            card.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            npViz = new Visualizer(activity);
            if (!isCompact) {
                card.addView(npViz, new LinearLayout.LayoutParams(dp(72), dp(30)));
                card.addView(space(10, 0));
            }
            card.addView(roundButton(NovaIcon.PREV, GLASS, WHITE, 34, Music::prev));
            card.addView(space(6, 0));
            FrameLayout playBtn = roundButton(NovaIcon.PLAY, WHITE, INK, 40, Music::toggle);
            npPlayIcon = (NovaIcon) playBtn.getChildAt(0);
            card.addView(playBtn);
            card.addView(space(6, 0));
            card.addView(roundButton(NovaIcon.NEXT, GLASS, WHITE, 34, Music::next));
            return card;
        }

        /** Dark frosted card: renderer / driver / memory, square arrow to settings. */
        private View buildEngineCard() {
            LinearLayout card = hRow();
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(16), dp(12), dp(12), dp(12));
            card.setBackground(frosted());
            LinearLayout words = vCol();
            words.addView(displayText("ENGINE", T_CARD, WHITE));
            words.addView(space(0, 4));
            engineRenderer = bodyText("", T_LABEL, TEXT, 600);
            engineRenderer.setSingleLine(true);
            engineRenderer.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(engineRenderer);
            engineDriver = bodyText("", T_CAPTION, TEXT_3, 400);
            engineDriver.setSingleLine(true);
            engineDriver.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(engineDriver);
            engineMemory = bodyText("", T_CAPTION, TEXT_3, 400);
            engineMemory.setSingleLine(true);
            words.addView(engineMemory);
            card.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            FrameLayout go = new FrameLayout(activity);
            go.setBackground(pressable(rounded(Color.TRANSPARENT, 0xB3FFFFFF, 4), 4));
            go.addView(new NovaIcon(activity, NovaIcon.ARROW, WHITE), new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
            onTap(go, v -> showPage(PAGE_SETTINGS));
            card.addView(go, new LinearLayout.LayoutParams(dp(36), dp(36)));
            onTap(card, v -> showPage(PAGE_SETTINGS));
            return card;
        }

        // ---------------- Versions ----------------
        private View buildVersionsPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("Installed", "VERSIONS",
                    "Pick the version Play starts. Installing uses the launcher's own installer "
                            + "(vanilla, Fabric, Forge, NeoForge, Quilt, OptiFine).",
                    whitePill("Install new", this::openInstaller),
                    outlinePill("Manage", this::openVersions)));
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
                if (sel) r.addView(tag("Selected", GLOW));
                r.addView(space(10, 0));
                r.addView(smallPill("Settings", () -> openVersionSettings(v)));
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
            col.addView(pageHeader("Profile", "ACCOUNTS",
                    "Playing needs a Microsoft account that owns Minecraft: Java Edition "
                            + "(included with Java & Bedrock Edition for PC). Sign-in uses the "
                            + "official Microsoft login.",
                    whitePill("Add Microsoft account", this::openMicrosoftLogin),
                    outlinePill("Skins & more", this::openAccounts)));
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
                        sel ? INK : WHITE);
                av.setGravity(Gravity.CENTER);
                av.setBackground(rounded(sel ? GLOW : GLASS, 0, 999));
                r.addView(av, new LinearLayout.LayoutParams(dp(38), dp(38)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = bodyText(name, T_BODY, TEXT, 600);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                w.addView(bodyText(accountKind(a) + (sel ? " - in use" : " - tap to use"), T_CAPTION, TEXT_3, 400));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (sel) r.addView(tag("In use", GLOW));
                r.addView(space(10, 0));
                r.addView(smallPill("Sign out", () -> confirmSignOut(a)));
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
            showConfirm("SIGN OUT?",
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
            col.addView(pageHeader("Modrinth & CurseForge", "MODS",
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
                    modCard(NovaIcon.PUZZLE, "MODS", "Fabric, Forge, Quilt & NeoForge",
                            () -> openDownload(nav().getDownloadModScreen())),
                    modCard(NovaIcon.GRID, "MODPACKS", "Ready-made packs",
                            () -> openDownload(nav().getDownloadModPackScreen())),
                    modCard(NovaIcon.CUBE, "RESOURCE PACKS", "Textures, sounds & fonts",
                            () -> openDownload(nav().getDownloadResourcePackScreen())),
                    modCard(NovaIcon.SPARK, "SHADERS", "Iris / OptiFine packs",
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
            c.setBackground(pressable(frosted(), 22));
            c.addView(iconBadge(icon, false), new LinearLayout.LayoutParams(dp(36), dp(36)));
            View filler = new View(activity);
            c.addView(filler, new LinearLayout.LayoutParams(1, 0, 1f));
            c.addView(displayText(title, 17f, WHITE));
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
                    r.addView(tag(st.label, GLOW));
                } else if (st.installed) {
                    r.addView(tag("Installed", GLOW));
                    r.addView(space(6, 0));
                    r.addView(smallPill("Page", () -> openUrl("https://modrinth.com/" + (item.shader ? "shader/" : "mod/") + item.slug)));
                } else if (!item.shader && loader == null) {
                    r.addView(smallPill("Install Fabric", this::openInstaller));
                } else {
                    View btn = whitePillSmall(st.label != null ? st.label : "Install", () -> Kit.install(v, item));
                    r.addView(btn);
                }
                kitList.addView(r);
                kitList.addView(divider());
            }
            if (kitList.getChildCount() > 0) kitList.removeViewAt(kitList.getChildCount() - 1);
        }

        // ---------------- Music ----------------
        private View buildMusicPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("Nova radio", "MUSIC",
                    "Creative Commons radio from Jamendo, original Nova beats, or your own audio files. "
                            + "Music pauses when the game starts.",
                    whitePill("Add files", () -> {
                        try {
                            pickMusic.launch(new String[]{"audio/*"});
                        } catch (Throwable t) {
                            toast("No file picker available");
                        }
                    }), null));
            col.addView(buildRadioSection());
            col.addView(sectionLabel("Beats & your files"));
            musicList = vCol();
            col.addView(musicList);
            return scroll;
        }

        // ---------------- Jamendo radio ----------------
        private View buildRadioSection() {
            LinearLayout sec = vCol();
            sec.addView(sectionLabel("Jamendo radio"));
            radioChips.clear();
            radioList = null;
            radioStatus = null;
            radioSearch = null;
            if (!Radio.available()) {
                sec.addView(emptyCard("Radio needs a Jamendo client ID"));
                return sec;
            }

            // Genre chips
            LinearLayout chips = hRow();
            chips.setGravity(Gravity.CENTER_VERTICAL);
            for (String[] g : Radio.GENRES) {
                final String label = g[0], tag = g[1];
                TextView chip = bodyText(label, 12f, TEXT, 600);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(14), 0, dp(14), 0);
                chip.setTag(label);
                onTap(chip, v -> {
                    radioChip = label;
                    loadRadio(tag, null);
                });
                radioChips.add(chip);
                if (chips.getChildCount() > 0) chips.addView(space(8, 0));
                chips.addView(chip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
            }
            HorizontalScrollView hs = new HorizontalScrollView(activity);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            hs.addView(chips);
            sec.addView(hs);
            sec.addView(space(0, 10));

            // Search
            LinearLayout search = hRow();
            search.setGravity(Gravity.CENTER_VERTICAL);
            radioSearch = new EditText(activity);
            radioSearch.setSingleLine(true);
            radioSearch.setInputType(InputType.TYPE_CLASS_TEXT);
            radioSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            radioSearch.setHint("Search artists, tracks, moods");
            radioSearch.setHintTextColor(TEXT_3);
            radioSearch.setTextColor(TEXT);
            radioSearch.setTypeface(body(activity, 400));
            radioSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, T_LABEL);
            radioSearch.setPadding(dp(16), 0, dp(16), 0);
            radioSearch.setBackground(rounded(CARD, STROKE, 999));
            radioSearch.setOnEditorActionListener((v, actionId, e) -> {
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    Sfx.click();
                    submitRadioSearch();
                    return true;
                }
                return false;
            });
            search.addView(radioSearch, new LinearLayout.LayoutParams(0, dp(40), 1f));
            search.addView(space(8, 0));
            search.addView(whitePillSmall("Search", this::submitRadioSearch));
            sec.addView(search);
            sec.addView(space(0, 10));

            radioStatus = bodyText("", T_CAPTION, TEXT_2, 400);
            sec.addView(radioStatus);
            radioList = vCol();
            sec.addView(radioList);
            TextView credit = bodyText("Music streamed from Jamendo under Creative Commons licences. "
                    + "Each track shows its artist and licence; tap Licence to read it.", T_CAPTION, TEXT_3, 400);
            credit.setPadding(0, dp(4), 0, 0);
            sec.addView(credit);
            rebuildRadioList();
            return sec;
        }

        private void submitRadioSearch() {
            if (radioSearch == null) return;
            String q = radioSearch.getText().toString().trim();
            if (q.isEmpty()) {
                toast("Type something to search");
                return;
            }
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(radioSearch.getWindowToken(), 0);
            radioSearch.clearFocus();
            radioChip = null;
            loadRadio(null, q);
        }

        /** First visit to the Music page: start on the first genre. */
        private void ensureRadioLoaded() {
            if (!Radio.available() || radioLoading || !radioResults.isEmpty() || radioMessage != null) return;
            radioChip = Radio.GENRES[0][0];
            loadRadio(Radio.GENRES[0][1], null);
        }

        private void loadRadio(String tag, String query) {
            if (!Radio.available()) return;
            radioLoading = true;
            radioMessage = null;
            radioResults = new ArrayList<>();
            rebuildRadioList();
            Radio.fetch(tag, query, (tracks, error) -> {
                if (disposed) return;
                radioLoading = false;
                radioResults = tracks;
                radioMessage = error;
                rebuildRadioList();
            });
        }

        private void rebuildRadioList() {
            for (TextView chip : radioChips) {
                boolean on = chip.getTag() != null && chip.getTag().equals(radioChip);
                chip.setTextColor(on ? INK : TEXT);
                chip.setBackground(pressable(rounded(on ? WHITE : CARD, on ? 0 : STROKE, 999), 999));
            }
            if (radioList == null || radioStatus == null) return;
            radioList.removeAllViews();
            if (radioLoading) {
                radioStatus.setText("Tuning in\u2026");
                radioStatus.setVisibility(View.VISIBLE);
                return;
            }
            if (radioMessage != null) {
                radioStatus.setText(radioMessage);
                radioStatus.setVisibility(View.VISIBLE);
            } else {
                radioStatus.setVisibility(View.GONE);
            }
            Music.Track now = Music.isRadio() ? Music.current(activity, prefs) : null;
            for (int i = 0; i < radioResults.size(); i++) {
                final int idx = i;
                final Music.Track t = radioResults.get(i);
                boolean current = now == t;
                boolean playing = current && Music.isPlaying();

                LinearLayout r = listRow(current);
                r.addView(playBadge(current, playing), new LinearLayout.LayoutParams(dp(38), dp(38)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = bodyText(t.title, T_BODY, current ? GLOW : TEXT, 600);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                TextView by = bodyText(t.artist, T_CAPTION, TEXT_2, 400);
                by.setSingleLine(true);
                by.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(by);
                w.addView(bodyText(t.license, T_CAPTION, TEXT_3, 500));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String licenceLink = t.licenseUrl != null && !t.licenseUrl.isEmpty() ? t.licenseUrl : t.shareUrl;
                if (licenceLink != null && !licenceLink.isEmpty()) {
                    r.addView(space(8, 0));
                    r.addView(smallPill("Licence", () -> openUrl(licenceLink)));
                }
                onTap(r, v -> {
                    if (Music.isRadio() && Music.current(activity, prefs) == t) Music.toggle();
                    else Music.playRadio(radioResults, idx);
                });
                radioList.addView(r);
                radioList.addView(space(0, 8));
            }
        }

        private void rebuildMusicList() {
            rebuildRadioList();
            if (musicList == null) return;
            musicList.removeAllViews();
            List<Music.Track> tracks = Music.tracks(activity, prefs);
            for (int i = 0; i < tracks.size(); i++) {
                final int idx = i;
                Music.Track t = tracks.get(i);
                boolean current = !Music.isRadio() && Music.currentIndex() == i;
                boolean playing = current && Music.isPlaying();

                LinearLayout r = listRow(current);
                r.addView(playBadge(current, playing), new LinearLayout.LayoutParams(dp(38), dp(38)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = bodyText(t.title, T_BODY, current ? GLOW : TEXT, 600);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                w.addView(bodyText(t.subtitle, T_CAPTION, TEXT_3, 400));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (t.uri != null) {
                    r.addView(roundButton(NovaIcon.CLOSE, Color.TRANSPARENT, TEXT_3, 34, () -> removeUserTrack(t)));
                }
                onTap(r, v -> {
                    if (!Music.isRadio() && Music.currentIndex() == idx) Music.toggle(); else Music.play(idx);
                });
                musicList.addView(r);
                musicList.addView(space(0, 8));
            }
            if (tracks.isEmpty()) {
                musicList.addView(emptyCard("No music yet. Tap Add files to pick audio from your device."));
            }
        }

        private View playBadge(boolean current, boolean playing) {
            FrameLayout badge = new FrameLayout(activity);
            badge.setBackground(rounded(current ? GLOW : GLASS, 0, 999));
            badge.addView(new NovaIcon(activity, playing ? NovaIcon.PAUSE : NovaIcon.PLAY, current ? INK : WHITE),
                    new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
            return badge;
        }

        private void onMusicPicked(List<Uri> uris) {
            if (uris == null || uris.isEmpty()) return;
            String existing = prefs.getString(KEY_USER_TRACKS, "");
            StringBuilder sb = new StringBuilder(existing);
            Set<String> known = new HashSet<>();
            for (String line : existing.split("\n")) {
                int tab = line.indexOf('\t');
                if (tab > 0) known.add(line.substring(0, tab));
            }
            int added = 0;
            for (Uri u : uris) {
                // Skip files already in the list (removing one copy would drop both).
                if (u == null || !known.add(u.toString())) continue;
                try {
                    activity.getContentResolver().takePersistableUriPermission(u,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Throwable ignored) {
                    // Not every provider grants persistable access; it still plays this session.
                }
                String name = displayName(u);
                sb.append(u.toString()).append('\t').append(name.replace('\t', ' ').replace('\n', ' ')).append('\n');
                added++;
            }
            if (added == 0) {
                toast("Already in your music");
                return;
            }
            prefs.edit().putString(KEY_USER_TRACKS, sb.toString()).apply();
            Music.invalidate();
            rebuildMusicList();
            toast(added == 1 ? "Added 1 track" : "Added " + added + " tracks");
        }

        private void removeUserTrack(Music.Track t) {
            String all = prefs.getString(KEY_USER_TRACKS, "");
            StringBuilder sb = new StringBuilder();
            for (String line : all.split("\n")) {
                if (line.isEmpty() || line.startsWith(t.uri.toString() + "\t")) continue;
                sb.append(line).append('\n');
            }
            prefs.edit().putString(KEY_USER_TRACKS, sb.toString()).apply();
            try {
                activity.getContentResolver().releasePersistableUriPermission(t.uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {}
            Music.stopIfPlaying(t);
            Music.invalidate();
            rebuildMusicList();
        }

        private String displayName(Uri u) {
            try (Cursor c = activity.getContentResolver().query(u,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String n = c.getString(0);
                    if (n != null) {
                        int dot = n.lastIndexOf('.');
                        return dot > 0 ? n.substring(0, dot) : n;
                    }
                }
            } catch (Throwable ignored) {}
            String last = u.getLastPathSegment();
            return last != null ? last : "Audio file";
        }

        // ---------------- Settings ----------------
        private View buildSettingsPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("Engine", "SETTINGS",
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
            seg.setBackground(rounded(GLASS, 0, 999));
            int cur = Perf.currentPreset();
            for (int p = 0; p < Perf.PRESETS.length; p++) {
                final int preset = p;
                boolean on = p == cur;
                TextView b = bodyText(Perf.PRESETS[p], T_LABEL, on ? INK : TEXT, 600);
                b.setGravity(Gravity.CENTER);
                b.setBackground(on ? rounded(WHITE, 0, 999) : pressable(rounded(Color.TRANSPARENT, 0, 999), 999));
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
            top.addView(displayText("NOVALAUNCHER", 26f, WHITE));
            top.addView(space(10, 0));
            top.addView(new DotCluster(activity, ORANGE), new LinearLayout.LayoutParams(dp(10), dp(10)));
            about.addView(top);
            about.addView(bodyText("Version " + appVersion(), T_CAPTION, TEXT_3, 400));
            about.addView(space(0, 10));
            about.addView(bodyText("Built on ZalithLauncher2 (GPL-3.0) by MovTery and contributors. "
                    + "NovaLauncher is a modified version, also licensed under the GNU GPL v3, and "
                    + "comes with no warranty.", T_LABEL, TEXT_2, 400));
            about.addView(space(0, 6));
            about.addView(bodyText("Fonts: Anton (The Anton Project Authors) and Inter (The Inter Project Authors), "
                    + "both SIL Open Font License 1.1; licence texts ship in the app. "
                    + "Bundled Vulkan driver: Mesa Turnip 26.2.3 (MIT), build by whitebelyash. "
                    + "MobileGlues (LGPL-2.1) and the other engine libraries are listed under Open source licenses. "
                    + "Hero art is original NovaLauncher artwork.", T_CAPTION, TEXT_3, 400));
            about.addView(space(0, 6));
            about.addView(bodyText("Minecraft is a trademark of Mojang Studios. NovaLauncher is not "
                    + "affiliated with Mojang or Microsoft.", T_CAPTION, TEXT_3, 400));
            about.addView(space(0, 12));
            LinearLayout links = hRow();
            links.addView(smallPill("Source code", () -> openUrl(SOURCE_URL)));
            links.addView(space(8, 0));
            links.addView(smallPill("GPL-3.0", () -> openUrl(LICENSE_URL)));
            links.addView(space(8, 0));
            links.addView(smallPill("Open source licenses",
                    () -> openSettings(NormalNavKey.Settings.AboutInfo.INSTANCE)));
            links.addView(space(8, 0));
            links.addView(smallPill("Turnip source", () -> openUrl(Perf.TURNIP_SOURCE_URL)));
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
            showPicker("PERFORMANCE", labels, Perf.currentPreset(), this::applyPreset);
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
            showPicker("SHADER CACHE", labels, sel, i -> {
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
            showPicker("RENDERER", labels, badges, sel, i -> {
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
            showPicker("VULKAN DRIVER", labels, badges, sel, i -> {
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
            showPicker("JAVA RUNTIME", labels, sel, i -> {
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
                String name = acc.getUsername();
                chipInitial.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT));
                signInButton.setVisibility(View.GONE);
            } else {
                chipInitial.setText("+");
                signInButton.setVisibility(View.VISIBLE);
            }

            if (v == null) {
                heroLine1.setText("PICK A");
                heroLine2.setText("VERSION.");
                heroBody.setText("Install a Minecraft version to get started. Vanilla, Fabric, Forge, "
                        + "NeoForge and Quilt are all one tap away.");
                playSub.setText("Install a version");
                versionBlockText.setText(count > 0 ? "Choose" : "None yet");
            } else {
                heroLine1.setText(acc != null ? "READY" : "SIGN IN");
                heroLine2.setText(acc != null ? "TO PLAY." : "TO PLAY.");
                heroBody.setText(acc != null
                        ? "Java Edition in your pocket. Pick a version, add a shader kit, jump in."
                        : "Sign in with the Microsoft account that owns Minecraft: Java Edition, then hit Play.");
                playSub.setText(v.getVersionName());
                versionBlockText.setText(v.getVersionName());
            }

            StringBuilder st = new StringBuilder();
            st.append(acc != null ? accountKind(acc) + " as " + acc.getUsername() : "Not signed in");
            st.append("  \u00b7  ").append(count).append(count == 1 ? " version" : " versions");
            st.append("  \u00b7  ").append(acc != null && v != null ? "Ready" : "Setup needed");
            statusText.setText(st.toString());

            int preset = Perf.currentPreset();
            perfValue.setText((preset >= 0 ? Perf.PRESETS[preset] : "Custom") + "  \u00b7  " + resolutionPercent() + "% res");
            engineRenderer.setText(rendererLabel());
            Perf.Gpu gpu = Perf.gpu();
            engineDriver.setText(gpu.shortName() + (gpu.vendor == Perf.VENDOR_ADRENO ? "  \u00b7  " + driverLabel() : ""));
            try {
                engineMemory.setText(_NumbersKt.getOrMin(GameSettings.INSTANCE.getRamAllocation()) + " MB memory");
            } catch (Throwable t) {
                engineMemory.setText("-");
            }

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
            }, 200);
        }

        private void refreshMusicViews() {
            if (npTitle == null) return;
            Music.Track t = Music.current(activity, prefs);
            npTitle.setText(t != null ? t.title : "No music");
            npSub.setText(t != null ? t.subtitle : "Add files on the Music page");
            boolean playing = Music.isPlaying();
            npPlayIcon.setType(playing ? NovaIcon.PAUSE : NovaIcon.PLAY);
            npViz.setPlaying(playing);
            if (currentPage == PAGE_MUSIC && visible) rebuildMusicList();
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
                Music.pause();
            } catch (Throwable t) {
                Log.e(TAG, "Launch event failed", t);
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
            showPicker("CHOOSE VERSION", labels, sel, i -> {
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
            box.setBackground(rounded(0xF2141416, STROKE, 24));
            box.setPadding(dp(18), dp(18), dp(18), dp(14));
            box.addView(displayText(title, 22f, WHITE));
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
                r.setBackground(pressable(rounded(sel ? WHITE : GLASS, 0, 999), 999));
                TextView tv = bodyText(labels.get(i), T_BODY, sel ? INK : TEXT, sel ? 600 : 500);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                r.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String badge = badges != null && i < badges.size() ? badges.get(i) : null;
                if (badge != null) {
                    r.addView(space(8, 0));
                    r.addView(tag(badge, sel ? INK : GLOW));
                    r.addView(space(8, 0));
                }
                if (sel) r.addView(new NovaIcon(activity, NovaIcon.CHECK, INK), new LinearLayout.LayoutParams(dp(16), dp(16)));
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
            box.setBackground(rounded(0xF2141416, STROKE, 24));
            box.setPadding(dp(20), dp(20), dp(20), dp(16));
            box.addView(displayText(title, 22f, WHITE));
            box.addView(space(0, 10));
            box.addView(bodyText(message, T_BODY, TEXT_2, 400));
            box.addView(space(0, 18));
            LinearLayout foot = hRow();
            foot.setGravity(Gravity.END);
            final Dialog[] holder = new Dialog[1];
            foot.addView(smallPill("Cancel", () -> { if (holder[0] != null) holder[0].dismiss(); }));
            foot.addView(space(8, 0));
            TextView ok = bodyText(confirm, T_LABEL, WHITE, 600);
            ok.setGravity(Gravity.CENTER);
            ok.setPadding(dp(16), 0, dp(16), 0);
            ok.setBackground(pressable(rounded(DANGER, 0, 999), 999));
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

        /** Anton condensed display text, always upper case. */
        private TextView displayText(String s, float sp, int color) {
            TextView t = new TextView(activity);
            t.setAllCaps(true);
            t.setText(s);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            t.setTextColor(color);
            t.setTypeface(display(activity));
            t.setIncludeFontPadding(false);
            t.setLetterSpacing(0.005f);
            t.setLineSpacing(0, 0.92f);
            return t;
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
                row.addView(primary, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
            }
            if (secondary != null) {
                row.addView(space(8, 0));
                row.addView(secondary, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
            }
            h.addView(row);
            return h;
        }

        /** Small spaced-out label with an orange dot, used above titles and sections. */
        private View overline(String s) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(new DotMark(activity, ORANGE, ORANGE), new LinearLayout.LayoutParams(dp(6), dp(6)));
            r.addView(space(8, 0));
            TextView t = bodyText(s.toUpperCase(Locale.ROOT), T_OVERLINE, TEXT_2, 600);
            t.setLetterSpacing(0.14f);
            r.addView(t);
            return r;
        }

        /** White pill with ink text and an orange dot (primary action on dark pages). */
        private View whitePill(String label, Runnable onClick) {
            LinearLayout b = hRow();
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(18), 0, dp(16), 0);
            b.addView(bodyText(label, T_LABEL, INK, 600));
            b.addView(space(10, 0));
            b.addView(new DotCluster(activity, ORANGE), new LinearLayout.LayoutParams(dp(8), dp(8)));
            b.setBackground(pressable(rounded(WHITE, 0, 999), 999));
            onTap(b, v -> onClick.run());
            return b;
        }

        private View whitePillSmall(String label, Runnable onClick) {
            TextView b = bodyText(label, 12f, INK, 600);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setMinHeight(dp(32));
            b.setBackground(pressable(rounded(WHITE, 0, 999), 999));
            onTap(b, v -> onClick.run());
            b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
            return b;
        }

        private View outlinePill(String label, Runnable onClick) {
            TextView b = bodyText(label, T_LABEL, WHITE, 600);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(18), 0, dp(18), 0);
            b.setBackground(pressable(rounded(0x14FFFFFF, 0x80FFFFFF, 999), 999));
            onTap(b, v -> onClick.run());
            return b;
        }

        private View smallPill(String label, Runnable onClick) {
            TextView b = bodyText(label, 12f, TEXT, 600);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(12), 0, dp(12), 0);
            b.setMinHeight(dp(30));
            b.setBackground(pressable(rounded(GLASS, 0, 999), 999));
            onTap(b, v -> onClick.run());
            b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            return b;
        }

        private TextView tag(String label, int color) {
            TextView t = bodyText(label, 11f, color, 600);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(10), dp(5), dp(10), dp(5));
            t.setBackground(rounded(Color.TRANSPARENT, color, 999));
            return t;
        }

        private FrameLayout roundButton(int icon, int bg, int fg, int sizeDp, Runnable onClick) {
            FrameLayout f = new FrameLayout(activity);
            f.setBackground(pressable(rounded(bg, 0, 999), 999));
            int is = Math.round(sizeDp * 0.40f);
            f.addView(new NovaIcon(activity, icon, fg), new FrameLayout.LayoutParams(dp(is), dp(is), Gravity.CENTER));
            f.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
            onTap(f, v -> onClick.run());
            return f;
        }

        private FrameLayout iconBadge(int icon, boolean active) {
            FrameLayout badge = new FrameLayout(activity);
            badge.setBackground(rounded(active ? GLOW : GLASS, 0, 999));
            badge.addView(new NovaIcon(activity, icon, active ? INK : WHITE),
                    new FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER));
            return badge;
        }

        private LinearLayout listRow(boolean selected) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(12), dp(10), dp(12), dp(10));
            r.setBackground(pressable(rounded(selected ? CARD_HI : CARD, selected ? 0x80F4EE7A : STROKE, 20), 20));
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
            TextView v = bodyText(value, T_LABEL, GLOW, 600);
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
            sw.setThumbTintList(new ColorStateList(states, new int[]{INK, WHITE}));
            sw.setTrackTintList(new ColorStateList(states, new int[]{GLOW, 0x66FFFFFF}));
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
            TextView value = displayText(label.label(progress), 20f, GLOW);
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
            thumb.setStroke(dp(4), INK);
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

        /** Dark translucent card with a faint light edge: static "frosted glass", no live blur. */
        private Drawable frosted() {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xB31A1A1E, 0x99101012});
            g.setCornerRadius(dp(22));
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
    // Music player (process-wide, main-thread only)
    // ==================================================================
    private static final class Music {
        static final class Track {
            final String title, subtitle, asset;
            final Uri uri;
            /** Jamendo radio only: stream URL plus attribution (artist, licence and its URL, track page). */
            final String stream, artist, license, licenseUrl, shareUrl;

            Track(String title, String subtitle, String asset, Uri uri) {
                this.title = title; this.subtitle = subtitle; this.asset = asset; this.uri = uri;
                this.stream = null; this.artist = null; this.license = null; this.licenseUrl = null; this.shareUrl = null;
            }

            Track(String title, String subtitle, String stream, String artist, String license,
                  String licenseUrl, String shareUrl) {
                this.title = title; this.subtitle = subtitle; this.asset = null; this.uri = null;
                this.stream = stream; this.artist = artist; this.license = license;
                this.licenseUrl = licenseUrl; this.shareUrl = shareUrl;
            }
        }

        private static Context app;
        private static MediaPlayer player;
        private static boolean prepared = false;     // player finished prepareAsync
        private static boolean startWhenPrepared = false;
        private static List<Track> cache;
        private static int index = 0;
        private static String currentKey;            // identity of the track at `index`
        private static boolean playing = false;
        private static AudioFocusRequest focusRequest;
        private static final List<Runnable> listeners = new ArrayList<>();
        // Jamendo radio queue (separate from the local list above).
        private static List<Track> radio = new ArrayList<>();
        private static int radioIndex = 0;
        private static boolean radioMode = false;

        static void init(Context c) { if (app == null) app = c.getApplicationContext(); }
        static void addListener(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }
        static void removeListener(Runnable r) { listeners.remove(r); }
        static boolean isPlaying() { return playing || (player != null && startWhenPrepared); }
        static int currentIndex() { return index; }
        static boolean isRadio() { return radioMode; }
        static void invalidate() { cache = null; }

        private static void notifyListeners() {
            for (Runnable r : new ArrayList<>(listeners)) {
                try { r.run(); } catch (Throwable t) { Log.w(TAG, "music listener", t); }
            }
        }

        static List<Track> tracks(Context c, SharedPreferences prefs) {
            if (cache != null) return cache;
            List<Track> out = new ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(
                    c.getAssets().open("nova_music/tracks.tsv"), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String[] p = line.split("\t");
                    if (p.length >= 3) out.add(new Track(p[1], "Nova original \u00b7 " + p[2], "nova_music/" + p[0], null));
                }
            } catch (Throwable t) {
                Log.w(TAG, "No bundled Nova beats", t);
            }
            for (String line : prefs.getString(KEY_USER_TRACKS, "").split("\n")) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                out.add(new Track(line.substring(tab + 1), "Your file", null, Uri.parse(line.substring(0, tab))));
            }
            cache = out;
            // Keep `index` on the same track when the list changes (e.g. a file above it was removed).
            int found = -1;
            if (currentKey != null) {
                for (int i = 0; i < out.size(); i++) {
                    if (currentKey.equals(key(out.get(i)))) { found = i; break; }
                }
            }
            if (found >= 0) {
                index = found;
            } else {
                if (index >= out.size()) index = 0;
                currentKey = out.isEmpty() ? null : key(out.get(index));
            }
            return out;
        }

        private static String key(Track t) {
            return t.asset != null ? "asset:" + t.asset : "uri:" + t.uri;
        }

        static Track current(Context c, SharedPreferences prefs) {
            if (radioMode && !radio.isEmpty()) return radio.get(Math.min(radioIndex, radio.size() - 1));
            List<Track> t = tracks(c, prefs);
            return t.isEmpty() ? null : t.get(Math.min(index, t.size() - 1));
        }

        static void toggle() {
            if (isPlaying()) pause();
            else if (player != null) resume();
            else restart();
        }

        static void next() {
            if (radioMode) { int n = radio.size(); if (n > 0) playRadio(radio, (radioIndex + 1) % n); return; }
            int n = size(); if (n > 0) play((index + 1) % n);
        }

        static void prev() {
            if (radioMode) { int n = radio.size(); if (n > 0) playRadio(radio, (radioIndex - 1 + n) % n); return; }
            int n = size(); if (n > 0) play((index - 1 + n) % n);
        }

        /** Starts the current track of whichever queue is active. */
        private static void restart() {
            if (radioMode && !radio.isEmpty()) playRadio(radio, radioIndex);
            else play(index);
        }

        /** Plays a Jamendo stream; the list becomes the radio queue. */
        static void playRadio(List<Track> list, int i) {
            if (app == null || list == null || list.isEmpty()) return;
            if (list != radio) radio = new ArrayList<>(list);
            radioIndex = Math.max(0, Math.min(i, radio.size() - 1));
            radioMode = true;
            start(radio.get(radioIndex));
        }

        private static int size() {
            return app == null ? 0 : tracks(app, app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)).size();
        }

        static void play(int i) {
            if (app == null) return;
            List<Track> list = tracks(app, app.getSharedPreferences(PREFS, Context.MODE_PRIVATE));
            if (list.isEmpty()) return;
            index = Math.max(0, Math.min(i, list.size() - 1));
            Track t = list.get(index);
            currentKey = key(t);
            radioMode = false;
            start(t);
        }

        private static void start(Track t) {
            release();
            if (!requestFocus()) {
                notifyListeners();
                return;
            }
            MediaPlayer mp = new MediaPlayer();
            player = mp;
            prepared = false;
            startWhenPrepared = true;
            try {
                mp.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build());
                if (t.stream != null) {
                    mp.setDataSource(t.stream);
                } else if (t.asset != null) {
                    try (AssetFileDescriptor fd = app.getAssets().openFd(t.asset)) {
                        mp.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                    }
                } else {
                    mp.setDataSource(app, t.uri);
                }
                mp.setOnPreparedListener(p -> {
                    if (player != p) return;
                    prepared = true;
                    // Paused (or the game started) while preparing: stay paused.
                    if (!startWhenPrepared) return;
                    startWhenPrepared = false;
                    p.start();
                    playing = true;
                    notifyListeners();
                });
                mp.setOnCompletionListener(p -> { if (player == p) next(); });
                mp.setOnErrorListener((p, what, extra) -> {
                    Log.w(TAG, "MediaPlayer error " + what + "/" + extra + " for " + t.title);
                    if (player == p) {
                        release();
                        Toast.makeText(app, "Can't play \u201c" + t.title + "\u201d", Toast.LENGTH_SHORT).show();
                        notifyListeners();
                    }
                    return true;
                });
                mp.prepareAsync();
            } catch (Throwable e) {
                Log.w(TAG, "Failed to play " + t.title, e);
                release();
                Toast.makeText(app, "Can't play \u201c" + t.title + "\u201d", Toast.LENGTH_SHORT).show();
            }
            notifyListeners();
        }

        static void pause() {
            boolean changed = isPlaying();
            startWhenPrepared = false;
            if (player != null && playing) {
                try { player.pause(); } catch (Throwable ignored) {}
            }
            playing = false;
            abandonFocus();
            if (changed) notifyListeners();
        }

        static void resume() {
            if (player == null) { restart(); return; }
            if (!requestFocus()) { notifyListeners(); return; }
            if (!prepared) {
                // Still preparing: start as soon as it is ready.
                startWhenPrepared = true;
                notifyListeners();
                return;
            }
            try {
                player.start();
                playing = true;
            } catch (Throwable t) {
                restart();
                return;
            }
            notifyListeners();
        }

        /** Frees the player and audio focus (the launcher is finishing). */
        static void shutdown() {
            release();
            notifyListeners();
        }

        static void stopIfPlaying(Track t) {
            if (radioMode) return;
            Track cur = cache != null && index < cache.size() ? cache.get(index) : null;
            if (cur != null && cur.uri != null && cur.uri.equals(t.uri)) {
                release();
                index = 0;
                currentKey = null;
                notifyListeners();
            }
        }

        private static void release() {
            if (player != null) {
                try { player.release(); } catch (Throwable ignored) {}
            }
            player = null;
            prepared = false;
            startWhenPrepared = false;
            playing = false;
            abandonFocus();
        }

        private static boolean requestFocus() {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return true;
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        // Deliver focus changes on the main thread: pause() touches the player and UI.
                        .setOnAudioFocusChangeListener(change -> {
                            if (change <= 0) pause();
                        }, new Handler(Looper.getMainLooper()))
                        .build();
            }
            return am.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }

        private static void abandonFocus() {
            if (app == null || focusRequest == null) return;
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) am.abandonAudioFocusRequest(focusRequest);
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
    // Jamendo radio (Creative Commons music, official API v3.0)
    // ==================================================================
    /**
     * Fetches Creative Commons tracks from Jamendo's public API
     * (https://developer.jamendo.com/v3.0/tracks) and hands their stream URLs to
     * MediaPlayer. Every track keeps its artist and licence for attribution.
     * The client id comes from BuildConfig.JAMENDO_CLIENT_ID (CI secret
     * JAMENDO_CLIENT_ID); without it the radio stays off.
     */
    static final class Radio {
        static final String API = "https://api.jamendo.com/v3.0/tracks/";
        /** Chip label -> Jamendo tag. */
        static final String[][] GENRES = {
                {"CHILL", "chillout"}, {"ELECTRONIC", "electronic"}, {"LOFI", "lofi"},
                {"ROCK", "rock"}, {"AMBIENT", "ambient"},
        };

        interface Callback { void done(List<Music.Track> tracks, String error); }

        private static final java.util.concurrent.ExecutorService io =
                java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "NovaRadio");
                    t.setDaemon(true);
                    return t;
                });
        private static final Handler main = new Handler(Looper.getMainLooper());
        private static int generation = 0;

        static String clientId() {
            String id = BuildConfig.JAMENDO_CLIENT_ID;
            return id == null ? "" : id.trim();
        }

        static boolean available() { return !clientId().isEmpty(); }

        /** tag or query: exactly one is non-null. Result arrives on the main thread; older requests are dropped. */
        static void fetch(String tag, String query, Callback cb) {
            final int gen = ++generation;
            final String id = clientId();
            io.execute(() -> {
                List<Music.Track> out = new ArrayList<>();
                String err = null;
                java.net.HttpURLConnection c = null;
                try {
                    StringBuilder u = new StringBuilder(API)
                            .append("?client_id=").append(enc(id))
                            .append("&format=json&limit=40&audioformat=mp32&include=licenses")
                            .append("&type=single+albumtrack");
                    if (tag != null) u.append("&fuzzytags=").append(enc(tag)).append("&boost=popularity_month");
                    if (query != null) u.append("&search=").append(enc(query));
                    c = (java.net.HttpURLConnection) java.net.URI.create(u.toString()).toURL().openConnection();
                    c.setConnectTimeout(10_000);
                    c.setReadTimeout(15_000);
                    c.setRequestProperty("Accept", "application/json");
                    int code = c.getResponseCode();
                    if (code != 200) throw new java.io.IOException("HTTP " + code);
                    String body;
                    try (java.io.InputStream in = c.getInputStream()) {
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int r;
                        while ((r = in.read(buf)) > 0) {
                            bo.write(buf, 0, r);
                            if (bo.size() > 4 * 1024 * 1024) throw new java.io.IOException("response too large");
                        }
                        body = new String(bo.toByteArray(), StandardCharsets.UTF_8);
                    }
                    JSONObject root = new JSONObject(body);
                    JSONObject headers = root.optJSONObject("headers");
                    if (headers != null && !"success".equals(headers.optString("status", "success"))) {
                        String m = headers.optString("error_message", "");
                        throw new java.io.IOException("Jamendo: " + (m.isEmpty() ? "request refused" : m));
                    }
                    JSONArray results = root.optJSONArray("results");
                    for (int i = 0; results != null && i < results.length(); i++) {
                        JSONObject t = results.optJSONObject(i);
                        if (t == null) continue;
                        String audio = t.optString("audio", "");
                        if (!audio.startsWith("https://") && !audio.startsWith("http://")) continue;
                        String name = t.optString("name", "Untitled");
                        String artist = t.optString("artist_name", "Unknown artist");
                        String ccUrl = t.optString("license_ccurl", "");
                        String license = licenseLabel(ccUrl, t.optJSONObject("licenses"));
                        out.add(new Music.Track(name, artist + " \u00b7 " + license + " \u00b7 Jamendo",
                                audio, artist, license, ccUrl, t.optString("shareurl", "")));
                    }
                    if (out.isEmpty()) err = "No tracks found";
                } catch (Throwable t) {
                    Log.w(TAG, "Jamendo request failed", t);
                    String m = t.getMessage();
                    err = m != null && m.startsWith("Jamendo: ") ? m
                            : "Radio is offline. Check your connection.";
                } finally {
                    if (c != null) c.disconnect();
                }
                final String e = err;
                main.post(() -> { if (gen == generation) cb.done(out, e); });
            });
        }

        /** "http://creativecommons.org/licenses/by-nc-sa/3.0/" -> "CC BY-NC-SA 3.0". */
        static String licenseLabel(String ccUrl, JSONObject flags) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("creativecommons\\.org/licenses/([a-z-]+)/([0-9.]+)")
                    .matcher(ccUrl == null ? "" : ccUrl);
            if (m.find()) return "CC " + m.group(1).toUpperCase(java.util.Locale.ROOT) + " " + m.group(2);
            if (ccUrl != null && ccUrl.contains("publicdomain")) return "CC0 / Public domain";
            if (flags != null) {
                StringBuilder sb = new StringBuilder("CC BY");
                if ("true".equals(flags.optString("ccnc"))) sb.append("-NC");
                if ("true".equals(flags.optString("ccnd"))) sb.append("-ND");
                if ("true".equals(flags.optString("ccsa"))) sb.append("-SA");
                return sb.toString();
            }
            return "Creative Commons";
        }

        private static String enc(String s) throws java.io.UnsupportedEncodingException {
            return java.net.URLEncoder.encode(s, "UTF-8");
        }
    }

    // ==================================================================
    // GPU detection + performance presets (process-wide, main thread except detection)
    // ==================================================================
    /**
     * Detects the GPU once per system build (GL_RENDERER from a throwaway 1x1 EGL pbuffer
     * context on a background thread; Build.SOC_MANUFACTURER / HARDWARE as fallback) and
     * maps it to a vendor and a rough tier. Presets only write upstream's own settings
     * (resolution scale, RAM, JVM args, sustained-performance, refresh rate) and the global
     * MobileGlues config (shader cache size), so the engine reads them as usual.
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
        private static final String KEY_NOVA_JVM = "perf_nova_jvm_args";

        // Resolution % by [preset][tier]; "about 70-80%" for shaders on mid-range GPUs.
        private static final int[][] RES = {{50, 60, 70}, {70, 80, 90}, {65, 75, 80}};
        // MobileGlues shader (GLSL translation) cache, MB, by preset.
        private static final int[] GLSL_CACHE = {64, 128, 256};
        // GC flags by preset; all are standard HotSpot product flags (Java 8 to 25).
        private static final String[] JVM = {
                "-XX:+UseG1GC -XX:MaxGCPauseMillis=50",
                "-XX:+UseG1GC -XX:MaxGCPauseMillis=40 -XX:+ParallelRefProcEnabled",
                "-XX:+UseG1GC -XX:MaxGCPauseMillis=30 -XX:+ParallelRefProcEnabled -XX:G1ReservePercent=20",
        };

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
                            + "Kopper Zink can use the bundled Turnip 26.2.3.";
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
            if (fresh) {
                // Settings and renderers are ready once MainActivity.onCreate has finished.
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
            if (vendor == VENDOR_ADRENO && num > 0) {
                if (num >= 730) tier = TIER_HIGH;
                else if (num >= 640) tier = TIER_MID;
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
                case SHADERS: return "steadier FPS with shader packs";
                default: return "smooth everyday play";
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
            return "Resolution " + resolutionFor(preset) + "%  \u00b7  " + ramFor(c, preset) + " MB  \u00b7  shader cache "
                    + GLSL_CACHE[preset] + " MB  \u00b7  "
                    + (preset == BALANCED ? "max refresh rate" : "sustained performance") + "  \u00b7  G1 GC, "
                    + (preset == BATTERY ? "50" : preset == BALANCED ? "40" : "30") + " ms pauses";
        }

        static void applyPreset(Context c, int preset) {
            if (preset < 0 || preset >= PRESETS.length) return;
            try {
                RendererSettings.INSTANCE.getResolutionRule().save(ResolutionRule.PERCENTAGE);
                RendererSettings.INSTANCE.getResolutionRatio().save(resolutionFor(preset));
            } catch (Throwable t) { Log.w(TAG, "preset: resolution", t); }
            try {
                GameSettings.INSTANCE.getRamAllocation().save(ramFor(c, preset));
            } catch (Throwable t) { Log.w(TAG, "preset: memory", t); }
            try {
                RendererSettings.INSTANCE.getSustainedPerformance().save(preset != BALANCED);
                RendererSettings.INSTANCE.getRequestMaxRefreshRate().save(preset == BALANCED);
            } catch (Throwable t) { Log.w(TAG, "preset: power", t); }
            putMgInt("maxGlslCacheSize", GLSL_CACHE[preset]);
            applyJvmArgs(preset);
            prefs.edit().putInt(KEY_PRESET, preset).apply();
            notifyListeners();
        }

        /** Only replaces JVM args that are empty or were written by an earlier Nova preset. */
        private static void applyJvmArgs(int preset) {
            try {
                String cur = GameSettings.INSTANCE.getJvmArgs().getValue();
                String ours = prefs.getString(KEY_NOVA_JVM, null);
                String now = cur == null ? "" : cur.trim();
                if (now.isEmpty() || now.equals(ours)) {
                    GameSettings.INSTANCE.getJvmArgs().save(JVM[preset]);
                    prefs.edit().putString(KEY_NOVA_JVM, JVM[preset]).apply();
                } else {
                    Log.i(TAG, "preset: keeping the user's own JVM arguments");
                }
            } catch (Throwable t) { Log.w(TAG, "preset: jvm args", t); }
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

                // Vulkan driver for Zink: the newer bundled Turnip on Adreno.
                if (gpu().vendor == VENDOR_ADRENO) {
                    String drv = RendererSettings.INSTANCE.getVulkanDriver().getValue();
                    if ("default turnip".equals(drv)) {
                        for (Driver d : DriverPluginManager.INSTANCE.getDriverList()) {
                            if (NovaDrivers.TURNIP_ID.equals(d.getId())) {
                                RendererSettings.INSTANCE.getVulkanDriver().save(d.getId());
                                break;
                            }
                        }
                    }
                }

                // Balanced preset, but only where upstream defaults are still in place.
                boolean resDefault = RendererSettings.INSTANCE.getResolutionRatio().getValue() == 100
                        && RendererSettings.INSTANCE.getResolutionRule().getValue() == ResolutionRule.PERCENTAGE;
                if (resDefault) RendererSettings.INSTANCE.getResolutionRatio().save(resolutionFor(BALANCED));
                if (GameSettings.INSTANCE.getRamAllocation().getValue() == null) {
                    GameSettings.INSTANCE.getRamAllocation().save(ramFor(app, BALANCED));
                }
                if (mgInt("maxGlslCacheSize") == null) putMgInt("maxGlslCacheSize", GLSL_CACHE[BALANCED]);
                applyJvmArgs(BALANCED);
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
     * follows required dependencies (Iris needs Sodium), downloads only from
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
                    String ln = norm(n);
                    if (ln.endsWith(".disabled")) continue;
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
                    installProject(v, item.slug, item.shader, mc, loader, k, installed, 0);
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

        /** Resolves and downloads one project (and its required dependencies for mods). */
        private static void installProject(Version v, String projectOrSlug, boolean shader, String mc, String loader,
                                           String busyKey, List<String> done, int depth) throws Exception {
            if (depth > 3) return;
            JSONObject ver = pickVersion(projectOrSlug, shader, mc, loader);
            if (ver == null) {
                throw new java.io.IOException("no build for " + (mc != null ? "Minecraft " + mc : "this version")
                        + (shader ? "" : " / " + loaderLabel(loader)) + " on Modrinth yet");
            }
            if (!shader) {
                JSONArray deps = ver.optJSONArray("dependencies");
                for (int i = 0; deps != null && i < deps.length(); i++) {
                    JSONObject dep = deps.optJSONObject(i);
                    if (dep == null || !"required".equals(dep.optString("dependency_type"))) continue;
                    String pid = dep.optString("project_id", "");
                    if (pid.isEmpty()) continue;
                    JSONObject proj = getJson(API + "project/" + enc(pid));
                    String depSlug = proj.optString("slug", pid);
                    Item known = find(depSlug);
                    if (known != null && isInstalled(v, depSlug, known.filePrefixes)) continue;
                    installProject(v, depSlug, false, mc, loader, busyKey, done, depth + 1);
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
            done.add(ver.optString("name", name));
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
        private static volatile boolean running = false;

        /**
         * Existing installs: copies the layout into upstream's layout folder once, unselected.
         * Fresh installs get it from upstream's own first-run unpack (default_layout.json is
         * the Nova Phone layout in this build), so nothing is added twice.
         */
        static void addNovaLayoutOnce(Context app) {
            SharedPreferences p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (p.getBoolean(KEY_DONE, false) || running) return;
            running = true;
            Thread th = new Thread(() -> {
                try {
                    int r = addIfMissing(app);
                    if (r >= 0) p.edit().putBoolean(KEY_DONE, true).apply();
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

        static String statusLine(Context c) {
            return "Frosted layout with an analog stick and thumb-reach jump, sneak and inventory. "
                    + "Select it in Controls; your own layouts are never changed.";
        }
    }

    // ==================================================================
    // Custom-drawn views
    // ==================================================================

    /**
     * Full-bleed hero art (original NovaLauncher artwork, assets/nova_art/nova_hero.webp)
     * with a soft scrim for legible white headlines and thin grid lines. On inner pages it
     * shows a frosted copy: the art downscaled once and drawn back up with filtering, then
     * darkened. Both bitmaps are made once off the main thread; drawing is two bitmap blits.
     * Reports size changes so the layout can switch between compact and wide and fit the headline.
     */
    private static final class Backdrop extends FrameLayout {
        interface SizeListener { void onSize(int w, int h); }

        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint scrim = new Paint();
        private final Rect src = new Rect();
        private final RectF dst = new RectF();
        private final SizeListener listener;
        private volatile Bitmap sharp, soft;
        private boolean dimmed = false;
        private boolean loading = false;
        private Shader shade;
        private int shadeH = -1;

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
            sharp = null;
            soft = null;
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w != ow || h != oh) post(() -> listener.onSize(w, h));
            if (w > 0 && h > 0 && sharp == null) loadArt(w, h);
        }

        private void loadArt(int w, int h) {
            if (loading) return;
            loading = true;
            final Context app = getContext().getApplicationContext();
            Thread th = new Thread(() -> {
                Bitmap s = null, f = null;
                try {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    try (java.io.InputStream in = app.getAssets().open(HERO_ASSET)) {
                        BitmapFactory.decodeStream(in, null, o);
                    }
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2;
                    BitmapFactory.Options o2 = new BitmapFactory.Options();
                    o2.inSampleSize = sample;
                    try (java.io.InputStream in = app.getAssets().open(HERO_ASSET)) {
                        s = BitmapFactory.decodeStream(in, null, o2);
                    }
                    if (s != null) {
                        // Cheap static blur: 1/16 scale, back up to 1/4, filtered both ways.
                        Bitmap tiny = Bitmap.createScaledBitmap(s, Math.max(8, s.getWidth() / 16),
                                Math.max(4, s.getHeight() / 16), true);
                        f = Bitmap.createScaledBitmap(tiny, Math.max(16, s.getWidth() / 4),
                                Math.max(8, s.getHeight() / 4), true);
                        if (tiny != f) tiny.recycle();
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Hero art unavailable", t);
                }
                final Bitmap fs = s, ff = f;
                post(() -> {
                    loading = false;
                    sharp = fs;
                    soft = ff;
                    invalidate();
                });
            }, "NovaArt");
            th.setDaemon(true);
            th.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            Bitmap b = dimmed && soft != null ? soft : sharp;
            if (b == null) {
                // Before the art is decoded: the sky's warm cream-to-gold.
                scrim.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xFF3A3728, 0xFF15140F}, null, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, scrim);
                scrim.setShader(null);
            } else {
                // Center-crop.
                float scale = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
                float sw = w / scale, sh = h / scale;
                int sx = Math.round((b.getWidth() - sw) / 2f), sy = Math.round((b.getHeight() - sh) * 0.45f);
                src.set(sx, sy, sx + Math.round(sw), sy + Math.round(sh));
                dst.set(0, 0, w, h);
                c.drawBitmap(b, src, dst, paint);
            }
            if (dimmed) {
                c.drawColor(0xC20E0E10);
            } else {
                // One scrim, strong at the top (headline, performance tile over the bright sky),
                // lighter through the middle, darkest at the bottom (copy and cards). Tuned so
                // white headline text stays above 3:1 and small copy near 4.5:1 on the art.
                if (shadeH != h) {
                    shadeH = h;
                    shade = new LinearGradient(0, 0, 0, h,
                            new int[]{0xCC0E0E10, 0x730E0E10, 0x8C0E0E10, 0xD90E0E10},
                            new float[]{0f, 0.42f, 0.52f, 1f}, Shader.TileMode.CLAMP);
                }
                scrim.setShader(shade);
                c.drawRect(0, 0, w, h, scrim);
                scrim.setShader(null);
            }
            // Thin grid lines (reference a): four columns inside the content padding + one rule.
            scrim.setColor(GRID);
            float density = getResources().getDisplayMetrics().density;
            float lw = Math.max(1f, density * 0.5f);
            float left = getPaddingLeft(), right = w - getPaddingRight();
            float span = right - left;
            for (int i = 0; i <= 4; i++) {
                float x = left + span * i / 4f;
                c.drawRect(x - lw / 2f, 0, x + lw / 2f, h, scrim);
            }
            float ruleY = getPaddingTop() + density * 54f;
            c.drawRect(0, ruleY, w, ruleY + lw, scrim);
        }
    }

    /** A filled circle, optionally with a small accent dot (wordmark mark, status dots). */
    private static final class DotMark extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int base, accent;

        DotMark(Context c, int base, int accent) {
            super(c);
            this.base = base;
            this.accent = accent;
        }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight());
            p.setColor(base);
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, s / 2f, p);
            if (accent != base) {
                p.setColor(accent);
                c.drawCircle(getWidth() / 2f + s * 0.22f, getHeight() / 2f - s * 0.22f, s * 0.2f, p);
            }
        }
    }

    /** Three small square dots in a ":." cluster: the orange accent from reference (a). */
    private static final class DotCluster extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        DotCluster(Context c, int color) {
            super(c);
            p.setColor(color);
        }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight());
            float d = s * 0.3f;
            float ox = (getWidth() - s) / 2f, oy = (getHeight() - s) / 2f;
            c.drawRect(ox, oy, ox + d, oy + d, p);
            c.drawRect(ox, oy + s - d, ox + d, oy + s, p);
            c.drawRect(ox + s - d, oy + (s - d) / 2f, ox + s, oy + (s + d) / 2f, p);
        }
    }

    /** Rounded bar visualizer that animates only while music plays. */
    private static final class Visualizer extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private boolean playing;

        Visualizer(Context c) { super(c); }

        void setPlaying(boolean on) {
            playing = on;
            invalidate();
        }

        @Override
        public void onVisibilityAggregated(boolean isVisible) {
            super.onVisibilityAggregated(isVisible);
            // The animation loop stops while hidden; restart it when shown again.
            if (isVisible) invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int bars = 12;
            float gap = w / bars, bw = gap * 0.55f;
            double t = System.nanoTime() / 1e9;
            for (int i = 0; i < bars; i++) {
                double v = playing
                        ? 0.25 + 0.75 * Math.abs(Math.sin(t * (2.1 + (i % 5) * 0.37) + i * 0.6))
                        : 0.14 + 0.08 * Math.abs(Math.sin(i * 0.9));
                float bh = (float) Math.max(bw, v * h);
                float x = i * gap + (gap - bw) / 2f;
                p.setColor(playing ? (i % 4 == 0 ? GLOW : WHITE) : 0x40FFFFFF);
                r.set(x, h - bh, x + bw, h);
                c.drawRoundRect(r, bw / 2f, bw / 2f, p);
            }
            if (playing && isShown()) postInvalidateOnAnimation();
        }
    }

    /** Clean outline icons on a 24-unit grid with round caps, drawn in one colour (original set). */
    static final class NovaIcon extends View {
        static final int HOME = 0, MUSIC = 1, INFO = 2, GRID = 3, USER = 4, CUBE = 5, PUZZLE = 6,
                GEAR = 7, PLAY = 8, PAUSE = 9, NEXT = 10, PREV = 11, CLOSE = 12, ARROW = 13,
                DOWN = 14, CHECK = 15, SPARK = 16;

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
