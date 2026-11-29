/*
 * NovaLauncher home dashboard for Zalith Launcher 2.
 *
 * This file is copied into ZalithLauncher/src/main/java/com/movtery/zalithlauncher/nova/
 * by patches/apply_novalauncher.py and hooked into MainActivity.onCreate.
 *
 * Design rules:
 *  - It is an overlay on top of upstream's Compose UI. It never removes, hides or
 *    replaces upstream screens; "Open launcher" (or Back) reveals them unchanged,
 *    and the floating Nova button brings the dashboard back.
 *  - It never touches accounts, sign-in, ownership or demo checks. Play sends the
 *    same Launch.Game event that upstream's own Play button sends, so upstream's
 *    account / ownership handling applies as normal.
 *  - Music is either the original beats generated at build time or files the user
 *    picks with the system file picker.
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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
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
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.util.Consumer;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModelStoreOwner;
import androidx.savedstate.SavedStateRegistry;

import com.movtery.zalithlauncher.game.account.Account;
import com.movtery.zalithlauncher.game.account.AccountUtilsKt;
import com.movtery.zalithlauncher.game.account.AccountsManager;
import com.movtery.zalithlauncher.game.version.installed.Version;
import com.movtery.zalithlauncher.game.version.installed.VersionsManager;
import com.movtery.zalithlauncher.ui.screens.NormalNavKey;
import com.movtery.zalithlauncher.ui.screens.content.DownloadScreenKt;
import com.movtery.zalithlauncher.ui.screens.content.FirstLoginMenu;
import com.movtery.zalithlauncher.viewmodel.EventViewModel;
import com.movtery.zalithlauncher.viewmodel.ScreenBackStackViewModel;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import kotlin.reflect.KClass;

public final class NovaModMenu {
    private static final String TAG = "NovaLauncher";
    private static final String PREFS = "nova_launcher_prefs";
    private static final String KEY_SHOW_ON_START = "show_on_start";
    private static final String KEY_SHOW_PILL = "show_floating_button";
    private static final String KEY_LAUNCH_COUNT = "launch_count";
    private static final String KEY_USER_TRACKS = "user_tracks";
    /** Extra MainActivity reads to import a modpack/controls file (SplashActivity.EXTRA_IMPORT_TYPE upstream). */
    private static final String EXTRA_IMPORT_TYPE = "EXTRA_IMPORT_TYPE";
    private static final String STATE_KEY = "nova_dashboard";
    private static final String UPSTREAM_URL = "https://github.com/ZalithLauncher/ZalithLauncher2";
    private static final String LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html";

    // ------------------------------------------------------------------
    // Theme: one dark palette, one accent.
    // ------------------------------------------------------------------
    static final int BG = 0xFF0E0F13;
    static final int SURFACE = 0xFF17181E;
    static final int SURFACE_2 = 0xFF1F2128;
    static final int SURFACE_3 = 0xFF292B34;
    static final int STROKE = 0x1AFFFFFF;
    static final int TEXT = 0xFFF3F3F6;
    static final int TEXT_2 = 0xFFA6A9B6;
    static final int TEXT_3 = 0xFF6E7180;
    static final int ACCENT = 0xFFFF7A59;
    static final int ACCENT_SOFT = 0x29FF7A59;   // ~16% accent, for tonal fills
    static final int ON_ACCENT = 0xFF1C0F0A;

    // Type scale (sp)
    static final float T_DISPLAY = 26f;
    static final float T_TITLE = 18f;
    static final float T_BODY = 14f;
    static final float T_LABEL = 13f;
    static final float T_CAPTION = 11f;

    // Corner radii (dp)
    static final int R_CARD = 22;
    static final int R_CONTROL = 14;

    private NovaModMenu() {}

    /** Entry point, called from MainActivity.onCreate right after super.onCreate. */
    public static void attach(Activity activity) {
        if (!(activity instanceof ComponentActivity)) {
            Log.w(TAG, "attach: not a ComponentActivity, dashboard disabled");
            return;
        }
        try {
            new Dashboard((ComponentActivity) activity).install();
        } catch (Throwable t) {
            // The dashboard is optional chrome: never take the launcher down with it.
            Log.e(TAG, "Failed to install the Nova dashboard", t);
        }
    }

    // ==================================================================
    // Dashboard (one per MainActivity instance)
    // ==================================================================
    private static final class Dashboard {
        private final ComponentActivity activity;
        private final SharedPreferences prefs;
        private final Handler handler = new Handler(Looper.getMainLooper());

        private Backdrop root;
        private View pill;
        private FrameLayout pageHost;
        private final List<View> navItems = new ArrayList<>();
        private int currentPage = PAGE_HOME;
        private boolean openedFromPill = false;
        private boolean visible = false;
        private Boolean compact = null;

        // Views refreshed from upstream state
        private TextView greetingTitle, greetingSub, accountChipName, accountChipInitial;
        private TextView heroVersion, heroVersionSub;
        private View signInNotice;
        private TextView npTitle, npSub;
        private NovaIcon npPlayIcon;
        private Visualizer npViz;
        private LinearLayout musicList;

        private ActivityResultLauncher<String[]> pickMusic;
        private Application.ActivityLifecycleCallbacks lifecycle;
        private final Runnable musicListener = this::refreshMusicViews;
        private final Consumer<Intent> newIntentListener = this::onNewIntent;
        private Dialog versionDialog;
        private boolean disposed = false;
        private boolean paused = false;

        static final int PAGE_HOME = 0, PAGE_MUSIC = 1, PAGE_ABOUT = 2;

        private final OnBackPressedCallback backCallback = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                if (currentPage != PAGE_HOME) {
                    showPage(PAGE_HOME);
                } else if (openedFromPill) {
                    hide();
                } else {
                    // Dashboard is the home screen: Back leaves the app like a home screen would.
                    activity.moveTaskToBack(true);
                }
            }
        };

        Dashboard(ComponentActivity activity) {
            this.activity = activity;
            this.prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }

        void install() {
            // Restored after an activity recreate (uiMode/locale/density change, process death):
            // keep the dashboard as the user left it instead of counting a new launch.
            SavedStateRegistry registry = activity.getSavedStateRegistry();
            final Bundle restored = registry.consumeRestoredStateForKey(STATE_KEY);
            registry.registerSavedStateProvider(STATE_KEY, this::saveState);

            int launches = prefs.getInt(KEY_LAUNCH_COUNT, 0);
            if (restored == null) {
                launches++;
                prefs.edit().putInt(KEY_LAUNCH_COUNT, launches).apply();
            } else {
                currentPage = restored.getInt("page", PAGE_HOME);
                if (currentPage < PAGE_HOME || currentPage > PAGE_ABOUT) currentPage = PAGE_HOME;
            }

            Music.init(activity.getApplicationContext());

            pickMusic = activity.getActivityResultRegistry().register(
                    "nova_pick_music",
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    this::onMusicPicked);

            registerLifecycle();
            activity.addOnNewIntentListener(newIntentListener);

            // Let upstream finish setContent first, then layer on top of it.
            final boolean showNow = restored != null
                    ? restored.getBoolean("visible", false)
                    : shouldShowOnStart(launches);
            final boolean fromPill = restored != null && restored.getBoolean("fromPill", false);
            activity.getWindow().getDecorView().post(() -> {
                // The activity may already be gone (finished inside onCreate) by the time this runs.
                if (disposed || activity.isFinishing()) return;
                try {
                    build();
                    if (showNow) show(fromPill); else updatePill();
                } catch (Throwable t) {
                    Log.e(TAG, "Failed to build the Nova dashboard", t);
                }
            });
        }

        /**
         * Shown at startup unless the user turned it off, except on the very first
         * launch (so upstream's first-run onboarding and legal dialogs are seen
         * unobstructed) and when the launcher was opened to import a file.
         */
        private boolean shouldShowOnStart(int launches) {
            if (!prefs.getBoolean(KEY_SHOW_ON_START, true)) return false;
            if (launches < 2) return false;
            // Imports reach MainActivity as an extra set by SplashActivity, not as VIEW/SEND
            // (attach runs before MainActivity consumes and removes the extra).
            return !isImportIntent(activity.getIntent());
        }

        private static boolean isImportIntent(Intent i) {
            return i != null && i.hasExtra(EXTRA_IMPORT_TYPE);
        }

        /** MainActivity is singleTop: an import can also arrive via onNewIntent. Don't cover its dialogs. */
        private void onNewIntent(Intent intent) {
            if (visible && isImportIntent(intent)) hide();
        }

        private Bundle saveState() {
            Bundle b = new Bundle();
            b.putBoolean("visible", visible);
            b.putBoolean("fromPill", openedFromPill);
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
                    if (visible) {
                        refreshState();
                        schedulePoll();
                    }
                }
                @Override public void onActivityPaused(Activity a) {
                    // Covers launching the game (VMActivity) and leaving the app.
                    if (a != activity) return;
                    paused = true;
                    handler.removeCallbacks(poll);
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
            if (versionDialog != null) {
                try { versionDialog.dismiss(); } catch (Throwable ignored) {}
                versionDialog = null;
            }
            if (pickMusic != null) pickMusic.unregister();
            backCallback.remove();
            activity.removeOnNewIntentListener(newIntentListener);
            try {
                activity.getSavedStateRegistry().unregisterSavedStateProvider(STATE_KEY);
            } catch (Throwable ignored) {}
            if (lifecycle != null) activity.getApplication().unregisterActivityLifecycleCallbacks(lifecycle);
            // The player is process-wide so it survives a recreate; free it when the launcher
            // really goes away.
            if (activity.isFinishing() && !activity.isChangingConfigurations()) Music.shutdown();
        }

        // ------------------------------------------------------------------
        // Visibility
        // ------------------------------------------------------------------
        void show(boolean fromPill) {
            if (root == null || disposed) return;
            openedFromPill = fromPill;
            visible = true;
            refreshState();
            root.setVisibility(View.VISIBLE);
            root.requestApplyInsets();
            root.setAlpha(0f);
            root.animate().alpha(1f).setDuration(180).start();
            // Re-register so this callback is the most recent one and wins over
            // upstream's Compose BackHandlers while the dashboard is on top.
            backCallback.remove();
            activity.getOnBackPressedDispatcher().addCallback(activity, backCallback);
            backCallback.setEnabled(true);
            updatePill();
            if (npViz != null) npViz.invalidate();
            schedulePoll();
        }

        void hide() {
            if (root == null) return;
            visible = false;
            backCallback.setEnabled(false);
            root.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                if (!visible) root.setVisibility(View.GONE);
            }).start();
            updatePill();
        }

        private void updatePill() {
            if (pill == null) return;
            boolean wanted = !visible && prefs.getBoolean(KEY_SHOW_PILL, true);
            pill.setVisibility(wanted ? View.VISIBLE : View.GONE);
            if (wanted) pill.requestApplyInsets();
        }

        /** Upstream loads versions/accounts asynchronously; poll cheaply while visible. */
        private void schedulePoll() {
            handler.removeCallbacks(poll);
            if (!paused) handler.postDelayed(poll, 1500);
        }

        private final Runnable poll = new Runnable() {
            @Override public void run() {
                if (!visible || paused || disposed) return;
                refreshState();
                handler.postDelayed(this, 1500);
            }
        };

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
                int base = dp(16);
                v.setPadding(base + l, base + t, base + r, base + b);
                return insets;
            });
            content.addView(root, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.requestApplyInsets();

            pill = buildPill();
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(40), Gravity.BOTTOM | Gravity.START);
            plp.setMargins(dp(16), 0, 0, dp(16));
            content.addView(pill, plp);
            pill.setOnApplyWindowInsetsListener((v, insets) -> {
                int l, b;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets in = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    l = in.left; b = in.bottom;
                } else {
                    l = insets.getSystemWindowInsetLeft(); b = insets.getSystemWindowInsetBottom();
                }
                ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                lp.leftMargin = dp(16) + l;
                lp.bottomMargin = dp(16) + b;
                v.setLayoutParams(lp);
                return insets;
            });
            pill.requestApplyInsets();

            Music.addListener(musicListener);
            rebuildContent();
        }

        private void onRootWidthChanged(int widthPx) {
            if (disposed) return;
            boolean nowCompact = widthPx / activity.getResources().getDisplayMetrics().density < 760;
            if (compact == null || compact != nowCompact) {
                compact = nowCompact;
                rebuildContent();
            }
        }

        private void rebuildContent() {
            if (root == null) return;
            boolean isCompact = compact != null && compact;
            root.removeAllViews();
            navItems.clear();

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            root.addView(row, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            row.addView(buildSidebar(isCompact), new LinearLayout.LayoutParams(
                    dp(isCompact ? 68 : 200), ViewGroup.LayoutParams.MATCH_PARENT));
            row.addView(space(16, 0));

            pageHost = new FrameLayout(activity);
            row.addView(pageHost, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            pageHost.addView(buildHomePage(isCompact), matchParent());
            pageHost.addView(buildMusicPage(), matchParent());
            pageHost.addView(buildAboutPage(), matchParent());

            showPage(currentPage, false);
            refreshState();
            refreshMusicViews();
        }

        // ---------------- Sidebar ----------------
        private View buildSidebar(boolean isCompact) {
            LinearLayout side = new LinearLayout(activity);
            side.setOrientation(LinearLayout.VERTICAL);
            side.setBackground(card(SURFACE, R_CARD));
            int p = dp(isCompact ? 10 : 14);
            side.setPadding(p, dp(16), p, p);

            LinearLayout brand = hRow();
            brand.setGravity(Gravity.CENTER_VERTICAL | (isCompact ? Gravity.CENTER_HORIZONTAL : Gravity.START));
            brand.addView(new Orb(activity), new LinearLayout.LayoutParams(dp(30), dp(30)));
            if (!isCompact) {
                brand.addView(space(10, 0));
                LinearLayout words = vCol();
                words.addView(text("Nova", T_TITLE, TEXT, true));
                words.addView(text("Launcher", T_CAPTION, TEXT_3, false));
                brand.addView(words);
            }
            side.addView(brand);
            side.addView(space(0, 20));
            if (!isCompact) {
                TextView label = text("MENU", T_CAPTION, TEXT_3, true);
                label.setLetterSpacing(0.12f);
                label.setPadding(dp(8), 0, 0, dp(6));
                side.addView(label);
            }

            side.addView(navItem(NovaIcon.HOME, "Home", PAGE_HOME, isCompact));
            side.addView(space(0, 4));
            side.addView(navItem(NovaIcon.MUSIC, "Music", PAGE_MUSIC, isCompact));
            side.addView(space(0, 4));
            side.addView(navItem(NovaIcon.INFO, "About", PAGE_ABOUT, isCompact));

            View filler = new View(activity);
            side.addView(filler, new LinearLayout.LayoutParams(1, 0, 1f));

            LinearLayout open = sidebarRow(NovaIcon.GRID, "Open launcher", isCompact);
            open.setBackground(pressable(card(SURFACE_2, R_CONTROL)));
            open.setOnClickListener(v -> hide());
            side.addView(open);
            return side;
        }

        private View navItem(int icon, String label, int page, boolean isCompact) {
            LinearLayout item = sidebarRow(icon, label, isCompact);
            item.setTag(page);
            item.setOnClickListener(v -> showPage(page));
            navItems.add(item);
            return item;
        }

        private LinearLayout sidebarRow(int icon, String label, boolean isCompact) {
            LinearLayout item = hRow();
            item.setGravity(Gravity.CENTER_VERTICAL | (isCompact ? Gravity.CENTER_HORIZONTAL : Gravity.START));
            item.setPadding(dp(10), 0, dp(10), 0);
            item.setMinimumHeight(dp(44));
            NovaIcon ic = new NovaIcon(activity, icon, TEXT_2);
            item.addView(ic, new LinearLayout.LayoutParams(dp(20), dp(20)));
            if (!isCompact) {
                item.addView(space(12, 0));
                item.addView(text(label, T_BODY, TEXT_2, false));
            } else {
                item.setContentDescription(label);
            }
            item.setBackground(pressable(card(Color.TRANSPARENT, R_CONTROL)));
            addPressScale(item);
            return item;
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
                    child.setTranslationY(dp(8));
                    child.animate().alpha(1f).translationY(0).setDuration(180).start();
                }
                child.setVisibility(on ? View.VISIBLE : View.GONE);
            }
            for (View item : navItems) {
                boolean active = ((Integer) item.getTag()) == page;
                item.setBackground(pressable(card(active ? ACCENT_SOFT : Color.TRANSPARENT, R_CONTROL)));
                tintRow(item, active ? ACCENT : TEXT_2, active);
            }
            if (page == PAGE_MUSIC) rebuildMusicList();
        }

        private void tintRow(View row, int color, boolean bold) {
            if (!(row instanceof ViewGroup)) return;
            ViewGroup g = (ViewGroup) row;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                if (c instanceof NovaIcon) ((NovaIcon) c).setColor(color);
                if (c instanceof TextView) {
                    ((TextView) c).setTextColor(bold ? TEXT : TEXT_2);
                    ((TextView) c).setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                }
            }
        }

        // ---------------- Home ----------------
        private View buildHomePage(boolean isCompact) {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);

            // Header: greeting + account chip
            LinearLayout header = hRow();
            header.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout greet = vCol();
            greetingTitle = text("", T_DISPLAY, TEXT, true);
            greetingSub = text("", T_BODY, TEXT_2, false);
            greet.addView(greetingTitle);
            greet.addView(space(0, 2));
            greet.addView(greetingSub);
            header.addView(greet, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout chip = hRow();
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(6), dp(6), dp(14), dp(6));
            chip.setBackground(pressable(card(SURFACE, 999)));
            accountChipInitial = text("?", T_LABEL, ON_ACCENT, true);
            accountChipInitial.setGravity(Gravity.CENTER);
            accountChipInitial.setBackground(card(ACCENT, 999));
            chip.addView(accountChipInitial, new LinearLayout.LayoutParams(dp(30), dp(30)));
            chip.addView(space(10, 0));
            accountChipName = text("", T_LABEL, TEXT, true);
            accountChipName.setMaxWidth(dp(160));
            accountChipName.setSingleLine(true);
            accountChipName.setEllipsize(TextUtils.TruncateAt.END);
            chip.addView(accountChipName);
            chip.setOnClickListener(v -> openAccounts());
            addPressScale(chip);
            header.addView(chip);
            col.addView(header);
            col.addView(space(0, 16));

            // Sign-in notice (only when there is no account)
            signInNotice = buildSignInNotice();
            col.addView(signInNotice);

            // Hero + now playing
            LinearLayout heroRow = new LinearLayout(activity);
            heroRow.setOrientation(isCompact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            View hero = buildHero();
            View np = buildNowPlaying();
            if (isCompact) {
                heroRow.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(210)));
                heroRow.addView(space(0, 16));
                heroRow.addView(np, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170)));
            } else {
                heroRow.addView(hero, new LinearLayout.LayoutParams(0, dp(220), 1.65f));
                heroRow.addView(space(16, 0));
                heroRow.addView(np, new LinearLayout.LayoutParams(0, dp(220), 1f));
            }
            col.addView(heroRow);
            col.addView(space(0, 20));

            TextView qa = text("Quick actions", T_TITLE, TEXT, true);
            col.addView(qa);
            col.addView(space(0, 10));

            View[] actions = new View[]{
                    actionCard(NovaIcon.USER, "Accounts", "Microsoft sign-in", this::openAccounts),
                    actionCard(NovaIcon.CUBE, "Versions", "Install & manage", this::openVersions),
                    actionCard(NovaIcon.PUZZLE, "Mods", "Modrinth & CurseForge", this::openMods),
                    actionCard(NovaIcon.GEAR, "Settings", "Controls, renderer, Java", this::openSettings),
            };
            int perRow = isCompact ? 2 : 4;
            for (int i = 0; i < actions.length; i += perRow) {
                LinearLayout r = hRow();
                for (int j = 0; j < perRow; j++) {
                    if (j > 0) r.addView(space(12, 0));
                    View a = i + j < actions.length ? actions[i + j] : new View(activity);
                    r.addView(a, new LinearLayout.LayoutParams(0, dp(116), 1f));
                }
                if (i > 0) col.addView(space(0, 12));
                col.addView(r);
            }
            col.addView(space(0, 8));
            return scroll;
        }

        private View buildSignInNotice() {
            LinearLayout n = hRow();
            n.setGravity(Gravity.CENTER_VERTICAL);
            n.setPadding(dp(16), dp(14), dp(14), dp(14));
            GradientDrawable bg = card(SURFACE, R_CARD);
            bg.setStroke(dp(1), 0x55FF7A59);
            n.setBackground(bg);
            n.addView(new NovaIcon(activity, NovaIcon.USER, ACCENT), new LinearLayout.LayoutParams(dp(22), dp(22)));
            n.addView(space(12, 0));
            LinearLayout words = vCol();
            words.addView(text("Sign in to play", T_BODY, TEXT, true));
            TextView d = text("Use your Microsoft account that owns Minecraft: Java Edition "
                    + "(included with Java & Bedrock Edition for PC).", T_LABEL, TEXT_2, false);
            words.addView(d);
            n.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            n.addView(space(12, 0));
            n.addView(button("Sign in", true, this::openMicrosoftLogin));
            LinearLayout wrap = vCol();
            wrap.addView(n);
            wrap.addView(space(0, 16));
            wrap.setVisibility(View.GONE);
            return wrap;
        }

        private View buildHero() {
            FrameLayout hero = new FrameLayout(activity);
            hero.setBackground(card(SURFACE, R_CARD));
            hero.setClipToOutline(true);
            hero.addView(new HeroArt(activity), matchParent());

            LinearLayout c = vCol();
            c.setPadding(dp(22), dp(20), dp(22), dp(20));
            TextView cap = text("READY TO PLAY", T_CAPTION, ACCENT, true);
            cap.setLetterSpacing(0.14f);
            c.addView(cap);
            c.addView(space(0, 6));
            heroVersion = text("", 24f, TEXT, true);
            heroVersion.setSingleLine(true);
            heroVersion.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(heroVersion);
            heroVersionSub = text("", T_LABEL, TEXT_2, false);
            c.addView(heroVersionSub);
            View filler = new View(activity);
            c.addView(filler, new LinearLayout.LayoutParams(1, 0, 1f));

            LinearLayout buttons = hRow();
            buttons.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout play = hRow();
            play.setGravity(Gravity.CENTER);
            play.setPadding(dp(22), 0, dp(26), 0);
            play.setBackground(pressable(card(ACCENT, 999)));
            play.addView(new NovaIcon(activity, NovaIcon.PLAY, ON_ACCENT), new LinearLayout.LayoutParams(dp(18), dp(18)));
            play.addView(space(8, 0));
            play.addView(text("Play", 16f, ON_ACCENT, true));
            play.setOnClickListener(v -> play());
            addPressScale(play);
            buttons.addView(play, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(50)));
            buttons.addView(space(10, 0));
            View change = button("Change version", false, this::showVersionPicker);
            buttons.addView(change, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(50)));
            c.addView(buttons);
            hero.addView(c, matchParent());
            return hero;
        }

        private View buildNowPlaying() {
            LinearLayout np = vCol();
            np.setBackground(card(SURFACE, R_CARD));
            np.setPadding(dp(18), dp(18), dp(18), dp(16));
            LinearLayout top = hRow();
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView cap = text("NOVA RADIO", T_CAPTION, TEXT_3, true);
            cap.setLetterSpacing(0.14f);
            top.addView(cap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView all = text("All music", T_CAPTION, ACCENT, true);
            all.setPadding(dp(8), dp(4), dp(8), dp(4));
            all.setBackground(pressable(card(Color.TRANSPARENT, 999)));
            all.setOnClickListener(v -> showPage(PAGE_MUSIC));
            top.addView(all);
            np.addView(top);

            npViz = new Visualizer(activity);
            np.addView(npViz, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            npTitle = text("", T_BODY, TEXT, true);
            npTitle.setSingleLine(true);
            npTitle.setEllipsize(TextUtils.TruncateAt.END);
            npSub = text("", T_CAPTION, TEXT_2, false);
            npSub.setSingleLine(true);
            np.addView(npTitle);
            np.addView(npSub);
            np.addView(space(0, 10));

            LinearLayout controls = hRow();
            controls.setGravity(Gravity.CENTER_VERTICAL);
            controls.addView(iconButton(NovaIcon.PREV, SURFACE_2, TEXT, 40, Music::prev));
            controls.addView(space(10, 0));
            FrameLayout playBtn = iconButton(NovaIcon.PLAY, ACCENT, ON_ACCENT, 46, Music::toggle);
            npPlayIcon = (NovaIcon) playBtn.getChildAt(0);
            controls.addView(playBtn);
            controls.addView(space(10, 0));
            controls.addView(iconButton(NovaIcon.NEXT, SURFACE_2, TEXT, 40, Music::next));
            np.addView(controls);
            return np;
        }

        private View actionCard(int icon, String title, String sub, Runnable onClick) {
            LinearLayout c = vCol();
            c.setPadding(dp(16), dp(16), dp(16), dp(14));
            c.setBackground(pressable(card(SURFACE, R_CARD)));
            FrameLayout badge = new FrameLayout(activity);
            badge.setBackground(card(ACCENT_SOFT, 12));
            NovaIcon ic = new NovaIcon(activity, icon, ACCENT);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER);
            badge.addView(ic, ilp);
            c.addView(badge, new LinearLayout.LayoutParams(dp(38), dp(38)));
            View filler = new View(activity);
            c.addView(filler, new LinearLayout.LayoutParams(1, 0, 1f));
            c.addView(text(title, T_BODY, TEXT, true));
            TextView s = text(sub, T_CAPTION, TEXT_2, false);
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(s);
            c.setOnClickListener(v -> onClick.run());
            addPressScale(c);
            return c;
        }

        // ---------------- Music page ----------------
        private View buildMusicPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);

            LinearLayout header = hRow();
            header.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout words = vCol();
            words.addView(text("Music", T_DISPLAY, TEXT, true));
            words.addView(text("Original Nova beats, or add your own audio files. "
                    + "Music pauses when the game starts.", T_BODY, TEXT_2, false));
            header.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            header.addView(space(12, 0));
            header.addView(button("Add files", true, () -> {
                try {
                    pickMusic.launch(new String[]{"audio/*"});
                } catch (Throwable t) {
                    toast("No file picker available");
                }
            }));
            col.addView(header);
            col.addView(space(0, 18));

            musicList = vCol();
            col.addView(musicList);
            return scroll;
        }

        private void rebuildMusicList() {
            if (musicList == null) return;
            musicList.removeAllViews();
            List<Music.Track> tracks = Music.tracks(activity, prefs);
            for (int i = 0; i < tracks.size(); i++) {
                final int idx = i;
                Music.Track t = tracks.get(i);
                boolean current = Music.currentIndex() == i;
                boolean playing = current && Music.isPlaying();

                LinearLayout r = hRow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(14), dp(12), dp(10), dp(12));
                r.setBackground(pressable(card(current ? SURFACE_2 : SURFACE, 18)));
                FrameLayout badge = new FrameLayout(activity);
                badge.setBackground(card(current ? ACCENT : SURFACE_3, 12));
                badge.addView(new NovaIcon(activity, playing ? NovaIcon.PAUSE : NovaIcon.PLAY,
                        current ? ON_ACCENT : TEXT_2), new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
                r.addView(badge, new LinearLayout.LayoutParams(dp(38), dp(38)));
                r.addView(space(14, 0));
                LinearLayout w = vCol();
                TextView title = text(t.title, T_BODY, current ? ACCENT : TEXT, true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                w.addView(title);
                w.addView(text(t.subtitle, T_CAPTION, TEXT_2, false));
                r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (t.uri != null) {
                    r.addView(iconButton(NovaIcon.CLOSE, Color.TRANSPARENT, TEXT_3, 36,
                            () -> removeUserTrack(t)));
                }
                r.setOnClickListener(v -> {
                    if (Music.currentIndex() == idx) Music.toggle(); else Music.play(idx);
                });
                addPressScale(r);
                musicList.addView(r);
                musicList.addView(space(0, 8));
            }
            if (tracks.isEmpty()) {
                musicList.addView(text("No music yet. Tap \u201cAdd files\u201d to pick audio from your device.",
                        T_BODY, TEXT_2, false));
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

        // ---------------- About page ----------------
        private View buildAboutPage() {
            ScrollView scroll = scroller();
            LinearLayout col = vCol();
            scroll.addView(col);
            col.addView(text("About", T_DISPLAY, TEXT, true));
            col.addView(space(0, 16));

            LinearLayout brand = vCol();
            brand.setBackground(card(SURFACE, R_CARD));
            brand.setPadding(dp(20), dp(20), dp(20), dp(20));
            LinearLayout top = hRow();
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(new Orb(activity), new LinearLayout.LayoutParams(dp(44), dp(44)));
            top.addView(space(14, 0));
            LinearLayout w = vCol();
            w.addView(text("NovaLauncher", T_TITLE, TEXT, true));
            w.addView(text("Version " + appVersion(), T_LABEL, TEXT_2, false));
            top.addView(w);
            brand.addView(top);
            brand.addView(space(0, 14));
            brand.addView(text("NovaLauncher is a modified build of Zalith Launcher 2 by MovTery and "
                    + "contributors, distributed under the GNU GPL v3. Minecraft is a trademark of "
                    + "Mojang Studios; this launcher is not affiliated with Mojang or Microsoft.",
                    T_BODY, TEXT_2, false));
            brand.addView(space(0, 14));
            LinearLayout links = hRow();
            links.addView(button("Upstream project", false, () -> openUrl(UPSTREAM_URL)));
            links.addView(space(10, 0));
            links.addView(button("License", false, () -> openUrl(LICENSE_URL)));
            brand.addView(links);
            col.addView(brand);
            col.addView(space(0, 16));

            LinearLayout acct = vCol();
            acct.setBackground(card(SURFACE, R_CARD));
            acct.setPadding(dp(20), dp(18), dp(20), dp(18));
            acct.addView(text("Accounts", T_BODY, TEXT, true));
            acct.addView(space(0, 4));
            acct.addView(text("Playing requires a Microsoft account that owns Minecraft: Java Edition. "
                    + "If you bought Java & Bedrock Edition for PC, you already own it. Sign-in uses the "
                    + "launcher's official Microsoft login.", T_LABEL, TEXT_2, false));
            col.addView(acct);
            col.addView(space(0, 16));

            LinearLayout settings = vCol();
            settings.setBackground(card(SURFACE, R_CARD));
            settings.setPadding(dp(20), dp(8), dp(12), dp(8));
            settings.addView(toggleRow("Open Nova home at startup",
                    "Otherwise the launcher opens directly", KEY_SHOW_ON_START, null));
            View div = new View(activity);
            div.setBackgroundColor(STROKE);
            settings.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            settings.addView(toggleRow("Floating Nova button",
                    "Shown over the launcher to come back here", KEY_SHOW_PILL, this::updatePill));
            col.addView(settings);
            col.addView(space(0, 8));
            return scroll;
        }

        private View toggleRow(String title, String sub, String key, Runnable after) {
            LinearLayout r = hRow();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(10), 0, dp(10));
            LinearLayout w = vCol();
            w.addView(text(title, T_BODY, TEXT, true));
            w.addView(text(sub, T_CAPTION, TEXT_2, false));
            r.addView(w, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Switch sw = new Switch(activity);
            sw.setChecked(prefs.getBoolean(key, true));
            int[][] states = {{android.R.attr.state_checked}, {}};
            sw.setThumbTintList(new ColorStateList(states, new int[]{ACCENT, TEXT_2}));
            sw.setTrackTintList(new ColorStateList(states, new int[]{0x80FF7A59, SURFACE_3}));
            sw.setOnCheckedChangeListener((b, checked) -> {
                prefs.edit().putBoolean(key, checked).apply();
                if (after != null) after.run();
            });
            r.addView(sw);
            r.setOnClickListener(v -> sw.toggle());
            return r;
        }

        // ---------------- Floating pill ----------------
        private View buildPill() {
            LinearLayout p = hRow();
            p.setGravity(Gravity.CENTER_VERTICAL);
            p.setPadding(dp(8), 0, dp(14), 0);
            GradientDrawable bg = card(SURFACE_2, 999);
            bg.setStroke(dp(1), STROKE);
            p.setBackground(pressable(bg));
            p.setElevation(dp(6));
            p.addView(new Orb(activity), new LinearLayout.LayoutParams(dp(24), dp(24)));
            p.addView(space(8, 0));
            p.addView(text("Nova", T_LABEL, TEXT, true));
            p.setContentDescription("Open Nova home");
            p.setVisibility(View.GONE);

            final int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
            p.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY, startTx, startTy;
                boolean dragging;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            downX = e.getRawX(); downY = e.getRawY();
                            startTx = v.getTranslationX(); startTy = v.getTranslationY();
                            dragging = false;
                            v.animate().scaleX(0.95f).scaleY(0.95f).setDuration(90).start();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                            if (!dragging && Math.hypot(dx, dy) > slop) dragging = true;
                            if (dragging) {
                                View parent = (View) v.getParent();
                                float maxX = parent.getWidth() - v.getWidth() - 2f * dp(16);
                                float minY = -(parent.getHeight() - v.getHeight() - 2f * dp(16));
                                v.setTranslationX(clamp(startTx + dx, 0, Math.max(0, maxX)));
                                v.setTranslationY(clamp(startTy + dy, Math.min(0, minY), 0));
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                            v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                            if (!dragging) {
                                v.performClick();
                                show(true);
                            }
                            return true;
                        case MotionEvent.ACTION_CANCEL:
                            v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                            return true;
                    }
                    return false;
                }
            });
            return p;
        }

        // ------------------------------------------------------------------
        // State from upstream (read-only)
        // ------------------------------------------------------------------
        private void refreshState() {
            if (greetingTitle == null) return;
            greetingTitle.setText(greeting());

            Account acc = null;
            try {
                acc = AccountsManager.INSTANCE.getCurrentAccountFlow().getValue();
            } catch (Throwable t) {
                Log.w(TAG, "Could not read current account", t);
            }
            if (acc != null) {
                String name = acc.getUsername();
                accountChipName.setText(name);
                accountChipInitial.setText(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
                greetingSub.setText(accountKind(acc));
                signInNotice.setVisibility(View.GONE);
            } else {
                accountChipName.setText("Sign in");
                accountChipInitial.setText("+");
                greetingSub.setText("No account selected");
                signInNotice.setVisibility(View.VISIBLE);
            }

            Version v = currentVersion();
            if (v != null) {
                heroVersion.setText(v.getVersionName());
                heroVersionSub.setText(versionCount() + " installed \u00b7 tap Change version to switch");
            } else {
                heroVersion.setText("No version yet");
                heroVersionSub.setText("Install a Minecraft version to get started");
            }
        }

        private String accountKind(Account acc) {
            try {
                if (AccountUtilsKt.isMicrosoftAccount(acc)) return "Signed in with Microsoft";
            } catch (Throwable ignored) {}
            return "Current account";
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

        private int versionCount() {
            try {
                return VersionsManager.INSTANCE.getVersions().getValue().size();
            } catch (Throwable t) {
                return 0;
            }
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
                toast("Install a Minecraft version first");
                openVersions();
                return;
            }
            try {
                EventViewModel events = new ViewModelProvider((ViewModelStoreOwner) activity).get(EventViewModel.class);
                // Same event upstream's Play button sends; upstream handles account checks.
                events.sendEvent(new EventViewModel.Event.Launch.Game(v));
                Music.pause();
                hide();
            } catch (Throwable t) {
                Log.e(TAG, "Launch event failed", t);
                toast("Couldn't start the game from here; use Play in the launcher");
                hide();
            }
        }

        private ScreenBackStackViewModel nav() {
            return new ViewModelProvider((ViewModelStoreOwner) activity).get(ScreenBackStackViewModel.class);
        }

        private void openAccounts() {
            navigate(() -> nav().getMainScreen().navigateTo(
                    new NormalNavKey.AccountManager(FirstLoginMenu.NONE), false));
        }

        /** Upstream's account screen with its Microsoft login menu open. */
        private void openMicrosoftLogin() {
            navigate(() -> nav().getMainScreen().navigateTo(
                    new NormalNavKey.AccountManager(FirstLoginMenu.MICROSOFT), false));
        }

        private void openVersions() {
            navigate(() -> nav().getMainScreen().navigateTo(NormalNavKey.VersionsManager.INSTANCE, false));
        }

        private void openMods() {
            navigate(() -> {
                ScreenBackStackViewModel vm = nav();
                DownloadScreenKt.navigateToDownload(vm, vm.getDownloadModScreen());
            });
        }

        private void openSettings() {
            navigate(() -> {
                ScreenBackStackViewModel vm = nav();
                List<KClass<?>> removes = new ArrayList<>(vm.getClearBeforeNavKeys());
                vm.getMainScreen().removeAndNavigateTo(removes, vm.getSettingsScreen(), false);
            });
        }

        /** Navigate upstream, then reveal it. If navigation fails, still reveal the launcher. */
        private void navigate(Runnable r) {
            try {
                r.run();
            } catch (Throwable t) {
                Log.e(TAG, "Navigation failed", t);
            }
            hide();
        }

        private void showVersionPicker() {
            List<Version> versions;
            try {
                versions = new ArrayList<>(VersionsManager.INSTANCE.getVersions().getValue());
            } catch (Throwable t) {
                versions = new ArrayList<>();
            }
            if (versions.isEmpty()) {
                toast("No versions installed yet");
                openVersions();
                return;
            }
            if (disposed || activity.isFinishing()) return;
            if (versionDialog != null) versionDialog.dismiss();
            final Dialog d = new Dialog(activity);
            versionDialog = d;
            d.setOnDismissListener(x -> { if (versionDialog == d) versionDialog = null; });
            d.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout box = vCol();
            box.setBackground(card(SURFACE, R_CARD));
            box.setPadding(dp(18), dp(18), dp(18), dp(12));
            box.addView(text("Choose version", T_TITLE, TEXT, true));
            box.addView(space(0, 12));
            LinearLayout list = vCol();
            Version current = currentVersion();
            for (Version v : versions) {
                final String name = v.getVersionName();
                boolean sel = current != null && name.equals(current.getVersionName());
                LinearLayout r = hRow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(dp(14), 0, dp(14), 0);
                r.setMinimumHeight(dp(48));
                r.setBackground(pressable(card(sel ? ACCENT_SOFT : SURFACE_2, R_CONTROL)));
                r.addView(new NovaIcon(activity, NovaIcon.CUBE, sel ? ACCENT : TEXT_2),
                        new LinearLayout.LayoutParams(dp(18), dp(18)));
                r.addView(space(12, 0));
                TextView tv = text(name, T_BODY, sel ? TEXT : TEXT_2, sel);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                r.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (!v.isValid()) r.addView(text("needs repair", T_CAPTION, TEXT_3, false));
                r.setOnClickListener(x -> {
                    try {
                        VersionsManager.INSTANCE.saveCurrentVersion(name, true);
                    } catch (Throwable t) {
                        Log.e(TAG, "saveCurrentVersion failed", t);
                    }
                    d.dismiss();
                    handler.postDelayed(this::refreshState, 250);
                });
                addPressScale(r);
                list.addView(r);
                list.addView(space(0, 6));
            }
            ScrollView sv = new ScrollView(activity);
            sv.setVerticalScrollBarEnabled(false);
            sv.addView(list);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.min(dp(54) * versions.size(), dp(260))));
            box.addView(space(0, 6));
            LinearLayout foot = hRow();
            foot.setGravity(Gravity.END);
            foot.addView(button("Manage versions", false, () -> { d.dismiss(); openVersions(); }));
            box.addView(foot);
            d.setContentView(box);
            Window w = d.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                w.setLayout(dp(380), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            d.show();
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

        private static String greeting() {
            int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            if (h < 5) return "Late night session";
            if (h < 12) return "Good morning";
            if (h < 18) return "Good afternoon";
            return "Good evening";
        }

        private void toast(String s) {
            Toast.makeText(activity, s, Toast.LENGTH_SHORT).show();
        }

        // ------------------------------------------------------------------
        // View helpers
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

        private View button(String label, boolean primary, Runnable onClick) {
            TextView b = text(label, T_LABEL, primary ? ON_ACCENT : TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setMinHeight(dp(40));
            b.setPadding(dp(18), dp(10), dp(18), dp(10));
            GradientDrawable bg = card(primary ? ACCENT : SURFACE_2, 999);
            if (!primary) bg.setStroke(dp(1), STROKE);
            b.setBackground(pressable(bg));
            b.setOnClickListener(v -> onClick.run());
            addPressScale(b);
            return b;
        }

        private FrameLayout iconButton(int icon, int bg, int fg, int sizeDp, Runnable onClick) {
            FrameLayout f = new FrameLayout(activity);
            f.setBackground(pressable(card(bg, 999)));
            int is = Math.round(sizeDp * 0.42f);
            f.addView(new NovaIcon(activity, icon, fg), new FrameLayout.LayoutParams(dp(is), dp(is), Gravity.CENTER));
            f.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
            f.setOnClickListener(v -> onClick.run());
            addPressScale(f);
            return f;
        }

        GradientDrawable card(int color, int radiusDp) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(color);
            g.setCornerRadius(dp(radiusDp));
            return g;
        }

        /** Ripple bounded by the (rounded) background shape. */
        private Drawable pressable(GradientDrawable content) {
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(Color.WHITE);
            mask.setCornerRadius(content.getCornerRadius());
            return new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), content, mask);
        }

        /** Subtle scale-down while pressed; the click itself is handled by the view. */
        private void addPressScale(View v) {
            v.setClickable(true);
            v.setOnTouchListener((view, e) -> {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                        break;
                }
                return false;
            });
        }

        private static float clamp(float v, float lo, float hi) {
            return Math.max(lo, Math.min(hi, v));
        }
    }

    // ==================================================================
    // Music player (process-wide, main-thread only)
    // ==================================================================
    private static final class Music {
        static final class Track {
            final String title, subtitle, asset;
            final Uri uri;

            Track(String title, String subtitle, String asset, Uri uri) {
                this.title = title; this.subtitle = subtitle; this.asset = asset; this.uri = uri;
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

        static void init(Context c) { if (app == null) app = c.getApplicationContext(); }
        static void addListener(Runnable r) { if (!listeners.contains(r)) listeners.add(r); }
        static void removeListener(Runnable r) { listeners.remove(r); }
        static boolean isPlaying() { return playing || (player != null && startWhenPrepared); }
        static int currentIndex() { return index; }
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
            List<Track> t = tracks(c, prefs);
            return t.isEmpty() ? null : t.get(Math.min(index, t.size() - 1));
        }

        static void toggle() {
            if (isPlaying()) pause();
            else if (player != null) resume();
            else play(index);
        }

        static void next() { int n = size(); if (n > 0) play((index + 1) % n); }
        static void prev() { int n = size(); if (n > 0) play((index - 1 + n) % n); }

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
                if (t.asset != null) {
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
            if (player == null) { play(index); return; }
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
                play(index);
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
    // Custom-drawn views
    // ==================================================================

    /** Dark backdrop with one soft accent glow. Reports width changes for responsive layout. */
    private static final class Backdrop extends FrameLayout {
        interface WidthListener { void onWidth(int w); }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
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
            float r = Math.max(w, h) * 0.55f;
            paint.setShader(new RadialGradient(w * 0.08f, h * 0.0f, r,
                    new int[]{0x2EFF7A59, 0x00FF7A59}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(new RadialGradient(w * 0.95f, h * 1.05f, r * 0.7f,
                    new int[]{0x14FF7A59, 0x00FF7A59}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
        }
    }

    /** The Nova "Sense" orb logo. */
    private static final class Orb extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Orb(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2f, cy = h / 2f, r = Math.min(w, h) / 2f;
            p.setShader(new RadialGradient(cx - r * 0.3f, cy - r * 0.35f, r * 1.35f,
                    new int[]{0xFFFFD9C7, ACCENT, 0xFFB23A5E}, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, p);
            p.setShader(null);
            p.setColor(0x55FFFFFF);
            c.drawOval(new RectF(cx - r * 0.55f, cy - r * 0.6f, cx - r * 0.05f, cy - r * 0.25f), p);
        }
    }

    /** Hero artwork: dark gradient with flowing "Sense" silk ribbons in the accent hue. */
    private static final class HeroArt extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ribbon = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dots = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        HeroArt(Context c) {
            super(c);
            ribbon.setStyle(Paint.Style.STROKE);
            ribbon.setStrokeCap(Paint.Cap.ROUND);
            dots.setColor(0x10FFFFFF);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            fill.setShader(new LinearGradient(0, 0, w, h,
                    new int[]{0xFF1C1D24, 0xFF17181E, 0xFF241A1C}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, fill);

            float density = getResources().getDisplayMetrics().density;
            float step = 18 * density;
            for (float x = w * 0.45f; x < w; x += step)
                for (float y = step / 2; y < h; y += step)
                    c.drawCircle(x, y, 1.1f * density, dots);

            for (int i = 0; i < 6; i++) {
                float t = i / 5f;
                ribbon.setStrokeWidth((10 - i * 1.2f) * density);
                int a = 90 - i * 12;
                ribbon.setShader(new LinearGradient(w * 0.35f, 0, w, h,
                        new int[]{(a << 24) | 0xFF7A59, ((a / 3) << 24) | 0xFF7A59}, null, Shader.TileMode.CLAMP));
                path.reset();
                float y0 = h * (0.95f - t * 0.25f);
                path.moveTo(w * 0.38f, y0);
                path.cubicTo(w * 0.58f, h * (0.25f + t * 0.2f),
                        w * 0.78f, h * (1.05f - t * 0.15f),
                        w * 1.05f, h * (0.15f + t * 0.18f));
                c.drawPath(path, ribbon);
            }
            ribbon.setShader(null);
            // fade the left side so text stays readable
            fill.setShader(new LinearGradient(0, 0, w * 0.7f, 0,
                    new int[]{0xF017181E, 0x0017181E}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, fill);
            fill.setShader(null);
        }
    }

    /** Small bar visualizer that animates only while music plays. */
    private static final class Visualizer extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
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
            int bars = 24;
            float gap = w / bars, bw = gap * 0.45f;
            double t = System.nanoTime() / 1e9;
            for (int i = 0; i < bars; i++) {
                double v = playing
                        ? 0.25 + 0.75 * Math.abs(Math.sin(t * (2.1 + (i % 5) * 0.37) + i * 0.6))
                        : 0.12 + 0.08 * Math.abs(Math.sin(i * 0.9));
                float bh = (float) (v * h * 0.7f);
                float x = i * gap + (gap - bw) / 2f;
                p.setColor(playing ? (i % 3 == 0 ? ACCENT : 0x99FF7A59) : SURFACE_3);
                c.drawRoundRect(x, (h - bh) / 2f, x + bw, (h + bh) / 2f, bw / 2f, bw / 2f, p);
            }
            if (playing && isShown()) postInvalidateOnAnimation();
        }
    }

    /** Stroke icons on a 24-unit grid, drawn in one colour. */
    static final class NovaIcon extends View {
        static final int HOME = 0, MUSIC = 1, INFO = 2, GRID = 3, USER = 4, CUBE = 5, PUZZLE = 6,
                GEAR = 7, PLAY = 8, PAUSE = 9, NEXT = 10, PREV = 11, CLOSE = 12;

        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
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
                    path.moveTo(3, 11); path.lineTo(12, 3.5f); path.lineTo(21, 11);
                    path.moveTo(5.5f, 9.5f); path.lineTo(5.5f, 20); path.lineTo(18.5f, 20); path.lineTo(18.5f, 9.5f);
                    path.moveTo(10, 20); path.lineTo(10, 14.5f); path.lineTo(14, 14.5f); path.lineTo(14, 20);
                    c.drawPath(path, p);
                    break;
                case MUSIC:
                    path.moveTo(9, 18); path.lineTo(9, 5); path.lineTo(20, 3); path.lineTo(20, 16);
                    c.drawPath(path, p);
                    c.drawCircle(6.5f, 18, 2.5f, p);
                    c.drawCircle(17.5f, 16, 2.5f, p);
                    break;
                case INFO:
                    c.drawCircle(12, 12, 9, p);
                    c.drawLine(12, 11, 12, 16.5f, p);
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(12, 7.75f, 1.2f, p);
                    break;
                case GRID:
                    c.drawRoundRect(3.5f, 3.5f, 10.5f, 10.5f, 2, 2, p);
                    c.drawRoundRect(13.5f, 3.5f, 20.5f, 10.5f, 2, 2, p);
                    c.drawRoundRect(3.5f, 13.5f, 10.5f, 20.5f, 2, 2, p);
                    c.drawRoundRect(13.5f, 13.5f, 20.5f, 20.5f, 2, 2, p);
                    break;
                case USER:
                    c.drawCircle(12, 8, 4, p);
                    path.moveTo(4, 20.5f);
                    path.cubicTo(5, 15.5f, 8.5f, 14, 12, 14);
                    path.cubicTo(15.5f, 14, 19, 15.5f, 20, 20.5f);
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
                    path.moveTo(4, 8); path.lineTo(9, 8);
                    path.cubicTo(8, 4, 13, 4, 12, 8);
                    path.lineTo(17, 8); path.lineTo(17, 12);
                    path.cubicTo(21, 11, 21, 16, 17, 15);
                    path.lineTo(17, 20); path.lineTo(4, 20); path.close();
                    c.drawPath(path, p);
                    break;
                case GEAR:
                    c.drawCircle(12, 12, 3, p);
                    c.drawCircle(12, 12, 7, p);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI / 4 * i;
                        c.drawLine((float) (12 + 7 * Math.cos(a)), (float) (12 + 7 * Math.sin(a)),
                                (float) (12 + 9.5 * Math.cos(a)), (float) (12 + 9.5 * Math.sin(a)), p);
                    }
                    break;
                case PLAY:
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(7, 4.5f); path.lineTo(19.5f, 12); path.lineTo(7, 19.5f); path.close();
                    c.drawPath(path, p);
                    break;
                case PAUSE:
                    p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(6, 4.5f, 10, 19.5f, 1.5f, 1.5f, p);
                    c.drawRoundRect(14, 4.5f, 18, 19.5f, 1.5f, 1.5f, p);
                    break;
                case NEXT:
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(5, 5); path.lineTo(15, 12); path.lineTo(5, 19); path.close();
                    c.drawPath(path, p);
                    c.drawRoundRect(16, 5, 19, 19, 1, 1, p);
                    break;
                case PREV:
                    p.setStyle(Paint.Style.FILL);
                    path.moveTo(19, 5); path.lineTo(9, 12); path.lineTo(19, 19); path.close();
                    c.drawPath(path, p);
                    c.drawRoundRect(5, 5, 8, 19, 1, 1, p);
                    break;
                case CLOSE:
                    c.drawLine(6, 6, 18, 18, p);
                    c.drawLine(18, 6, 6, 18, p);
                    break;
            }
            c.restore();
        }
    }
}
