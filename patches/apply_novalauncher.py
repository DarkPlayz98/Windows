#!/usr/bin/env python3
"""
NovaLauncher patcher for ZalithLauncher2.

Run from the root of a ZalithLauncher2 checkout:

    python3 ../patches/apply_novalauncher.py

What it does (branding, theme, UI and graphics defaults only):
  1. Rebrands the app (name, identifier, application id, project/home URL)
     through upstream's own gradle.properties / build.gradle.kts knobs.
  2. Installs NovaLauncher's original brand art (icon mark, in-app logo, the grainy
     dark-teal background and the NOVA wordmark; patches/art/, see make_art.py).
  3. Installs Nova's original button click (patches/sounds/).
  4. Installs the OFL fonts Space Grotesk (headlines) and Inter (body), each with its
     OFL text.
  5. Re-themes upstream's Compose UI through NovaTheme.kt (dark grainy teal surfaces,
     periwinkle primary, blue-to-purple accents, Space Grotesk/Inter), wired into
     Theme.kt, plus dark themes.xml + splash.
  6. Turns off upstream's own prompts that don't apply to this fork (update check
     against upstream's release feed, sponsor fetch/dialogs, first-run guide) via
     nova/NovaBranding.kt, and trims those buttons from the About screen.
  7. Removes the remaining user-visible upstream name from the translations.
  8. Copies the Nova home UI (NovaModMenu.java), its Java helpers (patches/java/:
     NovaFeeds news / mod updates / saved servers, NovaMusicService on-device music)
     and its Kotlin helpers (NovaEngine.kt) into the app, hooks the home into
     MainActivity.onCreate, and declares the music service and its permissions
     (READ_MEDIA_AUDIO, FOREGROUND_SERVICE_MEDIA_PLAYBACK) in the manifest.
  9. Bundles a newer Vulkan driver for Adreno: Mesa Turnip 26.2.3 ("Stable Turnip v2",
     MIT), downloaded at build time, SHA-256 pinned, shipped unmodified with its licence,
     and registered next to upstream's Turnip 24.3.4 in DriverPluginManager.initDriver.
 10. Ships the "Nova Phone" touch-control layout (patches/controls/) as upstream's
     first-run default layout; existing users' own layouts are never modified.

It deliberately does NOT touch accounts, Microsoft sign-in, ownership checks,
demo mode, offline accounts, anything under game/account, or upstream's account /
login screens (those only pick up the global Nova theme). Engine behaviour is
kept as is. The upstream LICENSE stays in the tree; the Nova About card credits
upstream ("Built on ZalithLauncher2 (GPL-3.0) by MovTery and contributors").

Every patch is strict: if its target is not found exactly as expected, the
script prints what it was looking for and exits non-zero, so CI fails loudly
instead of silently producing an unpatched build. Patches are idempotent:
re-running the script on an already-patched tree changes no file.
"""

import hashlib
import io
import json
import os
import re
import glob
import shutil
import sys
import urllib.request
import zipfile

# ---------------------------------------------------------------------------
# Configuration
# ---------------------------------------------------------------------------
APP_NAME = "NovaLauncher"          # user-visible app label
APP_IDENTIFIER = "NovaLauncher"    # used in APK file names / clip labels
APP_SHORT_NAME = "NOVA"
APPLICATION_ID = "com.novalauncher.app"  # distinct id: installs next to upstream
PROJECT_URL = "https://github.com/sniff-yt/Windows"  # this fork (GPL source offer)
GPL_CREDIT = "Built on ZalithLauncher2 (GPL-3.0) by MovTery and contributors"

MODULE = "ZalithLauncher"
SRC_MAIN = os.path.join(MODULE, "src", "main")
RES = os.path.join(SRC_MAIN, "res")
ASSETS = os.path.join(SRC_MAIN, "assets")
JAVA_PKG_DIR = os.path.join(SRC_MAIN, "java", "com", "movtery", "zalithlauncher")
NOVA_PKG_DIR = os.path.join(JAVA_PKG_DIR, "nova")
THEME_DIR = os.path.join(JAVA_PKG_DIR, "ui", "theme")
MAIN_ACTIVITY = os.path.join(JAVA_PKG_DIR, "ui", "activities", "MainActivity.kt")
LAUNCHER_SCREEN = os.path.join(JAVA_PKG_DIR, "ui", "screens", "content", "LauncherScreen.kt")
ABOUT_SCREEN = os.path.join(JAVA_PKG_DIR, "ui", "screens", "content", "settings", "AboutInfoScreen.kt")
URL_MANAGER = os.path.join(JAVA_PKG_DIR, "path", "UrlManager.kt")
THEME_KT = os.path.join(THEME_DIR, "Theme.kt")

HERE = os.path.dirname(os.path.abspath(__file__))
NOVA_JAVA_SRC = os.path.join(HERE, "NovaModMenu.java")
NOVA_KOTLIN_SRC = os.path.join(HERE, "kotlin", "NovaEngine.kt")
FONTS_DIR = os.path.join(HERE, "fonts")
# (source file, licence file, res/font name, family name that must appear in the OFL text)
FONTS = (
    ("SpaceGrotesk-Variable.ttf", "SpaceGrotesk-OFL.txt", "nova_display.ttf", "Space Grotesk"),
    ("Inter-Variable.ttf", "Inter-OFL.txt", "nova_body.ttf", "Inter"),
)
ART_DIR = os.path.join(HERE, "art")
ART_FILES = ("ic_launcher_foreground.xml", "ic_launcher_monochrome.xml", "nova_logo.png",
             "nova_bg.webp", "nova_wordmark.png")
JAVA_DIR = os.path.join(HERE, "java")
JAVA_HELPERS = ("NovaFeeds.java", "NovaMusicService.java")   # at least these; every *.java there is copied
MANIFEST = os.path.join(SRC_MAIN, "AndroidManifest.xml")
CLICK_SRC = os.path.join(HERE, "sounds", "nova_click.ogg")
CONTROLS_SRC = os.path.join(HERE, "controls", "nova_phone.json")
DRIVERS_DIR = os.path.join(HERE, "drivers")
DRIVER_MANAGER = os.path.join(JAVA_PKG_DIR, "game", "plugin", "driver", "DriverPluginManager.kt")
CONTROL_MANAGER = os.path.join(JAVA_PKG_DIR, "game", "control", "ControlManager.kt")

