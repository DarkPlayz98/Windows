#!/usr/bin/env python3
"""
NovaLauncher patcher for ZalithLauncher2.

Run from the root of a ZalithLauncher2 checkout:

    python3 ../patches/apply_novalauncher.py

What it does (and nothing else):
  1. Rebrands the app (name, identifier, application id) through upstream's
     own gradle.properties / build.gradle.kts knobs.
  2. Replaces the adaptive launcher icon with the NovaLauncher orb.
  3. Generates a few ORIGINAL beats with ffmpeg and bundles them as assets
     for the dashboard music player (no third-party / copyrighted audio).
  4. Copies the NovaLauncher dashboard (NovaModMenu.java) into the app module.
  5. Hooks the dashboard into MainActivity.onCreate.

It deliberately does NOT touch accounts, Microsoft sign-in, ownership checks,
demo mode, or anything under game/account. Upstream behaviour is kept as is.

Every patch is strict: if its target text is not found exactly as expected,
the script prints what it was looking for and exits non-zero, so CI fails
loudly instead of silently producing an unpatched build. Patches are
idempotent: re-running the script on an already-patched tree is a no-op.
"""

import os
import re
import shutil
import subprocess
import sys

# ---------------------------------------------------------------------------
# Configuration
# ---------------------------------------------------------------------------
APP_NAME = "NovaLauncher"          # user-visible app label
APP_IDENTIFIER = "NovaLauncher"    # used in APK file names / clip labels
APP_SHORT_NAME = "NOVA"
APPLICATION_ID = "com.novalauncher.app"  # distinct id: installs next to upstream

MODULE = "ZalithLauncher"
SRC_MAIN = os.path.join(MODULE, "src", "main")
RES = os.path.join(SRC_MAIN, "res")
ASSETS = os.path.join(SRC_MAIN, "assets")
JAVA_PKG_DIR = os.path.join(SRC_MAIN, "java", "com", "movtery", "zalithlauncher")
NOVA_PKG_DIR = os.path.join(JAVA_PKG_DIR, "nova")
MAIN_ACTIVITY = os.path.join(JAVA_PKG_DIR, "ui", "activities", "MainActivity.kt")

HERE = os.path.dirname(os.path.abspath(__file__))
NOVA_JAVA_SRC = os.path.join(HERE, "NovaModMenu.java")

ACCENT = "#FF7A59"       # Nova coral, the single accent colour
ICON_BG = "#14151A"      # dark icon background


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


def read(path):
    if not os.path.isfile(path):
        raise PatchError(f"expected file not found: {path}")
    with open(path, "r", encoding="utf-8") as fp:
        return fp.read()


def write(path, text):
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as fp:
        fp.write(text)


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
    new_text = re.sub(pattern, repl, text, count=1, flags=flags)
    write(path, new_text)
    info(f"patched: {desc or pattern} ({path})")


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
    for p in (os.path.join(MODULE, "build.gradle.kts"),
              os.path.join(MODULE, "gradle.properties"),
              os.path.join(SRC_MAIN, "AndroidManifest.xml"),
              MAIN_ACTIVITY,
              NOVA_JAVA_SRC):
        if not os.path.isfile(p):
            raise PatchError(f"required file missing: {p}")
    if not shutil.which("ffmpeg"):
        raise PatchError("ffmpeg is not installed (needed to generate the original beats)")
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

    gradle = os.path.join(MODULE, "build.gradle.kts")
    # Only the applicationId changes; the Kotlin namespace (and therefore every
    # class name used by JNI) stays com.movtery.zalithlauncher.
    sub_once(gradle, r"^(\s*)applicationId\s*=\s*zalithPackageName\s*$",
             rf'\1applicationId = "{APPLICATION_ID}"',
             done_marker=f'applicationId = "{APPLICATION_ID}"', desc="applicationId")

    manifest = os.path.join(SRC_MAIN, "AndroidManifest.xml")
    mtxt = read(manifest)
    if 'android:label="${launcher_name}"' not in mtxt:
        raise PatchError("AndroidManifest.xml no longer uses ${launcher_name} for the app label")
    info("manifest label comes from launcher_app_name (no manifest edit needed)")


