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
 *  - Visual style: near-black, Minecraft-green flat square buttons, purple accent
 *    bands, square corners, and the OFL "Press Start 2P" pixel font for headings.
 *
 * Licensed under GPL-3.0, like Zalith Launcher 2.
 */
package com.movtery.zalithlauncher.nova;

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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.net.Uri;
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
    private static final String PIXEL_FONT_ASSET = "nova_fonts/nova_pixel.ttf";
    /** Minecraft release the renderer picker marks support for (from each renderer's own version range). */
    static final String MC_HINT_VERSION = "26.3";

    // ------------------------------------------------------------------
    // Theme: near-black, Minecraft green, purple accent. Square corners only.
    // ------------------------------------------------------------------
    static final int BG = 0xFF0B0B0F;
    static final int SURFACE = 0xFF121218;
    static final int SURFACE_2 = 0xFF1A1A22;
    static final int SURFACE_3 = 0xFF262630;
    static final int GRID = 0x0DFFFFFF;
    static final int STROKE = 0x1FFFFFFF;
    static final int TEXT = 0xFFF4F4F6;
    static final int TEXT_2 = 0xFFA9A9B6;
    static final int TEXT_3 = 0xFF6C6C7A;
    static final int GREEN = 0xFF3DC21B;
    static final int GREEN_DARK = 0xFF2A8A12;
    static final int GREEN_SOFT = 0x263DC21B;
    static final int ON_GREEN = 0xFF07140A;
    static final int PURPLE = 0xFF7B4DFF;
    static final int PURPLE_TEXT = 0xFFA98BFF;
    static final int PURPLE_BAND = 0xFF2A1A4A;
    static final int DANGER = 0xFFFF5C5C;

    // Type scale (sp)
    static final float T_HERO = 30f;      // pixel font
    static final float T_HEADING = 20f;   // pixel font
    static final float T_PIXEL_LABEL = 10f;
    static final float T_PIXEL_CAPTION = 8f;
    static final float T_TITLE = 16f;
    static final float T_BODY = 14f;
    static final float T_LABEL = 13f;
    static final float T_CAPTION = 11f;

    private static Typeface pixelFont;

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

    static Typeface pixel(Context c) {
        if (pixelFont == null) {
            try {
                pixelFont = Typeface.createFromAsset(c.getAssets(), PIXEL_FONT_ASSET);
            } catch (Throwable t) {
                Log.w(TAG, "Pixel font missing, falling back to monospace", t);
                pixelFont = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
            }
        }
        return pixelFont;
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
        private ScreenBackStackViewModel navVm;

        // Auto show/hide bookkeeping (see tick()).
        private long upstreamHomeSince = 0L;
        private long suppressAutoUntil = 0L;
        private int ticks = 0;

        // Views refreshed from upstream state
        private TextView heroTitle, heroBody, statusText, playLabel, versionChipText;
        private TextView chipName, chipInitial;
        private View signInButton;
        private TextView statVersions, statRenderer, statMemory;
        private TextView npTitle, npSub;
        private NovaIcon npPlayIcon;
        private Visualizer npViz;
        private LinearLayout musicList, versionList, accountList, settingsBody;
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
        private Dialog activeDialog;
        private boolean disposed = false;
        private boolean paused = false;

        static final int PAGE_HOME = 0, PAGE_VERSIONS = 1, PAGE_ACCOUNTS = 2, PAGE_MODS = 3,
                PAGE_MUSIC = 4, PAGE_SETTINGS = 5;
        static final String[] PAGE_NAMES = {"HOME", "VERSIONS", "ACCOUNTS", "MODS", "MUSIC", "SETTINGS"};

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

            Music.init(activity.getApplicationContext());
            Sfx.init(activity.getApplicationContext());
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
            dismissDialog();
            if (pickMusic != null) pickMusic.unregister();
            backCallback.remove();
            try {
                activity.getSavedStateRegistry().unregisterSavedStateProvider(STATE_KEY);
            } catch (Throwable ignored) {}
            if (lifecycle != null) activity.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
            // The player is process-wide so it survives a recreate; free it when the launcher
            // really goes away.
            if (activity.isFinishing() && !activity.isChangingConfigurations()) Music.shutdown();
        }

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
                if (!visible) root.setVisibility(View.GONE);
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

            root = new Backdrop(activity, this::onRootWidthChanged);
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
                v.setPadding(dp(20) + l, dp(10) + t, dp(20) + r, dp(10) + b);
                return insets;
            });
            content.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.requestApplyInsets();

            Music.addListener(musicListener);
            rebuildContent();
        }

        private void onRootWidthChanged(int widthPx) {
            if (disposed) return;
            boolean nowCompact = widthPx / activity.getResources().getDisplayMetrics().density < 820;
            if (compact == null || compact != nowCompact) {
                compact = nowCompact;
                rebuildContent();
            }
        }

        private void rebuildContent() {
            if (root == null) return;
            boolean isCompact = compact != null && compact;
            root.removeAllViews();
            tabs.clear();
            versionSig = "";
            accountSig = "";

            LinearLayout col = vCol();
            root.addView(col, matchParent());
            col.addView(buildTopBar(isCompact), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
            View rule = new View(activity);
            rule.setBackgroundColor(STROKE);
            col.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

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

        // ---------------- Top bar ----------------
        private View buildTopBar(boolean isCompact) {
            LinearLayout bar = hRow();
            bar.setGravity(Gravity.CENTER_VERTICAL);

            LinearLayout brand = hRow();
            brand.setGravity(Gravity.CENTER_VERTICAL);
            brand.addView(new PixelLogo(activity), new LinearLayout.LayoutParams(dp(26), dp(26)));
            if (!isCompact) {
                brand.addView(space(10, 0));
                brand.addView(pixelText("NOVA", 13f, TEXT));
            }
            onTap(brand, v -> showPage(PAGE_HOME));
            bar.addView(brand);
            bar.addView(space(isCompact ? 12 : 28, 0));

            HorizontalScrollView hs = new HorizontalScrollView(activity);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout tabRow = hRow();
            tabRow.setGravity(Gravity.CENTER_VERTICAL);
            for (int i = 0; i < PAGE_NAMES.length; i++) {
                final int page = i;
                TextView tab = pixelText(PAGE_NAMES[i], isCompact ? 8f : 9f, TEXT_2);
                tab.setGravity(Gravity.CENTER);
                tab.setPadding(dp(isCompact ? 8 : 12), 0, dp(isCompact ? 8 : 12), 0);
                tab.setMinHeight(dp(52));
                tab.setTag(page);
                onTap(tab, v -> showPage(page));
                tabs.add(tab);
                tabRow.addView(tab, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)));
            }
            hs.addView(tabRow);
            bar.addView(hs, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            bar.addView(space(10, 0));

            // Account chip
            LinearLayout chip = hRow();
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(4), dp(4), dp(isCompact ? 4 : 12), dp(4));
            chip.setBackground(pressable(box(SURFACE_2, STROKE)));
            chipInitial = pixelText("+", 10f, TEXT);
            chipInitial.setGravity(Gravity.CENTER);
            chipInitial.setBackground(box(PURPLE, 0));
            chip.addView(chipInitial, new LinearLayout.LayoutParams(dp(30), dp(30)));
            chipName = text("", T_LABEL, TEXT, true);
            chipName.setMaxWidth(dp(150));
            chipName.setSingleLine(true);
            chipName.setEllipsize(TextUtils.TruncateAt.END);
            if (!isCompact) {
                chip.addView(space(10, 0));
                chip.addView(chipName);
            }
            onTap(chip, v -> showPage(PAGE_ACCOUNTS));
            addPressScale(chip);
            bar.addView(chip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
            return bar;
        }

        private void showPage(int page) { showPage(page, true); }

        private void showPage(int page, boolean animate) {
            currentPage = page;
            if (pageHost == null) return;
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
                tab.setTextColor(active ? TEXT : TEXT_2);
                tab.setBackground(active ? underline(GREEN) : pressable(box(Color.TRANSPARENT, 0)));
            }
            switch (page) {
                case PAGE_VERSIONS: versionSig = ""; refreshVersionList(); break;
                case PAGE_ACCOUNTS: accountSig = ""; refreshAccountList(); break;
                case PAGE_MUSIC: ensureRadioLoaded(); rebuildMusicList(); break;
                case PAGE_SETTINGS: rebuildSettings(); break;
                default: break;
            }
        }

        // ---------------- Home ----------------
        private View buildHomePage(boolean isCompact) {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);

            LinearLayout hero = hRow();
            hero.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout left = vCol();
            left.setPadding(0, dp(isCompact ? 14 : 22), 0, dp(14));

            TextView cap = pixelText("JAVA EDITION LAUNCHER", T_PIXEL_CAPTION, PURPLE_TEXT);
            left.addView(cap);
            left.addView(space(0, 12));
            heroTitle = pixelText("READY TO\nPLAY.", isCompact ? 22f : T_HERO, TEXT);
            heroTitle.setLineSpacing(dp(isCompact ? 8 : 10), 1f);
            left.addView(heroTitle);
            left.addView(space(0, 12));
            heroBody = text("", T_BODY, TEXT_2, false);
            heroBody.setMaxWidth(dp(420));
            left.addView(heroBody);
            left.addView(space(0, 16));

            LinearLayout buttons = hRow();
            buttons.setGravity(Gravity.CENTER_VERTICAL);
            View play = greenButton("PLAY", true, this::play);
            playLabel = (TextView) ((ViewGroup) play).getChildAt(0);
            buttons.addView(play, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
            buttons.addView(space(10, 0));

            LinearLayout verChip = hRow();
            verChip.setGravity(Gravity.CENTER_VERTICAL);
            verChip.setPadding(dp(12), 0, dp(12), 0);
            verChip.setBackground(pressable(box(SURFACE_2, STROKE)));
            verChip.addView(new NovaIcon(activity, NovaIcon.CUBE, GREEN), new LinearLayout.LayoutParams(dp(16), dp(16)));
            verChip.addView(space(8, 0));
            versionChipText = text("", T_LABEL, TEXT, true);
            versionChipText.setSingleLine(true);
            versionChipText.setMaxWidth(dp(isCompact ? 120 : 180));
            versionChipText.setEllipsize(TextUtils.TruncateAt.END);
            verChip.addView(versionChipText);
            verChip.addView(space(6, 0));
            verChip.addView(new NovaIcon(activity, NovaIcon.DOWN, TEXT_2), new LinearLayout.LayoutParams(dp(12), dp(12)));
            onTap(verChip, v -> showVersionPicker());
            addPressScale(verChip);
            buttons.addView(verChip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
            left.addView(buttons);
            left.addView(space(0, 14));

            LinearLayout status = hRow();
            status.setGravity(Gravity.CENTER_VERTICAL);
            View dot = new View(activity);
            dot.setBackground(box(PURPLE, 0));
            status.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));
            status.addView(space(8, 0));
            statusText = text("", T_LABEL, TEXT_2, false);
            statusText.setSingleLine(true);
            statusText.setEllipsize(TextUtils.TruncateAt.END);
            status.addView(statusText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            left.addView(status);
            signInButton = outlineButton("SIGN IN WITH MICROSOFT", this::openMicrosoftLogin);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            slp.topMargin = dp(10);
            left.addView(signInButton, slp);

            hero.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
            hero.addView(new HeroArt(activity), new LinearLayout.LayoutParams(0, dp(isCompact ? 230 : 270), 1f));
            col.addView(hero);
            col.addView(space(0, 14));

            col.addView(buildRadioBand(isCompact));
            col.addView(space(0, 14));

            // Stat tiles: quick facts that jump to the page that changes them.
            LinearLayout stats = hRow();
            statVersions = statTile(stats, "VERSIONS", () -> showPage(PAGE_VERSIONS));
            stats.addView(space(10, 0));
            statRenderer = statTile(stats, "RENDERER", () -> showPage(PAGE_SETTINGS));
            stats.addView(space(10, 0));
            statMemory = statTile(stats, "MEMORY", () -> showPage(PAGE_SETTINGS));
            col.addView(stats);
            col.addView(space(0, 10));
            return scroll;
        }

        private TextView statTile(LinearLayout parent, String label, Runnable onClick) {
            LinearLayout t = vCol();
            t.setPadding(dp(14), dp(12), dp(14), dp(12));
            t.setBackground(pressable(box(SURFACE, STROKE)));
            t.addView(pixelText(label, T_PIXEL_CAPTION, TEXT_3));
            t.addView(space(0, 8));
            TextView v = text("", T_TITLE, TEXT, true);
            v.setSingleLine(true);
            v.setEllipsize(TextUtils.TruncateAt.END);
            t.addView(v);
            onTap(t, x -> onClick.run());
            addPressScale(t);
            parent.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return v;
        }

        /** The purple section band from the design: Nova radio (the music player). */
        private View buildRadioBand(boolean isCompact) {
            LinearLayout band = hRow();
            band.setGravity(Gravity.CENTER_VERTICAL);
            band.setPadding(dp(18), dp(16), dp(18), dp(16));
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{PURPLE_BAND, 0xFF1A1030});
            band.setBackground(bg);

            LinearLayout words = vCol();
            words.addView(pixelText("NOVA RADIO", T_PIXEL_CAPTION, PURPLE_TEXT));
            words.addView(space(0, 10));
            npTitle = pixelText("", isCompact ? 13f : 16f, PURPLE_TEXT);
            npTitle.setSingleLine(true);
            npTitle.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(npTitle);
            words.addView(space(0, 8));
            npSub = text("", T_CAPTION, TEXT_2, false);
            npSub.setSingleLine(true);
            words.addView(npSub);
            band.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            npViz = new Visualizer(activity);
            band.addView(npViz, new LinearLayout.LayoutParams(dp(isCompact ? 70 : 140), dp(40)));
            band.addView(space(14, 0));
            band.addView(iconButton(NovaIcon.PREV, SURFACE_2, TEXT, 38, Music::prev));
            band.addView(space(8, 0));
            FrameLayout playBtn = iconButton(NovaIcon.PLAY, GREEN, ON_GREEN, 42, Music::toggle);
            npPlayIcon = (NovaIcon) playBtn.getChildAt(0);
            band.addView(playBtn);
            band.addView(space(8, 0));
            band.addView(iconButton(NovaIcon.NEXT, SURFACE_2, TEXT, 38, Music::next));
            band.addView(space(8, 0));
            band.addView(iconButton(NovaIcon.MUSIC, Color.TRANSPARENT, PURPLE_TEXT, 38, () -> showPage(PAGE_MUSIC)));
            return band;
        }

        // ---------------- Versions ----------------
        private View buildVersionsPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("INSTALLED", "VERSIONS.",
                    "Pick the version Play starts. Installing uses the launcher's own installer "
                            + "(vanilla, Fabric, Forge, NeoForge, Quilt, OptiFine).",
                    greenButton("INSTALL NEW", true, this::openInstaller),
                    outlineButton("MANAGE", this::openVersions)));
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
                versionList.addView(emptyCard("No versions installed yet. Tap INSTALL NEW to add one."));
                return;
            }
            for (Version v : versions) {
                final String name = v.getVersionName();
                boolean sel = cur != null && name.equals(cur.getVersionName());
                LinearLayout r = listRow(sel);
                r.addView(iconBadge(NovaIcon.CUBE, sel), new LinearLayout.LayoutParams(dp(36), dp(36)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = text(name, T_BODY, TEXT, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                w.addView(text(!v.isValid() ? "Needs repair - open its settings"
                        : sel ? "Selected - Play starts this version" : "Tap to select", T_CAPTION,
                        !v.isValid() ? DANGER : TEXT_2, false));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (sel) r.addView(tag("SELECTED", GREEN));
                r.addView(space(10, 0));
                r.addView(smallButton("SETTINGS", () -> openVersionSettings(v)));
                onTap(r, x -> {
                    if (!v.isValid()) { openVersionSettings(v); return; }
                    selectVersion(name);
                });
                addPressScale(r);
                versionList.addView(r);
                versionList.addView(space(0, 8));
            }
        }

        // ---------------- Accounts ----------------
        private View buildAccountsPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("PROFILE", "ACCOUNTS.",
                    "Playing needs a Microsoft account that owns Minecraft: Java Edition "
                            + "(included with Java & Bedrock Edition for PC). Sign-in uses the "
                            + "official Microsoft login.",
                    greenButton("ADD MICROSOFT ACCOUNT", true, this::openMicrosoftLogin),
                    outlineButton("SKINS & MORE", this::openAccounts)));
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
                accountList.addView(emptyCard("No account yet. Tap ADD MICROSOFT ACCOUNT to sign in."));
                return;
            }
            for (Account a : accounts) {
                boolean sel = cur != null && cur.getUniqueUUID().equals(a.getUniqueUUID());
                LinearLayout r = listRow(sel);
                String name = a.getUsername();
                TextView av = pixelText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(), 12f, TEXT);
                av.setGravity(Gravity.CENTER);
                av.setBackground(box(sel ? PURPLE : SURFACE_3, 0));
                r.addView(av, new LinearLayout.LayoutParams(dp(36), dp(36)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = text(name, T_BODY, TEXT, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                w.addView(text(accountKind(a) + (sel ? " - in use" : " - tap to use"), T_CAPTION, TEXT_2, false));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (sel) r.addView(tag("IN USE", GREEN));
                r.addView(space(10, 0));
                r.addView(smallButton("SIGN OUT", () -> confirmSignOut(a)));
                onTap(r, x -> {
                    try {
                        AccountsManager.INSTANCE.setCurrentAccount(a);
                    } catch (Throwable t) {
                        Log.e(TAG, "setCurrentAccount failed", t);
                    }
                    handler.postDelayed(this::refreshState, 150);
                });
                addPressScale(r);
                accountList.addView(r);
                accountList.addView(space(0, 8));
            }
        }

        private void confirmSignOut(Account a) {
            showConfirm("SIGN OUT?",
                    "Remove " + a.getUsername() + " from this launcher? You can sign in again any time.",
                    "SIGN OUT", () -> {
                        try {
                            AccountsManager.INSTANCE.deleteAccount(a);
                        } catch (Throwable t) {
                            Log.e(TAG, "deleteAccount failed", t);
                            toast("Couldn't sign out");
                        }
                        handler.postDelayed(this::refreshState, 400);
                    });
        }

        // ---------------- Mods ----------------
        private View buildModsPage(boolean isCompact) {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("MODRINTH & CURSEFORGE", "MODS.",
                    "Search and install add-ons straight into a version. Downloads use the "
                            + "launcher's built-in Modrinth and CurseForge browser.", null, null));

            View[] cards = {
                    modCard(NovaIcon.PUZZLE, "MODS", "Fabric, Forge, Quilt & NeoForge mods",
                            () -> openDownload(nav().getDownloadModScreen())),
                    modCard(NovaIcon.GRID, "MODPACKS", "Ready-made packs, one tap install",
                            () -> openDownload(nav().getDownloadModPackScreen())),
                    modCard(NovaIcon.CUBE, "RESOURCE PACKS", "Textures, sounds & fonts",
                            () -> openDownload(nav().getDownloadResourcePackScreen())),
                    modCard(NovaIcon.SPARK, "SHADERS", "Iris / OptiFine shader packs",
                            () -> openDownload(nav().getDownloadShadersScreen())),
            };
            int perRow = isCompact ? 2 : 4;
            for (int i = 0; i < cards.length; i += perRow) {
                LinearLayout r = hRow();
                for (int j = 0; j < perRow; j++) {
                    if (j > 0) r.addView(space(10, 0));
                    View c = i + j < cards.length ? cards[i + j] : new View(activity);
                    r.addView(c, new LinearLayout.LayoutParams(0, dp(132), 1f));
                }
                if (i > 0) col.addView(space(0, 10));
                col.addView(r);
            }
            col.addView(space(0, 10));
            return scroll;
        }

        private View modCard(int icon, String title, String sub, Runnable onClick) {
            LinearLayout c = vCol();
            c.setPadding(dp(16), dp(16), dp(16), dp(14));
            c.setBackground(pressable(box(SURFACE, STROKE)));
            c.addView(iconBadge(icon, false), new LinearLayout.LayoutParams(dp(36), dp(36)));
            View filler = new View(activity);
            c.addView(filler, new LinearLayout.LayoutParams(1, 0, 1f));
            c.addView(pixelText(title, T_PIXEL_LABEL, TEXT));
            c.addView(space(0, 6));
            TextView s = text(sub, T_CAPTION, TEXT_2, false);
            s.setMaxLines(2);
            s.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(s);
            onTap(c, v -> onClick.run());
            addPressScale(c);
            return c;
        }

        // ---------------- Music ----------------
        private View buildMusicPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(pageHeader("NOVA RADIO", "MUSIC.",
                    "Creative Commons radio from Jamendo, original Nova beats, or your own audio files. "
                            + "Music pauses when the game starts.",
                    greenButton("ADD FILES", false, () -> {
                        try {
                            pickMusic.launch(new String[]{"audio/*"});
                        } catch (Throwable t) {
                            toast("No file picker available");
                        }
                    }), null));
            col.addView(buildRadioSection());
            col.addView(sectionLabel("BEATS & YOUR FILES"));
            musicList = vCol();
            col.addView(musicList);
            return scroll;
        }

        // ---------------- Jamendo radio ----------------
        private View buildRadioSection() {
            LinearLayout sec = vCol();
            sec.addView(sectionLabel("JAMENDO RADIO"));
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
                TextView chip = pixelText(label, 7f, TEXT_2);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(12), 0, dp(12), 0);
                chip.setTag(label);
                onTap(chip, v -> {
                    radioChip = label;
                    loadRadio(tag, null);
                });
                addPressScale(chip);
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
            radioSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, T_LABEL);
            radioSearch.setPadding(dp(12), 0, dp(12), 0);
            radioSearch.setBackground(box(SURFACE_2, STROKE));
            radioSearch.setOnEditorActionListener((v, actionId, e) -> {
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    Sfx.click();
                    submitRadioSearch();
                    return true;
                }
                return false;
            });
            search.addView(radioSearch, new LinearLayout.LayoutParams(0, dp(38), 1f));
            search.addView(space(8, 0));
            View go = smallButton("SEARCH", this::submitRadioSearch);
            search.addView(go, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
            sec.addView(search);
            sec.addView(space(0, 10));

            radioStatus = text("", T_CAPTION, TEXT_2, false);
            sec.addView(radioStatus);
            radioList = vCol();
            sec.addView(radioList);
            TextView credit = text("Music streamed from Jamendo under Creative Commons licences. "
                    + "Each track shows its artist and licence; tap LICENCE to read it.", T_CAPTION, TEXT_3, false);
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
                chip.setTextColor(on ? ON_GREEN : TEXT_2);
                chip.setBackground(pressable(box(on ? GREEN : SURFACE_2, on ? 0 : STROKE)));
            }
            if (radioList == null || radioStatus == null) return;
            radioList.removeAllViews();
            if (radioLoading) {
                radioStatus.setText("Tuning in…");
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
                FrameLayout badge = new FrameLayout(activity);
                badge.setBackground(box(current ? GREEN : SURFACE_3, 0));
                badge.addView(new NovaIcon(activity, playing ? NovaIcon.PAUSE : NovaIcon.PLAY,
                        current ? ON_GREEN : TEXT_2), new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
                r.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = text(t.title, T_BODY, current ? GREEN : TEXT, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                TextView by = text(t.artist, T_CAPTION, TEXT_2, false);
                by.setSingleLine(true);
                by.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(by);
                w.addView(space(0, 3));
                w.addView(text(t.license, T_CAPTION, PURPLE_TEXT, false));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String licenceLink = t.licenseUrl != null && !t.licenseUrl.isEmpty() ? t.licenseUrl : t.shareUrl;
                if (licenceLink != null && !licenceLink.isEmpty()) {
                    r.addView(space(8, 0));
                    r.addView(smallButton("LICENCE", () -> openUrl(licenceLink)));
                }
                onTap(r, v -> {
                    if (Music.isRadio() && Music.current(activity, prefs) == t) Music.toggle();
                    else Music.playRadio(radioResults, idx);
                });
                addPressScale(r);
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
                FrameLayout badge = new FrameLayout(activity);
                badge.setBackground(box(current ? GREEN : SURFACE_3, 0));
                badge.addView(new NovaIcon(activity, playing ? NovaIcon.PAUSE : NovaIcon.PLAY,
                        current ? ON_GREEN : TEXT_2), new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
                r.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = text(t.title, T_BODY, current ? GREEN : TEXT, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                w.addView(text(t.subtitle, T_CAPTION, TEXT_2, false));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (t.uri != null) {
                    r.addView(iconButton(NovaIcon.CLOSE, Color.TRANSPARENT, TEXT_3, 34,
                            () -> removeUserTrack(t)));
                }
                onTap(r, v -> {
                    if (!Music.isRadio() && Music.currentIndex() == idx) Music.toggle(); else Music.play(idx);
                });
                addPressScale(r);
                musicList.addView(r);
                musicList.addView(space(0, 8));
            }
            if (tracks.isEmpty()) {
                musicList.addView(emptyCard("No music yet. Tap ADD FILES to pick audio from your device."));
            }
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
            col.addView(pageHeader("ENGINE", "SETTINGS.",
                    "The settings that matter most. Everything else is under Advanced.", null, null));
            settingsBody = vCol();
            col.addView(settingsBody);
            return scroll;
        }

        /** Rebuilt every time the page opens so it always shows the engine's current values. */
        private void rebuildSettings() {
            if (settingsBody == null) return;
            settingsBody.removeAllViews();

            // GAME
            settingsBody.addView(sectionLabel("GAME"));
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
            settingsBody.addView(sectionLabel("GRAPHICS"));
            LinearLayout gfx = card();
            gfx.addView(valueRow("Renderer", "Global default; a version can override it. "
                            + MC_HINT_VERSION + "+ marks renderers that run Minecraft " + MC_HINT_VERSION,
                    rendererLabel(), this::showRendererPicker));
            gfx.addView(divider());
            gfx.addView(resolutionSlider());
            settingsBody.addView(gfx);

            // SOUND
            settingsBody.addView(sectionLabel("SOUND"));
            LinearLayout snd = card();
            snd.addView(switchRow("Button sounds",
                    Sfx.usingGameSound()
                            ? "A click on every button, using your game's own click sound"
                            : "A click on every button. Uses the game's click once its sounds are downloaded",
                    Sfx.enabled(), Sfx::setEnabled));
            settingsBody.addView(snd);

            // MORE
            settingsBody.addView(sectionLabel("MORE"));
            LinearLayout more = card();
            more.addView(linkRow("Controls & gamepad", "Touch controls, layouts and gamepad mapping",
                    () -> openSettings(NormalNavKey.Settings.Control.INSTANCE)));
            more.addView(divider());
            more.addView(linkRow("Java runtimes", "Install or remove Java runtimes",
                    () -> openSettings(NormalNavKey.Settings.JavaManager.INSTANCE)));
            more.addView(divider());
            more.addView(linkRow("Advanced settings", "Every engine option: renderer tuning, launcher, game",
                    () -> openSettings(null)));
            settingsBody.addView(more);

            // ABOUT (Appropriate Legal Notices, GPL-3.0 section 5(d))
            settingsBody.addView(sectionLabel("ABOUT"));
            LinearLayout about = card();
            about.setPadding(dp(18), dp(16), dp(18), dp(16));
            LinearLayout top = hRow();
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(new PixelLogo(activity), new LinearLayout.LayoutParams(dp(36), dp(36)));
            top.addView(space(14, 0));
            LinearLayout w = vCol();
            w.addView(pixelText("NOVALAUNCHER", T_PIXEL_LABEL, TEXT));
            w.addView(space(0, 6));
            w.addView(text("Version " + appVersion(), T_CAPTION, TEXT_2, false));
            top.addView(w);
            about.addView(top);
            about.addView(space(0, 12));
            about.addView(text("Built on ZalithLauncher2 (GPL-3.0) by MovTery and contributors. "
                    + "NovaLauncher is a modified version, also licensed under the GNU GPL v3, and "
                    + "comes with no warranty. Pixel font: Press Start 2P by CodeMan38 (SIL OFL 1.1).",
                    T_LABEL, TEXT_2, false));
            about.addView(space(0, 6));
            about.addView(text("Minecraft is a trademark of Mojang Studios. NovaLauncher is not "
                    + "affiliated with Mojang or Microsoft.", T_CAPTION, TEXT_3, false));
            about.addView(space(0, 12));
            LinearLayout links = hRow();
            links.addView(smallButton("SOURCE CODE", () -> openUrl(SOURCE_URL)));
            links.addView(space(8, 0));
            links.addView(smallButton("GPL-3.0", () -> openUrl(LICENSE_URL)));
            links.addView(space(8, 0));
            links.addView(smallButton("OPEN SOURCE LICENSES",
                    () -> openSettings(NormalNavKey.Settings.AboutInfo.INSTANCE)));
            HorizontalScrollView hs = new HorizontalScrollView(activity);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(links);
            about.addView(hs);
            about.addView(space(0, 8));
            TextView upstream = text("Upstream project: " + UPSTREAM_URL, T_CAPTION, TEXT_3, false);
            onTap(upstream, v -> openUrl(UPSTREAM_URL));
            about.addView(upstream);
            settingsBody.addView(about);
            settingsBody.addView(space(0, 12));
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
            return sliderRow("Resolution scale", "Lower is faster, higher is sharper",
                    (300 - min) / step, (Math.min(Math.max(value, min), 300) - min) / step,
                    p -> (min + p * step) + "%",
                    p -> {
                        try {
                            RendererSettings.INSTANCE.getResolutionRule().save(ResolutionRule.PERCENTAGE);
                            RendererSettings.INSTANCE.getResolutionRatio().save(min + p * step);
                        } catch (Throwable t) {
                            Log.e(TAG, "save resolution failed", t);
                        }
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
            if (all.isEmpty()) {
                toast("No renderers found");
                return;
            }
            List<String> labels = new ArrayList<>();
            List<String> badges = new ArrayList<>();
            int sel = -1;
            for (int i = 0; i < all.size(); i++) {
                labels.add(all.get(i).getRendererName());
                badges.add(supportsHintVersion(all.get(i)) ? MC_HINT_VERSION + "+" : null);
                if (all.get(i).getUniqueIdentifier().equals(current)) sel = i;
            }
            final List<RendererInterface> list = all;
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
            if (heroTitle == null) return;
            Account acc = currentAccount();
            Version v = currentVersion();
            int count = installedVersions().size();

            if (acc != null) {
                String name = acc.getUsername();
                chipName.setText(name);
                chipInitial.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
                signInButton.setVisibility(View.GONE);
            } else {
                chipName.setText("Sign in");
                chipInitial.setText("+");
                signInButton.setVisibility(View.VISIBLE);
            }

            if (v == null) {
                heroTitle.setText("PICK A\nVERSION.");
                heroBody.setText("Install a Minecraft version to get started. Vanilla, Fabric, Forge, "
                        + "NeoForge and Quilt are all one tap away.");
                playLabel.setText("INSTALL");
                versionChipText.setText(count > 0 ? "Choose version" : "No version");
            } else {
                heroTitle.setText(acc != null ? "READY TO\nPLAY." : "SIGN IN\nTO PLAY.");
                heroBody.setText(acc != null
                        ? "Minecraft: Java Edition in your pocket. Pick a version, tweak your mods, and jump in."
                        : "Sign in with the Microsoft account that owns Minecraft: Java Edition, then hit Play.");
                playLabel.setText("PLAY");
                versionChipText.setText(v.getVersionName());
            }

            StringBuilder st = new StringBuilder();
            st.append(acc != null ? accountKind(acc) + " as " + acc.getUsername() : "Not signed in");
            st.append("  \u00b7  ").append(count).append(count == 1 ? " version" : " versions");
            st.append("  \u00b7  ").append(acc != null && v != null ? "Ready" : "Setup needed");
            statusText.setText(st.toString());

            statVersions.setText(count + " installed");
            statRenderer.setText(rendererLabel());
            try {
                statMemory.setText(_NumbersKt.getOrMin(GameSettings.INSTANCE.getRamAllocation()) + " MB");
            } catch (Throwable t) {
                statMemory.setText("-");
            }

            if (currentPage == PAGE_VERSIONS) refreshVersionList();
            if (currentPage == PAGE_ACCOUNTS) refreshAccountList();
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
            handler.postDelayed(this::refreshState, 200);
        }

        private void refreshMusicViews() {
            if (npTitle == null) return;
            Music.Track t = Music.current(activity, prefs);
            npTitle.setText(t != null ? t.title.toUpperCase() : "NO MUSIC");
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
        // Dialogs (square, dark)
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
                w.setLayout(dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT);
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
            box.setBackground(box(SURFACE, STROKE));
            box.setPadding(dp(18), dp(18), dp(18), dp(14));
            box.addView(pixelText(title, T_PIXEL_LABEL, TEXT));
            box.addView(space(0, 14));
            LinearLayout list = vCol();
            final Dialog[] holder = new Dialog[1];
            for (int i = 0; i < labels.size(); i++) {
                final int idx = i;
                boolean sel = i == selected;
                LinearLayout r = hRow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(14), 0, dp(14), 0);
                r.setMinimumHeight(dp(46));
                r.setBackground(pressable(box(sel ? GREEN_SOFT : SURFACE_2, sel ? GREEN : 0)));
                TextView tv = text(labels.get(i), T_BODY, sel ? TEXT : TEXT_2, sel);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                r.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String badge = badges != null && i < badges.size() ? badges.get(i) : null;
                if (badge != null) {
                    r.addView(space(8, 0));
                    r.addView(tag(badge, GREEN));
                    r.addView(space(8, 0));
                }
                if (sel) r.addView(new NovaIcon(activity, NovaIcon.CHECK, GREEN), new LinearLayout.LayoutParams(dp(16), dp(16)));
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
            holder[0] = newDialog(box, 400);
            holder[0].show();
        }

        private void showConfirm(String title, String message, String confirm, Runnable onConfirm) {
            if (disposed || activity.isFinishing()) return;
            LinearLayout box = vCol();
            box.setBackground(box(SURFACE, STROKE));
            box.setPadding(dp(20), dp(20), dp(20), dp(16));
            box.addView(pixelText(title, T_PIXEL_LABEL, TEXT));
            box.addView(space(0, 12));
            box.addView(text(message, T_BODY, TEXT_2, false));
            box.addView(space(0, 18));
            LinearLayout foot = hRow();
            foot.setGravity(Gravity.END);
            final Dialog[] holder = new Dialog[1];
            foot.addView(smallButton("CANCEL", () -> holder[0].dismiss()));
            foot.addView(space(8, 0));
            TextView ok = pixelText(confirm, T_PIXEL_CAPTION, Color.WHITE);
            ok.setGravity(Gravity.CENTER);
            ok.setPadding(dp(14), 0, dp(14), 0);
            ok.setMinHeight(dp(34));
            ok.setBackground(pressable(box(DANGER, 0)));
            onTap(ok, v -> { holder[0].dismiss(); onConfirm.run(); });
            foot.addView(ok, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
            box.addView(foot);
            holder[0] = newDialog(box, 380);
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
            s.setPadding(0, dp(12), 0, dp(4));
            return s;
        }

        private TextView text(String s, float sp, int color, boolean bold) {
            TextView t = new TextView(activity);
            t.setText(s);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            t.setTextColor(color);
            t.setTypeface(bold ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT);
            t.setIncludeFontPadding(false);
            t.setLineSpacing(dp(3), 1f);
            return t;
        }

        /** Pixel display font, always upper case. */
        private TextView pixelText(String s, float sp, int color) {
            TextView t = new TextView(activity);
            t.setAllCaps(true);
            t.setText(s);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            t.setTextColor(color);
            t.setTypeface(pixel(activity));
            t.setIncludeFontPadding(false);
            t.setLineSpacing(dp(4), 1f);
            return t;
        }

        private View pageHeader(String caption, String title, String body, View primary, View secondary) {
            LinearLayout h = vCol();
            h.setPadding(0, dp(8), 0, dp(16));
            h.addView(pixelText(caption, T_PIXEL_CAPTION, PURPLE_TEXT));
            h.addView(space(0, 10));
            LinearLayout row = hRow();
            row.setGravity(Gravity.BOTTOM);
            LinearLayout words = vCol();
            words.addView(pixelText(title, T_HEADING, TEXT));
            words.addView(space(0, 10));
            TextView b = text(body, T_LABEL, TEXT_2, false);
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

        /** Flat square Minecraft-green button with a darker bottom edge; optional arrow. */
        private View greenButton(String label, boolean arrow, Runnable onClick) {
            LinearLayout b = hRow();
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(18), 0, dp(arrow ? 16 : 18), 0);
            TextView t = pixelText(label, T_PIXEL_LABEL, ON_GREEN);
            b.addView(t);
            if (arrow) {
                b.addView(space(10, 0));
                b.addView(new NovaIcon(activity, NovaIcon.ARROW, ON_GREEN), new LinearLayout.LayoutParams(dp(14), dp(14)));
            }
            b.setBackground(pressable(bevel(GREEN, GREEN_DARK)));
            onTap(b, v -> onClick.run());
            addPressScale(b);
            return b;
        }

        private View outlineButton(String label, Runnable onClick) {
            TextView b = pixelText(label, T_PIXEL_CAPTION, TEXT);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(14), 0, dp(14), 0);
            b.setBackground(pressable(box(Color.TRANSPARENT, 0x55FFFFFF)));
            onTap(b, v -> onClick.run());
            addPressScale(b);
            return b;
        }

        private View smallButton(String label, Runnable onClick) {
            TextView b = pixelText(label, 7f, TEXT_2);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(10), 0, dp(10), 0);
            b.setMinHeight(dp(30));
            b.setBackground(pressable(box(SURFACE_2, STROKE)));
            onTap(b, v -> onClick.run());
            b.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
            addPressScale(b);
            return b;
        }

        private TextView tag(String label, int color) {
            TextView t = pixelText(label, 7f, color);
            t.setPadding(dp(8), dp(5), dp(8), dp(5));
            t.setBackground(box(Color.TRANSPARENT, color));
            return t;
        }

        private FrameLayout iconButton(int icon, int bg, int fg, int sizeDp, Runnable onClick) {
            FrameLayout f = new FrameLayout(activity);
            f.setBackground(pressable(box(bg, 0)));
            int is = Math.round(sizeDp * 0.42f);
            f.addView(new NovaIcon(activity, icon, fg), new FrameLayout.LayoutParams(dp(is), dp(is), Gravity.CENTER));
            f.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
            onTap(f, v -> onClick.run());
            addPressScale(f);
            return f;
        }

        private FrameLayout iconBadge(int icon, boolean active) {
            FrameLayout badge = new FrameLayout(activity);
            badge.setBackground(box(active ? GREEN : GREEN_SOFT, 0));
            badge.addView(new NovaIcon(activity, icon, active ? ON_GREEN : GREEN),
                    new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
            return badge;
        }

        private LinearLayout listRow(boolean selected) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(12), dp(10), dp(12), dp(10));
            r.setBackground(pressable(box(selected ? SURFACE_2 : SURFACE, selected ? 0x663DC21B : STROKE)));
            return r;
        }

        private View emptyCard(String msg) {
            LinearLayout c = vCol();
            c.setPadding(dp(18), dp(18), dp(18), dp(18));
            c.setBackground(box(SURFACE, STROKE));
            c.addView(text(msg, T_BODY, TEXT_2, false));
            return c;
        }

        private LinearLayout card() {
            LinearLayout c = vCol();
            c.setBackground(box(SURFACE, STROKE));
            c.setPadding(dp(18), dp(4), dp(14), dp(4));
            return c;
        }

        private View sectionLabel(String s) {
            TextView t = pixelText(s, T_PIXEL_CAPTION, PURPLE_TEXT);
            t.setPadding(0, dp(14), 0, dp(10));
            return t;
        }

        private View divider() {
            View div = new View(activity);
            div.setBackgroundColor(STROKE);
            div.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            return div;
        }

        private LinearLayout labelBlock(String title, String sub) {
            LinearLayout w = vCol();
            w.addView(text(title, T_BODY, TEXT, true));
            w.addView(space(0, 4));
            w.addView(text(sub, T_CAPTION, TEXT_2, false));
            return w;
        }

        private View valueRow(String title, String sub, String value, Runnable onClick) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(12), 0, dp(12));
            r.addView(labelBlock(title, sub), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView v = text(value, T_LABEL, GREEN, true);
            v.setSingleLine(true);
            v.setMaxWidth(dp(220));
            v.setEllipsize(TextUtils.TruncateAt.END);
            r.addView(v);
            r.addView(space(8, 0));
            r.addView(new NovaIcon(activity, NovaIcon.DOWN, TEXT_2), new LinearLayout.LayoutParams(dp(12), dp(12)));
            r.setBackground(pressable(box(Color.TRANSPARENT, 0)));
            onTap(r, x -> onClick.run());
            return r;
        }

        private View linkRow(String title, String sub, Runnable onClick) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(12), 0, dp(12));
            r.addView(labelBlock(title, sub), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            r.addView(new NovaIcon(activity, NovaIcon.ARROW, TEXT_2), new LinearLayout.LayoutParams(dp(14), dp(14)));
            r.setBackground(pressable(box(Color.TRANSPARENT, 0)));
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
            sw.setThumbTintList(new ColorStateList(states, new int[]{GREEN, TEXT_2}));
            sw.setTrackTintList(new ColorStateList(states, new int[]{0x803DC21B, SURFACE_3}));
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
            TextView value = pixelText(label.label(progress), T_PIXEL_LABEL, GREEN);
            top.addView(value);
            c.addView(top);
            SeekBar sb = new SeekBar(activity);
            sb.setMax(Math.max(1, max));
            sb.setProgress(progress);
            sb.setProgressTintList(ColorStateList.valueOf(GREEN));
            sb.setProgressBackgroundTintList(ColorStateList.valueOf(SURFACE_3));
            GradientDrawable thumb = new GradientDrawable();
            thumb.setShape(GradientDrawable.RECTANGLE);
            thumb.setColor(TEXT);
            thumb.setStroke(dp(3), GREEN);
            thumb.setSize(dp(14), dp(22));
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

        /** Square fill with an optional 1dp stroke (stroke 0 = none). */
        GradientDrawable box(int color, int stroke) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.RECTANGLE);
            g.setColor(color);
            if (stroke != 0) g.setStroke(dp(1), stroke);
            return g;
        }

        /** Flat fill with a 3dp darker bottom edge, like a chunky game button. */
        private Drawable bevel(int color, int edge) {
            GradientDrawable bottom = box(edge, 0);
            GradientDrawable face = box(color, 0);
            LayerDrawable ld = new LayerDrawable(new Drawable[]{bottom, face});
            ld.setLayerInset(1, 0, 0, 0, dp(3));
            return ld;
        }

        /** Active tab: green bar along the bottom. */
        private Drawable underline(int color) {
            GradientDrawable bar = box(color, 0);
            LayerDrawable ld = new LayerDrawable(new Drawable[]{new ColorDrawable(Color.TRANSPARENT), bar});
            ld.setLayerGravity(1, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
            ld.setLayerHeight(1, dp(3));
            return ld;
        }

        /** Ripple bounded by the square background. */
        private Drawable pressable(Drawable content) {
            return new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), content, new ColorDrawable(Color.WHITE));
        }

        /** Subtle scale-down while pressed; the click itself is handled by the view. */
        private void addPressScale(View v) {
            v.setClickable(true);
            v.setOnTouchListener((view, e) -> {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        break;
                }
                return false;
            });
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
    // Custom-drawn views
    // ==================================================================

    /** Near-black backdrop with faint vertical grid lines. Reports width changes. */
    private static final class Backdrop extends FrameLayout {
        interface WidthListener { void onWidth(int w); }

        private final Paint paint = new Paint();
        private final WidthListener listener;

        Backdrop(Context c, WidthListener l) {
            super(c);
            listener = l;
            setWillNotDraw(false);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w != ow) post(() -> listener.onWidth(w));
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            c.drawColor(BG);
            paint.setShader(new RadialGradient(w * 0.78f, h * 0.38f, Math.max(w, h) * 0.45f,
                    new int[]{0x1F7B4DFF, 0x007B4DFF}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            paint.setColor(GRID);
            float density = getResources().getDisplayMetrics().density;
            float lw = Math.max(1f, density * 0.6f);
            float left = getPaddingLeft(), right = w - getPaddingRight();
            c.drawRect(left - lw, 0, left, h, paint);
            c.drawRect(right, 0, right + lw, h, paint);
            float span = right - left;
            for (int i = 1; i < 4; i++) {
                float x = left + span * i / 4f;
                c.drawRect(x, 0, x + lw, h, paint);
            }
        }
    }

    /** Pixel-art voxel helpers (original art; no game textures). */
    static final class Voxel {
        static final int[] GRASS = {0xFF3DC21B, 0xFF34A817, 0xFF48D225, 0xFF2E9A14};
        static final int[] DIRT = {0xFF8A5A33, 0xFF7A4E2D, 0xFF6B4226, 0xFF96643A};
        static final int[] AMETHYST = {0xFF7B4DFF, 0xFF6A3FE6, 0xFF9470FF, 0xFF5A33CC};
        static final int[] STONE = {0xFF6E6E78, 0xFF5E5E68, 0xFF7C7C86, 0xFF55555E};

        static int shade(int c, float f) {
            int r = Math.min(255, Math.round(((c >> 16) & 0xFF) * f));
            int g = Math.min(255, Math.round(((c >> 8) & 0xFF) * f));
            int b = Math.min(255, Math.round((c & 0xFF) * f));
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }

        static int hash(int a, int b, int seed) {
            int h = a * 73856093 ^ b * 19349663 ^ seed * 83492791;
            h ^= (h >>> 13);
            return h & 0x7FFFFFFF;
        }

        /**
         * Draws an isometric cube whose top vertex is (cx, y) and whose edge is s px.
         * kind: 0 grass, 1 amethyst, 2 stone.
         */
        static void cube(Canvas c, Paint p, Path path, float cx, float y, float s, int kind, int seed) {
            final int n = 8;
            float hx = s * 0.866f, hy = s * 0.5f;
            // faces: 0 top, 1 left, 2 right
            for (int face = 0; face < 3; face++) {
                float ox, oy, ux, uy, vx, vy;
                float bright;
                if (face == 0) { ox = cx; oy = y; ux = hx; uy = hy; vx = -hx; vy = hy; bright = 1f; }
                else if (face == 1) { ox = cx - hx; oy = y + hy; ux = hx; uy = hy; vx = 0; vy = s; bright = 0.82f; }
                else { ox = cx; oy = y + s; ux = hx; uy = -hy; vx = 0; vy = s; bright = 0.62f; }
                for (int i = 0; i < n; i++) {
                    for (int j = 0; j < n; j++) {
                        int[] pal;
                        if (kind == 1) pal = AMETHYST;
                        else if (kind == 2) pal = STONE;
                        else if (face == 0) pal = GRASS;
                        else {
                            // Side faces: grass lip on top with a ragged edge, dirt below.
                            int lip = 1 + (hash(i, 7, seed + face) % 3 == 0 ? 1 : 0);
                            pal = j < lip ? GRASS : DIRT;
                        }
                        int col = shade(pal[hash(i, j, seed * 3 + face) % pal.length], bright);
                        float u0 = i / (float) n, u1 = (i + 1) / (float) n;
                        float v0 = j / (float) n, v1 = (j + 1) / (float) n;
                        path.reset();
                        path.moveTo(ox + ux * u0 + vx * v0, oy + uy * u0 + vy * v0);
                        path.lineTo(ox + ux * u1 + vx * v0, oy + uy * u1 + vy * v0);
                        path.lineTo(ox + ux * u1 + vx * v1, oy + uy * u1 + vy * v1);
                        path.lineTo(ox + ux * u0 + vx * v1, oy + uy * u0 + vy * v1);
                        path.close();
                        p.setColor(col);
                        c.drawPath(path, p);
                    }
                }
            }
        }
    }

    /** The NovaLauncher mark: one small voxel grass block. */
    private static final class PixelLogo extends View {
        private final Paint p = new Paint();
        private final Path path = new Path();
        private Bitmap cache;

        PixelLogo(Context c) { super(c); }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            cache = null;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (cache == null) {
                cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(cache);
                float s = Math.min(w / 1.732f, h / 2f);
                Voxel.cube(c, p, path, w / 2f, (h - 2 * s) / 2f, s, 0, 11);
            }
            canvas.drawBitmap(cache, 0, 0, null);
        }
    }

    /** Hero artwork: a floating voxel island with an amethyst block and pixel sparkles. */
    private static final class HeroArt extends View {
        private final Paint p = new Paint();
        private final Path path = new Path();
        private Bitmap cache;

        HeroArt(Context c) { super(c); }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            cache = null;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (cache == null) {
                cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                paint(new Canvas(cache), w, h);
            }
            canvas.drawBitmap(cache, 0, 0, null);
        }

        private void paint(Canvas c, int w, int h) {
            // Size and centre the whole scene (floating stone on the left, island with an
            // amethyst block on top, small amethyst at the lower right) so nothing is clipped:
            // it spans 6.02 half-widths across and 3.54 edges top to bottom.
            float s = Math.min(w / 5.6f, h / 3.9f);
            float hx = s * 0.866f, hy = s * 0.5f;
            float cx = (w - 6.02f * hx) / 2f + 3.1f * hx;
            float baseY = (h - 3.54f * s) / 2f + 0.5f * s;
            // Glow behind the island; it fades out before any edge so no hard line shows.
            float gy = baseY + 1.25f * s;
            float gr = Math.min(s * 3.2f, Math.min(Math.min(gy, h - gy), Math.min(cx, w - cx)));
            if (gr > 1f) {
                p.setShader(new RadialGradient(cx, gy, gr,
                        new int[]{0x407B4DFF, 0x007B4DFF}, null, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
                p.setShader(null);
            }
            // 2x2 grass island, back to front; amethyst block on top of the back-right cube.
            int[][] cells = {{0, 0}, {1, 0}, {0, 1}, {1, 1}};
            for (int[] cell : cells) {
                float x = cx + (cell[0] - cell[1]) * hx;
                float y = baseY + (cell[0] + cell[1]) * hy;
                Voxel.cube(c, p, path, x, y, s, 0, 5 + cell[0] * 2 + cell[1]);
                if (cell[0] == 1 && cell[1] == 0) {
                    Voxel.cube(c, p, path, x, y - s, s, 1, 21);
                }
            }
            // Floating blocks.
            Voxel.cube(c, p, path, cx - 2.6f * hx, baseY - 0.2f * s, s * 0.5f, 2, 31);
            Voxel.cube(c, p, path, cx + 2.5f * hx, baseY + 2.2f * s, s * 0.42f, 1, 41);
            // Pixel sparkles.
            float px = Math.max(2f, s / 10f);
            float[][] sparks = {{0.18f, 0.20f}, {0.86f, 0.16f}, {0.92f, 0.55f}, {0.12f, 0.70f}, {0.70f, 0.08f}};
            for (int i = 0; i < sparks.length; i++) {
                float sx = w * sparks[i][0], sy = h * sparks[i][1];
                p.setColor(i % 2 == 0 ? 0xFFFFE27A : 0xFFFFFFFF);
                c.drawRect(sx - px / 2, sy - px * 1.5f, sx + px / 2, sy + px * 1.5f, p);
                c.drawRect(sx - px * 1.5f, sy - px / 2, sx + px * 1.5f, sy + px / 2, p);
            }
            // Fade the bottom of the art out (alpha), so it melts into whatever is behind it
            // instead of painting a background-coloured band.
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
            p.setShader(new LinearGradient(0, h * 0.86f, 0, h, new int[]{0x00000000, 0xFF000000}, null,
                    Shader.TileMode.CLAMP));
            c.drawRect(0, h * 0.86f, w, h, p);
            p.setShader(null);
            p.setXfermode(null);
        }
    }

    /** Square bar visualizer that animates only while music plays. */
    private static final class Visualizer extends View {
        private final Paint p = new Paint();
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
            int bars = 14;
            float gap = w / bars, bw = gap * 0.6f;
            float unit = Math.max(2f, h / 10f);
            double t = System.nanoTime() / 1e9;
            for (int i = 0; i < bars; i++) {
                double v = playing
                        ? 0.25 + 0.75 * Math.abs(Math.sin(t * (2.1 + (i % 5) * 0.37) + i * 0.6))
                        : 0.12 + 0.08 * Math.abs(Math.sin(i * 0.9));
                // Quantize heights to whole "pixels" for a blocky look.
                float bh = Math.max(unit, Math.round(v * h / unit) * unit);
                float x = i * gap + (gap - bw) / 2f;
                p.setColor(playing ? (i % 3 == 0 ? GREEN : PURPLE_TEXT) : SURFACE_3);
                c.drawRect(x, h - bh, x + bw, h, p);
            }
            if (playing && isShown()) postInvalidateOnAnimation();
        }
    }

    /** Square-capped stroke icons on a 24-unit grid, drawn in one colour. */
    static final class NovaIcon extends View {
        static final int HOME = 0, MUSIC = 1, INFO = 2, GRID = 3, USER = 4, CUBE = 5, PUZZLE = 6,
                GEAR = 7, PLAY = 8, PAUSE = 9, NEXT = 10, PREV = 11, CLOSE = 12, ARROW = 13,
                DOWN = 14, CHECK = 15, SPARK = 16;

        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int type;

        NovaIcon(Context c, int type, int color) {
            super(c);
            this.type = type;
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.SQUARE);
            p.setStrokeJoin(Paint.Join.MITER);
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
            p.setStrokeWidth(2.4f);
            path.reset();
            switch (type) {
                case HOME:
                    path.moveTo(3, 11); path.lineTo(12, 3.5f); path.lineTo(21, 11);
                    path.moveTo(5.5f, 9.5f); path.lineTo(5.5f, 20); path.lineTo(18.5f, 20); path.lineTo(18.5f, 9.5f);
                    c.drawPath(path, p);
                    break;
                case MUSIC:
                    path.moveTo(9, 18); path.lineTo(9, 5); path.lineTo(20, 3); path.lineTo(20, 16);
                    c.drawPath(path, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawRect(4, 15.5f, 9, 20.5f, p);
                    c.drawRect(15, 13.5f, 20, 18.5f, p);
                    break;
                case INFO:
                    c.drawRect(3.5f, 3.5f, 20.5f, 20.5f, p);
                    c.drawLine(12, 11, 12, 16.5f, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawRect(10.8f, 6.5f, 13.2f, 8.9f, p);
                    break;
                case GRID:
                    c.drawRect(3.5f, 3.5f, 10.5f, 10.5f, p);
                    c.drawRect(13.5f, 3.5f, 20.5f, 10.5f, p);
                    c.drawRect(3.5f, 13.5f, 10.5f, 20.5f, p);
                    c.drawRect(13.5f, 13.5f, 20.5f, 20.5f, p);
                    break;
                case USER:
                    c.drawRect(8, 3.5f, 16, 11.5f, p);
                    path.moveTo(4, 21); path.lineTo(4, 15); path.lineTo(20, 15); path.lineTo(20, 21);
                    c.drawPath(path, p);
                    break;
                case CUBE:
                    path.moveTo(12, 2.8f); path.lineTo(20.5f, 7.4f); path.lineTo(20.5f, 16.6f);
                    path.lineTo(12, 21.2f); path.lineTo(3.5f, 16.6f); path.lineTo(3.5f, 7.4f); path.close();
                    path.moveTo(3.5f, 7.4f); path.lineTo(12, 12); path.lineTo(20.5f, 7.4f);
                    path.moveTo(12, 12); path.lineTo(12, 21.2f);
                    c.drawPath(path, p);
                    break;
                case PUZZLE:
                    path.moveTo(4, 8); path.lineTo(9, 8); path.lineTo(9, 5); path.lineTo(13, 5); path.lineTo(13, 8);
                    path.lineTo(17, 8); path.lineTo(17, 11); path.lineTo(20, 11); path.lineTo(20, 15); path.lineTo(17, 15);
                    path.lineTo(17, 20); path.lineTo(4, 20); path.close();
                    c.drawPath(path, p);
                    break;
                case GEAR:
                    c.drawRect(8.5f, 8.5f, 15.5f, 15.5f, p);
                    c.drawLine(12, 2.5f, 12, 6, p); c.drawLine(12, 18, 12, 21.5f, p);
                    c.drawLine(2.5f, 12, 6, 12, p); c.drawLine(18, 12, 21.5f, 12, p);
                    break;
                case PLAY:
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(7, 4.5f); path.lineTo(19.5f, 12); path.lineTo(7, 19.5f); path.close();
                    c.drawPath(path, p);
                    break;
                case PAUSE:
                    p.setStyle(Paint.Style.FILL);
                    c.drawRect(6, 4.5f, 10, 19.5f, p);
                    c.drawRect(14, 4.5f, 18, 19.5f, p);
                    break;
                case NEXT:
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(5, 5); path.lineTo(15, 12); path.lineTo(5, 19); path.close();
                    c.drawPath(path, p);
                    c.drawRect(16, 5, 19, 19, p);
                    break;
                case PREV:
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(19, 5); path.lineTo(9, 12); path.lineTo(19, 19); path.close();
                    c.drawPath(path, p);
                    c.drawRect(5, 5, 8, 19, p);
                    break;
                case CLOSE:
                    c.drawLine(6, 6, 18, 18, p);
                    c.drawLine(18, 6, 6, 18, p);
                    break;
                case ARROW:
                    c.drawLine(3.5f, 12, 19, 12, p);
                    path.moveTo(13, 5.5f); path.lineTo(19.5f, 12); path.lineTo(13, 18.5f);
                    c.drawPath(path, p);
                    break;
                case DOWN:
                    path.moveTo(5, 9); path.lineTo(12, 16); path.lineTo(19, 9);
                    c.drawPath(path, p);
                    break;
                case CHECK:
                    path.moveTo(4.5f, 12.5f); path.lineTo(9.5f, 17.5f); path.lineTo(19.5f, 6.5f);
                    c.drawPath(path, p);
                    break;
                case SPARK:
                    p.setStyle(Paint.Style.FILL);
                    c.drawRect(10.5f, 2.5f, 13.5f, 21.5f, p);
                    c.drawRect(2.5f, 10.5f, 21.5f, 13.5f, p);
                    c.drawRect(8, 8, 16, 16, p);
                    break;
            }
            c.restore();
        }
    }
}