# Mesa Turnip 26.2.3 for Adreno ("Stable Turnip v2" by whitebelyash, MIT). Pinned by SHA-256.
TURNIP_URL = "https://github.com/whitebelyash/AdrenoToolsDrivers/releases/download/stu_v2/stable-turnip-V2.zip"
TURNIP_ZIP_SHA256 = "426846964f9b9c3f182b9298a805e85c1f062a590f622cf4ddc9b0b5934a581e"
TURNIP_SO_SHA256 = "c2dc3ff00a1016bfc96e1513a7b0e21b92ea79d33fc8076b34e5fa70b0af8e9e"
TURNIP_ASSET_DIR = os.path.join(ASSETS, "nova_drivers", "turnip-26.2.3")

ICON_BG = "#FF0B2A2E"    # adaptive icon background: Nova dark teal
NOVA_BG = "#FF041013"    # window / splash background (NovaColors.Ink)

BRANDING_FQN = "com.movtery.zalithlauncher.nova.NovaBranding"


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------
class PatchError(Exception):
    pass


def fail(msg):
    print(f"\n[nova] PATCH FAILED: {msg}", file=sys.stderr)
    sys.exit(1)


def info(msg):
    print(f"[nova] {msg}")


CHANGED = []   # files this run actually modified


def read(path):
    if not os.path.isfile(path):
        raise PatchError(f"expected file not found: {path}")
    with open(path, "r", encoding="utf-8") as fp:
        return fp.read()


def write(path, text):
    """Write `text` to `path` only if it differs (keeps re-runs a true no-op)."""
    if os.path.isfile(path):
        with open(path, "r", encoding="utf-8", newline="") as fp:
            if fp.read() == text:
                return False
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as fp:
        fp.write(text)
    CHANGED.append(path)
    return True


def copy_file(src, dst):
    """Copy a (binary) file only if the destination differs."""
    if not os.path.isfile(src):
        raise PatchError(f"source file missing from patches/: {src}")
    with open(src, "rb") as fp:
        data = fp.read()
    if os.path.isfile(dst):
        with open(dst, "rb") as fp:
            if fp.read() == data:
                return False
    os.makedirs(os.path.dirname(dst) or ".", exist_ok=True)
    with open(dst, "wb") as fp:
        fp.write(data)
    CHANGED.append(dst)
    return True


def sub_once(path, pattern, repl, *, done_marker=None, flags=re.MULTILINE, desc=""):
    """Replace exactly one regex match in `path`.

    If `done_marker` (a plain string) is already present, the patch is
    considered applied and nothing happens. Otherwise the pattern must match
    exactly once or the run fails.
    """
    text = read(path)
    if done_marker is not None and done_marker in text:
        info(f"already applied: {desc or pattern} ({path})")
        return
    matches = list(re.finditer(pattern, text, flags))
    if len(matches) != 1:
        raise PatchError(
            f"{desc or 'patch'}: expected exactly 1 match for /{pattern}/ in {path}, "
            f"found {len(matches)}"
        )
    write(path, re.sub(pattern, repl, text, count=1, flags=flags))
    info(f"patched: {desc or pattern} ({path})")


def replace_literal(path, old, new, desc):
    """Replace the one occurrence of the literal `old` with `new`.

    Applied already  -> `new` is present and no stray `old` remains: no-op.
    Not applied yet  -> `old` must occur exactly once, else fail loudly.
    """
    text = read(path)
    if new in text:
        if old in text.replace(new, ""):
            raise PatchError(f"{desc}: patched and unpatched text both present in {path}")
        info(f"already applied: {desc}")
        return
    n = text.count(old)
    if n != 1:
        raise PatchError(f"{desc}: expected exactly 1 occurrence of\n{old}\nin {path}, found {n}")
    write(path, text.replace(old, new, 1))
    info(f"patched: {desc} ({path})")


def require(path, needles, what="upstream API changed"):
    text = read(path)
    for n in needles:
        if n not in text:
            raise PatchError(f"{what}: '{n}' not found in {path}")
    return text


# ---------------------------------------------------------------------------
# 0. Preflight: make sure we are in a ZalithLauncher2 checkout
# ---------------------------------------------------------------------------
def preflight():
    settings = "settings.gradle.kts"
    if not os.path.isfile(settings):
        raise PatchError(
            f"{settings} not found in {os.getcwd()} - run this from the ZalithLauncher2 repo root"
        )
    if 'include(":ZalithLauncher")' not in read(settings):
        raise PatchError('settings.gradle.kts does not include(":ZalithLauncher") - upstream layout changed')
    if not os.path.isfile("LICENSE"):
        raise PatchError("upstream LICENSE missing from the checkout (it must ship with the build)")
    for p in (os.path.join(MODULE, "build.gradle.kts"),
              os.path.join(MODULE, "gradle.properties"),
              os.path.join(SRC_MAIN, "AndroidManifest.xml"),
              MAIN_ACTIVITY, LAUNCHER_SCREEN, ABOUT_SCREEN, URL_MANAGER, THEME_KT,
              DRIVER_MANAGER, CONTROL_MANAGER,
              NOVA_JAVA_SRC, NOVA_KOTLIN_SRC, CLICK_SRC, CONTROLS_SRC, MANIFEST,
              *(os.path.join(JAVA_DIR, f) for f in JAVA_HELPERS),
              os.path.join(DRIVERS_DIR, "MESA-MIT.txt"), os.path.join(DRIVERS_DIR, "NOTICE.txt"),
              *(os.path.join(FONTS_DIR, f[0]) for f in FONTS), *(os.path.join(FONTS_DIR, f[1]) for f in FONTS),
              *(os.path.join(ART_DIR, f) for f in ART_FILES)):
        if not os.path.isfile(p):
            raise PatchError(f"required file missing: {p}")
    info("preflight OK: ZalithLauncher2 layout detected")


# ---------------------------------------------------------------------------
# 1. Branding through upstream's own build knobs
# ---------------------------------------------------------------------------
def patch_branding():
    props = os.path.join(MODULE, "gradle.properties")
    sub_once(props, r"^launcher_name=.*$", f"launcher_name={APP_IDENTIFIER}",
             done_marker=f"launcher_name={APP_IDENTIFIER}\n", desc="launcher_name")
    sub_once(props, r"^launcher_app_name=.*$", f"launcher_app_name={APP_NAME}",
             done_marker=f"launcher_app_name={APP_NAME}\n", desc="launcher_app_name")
    sub_once(props, r"^launcher_short_name=.*$", f"launcher_short_name={APP_SHORT_NAME}",
             done_marker=f"launcher_short_name={APP_SHORT_NAME}\n", desc="launcher_short_name")
    sub_once(props, r"^url_home=.*$", f"url_home={PROJECT_URL}",
             done_marker=f"url_home={PROJECT_URL}\n", desc="url_home")

    gradle = os.path.join(MODULE, "build.gradle.kts")
    # Only the applicationId changes; the Kotlin namespace (and therefore every
    # class name used by JNI) stays com.movtery.zalithlauncher.
    sub_once(gradle, r"^(\s*)applicationId\s*=\s*zalithPackageName\s*$",
             rf'\1applicationId = "{APPLICATION_ID}"',
             done_marker=f'applicationId = "{APPLICATION_ID}"', desc="applicationId")

    if 'android:label="${launcher_name}"' not in read(MANIFEST):
        raise PatchError("AndroidManifest.xml no longer uses ${launcher_name} for the app label")
    info("manifest label comes from launcher_app_name (no manifest edit needed)")

    # Project link in the About screen -> this fork (corresponding source).
    sub_once(URL_MANAGER,
             r'^const val URL_PROJECT: String = "[^"]*"$',
             f'const val URL_PROJECT: String = "{PROJECT_URL}"',
             done_marker=f'const val URL_PROJECT: String = "{PROJECT_URL}"', desc="URL_PROJECT")