# ---------------------------------------------------------------------------
# 2. Launcher icon: Nova orb (adaptive icon, vector)
# ---------------------------------------------------------------------------
ICON_FOREGROUND = f"""<?xml version="1.0" encoding="utf-8"?>
<!-- NovaLauncher orb (generated by apply_novalauncher.py) -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <!-- soft halo -->
    <path android:pathData="M54,54m-30,0a30,30 0,1 1,60 0a30,30 0,1 1,-60 0">
        <aapt:attr name="android:fillColor">
            <gradient android:type="radial" android:centerX="54" android:centerY="54"
                android:gradientRadius="30"
                android:startColor="#55FF7A59" android:endColor="#00FF7A59" />
        </aapt:attr>
    </path>
    <!-- orb -->
    <path android:pathData="M54,54m-20,0a20,20 0,1 1,40 0a20,20 0,1 1,-40 0">
        <aapt:attr name="android:fillColor">
            <gradient android:type="radial" android:centerX="47" android:centerY="46"
                android:gradientRadius="26">
                <item android:offset="0" android:color="#FFFFD9C7" />
                <item android:offset="0.45" android:color="{ACCENT}" />
                <item android:offset="1" android:color="#FFB23A5E" />
            </gradient>
        </aapt:attr>
    </path>
    <!-- specular highlight -->
    <path android:fillColor="#66FFFFFF"
        android:pathData="M46,45m-6,0a6,4.5 0,1 1,12 0a6,4.5 0,1 1,-12 0" />
</vector>
"""

ICON_MONOCHROME = """<?xml version="1.0" encoding="utf-8"?>
<!-- NovaLauncher orb, monochrome (generated by apply_novalauncher.py) -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:fillColor="#FFFFFFFF"
        android:pathData="M54,54m-20,0a20,20 0,1 1,40 0a20,20 0,1 1,-40 0" />
</vector>
"""


def patch_icon():
    drawable = os.path.join(RES, "drawable")
    fg = os.path.join(drawable, "ic_launcher_foreground.xml")
    mono = os.path.join(drawable, "ic_launcher_monochrome.xml")
    for adaptive in ("ic_launcher.xml", "ic_launcher_round.xml"):
        a = read(os.path.join(RES, "mipmap-anydpi-v26", adaptive))
        for ref in ("@drawable/ic_launcher_foreground", "@color/ic_launcher_background"):
            if ref not in a:
                raise PatchError(f"{adaptive} no longer references {ref}")
    read(fg)
    read(mono)  # existence checks (raise if missing)
    write(fg, ICON_FOREGROUND)
    write(mono, ICON_MONOCHROME)
    info("wrote Nova orb adaptive icon foreground + monochrome")

    # The background colour lives in one of the values/*.xml files.
    values_dir = os.path.join(RES, "values")
    hits = []
    for f in sorted(os.listdir(values_dir)):
        p = os.path.join(values_dir, f)
        if f.endswith(".xml") and '<color name="ic_launcher_background">' in read(p):
            hits.append(p)
    if len(hits) != 1:
        raise PatchError(f"expected ic_launcher_background colour in exactly one values file, found {hits}")
    sub_once(hits[0], r'<color name="ic_launcher_background">[^<]*</color>',
             f'<color name="ic_launcher_background">{ICON_BG}</color>',
             done_marker=f'<color name="ic_launcher_background">{ICON_BG}</color>',
             desc="ic_launcher_background")


# ---------------------------------------------------------------------------
# 3. Original beats, generated with ffmpeg (no downloaded music)
# ---------------------------------------------------------------------------
# (file, title, bpm, root Hz, 4-step chord offsets in semitones)
BEATS = [
    ("nova_drift.mp3",      "Nova Drift",       150, 55.00, (0, 3, 5, 7)),
    ("midnight_circuit.mp3", "Midnight Circuit", 140, 49.00, (0, -2, 3, 5)),
    ("neon_pulse.mp3",      "Neon Pulse",       165, 58.27, (0, 5, 3, -2)),
]
BEAT_SECONDS = 32