# ---------------------------------------------------------------------------
# 2. Original brand art: launcher icon mark, in-app logo, background, wordmark
# ---------------------------------------------------------------------------
def patch_icon():
    drawable = os.path.join(RES, "drawable")
    for adaptive in ("ic_launcher.xml", "ic_launcher_round.xml"):
        require(os.path.join(RES, "mipmap-anydpi-v26", adaptive),
                ("@drawable/ic_launcher_foreground", "@color/ic_launcher_background",
                 "@drawable/ic_launcher_monochrome"),
                what=f"{adaptive} layout changed")
    for name in ("ic_launcher_foreground.xml", "ic_launcher_monochrome.xml", "img_launcher.png"):
        if not os.path.isfile(os.path.join(drawable, name)):
            raise PatchError(f"upstream drawable missing: {os.path.join(drawable, name)}")
    # The splash screen draws the same foreground.
    require(os.path.join(drawable, "splash_launcher.xml"), ("@drawable/ic_launcher_foreground",),
            what="splash_launcher.xml changed")

    copy_file(os.path.join(ART_DIR, "ic_launcher_foreground.xml"),
              os.path.join(drawable, "ic_launcher_foreground.xml"))
    copy_file(os.path.join(ART_DIR, "ic_launcher_monochrome.xml"),
              os.path.join(drawable, "ic_launcher_monochrome.xml"))
    copy_file(os.path.join(ART_DIR, "nova_logo.png"), os.path.join(drawable, "img_launcher.png"))
    with open(os.path.join(ART_DIR, "nova_bg.webp"), "rb") as fp:
        head = fp.read(12)
    if head[:4] != b"RIFF" or head[8:12] != b"WEBP":
        raise PatchError("patches/art/nova_bg.webp is not a WebP file")
    with open(os.path.join(ART_DIR, "nova_wordmark.png"), "rb") as fp:
        if fp.read(8) != b"\x89PNG\r\n\x1a\n":
            raise PatchError("patches/art/nova_wordmark.png is not a PNG file")
    art_out = os.path.join(ASSETS, "nova_art")
    copy_file(os.path.join(ART_DIR, "nova_bg.webp"), os.path.join(art_out, "nova_bg.webp"))
    copy_file(os.path.join(ART_DIR, "nova_wordmark.png"), os.path.join(art_out, "nova_wordmark.png"))
    stale = os.path.join(art_out, "nova_hero.webp")   # build #18's hero art
    if os.path.isfile(stale):
        os.remove(stale)
        CHANGED.append(stale)
    info("installed Nova icon mark, logo, background and wordmark (assets/nova_art/)")

    # The background colour lives in one of the values/*.xml files.
    values_dir = os.path.join(RES, "values")
    hits = [os.path.join(values_dir, f) for f in sorted(os.listdir(values_dir))
            if f.endswith(".xml") and '<color name="ic_launcher_background">' in read(os.path.join(values_dir, f))]
    if len(hits) != 1:
        raise PatchError(f"expected ic_launcher_background colour in exactly one values file, found {hits}")
    sub_once(hits[0], r'<color name="ic_launcher_background">[^<]*</color>',
             f'<color name="ic_launcher_background">{ICON_BG}</color>',
             done_marker=f'<color name="ic_launcher_background">{ICON_BG}</color>',
             desc="ic_launcher_background")


# ---------------------------------------------------------------------------
# 3. Nova's original button click
# ---------------------------------------------------------------------------
def patch_sounds():
    if not os.path.isdir(ASSETS):
        raise PatchError(f"assets dir not found: {ASSETS}")
    # Nova's original button click (fallback when the game's own click isn't downloaded).
    with open(CLICK_SRC, "rb") as fp:
        if fp.read(4) != b"OggS":
            raise PatchError(f"{CLICK_SRC} is not an Ogg file; regenerate it with patches/sounds/make_click.py")
    if copy_file(CLICK_SRC, os.path.join(ASSETS, "nova_sounds", "nova_click.ogg")):
        info("installed Nova's original click -> assets/nova_sounds/nova_click.ogg")
    # Earlier builds generated radio beats here; never ship them again.
    old = os.path.join(ASSETS, "nova_music")
    if os.path.isdir(old):
        shutil.rmtree(old)
        CHANGED.append(old)


# ---------------------------------------------------------------------------
# 4. Fonts (SIL OFL 1.1): Space Grotesk for headlines, Inter for body text
# ---------------------------------------------------------------------------
def patch_fonts():
    if not os.path.isdir(RES) or not os.path.isdir(ASSETS):
        raise PatchError(f"res/assets dirs not found: {RES}, {ASSETS}")
    for ttf, ofl, res_name, family in FONTS:
        text = read(os.path.join(FONTS_DIR, ofl))
        if "SIL OPEN FONT LICENSE Version 1.1" not in text or family not in text:
            raise PatchError(f"{ofl} is not the {family} OFL text")
        with open(os.path.join(FONTS_DIR, ttf), "rb") as fp:
            magic = fp.read(4)
        if magic not in (b"\x00\x01\x00\x00", b"OTTO", b"true"):
            raise PatchError(f"{ttf} is not a TrueType/OpenType font")
        copy_file(os.path.join(FONTS_DIR, ttf), os.path.join(RES, "font", res_name))
        copy_file(os.path.join(FONTS_DIR, ttf), os.path.join(ASSETS, "nova_fonts", ttf))
        # The OFL requires the licence to travel with the font.
        copy_file(os.path.join(FONTS_DIR, ofl), os.path.join(ASSETS, "nova_fonts", ofl))
    # Earlier builds shipped Press Start 2P and Anton; drop them if an old tree still has them.
    for stale in (os.path.join(RES, "font", "nova_pixel.ttf"), os.path.join(ASSETS, "nova_fonts", "nova_pixel.ttf"),
                  os.path.join(ASSETS, "nova_fonts", "OFL.txt"), os.path.join(ASSETS, "nova_fonts", "Anton-Regular.ttf"),
                  os.path.join(ASSETS, "nova_fonts", "Anton-OFL.txt")):
        if os.path.isfile(stale):
            os.remove(stale)
            CHANGED.append(stale)
    info("installed Space Grotesk + Inter (res/font/nova_display.ttf, nova_body.ttf; assets/nova_fonts/ with OFL texts)")


# ---------------------------------------------------------------------------
# 5. Compose theme: dark grainy teal scheme, Space Grotesk/Inter
# ---------------------------------------------------------------------------
NOVA_THEME_SRC = os.path.join(HERE, "kotlin", "NovaTheme.kt")


def patch_theme():
    require(THEME_KT, ("MaterialExpressiveTheme(", "fun ZalithLauncherTheme("),
            what="Theme.kt changed")
    if not os.path.isfile(os.path.join(THEME_DIR, "Type.kt")):
        raise PatchError("ui/theme/Type.kt missing (AppTypography)")
    theme = read(NOVA_THEME_SRC)
    for needle in ("package com.movtery.zalithlauncher.ui.theme", "val NovaColorScheme", "val NovaTypography",
                   "val NovaShapes", "R.font.nova_display", "R.font.nova_body"):
        if needle not in theme:
            raise PatchError(f"patches/kotlin/NovaTheme.kt: missing {needle}")
    write(os.path.join(THEME_DIR, "NovaTheme.kt"), theme)
    info("wrote ui/theme/NovaTheme.kt")
    replace_literal(THEME_KT,
                    "            colorScheme = currentDisplayScheme,\n",
                    "            colorScheme = NovaColorScheme,\n",
                    "Theme.kt colorScheme -> NovaColorScheme")
    replace_literal(THEME_KT,
                    "            typography = AppTypography,\n",
                    "            typography = NovaTypography,\n            shapes = NovaShapes,\n",
                    "Theme.kt typography -> NovaTypography + NovaShapes")

    # Dark window + splash in both day and night resources.
    values = os.path.join(RES, "values")
    write(os.path.join(values, "nova_colors.xml"),
          '<?xml version="1.0" encoding="utf-8"?>\n'
          '<!-- NovaLauncher (generated by apply_novalauncher.py) -->\n'
          '<resources>\n'
          f'    <color name="nova_background">{NOVA_BG}</color>\n'
          '</resources>\n')
    replace_literal(os.path.join(values, "themes.xml"),
                    '<style name="AppTheme.ZalithLauncher" parent="Theme.Material3.Light.NoActionBar">',
                    '<style name="AppTheme.ZalithLauncher" parent="Theme.Material3.Dark.NoActionBar">',
                    "values/themes.xml: dark parent theme")
    for qual in ("values", "values-night"):
        path = os.path.join(RES, qual, "themes.xml")
        replace_literal(path,
                        '<style name="AppTheme.ZalithLauncher" parent="Theme.Material3.Dark.NoActionBar">\n',
                        '<style name="AppTheme.ZalithLauncher" parent="Theme.Material3.Dark.NoActionBar">\n'
                        '        <item name="android:windowBackground">@color/nova_background</item>\n',
                        f"{qual}/themes.xml dark window background")
        replace_literal(path,
                        '        <item name="windowSplashScreenAnimatedIcon">@drawable/splash_launcher</item>\n',
                        '        <item name="windowSplashScreenAnimatedIcon">@drawable/splash_launcher</item>\n'
                        '        <item name="windowSplashScreenBackground">@color/nova_background</item>\n',
                        f"{qual}/themes.xml dark splash background")


# ---------------------------------------------------------------------------
# 6. Upstream prompts that don't apply to this fork
# ---------------------------------------------------------------------------
NOVA_BRANDING_KT = '''/*
 * NovaLauncher switches (generated by patches/apply_novalauncher.py).
 * Licensed under GPL-3.0, like Zalith Launcher 2.
 *
 * NovaLauncher is a separate build: upstream's update feed would offer upstream's
 * APK, and upstream's sponsor prompts and first-run guide describe upstream's UI.
 * These switches only gate those prompts; no engine, account or launch logic.
 */
package com.movtery.zalithlauncher.nova

object NovaBranding {
    /** Upstream's sponsor fetch / dialogs and the first-run guide. */
    fun upstreamPrompts(): Boolean = false

    /** Upstream's launch-time update check against upstream's release feed. */
    fun upstreamUpdateCheck(): Boolean = false
}
'''


def patch_prompts():
    write(os.path.join(NOVA_PKG_DIR, "NovaBranding.kt"), NOVA_BRANDING_KT)
    info("wrote nova/NovaBranding.kt")

    replace_literal(MAIN_ACTIVITY,
                    "        if (!isImporting && launcherUpgradeViewModel.operation == LauncherUpgradeOperation.None) {\n",
                    f"        if ({BRANDING_FQN}.upstreamUpdateCheck() && !isImporting && "
                    "launcherUpgradeViewModel.operation == LauncherUpgradeOperation.None) {\n",
                    "MainActivity: gate launch update check")
    replace_literal(MAIN_ACTIVITY,
                    "        lifecycleScope.launch {\n            sponsorsViewModel.loadOnStart(\n",
                    f"        if ({BRANDING_FQN}.upstreamPrompts()) lifecycleScope.launch {{\n"
                    "            sponsorsViewModel.loadOnStart(\n",
                    "MainActivity: gate sponsors fetch")
    replace_literal(MAIN_ACTIVITY,
                    "                if (!isImporting && finishedGame.state >= 100 && showSponsorship.state) {\n",
                    f"                if ({BRANDING_FQN}.upstreamPrompts() && !isImporting && "
                    "finishedGame.state >= 100 && showSponsorship.state) {\n",
                    "MainActivity: gate sponsorship dialog after 100 launches")

    replace_literal(LAUNCHER_SCREEN,
                    "        startGuideOnce(GuideKeys.Main)\n",
                    f"        if ({BRANDING_FQN}.upstreamPrompts()) startGuideOnce(GuideKeys.Main)\n",
                    "LauncherScreen: skip upstream first-run guide")