def beat_expr(bpm, root, steps):
    T = 60.0 / bpm            # one beat
    bar = 4 * T
    # chord step changes every beat: semitone offset k -> 2^(k/12)
    k = (f"if(lt(mod(t,{bar:.5f}),{T:.5f}),{steps[0]},"
         f"if(lt(mod(t,{bar:.5f}),{2*T:.5f}),{steps[1]},"
         f"if(lt(mod(t,{bar:.5f}),{3*T:.5f}),{steps[2]},{steps[3]})))")
    ph = f"mod(t,{T:.5f})"          # time since last beat
    e8 = f"mod(t,{T/2:.5f})"        # time since last eighth
    kick = f"0.55*sin(2*PI*48*t+7*exp(-{ph}*28))*exp(-{ph}*7)"
    bass = f"0.30*tanh(2.5*sin(2*PI*{root}*pow(2,({k})/12)*t))*exp(-{ph}*1.6)"
    bell_f = f"{root*8:.3f}*pow(2,({k})/12)"
    bell = (f"0.13*(sgn(sin(2*PI*{bell_f}*t))+0.6*sgn(sin(2*PI*{bell_f}*1.48*t)))"
            f"*exp(-{e8}*14)")
    hat = f"0.07*(2*random(0)-1)*exp(-{e8}*70)"
    return f"{kick}+{bass}+{bell}+{hat}"


def patch_music():
    out_dir = os.path.join(ASSETS, "nova_music")
    if not os.path.isdir(ASSETS):
        raise PatchError(f"assets dir not found: {ASSETS}")
    os.makedirs(out_dir, exist_ok=True)
    for fname, title, bpm, root, steps in BEATS:
        out = os.path.join(out_dir, fname)
        if os.path.isfile(out) and os.path.getsize(out) > 50_000:
            info(f"beat exists: {fname}")
            continue
        expr = beat_expr(bpm, root, steps)
        cmd = [
            "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
            "-f", "lavfi",
            "-i", f"aevalsrc='{expr}':s=44100:d={BEAT_SECONDS}",
            "-af", "highpass=f=30,lowpass=f=9000,acompressor=threshold=0.25:ratio=3,"
                   "afade=t=in:d=0.3,afade=t=out:st=%d:d=1.5,alimiter=limit=0.9" % (BEAT_SECONDS - 2),
            "-ac", "2", "-codec:a", "libmp3lame", "-b:a", "128k",
            "-metadata", f"title={title}", "-metadata", "artist=NovaLauncher (original)",
            out,
        ]
        res = subprocess.run(cmd, capture_output=True, text=True)
        if res.returncode != 0 or not os.path.isfile(out) or os.path.getsize(out) < 50_000:
            raise PatchError(f"ffmpeg failed to generate {fname}:\n{res.stderr}")
        info(f"generated original beat {fname} ({os.path.getsize(out)} bytes)")

    # Track list for the dashboard (title per file). Simple TSV, read at runtime.
    write(os.path.join(out_dir, "tracks.tsv"),
          "".join(f"{f}\t{title}\t{bpm} BPM\n" for f, title, bpm, _, _ in BEATS))


# ---------------------------------------------------------------------------
# 4 + 5. Dashboard source + MainActivity hook
# ---------------------------------------------------------------------------
HOOK = "com.movtery.zalithlauncher.nova.NovaModMenu.attach(this)"