# ---------------------------------------------------------------------------
# 7. About screen: drop update / sponsor buttons, keep every credit
# ---------------------------------------------------------------------------
ABOUT_CHECK_UPDATE = '''                                Button(
                                    onClick = checkUpdate
                                ) {
                                    Text(text = stringResource(R.string.upgrade_title))
                                }
'''
ABOUT_AUTHOR_SPONSOR = '''                            text = stringResource(R.string.about_launcher_author_movtery_text, launcherName),
                            button = {
                                Button(
                                    onClick = { openLink(URL_SUPPORT) }
                                ) {
                                    Text(text = stringResource(R.string.about_sponsor))
                                }
                            }
'''
ABOUT_SPONSORS_ITEM = '''                        val launcherName = remember { launcherName() }

                        ButtonIconItem(
                            icon = painterResource(R.drawable.img_sponsor),
                            title = stringResource(R.string.about_sponsors_title),
                            text = stringResource(R.string.about_sponsors_summary, launcherName),
                            button = {
                                Button(
                                    onClick = onViewSponsors
                                ) {
                                    Text(text = stringResource(R.string.generic_view))
                                }
                            }
                        )
'''


def patch_about():
    replace_literal(ABOUT_SCREEN, ABOUT_CHECK_UPDATE,
                    "                                // NovaLauncher: upstream update check button removed\n",
                    "About: remove check-update button")
    replace_literal(ABOUT_SCREEN, ABOUT_AUTHOR_SPONSOR,
                    "                            text = stringResource(R.string.about_launcher_author_movtery_text, launcherName),\n"
                    "                            // NovaLauncher: author credit kept, upstream sponsor button removed\n"
                    "                            button = {}\n",
                    "About: remove author sponsor button")
    replace_literal(ABOUT_SCREEN, ABOUT_SPONSORS_ITEM,
                    "                        // NovaLauncher: upstream \"Launcher Sponsors\" item removed\n",
                    "About: remove Launcher Sponsors item")
    require(ABOUT_SCREEN, ("R.string.about_launcher_author_movtery_title",
                           "R.drawable.img_avatar_movtery", "openLink(URL_PROJECT)"),
            what="About screen: author credit / project link must stay")


# ---------------------------------------------------------------------------
# 8. Translations: no user-visible upstream name left
# ---------------------------------------------------------------------------
STRING_BODY = re.compile(r"<(string|item)\b[^>]*>(.*?)</\1>", re.S)


def patch_strings():
    pt = os.path.join(RES, "values-pt-rBR", "strings.xml")
    text = read(pt)
    if "ZalithLauncher2" in text:
        write(pt, text.replace("ZalithLauncher2", APP_NAME))
        info(f"patched: pt-BR strings ZalithLauncher2 -> {APP_NAME}")
    elif APP_NAME in text:
        info("already applied: pt-BR strings")
    else:
        raise PatchError(f"{pt}: expected the ZalithLauncher2 mention in crash_type_launcher")

    leftovers = []
    count = 0
    for d in sorted(os.listdir(RES)):
        p = os.path.join(RES, d, "strings.xml")
        if not (d.startswith("values") and os.path.isfile(p)):
            continue
        count += 1
        body = re.sub(r"<!--.*?-->", "", read(p), flags=re.S)
        for m in STRING_BODY.finditer(body):
            s = m.group(2)
            if "zalith" in s.lower() and GPL_CREDIT not in s:
                leftovers.append(f"{p}: {s.strip()[:120]}")
    if count == 0:
        raise PatchError("no strings.xml found under res/values*")
    if leftovers:
        raise PatchError("user-visible upstream name left in strings:\n  " + "\n  ".join(leftovers))
    info(f"checked {count} strings.xml files: no user-visible upstream name")


# ---------------------------------------------------------------------------
# 9. Nova home UI source + MainActivity hook + upstream API checks
# ---------------------------------------------------------------------------
HOOK = "com.movtery.zalithlauncher.nova.NovaModMenu.attach(this)"


def check_upstream_apis():
    """Every upstream API NovaModMenu.java calls, checked against upstream's Kotlin.

    javac would catch a rename too, but only in CI's full Gradle build; this
    gives a precise error up front. Java sees Kotlin top-level declarations
    through their file facade (_Numbers.kt -> _NumbersKt, ...), so those files
    must not rename their facade with @file:JvmName.
    """
    J = JAVA_PKG_DIR
    required = {
        ("viewmodel", "EventViewModel.kt"):
            ["class EventViewModel", "fun sendEvent(event: Event)", "sealed interface Launch : Event",
             "data class Game(val version: Version?) : Launch",
             # Quick-join a saved server: upstream's own event (adds --quickPlayMultiplayer).
             "data class PlayServer(val version: Version, val address: String): Launch"],
        ("viewmodel", "ScreenBackStackViewModel.kt"):
            ["class ScreenBackStackViewModel", "val mainScreen = NestedNavKey.Main()",
             "val settingsScreen = NestedNavKey.Settings()",
             "val downloadGameScreen = NestedNavKey.DownloadGame()",
             "val downloadModPackScreen = NestedNavKey.DownloadModPack()",
             "val downloadModScreen = NestedNavKey.DownloadMod()",
             "val downloadResourcePackScreen = NestedNavKey.DownloadResourcePack()",
             "val downloadShadersScreen = NestedNavKey.DownloadShaders()",
             "val clearBeforeNavKeys"],
        ("ui", "screens", "BackStackNavKey.kt"):
            ["abstract class BackStackNavKey<E: TitledNavKey>", ") : TitledNavKey",
             "var currentKey by mutableStateOf<E?>(null)",
             "fun navigateTo(screenKey: E, useClassEquality: Boolean = false)",
             "fun removeAndNavigateTo(removes: List<KClass<*>>, screenKey: E, useClassEquality: Boolean = false)",
             "fun clearWith(navKey: E)"],
        ("ui", "screens", "NestedNavKey.kt"):
            ["sealed interface NestedNavKey", "class Main : BackStackNavKey<TitledNavKey>()",
             "class Settings : BackStackNavKey<TitledNavKey>(",
             "class VersionSettings(@Contextual val version: Version) : BackStackNavKey<TitledNavKey>(",
             "class DownloadGame : BackStackNavKey<TitledNavKey>(",
             "class DownloadModPack : BackStackNavKey<TitledNavKey>(",
             "class DownloadMod : BackStackNavKey<TitledNavKey>(",
             "class DownloadResourcePack : BackStackNavKey<TitledNavKey>(",
             "class DownloadShaders : BackStackNavKey<TitledNavKey>("],
        ("ui", "screens", "NormalNavKey.kt"):
            ["sealed interface NormalNavKey : TitledNavKey", "data object LauncherMain : NormalNavKey",
             "data class AccountManager(", "val loginMenu: FirstLoginMenu = FirstLoginMenu.NONE",
             "data object VersionsManager : NormalNavKey", "sealed interface Settings : NormalNavKey",
             "data object Control : Settings", "data object JavaManager : Settings",
             "data object AboutInfo : Settings", "data object Multiplayer"],
        ("ui", "screens", "TitledNavKey.kt"):
            ["interface TitledNavKey"],
        ("ui", "screens", "content", "AccountManageScreen.kt"):
            ["enum class FirstLoginMenu", "NONE,", "MICROSOFT,"],
        ("ui", "screens", "content", "DownloadScreen.kt"):
            ["fun ScreenBackStackViewModel.navigateToDownload(targetScreen: TitledNavKey? = null)"],
        ("game", "version", "installed", "VersionsManager.kt"):
            ["object VersionsManager", "val versions = _versions.asStateFlow()",
             "val currentVersion = _currentVersion.asStateFlow()",
             "fun saveCurrentVersion(versionName: String, refresh: Boolean = true)"],
        ("game", "version", "installed", "Version.kt"):
            ["fun getVersionName(): String", "fun isValid()", "fun getGameDir(): File", "fun getVersionInfo() = versionInfo"],
        # Read-only use (list, current, switch, sign out): the patcher never edits game/account.
        ("game", "account", "AccountsManager.kt"):
            ["object AccountsManager", "val accountsFlow = _accountsFlow.asStateFlow()",
             "val currentAccountFlow = _currentAccountFlow.asStateFlow()",
             "fun setCurrentAccount(account: Account)", "fun deleteAccount(account: Account)"],
        ("game", "account", "AccountUtils.kt"):
            ["fun Account.isMicrosoftAccount(): Boolean", "fun Account.isAuthServerAccount(): Boolean",
             "fun Account.isLocalAccount(): Boolean"],
        ("game", "account", "Account.kt"):
            ["data class Account(", "val uniqueUUID: String", "var username: String"],
        ("game", "multirt", "RuntimesManager.kt"):
            ["object RuntimesManager", "fun getRuntimes(forceLoad: Boolean = false): List<Runtime>"],
        ("game", "multirt", "Runtime.kt"):
            ["data class Runtime(", "val name: String,", "val javaVersion: Int,", "fun isCompatible(): Boolean"],
        ("game", "renderer", "Renderers.kt"):
            ["object Renderers", "fun getRenderers(): List<RendererInterface>"],
        ("game", "renderer", "RendererInterface.kt"):
            ["interface RendererInterface", "fun getUniqueIdentifier(): String", "fun getRendererName(): String",
             "fun getMinMCVersion(): String? = null", "fun getMaxMCVersion(): String? = null"],
        # Renderer "26.3+" hint: upstream's own version comparator (same one its launch check uses).
        ("game", "version", "installed", "utils", "VersionCompare.kt"):
            ["package com.movtery.zalithlauncher.game.version.installed.utils",
             "fun String.isBiggerVer(other: String): Boolean", "fun String.isLowerVer(other: String): Boolean"],
        # Button sounds: the current game directory, to find the user's downloaded assets.
        ("game", "path", "GamePathHome.kt"):
            ["package com.movtery.zalithlauncher.game.path", "fun getGameHome(): String"],
        ("setting", "GameSettings.kt"):
            ["object GameSettings", 'val javaRuntime = stringSetting("javaRuntime"',
             'val autoPickJavaRuntime = boolSetting("autoPickJavaRuntime"',
             'val ramAllocation = intSetting("ramAllocation", null'],
        ("setting", "RendererSettings.kt"):
            ["object RendererSettings", 'val renderer = stringSetting("renderer"',
             'val resolutionRatio = intSetting("resolutionRatio", 100',
             'val resolutionRule = enumSetting("resolutionRule", ResolutionRule.PERCENTAGE)'],
        # Tap-to-click in menus: upstream's own mouse mode setting (Settings -> Controls).
        ("setting", "ControlSettings.kt"):
            ["object ControlSettings", 'val mouseControlMode = enumSetting("mouseControlMode", MouseControlMode.SLIDE)'],
        ("setting", "enums", "MouseControlMode.kt"):
            ["enum class MouseControlMode", "SLIDE(", "CLICK("],
        ("setting", "enums", "ResolutionRule.kt"):
            ["enum class ResolutionRule", "PERCENTAGE("],
        ("setting", "unit", "AbstractSettingUnit.kt"):
            ["abstract class AbstractSettingUnit<V>", "fun getValue(): V", "fun save(value: V)"],
        ("setting", "unit", "NullableIntSettingUnit.kt"):
            ["class NullableIntSettingUnit("],
        ("setting", "unit", "_Numbers.kt"):
            ["val NullableIntSettingUnit.min: Int", "fun NullableIntSettingUnit.getOrMin(): Int"],
        ("utils", "platform", "MemoryUtils.kt"):
            ["fun getMaxMemoryForSettings(context: Context): Int"],
    }
    required_perf = {
        # Resolution presets, the bundled Turnip, and the one-time reset of build #18's engine
        # values (NovaModMenu Perf.migrateV2 resets sustainedPerformance / jvmArgs / vulkanDriver).
        ("setting", "RendererSettings.kt"):
            ['val vulkanDriver = stringSetting("vulkanDriver", "default turnip")',
             'val sustainedPerformance = boolSetting("sustainedPerformance"'],
        ("setting", "GameSettings.kt"):
            ['val jvmArgs = stringSetting("jvmArgs", "")'],
        ("game", "plugin", "driver", "DriverPluginManager.kt"):
            ["object DriverPluginManager", "fun getDriverList(): List<Driver>",
             "fun getDriver(driverId: String): Driver"],
        ("game", "launch", "GameLauncher.kt"):
            ['envMap["DRIVER_PATH"] = DriverPluginManager.getDriver(version.getDriver()).path'],
        ("game", "renderer", "config", "RendererConfigStore.kt"):
            ["object GlobalRendererConfigStore : RendererConfigStore",
             "override fun getValue(rendererId: String, entryId: String): ConfigScalar?",
             "override fun putValue(rendererId: String, entryId: String, value: ConfigScalar)"],
        ("game", "renderer", "config", "RendererConfigSpec.kt"):
            ["sealed interface ConfigScalar", "data class IntValue(val value: Int)"],
        ("game", "renderer", "renderers", "MobileGluesRenderer.kt"):
            ["object MobileGluesRenderer : ConfigurableRenderer", 'id = "maxGlslCacheSize"',
             'target = ConfigTarget.JsonField("maxGlslCacheSize")', 'id = "enableANGLE"',
             "option(0, R.string.renderer_config_mg_angle_disable_when_possible)",
             "option(3, R.string.renderer_config_mg_angle_force_enable)",
             'override fun getUniqueIdentifier(): String = "acaf8100-bbaf-4d68-b30d-38bf42fcd640"'],
        ("game", "version", "installed", "VersionInfo.kt"):
            ["val minecraftVersion: String,", "val primaryLoader: LoaderInfo?", "val loader: ModLoader,"],
        ("game", "addons", "modloader", "ModLoader.kt"):
            ["FABRIC(", "QUILT(", "NEOFORGE(", "FORGE("],
        ("path", "PathManager.kt"):
            ["lateinit var DIR_CONTROL_LAYOUTS: File"],
        ("game", "control", "ControlManager.kt"):
            ["object ControlManager", "fun refresh()"],
    }
    for parts, needles in required.items():
        require(os.path.join(J, *parts), needles)
    for parts, needles in required_perf.items():
        require(os.path.join(J, *parts), needles)
    # File facades used by name from Java.
    for parts in (("setting", "unit", "_Numbers.kt"), ("utils", "platform", "MemoryUtils.kt"),
                  ("game", "account", "AccountUtils.kt"), ("ui", "screens", "content", "DownloadScreen.kt"),
                  ("game", "version", "installed", "utils", "VersionCompare.kt"),
                  ("game", "path", "GamePathHome.kt")):
        if "@file:JvmName" in read(os.path.join(J, *parts)):
            raise PatchError(f"upstream API changed: {os.path.join(J, *parts)} now sets @file:JvmName")
    # Upstream's main screen must still publish its current key (Nova shows itself on LauncherMain).
    require(os.path.join(J, "ui", "screens", "main", "MainScreen.kt"),
            ["screenBackStackModel.mainScreen.currentKey = currentKey"])
    info("upstream APIs used by the Nova home are present")