def patch_dashboard():
    src = read(NOVA_JAVA_SRC)
    if not re.search(r"^package com\.movtery\.zalithlauncher\.nova;", src, re.M):
        raise PatchError("NovaModMenu.java must declare package com.movtery.zalithlauncher.nova")
    os.makedirs(NOVA_PKG_DIR, exist_ok=True)
    write(os.path.join(NOVA_PKG_DIR, "NovaModMenu.java"), src)
    info(f"copied dashboard -> {NOVA_PKG_DIR}/NovaModMenu.java")

    # Insert right after super.onCreate(...) inside MainActivity.onCreate.
    sub_once(
        MAIN_ACTIVITY,
        r"(override fun onCreate\(savedInstanceState: Bundle\?\) \{\n([ \t]*)super\.onCreate\(savedInstanceState\)\n)",
        r"\1\2// NovaLauncher home dashboard (overlay; upstream navigation untouched)\n\2" + HOOK + "\n",
        done_marker=HOOK,
        desc="MainActivity.onCreate hook",
    )

    # Upstream classes the dashboard calls directly. If upstream renames any of
    # them the Java compile would fail anyway; checking here gives a clearer error.
    required = {
        os.path.join(JAVA_PKG_DIR, "viewmodel", "EventViewModel.kt"):
            ["class EventViewModel", "fun sendEvent(event: Event)",
             "data class Game(val version: Version?) : Launch"],
        os.path.join(JAVA_PKG_DIR, "viewmodel", "ScreenBackStackViewModel.kt"):
            ["class ScreenBackStackViewModel", "val mainScreen = NestedNavKey.Main()",
             "val settingsScreen = NestedNavKey.Settings()",
             "val downloadModScreen = NestedNavKey.DownloadMod()", "val clearBeforeNavKeys"],
        os.path.join(JAVA_PKG_DIR, "ui", "screens", "BackStackNavKey.kt"):
            ["fun navigateTo(screenKey: E, useClassEquality: Boolean = false)",
             "fun removeAndNavigateTo(removes: List<KClass<*>>, screenKey: E, useClassEquality: Boolean = false)"],
        os.path.join(JAVA_PKG_DIR, "ui", "screens", "NormalNavKey.kt"):
            ["data class AccountManager(", "data object VersionsManager : NormalNavKey"],
        os.path.join(JAVA_PKG_DIR, "ui", "screens", "content", "AccountManageScreen.kt"):
            ["enum class FirstLoginMenu"],
        os.path.join(JAVA_PKG_DIR, "ui", "screens", "content", "DownloadScreen.kt"):
            ["fun ScreenBackStackViewModel.navigateToDownload(targetScreen: TitledNavKey? = null)"],
        os.path.join(JAVA_PKG_DIR, "game", "version", "installed", "VersionsManager.kt"):
            ["object VersionsManager", "val versions = _versions.asStateFlow()",
             "val currentVersion = _currentVersion.asStateFlow()",
             "fun saveCurrentVersion(versionName: String, refresh: Boolean = true)"],
        os.path.join(JAVA_PKG_DIR, "game", "version", "installed", "Version.kt"):
            ["fun getVersionName(): String", "fun isValid()"],
        os.path.join(JAVA_PKG_DIR, "game", "account", "AccountsManager.kt"):
            ["object AccountsManager", "val currentAccountFlow = _currentAccountFlow.asStateFlow()"],
        os.path.join(JAVA_PKG_DIR, "game", "account", "AccountUtils.kt"):
            ["fun Account.isMicrosoftAccount(): Boolean"],
        os.path.join(JAVA_PKG_DIR, "game", "account", "Account.kt"):
            ["var username: String"],
    }
    for path, needles in required.items():
        text = read(path)
        for n in needles:
            if n not in text:
                raise PatchError(f"upstream API changed: '{n}' not found in {path}")

    # The dashboard skips itself for file imports by reading this intent extra in attach(),
    # which only works while the hook runs before MainActivity consumes (and removes) it.
    splash = os.path.join(JAVA_PKG_DIR, "ui", "activities", "SplashActivity.kt")
    if not re.search(r'const val EXTRA_IMPORT_TYPE\s*=\s*"EXTRA_IMPORT_TYPE"', read(splash)):
        raise PatchError(f"upstream API changed: EXTRA_IMPORT_TYPE constant not found in {splash}")
    main = read(MAIN_ACTIVITY)
    consume = "handleImportIfNeeded(intent)"
    if consume not in main or main.index(HOOK) > main.index(consume):
        raise PatchError(f"MainActivity: dashboard hook must run before {consume}")
    info("upstream APIs used by the dashboard are present")


def main():
    try:
        preflight()
        patch_branding()
        patch_icon()
        patch_music()
        patch_dashboard()
    except PatchError as e:
        fail(str(e))
    info("all NovaLauncher patches applied successfully")


if __name__ == "__main__":
    main()