def patch_dashboard():
    src = read(NOVA_JAVA_SRC)
    if not re.search(r"^package com\.movtery\.zalithlauncher\.nova;", src, re.M):
        raise PatchError("NovaModMenu.java must declare package com.movtery.zalithlauncher.nova")
    if GPL_CREDIT not in src:
        raise PatchError(f"NovaModMenu.java must keep the About credit: {GPL_CREDIT}")
    write(os.path.join(NOVA_PKG_DIR, "NovaModMenu.java"), src)
    info(f"installed Nova home -> {NOVA_PKG_DIR}/NovaModMenu.java")
    engine = read(NOVA_KOTLIN_SRC)
    if not re.search(r"^package com\.movtery\.zalithlauncher\.nova$", engine, re.M):
        raise PatchError("NovaEngine.kt must declare package com.movtery.zalithlauncher.nova")
    write(os.path.join(NOVA_PKG_DIR, "NovaEngine.kt"), engine)
    info(f"installed Nova engine helpers -> {NOVA_PKG_DIR}/NovaEngine.kt")
    helpers = sorted(glob.glob(os.path.join(JAVA_DIR, "*.java")))
    names = {os.path.basename(h) for h in helpers}
    for need in JAVA_HELPERS:
        if need not in names:
            raise PatchError(f"patches/java/{need} missing")
    for h in helpers:
        src = read(h)
        if not re.search(r"^package com\.movtery\.zalithlauncher\.nova;", src, re.M):
            raise PatchError(f"{h} must declare package com.movtery.zalithlauncher.nova")
        write(os.path.join(NOVA_PKG_DIR, os.path.basename(h)), src)
    info(f"installed Nova Java helpers -> {NOVA_PKG_DIR}/ ({', '.join(sorted(names))})")

    # Insert right after super.onCreate(...) inside MainActivity.onCreate.
    sub_once(
        MAIN_ACTIVITY,
        r"(override fun onCreate\(savedInstanceState: Bundle\?\) \{\n([ \t]*)super\.onCreate\(savedInstanceState\)\n)",
        r"\1\2// NovaLauncher home (overlay; upstream navigation untouched)\n\2" + HOOK + "\n",
        done_marker=HOOK,
        desc="MainActivity.onCreate hook",
    )
    check_upstream_apis()


# ---------------------------------------------------------------------------
# 9b. Manifest: on-device music (NovaMusicService)
# ---------------------------------------------------------------------------
MUSIC_SERVICE = "com.movtery.zalithlauncher.nova.NovaMusicService"
MANIFEST_PERMS_ANCHOR = '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n'
MANIFEST_PERMS = (
    "    <!-- NovaLauncher: Music tab plays the songs already on the phone (MediaStore) in a\n"
    "         media foreground service. READ_EXTERNAL_STORAGE (Android 12 and older) is\n"
    "         already declared by upstream. -->\n"
    '    <uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />\n'
    '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />\n'
)
MANIFEST_SERVICE = (
    "        <!-- NovaLauncher: on-device music player (MediaSession + media notification) -->\n"
    "        <service\n"
    f'            android:name="{MUSIC_SERVICE}"\n'
    '            android:exported="false"\n'
    '            android:foregroundServiceType="mediaPlayback" />\n\n'
)


def patch_manifest():
    text = require(MANIFEST, (MANIFEST_PERMS_ANCHOR,
                              '<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" />',
                              "    </application>\n"),
                   what="AndroidManifest.xml changed")
    for perm in ("READ_MEDIA_AUDIO", "FOREGROUND_SERVICE_MEDIA_PLAYBACK"):
        if text.count(f'android.permission.{perm}"') > (1 if MUSIC_SERVICE in text else 0):
            raise PatchError(f"AndroidManifest.xml already declares {perm} upstream; update the patcher")
    replace_literal(MANIFEST, MANIFEST_PERMS_ANCHOR, MANIFEST_PERMS_ANCHOR + MANIFEST_PERMS,
                    "manifest: READ_MEDIA_AUDIO + FOREGROUND_SERVICE_MEDIA_PLAYBACK")
    text = read(MANIFEST)
    if MUSIC_SERVICE not in text:
        if text.count("    </application>\n") != 1:
            raise PatchError("AndroidManifest.xml: expected exactly one </application>")
        write(MANIFEST, text.replace("    </application>\n", MANIFEST_SERVICE + "    </application>\n", 1))
        info("patched: manifest NovaMusicService (foregroundServiceType=mediaPlayback)")
    else:
        info("already applied: manifest NovaMusicService")


# ---------------------------------------------------------------------------
# 10. Newer Vulkan driver for Adreno: Mesa Turnip 26.2.3 (MIT), pinned download
# ---------------------------------------------------------------------------
TURNIP_HOOK = "com.movtery.zalithlauncher.nova.NovaDrivers.bundledTurnipDir(context)"
INIT_DRIVER_ANCHOR = """                name = "Turnip 24.3.4",
                path = applicationInfo.nativeLibraryDir,
                isLauncher = true
            )
        )
"""


def fetch_turnip_zip():
    """The pinned release zip: NOVA_TURNIP_ZIP (a local copy) or a download, SHA-256 checked."""
    local = os.environ.get("NOVA_TURNIP_ZIP")
    if local:
        with open(local, "rb") as fp:
            data = fp.read()
    else:
        req = urllib.request.Request(TURNIP_URL, headers={"User-Agent": "NovaLauncher-build"})
        last = None
        for _ in range(3):
            try:
                with urllib.request.urlopen(req, timeout=60) as r:
                    data = r.read()
                break
            except Exception as e:  # network hiccup: retry
                last = e
        else:
            raise PatchError(f"could not download {TURNIP_URL}: {last}")
    digest = hashlib.sha256(data).hexdigest()
    if digest != TURNIP_ZIP_SHA256:
        raise PatchError(f"Turnip zip SHA-256 mismatch: got {digest}, expected {TURNIP_ZIP_SHA256}")
    return data


def patch_drivers():
    so_dst = os.path.join(TURNIP_ASSET_DIR, "libvulkan_freedreno.so")
    have = None
    if os.path.isfile(so_dst):
        with open(so_dst, "rb") as fp:
            have = hashlib.sha256(fp.read()).hexdigest()
    if have != TURNIP_SO_SHA256:
        with zipfile.ZipFile(io.BytesIO(fetch_turnip_zip())) as z:
            so = z.read("libvulkan_freedreno.so")
            meta = json.loads(z.read("meta.json").decode("utf-8"))
        if hashlib.sha256(so).hexdigest() != TURNIP_SO_SHA256:
            raise PatchError("libvulkan_freedreno.so inside the Turnip zip has an unexpected SHA-256")
        if so[:4] != b"\x7fELF" or so[4] != 2 or b"Mesa 26.2.3" not in so:
            raise PatchError("bundled Turnip is not the expected 64-bit Mesa 26.2.3 library")
        if meta.get("libraryName") != "libvulkan_freedreno.so":
            raise PatchError(f"unexpected Turnip meta.json: {meta}")
        os.makedirs(TURNIP_ASSET_DIR, exist_ok=True)
        with open(so_dst, "wb") as fp:
            fp.write(so)
        CHANGED.append(so_dst)
        write(os.path.join(TURNIP_ASSET_DIR, "meta.json"), json.dumps(meta, indent=2) + "\n")
        info("bundled Mesa Turnip 26.2.3 -> assets/nova_drivers/turnip-26.2.3/")
    else:
        info("already applied: bundled Mesa Turnip 26.2.3")
    copy_file(os.path.join(DRIVERS_DIR, "MESA-MIT.txt"), os.path.join(TURNIP_ASSET_DIR, "LICENSE-MESA-MIT.txt"))
    copy_file(os.path.join(DRIVERS_DIR, "NOTICE.txt"), os.path.join(TURNIP_ASSET_DIR, "NOTICE.txt"))

    # Upstream loads a driver directory through DRIVER_PATH (driver_helper.c dlopens
    # liblinkerhook.so + libvulkan_freedreno.so from it). Register ours next to upstream's.
    require(DRIVER_MANAGER, ("fun initDriver(context: Context)", "driverList.add(", "Driver("),
            what="DriverPluginManager.initDriver changed")
    require(os.path.join(JAVA_PKG_DIR, "game", "plugin", "driver", "Driver.kt"),
            ("val id: String,", "appName: String,", "appVersion: String,", "val name: String,",
             "val summary: String? = null,", "val path: String,", "val isLauncher: Boolean,"),
            what="Driver constructor changed")
    require(os.path.join(SRC_MAIN, "jni", "driver_helper", "driver_helper.c"),
            ('linker_ns_dlopen("liblinkerhook.so"', '"libvulkan_freedreno.so"'),
            what="upstream Turnip loader changed")
    replace_literal(DRIVER_MANAGER, INIT_DRIVER_ANCHOR, INIT_DRIVER_ANCHOR + f"""        // NovaLauncher: newer bundled Mesa Turnip 26.2.3 (Adreno only; see nova/NovaEngine.kt)
        {TURNIP_HOOK}?.let {{ dir ->
            driverList.add(
                Driver(
                    id = com.movtery.zalithlauncher.nova.NovaDrivers.TURNIP_ID,
                    appName = "",
                    appVersion = "",
                    name = com.movtery.zalithlauncher.nova.NovaDrivers.TURNIP_NAME,
                    summary = com.movtery.zalithlauncher.nova.NovaDrivers.TURNIP_SUMMARY,
                    path = dir.absolutePath,
                    isLauncher = true
                )
            )
        }}
""", "DriverPluginManager.initDriver: register bundled Turnip 26.2.3")


# ---------------------------------------------------------------------------
# 11. "Nova Phone" touch controls as upstream's first-run default layout
# ---------------------------------------------------------------------------
def patch_controls():
    require(CONTROL_MANAGER, ('copyAssetFile(fileName = "default_layout.json", output = file, overwrite = false)',
                              "if (files.isEmpty()) {"),
            what="ControlManager no longer unpacks default_layout.json only for an empty folder")
    layout = json.loads(read(CONTROLS_SRC))
    if layout.get("editorVersion") != 12:
        raise PatchError("nova_phone.json: editorVersion must match upstream's EDITOR_VERSION 12")
    require(os.path.join("LayerController", "src", "main", "java", "com", "movtery", "layer_controller", "Version.kt"),
            ("internal const val EDITOR_VERSION = 12",), what="LayerController editor version changed")
    if layout["info"]["name"]["default"] != "Nova Phone":
        raise PatchError("nova_phone.json: layout name must be 'Nova Phone' (NovaModMenu looks for it)")
    copy_file(CONTROLS_SRC, os.path.join(ASSETS, "default_layout.json"))
    copy_file(CONTROLS_SRC, os.path.join(ASSETS, "nova_controls", "nova_phone.json"))
    info("installed the Nova Phone control layout (first-run default + assets/nova_controls/)")


def guard_untouched():
    """Belt and braces: no sign-in / account code or screen may be changed by this script.

    Upstream's account and login screens only pick up the global theme (Theme.kt);
    their own files are never edited.
    """
    bad = [p for p in CHANGED
           if os.sep + os.path.join("game", "account") + os.sep in p
           or re.search(r"(account|login|signin|sign_in|microsoft|auth)", os.path.basename(p), re.I)]
    if bad:
        raise PatchError(f"refusing: patcher modified sign-in/account code: {bad}")


def main():
    try:
        preflight()
        patch_branding()
        patch_icon()
        patch_sounds()
        patch_fonts()
        patch_theme()
        patch_prompts()
        patch_about()
        patch_strings()
        patch_dashboard()
        patch_manifest()
        patch_drivers()
        patch_controls()
        guard_untouched()
    except PatchError as e:
        fail(str(e))
    if CHANGED:
        info(f"all NovaLauncher patches applied ({len(CHANGED)} files changed)")
    else:
        info("all NovaLauncher patches already applied (no files changed)")


if __name__ == "__main__":
    main()
