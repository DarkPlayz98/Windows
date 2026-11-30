# NovaLauncher – changes

NovaLauncher is a rebrand + home dashboard on top of
[Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2) (GPL-3.0).
The workflow clones upstream, runs `patches/apply_novalauncher.py`, and builds an arm64 debug APK.

## GitHub secrets to set

Settings → Secrets and variables → Actions → New repository secret:

| Secret | Required? | What it is |
|---|---|---|
| `OAUTH_CLIENT_ID` | Yes, for Microsoft sign-in | Client ID of **your own** Azure (Entra ID) app registration, set up for the device-code flow (public client). New apps must also be approved for the Minecraft Services API through Mojang's form. Without it the APK still builds, but sign-in fails. |
| `CURSEFORGE_API_KEY` | Optional | Your key from the CurseForge for Studios console. Without it, CurseForge search is unavailable; Modrinth still works. |

There is no fallback client ID. The old value `00000000402b5328` is not
upstream's ID: upstream ships no ID at all. That value belongs to Microsoft's
own Minecraft launcher, so a third-party app shouldn't use it.
The CurseForge key that was hardcoded in the old workflow has been removed.
**It was public in this repo's history, so revoke it in the CurseForge console.**

## Removed

- **Every license-circumvention patch is gone:** forced `doesOwnGame = true`,
  `isDemo()` forced to false, the try/catch wrappers that faked success in
  `acquireMinecraftToken` / `fetchOwnedItems` / `checkMcStore` / `checkMcProfile`,
  the `PojavProfile` fallback to a generated account, `completeBedrockLoginFallback`,
  offline-UUID accounts written as Microsoft accounts, the guest/offline toggle,
  gamertag capture, and the custom live.com OAuth WebView. The patcher doesn't
  touch anything under `game/account`. Upstream's Microsoft sign-in, ownership
  checks and demo behaviour run unchanged. (Owners of *Java & Bedrock Edition
  for PC* already own Java Edition, so normal sign-in works for them.)
- **yt-dlp and the copyrighted tracks:** no more SoundCloud/YouTube downloads,
  archive.org stream URLs or YouTube embeds. The player now uses only original
  beats generated with ffmpeg at build time, plus files the user picks.
- **Bundled Mojang client jars:** step 4 (pre-downloading `rd-132211` / `1.0`
  into the APK) is removed. Players download versions through the launcher as usual.
- **Dead PojavLauncher patches:** upstream is now a Kotlin/Compose app in
  `ZalithLauncher/`. `app_pojavlauncher/`, `Tools.java`, `MainMenuFragment.java`,
  `PojavProfile.java` and similar files don't exist there, so every old patch
  silently did nothing. Also removed: the compileSdk 37→36 downgrade (upstream
  needs 37.2), the `AarMetadata` task disabling, and the code that hid upstream screens.

## Fixed

- **The patcher now targets the real upstream layout**
  (`settings.gradle.kts` → `:ZalithLauncher`, package `com.movtery.zalithlauncher`).
  - Branding goes through upstream's own build settings: `launcher_name`,
    `launcher_app_name` and `launcher_short_name` in `ZalithLauncher/gradle.properties`.
    The app shows as **NovaLauncher**.
  - `applicationId` is `com.novalauncher.app`, so the debug build is
    `com.novalauncher.app.v2.debug` and installs next to upstream.
    The Kotlin namespace and class names are unchanged, so JNI keeps working.
  - The adaptive icon is now the Nova orb (vector) on a dark background.
- **Fail-loud patching:** each regex patch must match exactly once. Otherwise
  the script prints the pattern and file and exits with status 1. A preflight
  step checks the repo layout and that ffmpeg is installed. The script also
  checks that every upstream API the dashboard calls is still there. Running it
  again on a patched tree changes nothing.
- **Workflow:**
  - Pins upstream to the commit the patches were checked against
    (`b8275403…`; override it with the `zalith_ref` input).
  - Adds the Rust toolchain and cargo-ndk that upstream's `PetLib` module needs.
    The old workflow didn't have them, so its builds would fail.
  - Sets up the NDK the same way upstream's CI does, and installs
    `platforms;android-37.2`.
  - Runs `:ZalithLauncher:assembleDebug -Darch=arm64` and uploads
    `NovaLauncher-Debug-<ver>-arm64-v8a.apk`.
  - Reads the keys from secrets and warns when they're missing.
- **NovaModMenu.java** is rewritten in package `com.movtery.zalithlauncher.nova`
  and hooked into `MainActivity.onCreate`.

## Minecraft-style Nova UI (current)

- **Nova home (NovaModMenu.java)** is the launcher's home screen. It covers upstream's
  own home (`NormalNavKey.LauncherMain`) and steps aside whenever upstream navigates
  somewhere else (installer, Microsoft login, mod browser, advanced settings).
  - Look: near-black `#0B0B0F`, flat square Minecraft-green `#3DC21B` buttons with a
    darker bottom edge, purple `#7B4DFF` / `#2A1A4A` bands, square corners everywhere,
    and the OFL **Press Start 2P** pixel font for headings, tabs and buttons.
  - Tabs: HOME, VERSIONS, ACCOUNTS, MODS, MUSIC, SETTINGS. Home has the hero
    (PLAY + version picker + status), the Nova radio band and three stat tiles.
  - Original voxel art drawn in code (grass/dirt/amethyst/stone palettes, no game
    textures). The hero scene is sized to fit its box, so nothing is clipped.
  - Play still sends upstream's own `Launch.Game` event; accounts are only listed,
    switched or signed out through `AccountsManager`. Sign-in always opens upstream's
    Microsoft login screen.
- **Upstream screens are re-themed** by `ui/theme/NovaTheme.kt`: a dark green/purple
  colour scheme, Press Start 2P for display/headline/titleLarge/titleMedium/labelLarge
  (smaller sizes than M3's scale), the system font for body text, and square shapes.
  `Theme.kt` uses it instead of the per-user colour scheme and `AppTypography`.
  Both `themes.xml` files get a dark parent theme, window background and splash background.
- **Branding:** the launcher icon is an original pixel grass block, the in-app logo
  (`img_launcher.png`) an original pixel Nova mark. Both come from
  `patches/art/make_art.py` (PIL) and are committed under `patches/art/`.
  The About "Project link" (`URL_PROJECT`) and `url_home` point at this repo.
  The pt-BR crash message no longer names upstream; the patcher fails if any
  `strings.xml` still shows "Zalith" to users (the GPL credit is exempt).
- **Upstream prompts that don't apply to this fork are off** (`nova/NovaBranding.kt`):
  the launch-time update check (it would offer upstream's APK), the sponsors fetch and
  dialogs, the "sponsor us" prompt after 100 launches, and the first-run guide (it
  points at upstream's home UI, which Nova covers). The About screen drops the
  check-update button, the author's sponsor button and the "Launcher Sponsors" item;
  the author credit and every acknowledgement stay.
- **Credits/licences:** upstream's `LICENSE` is untouched; the Nova About card says
  "Built on ZalithLauncher2 (GPL-3.0) by MovTery and contributors" and links the source
  and GPL text. The font ships with its `OFL.txt` (`patches/fonts/`, installed to
  `assets/nova_fonts/OFL.txt`).
- **Patcher:** every patch fails loudly when its target is missing and is a true no-op
  on re-run (files are only written when their content changes). It now checks every
  upstream API the Nova home calls, including the Kotlin file facades `_NumbersKt`,
  `MemoryUtilsKt`, `AccountUtilsKt` and `DownloadScreenKt`. The obsolete
  `EXTRA_IMPORT_TYPE` / hook-before-import checks are gone.
- **tools/java-check** stubs now cover the settings, renderer, runtime, memory and
  navigation APIs the Nova home uses.

## Bug fixes

- **Dashboard (NovaModMenu.java, earlier coral version; most fixes carried over)**
  - The version picker dialog is dismissed when the activity is destroyed, so it no longer leaks a window.
  - The dashboard keeps its state (shown or hidden, current page) when the activity is recreated,
    for example after a theme, locale or density change. A recreate no longer counts as a new launch.
  - Import detection now checks the extra upstream really uses (`EXTRA_IMPORT_TYPE`), not
    `ACTION_VIEW`/`ACTION_SEND`. Imports that arrive through `onNewIntent` hide the dashboard so
    the import dialogs aren't covered.
  - If the activity finishes before the deferred build runs, nothing gets attached. Before, the
    music listener leaked.
  - Polling for account and version changes stops while the activity is paused.
  - The process-wide MediaPlayer is released when the launcher finishes, and audio focus is
    given up on pause or stop.
  - Audio focus changes are handled on the main thread.
  - Pausing while a track is still loading now works. Before, the track started anyway, even
    after the game had launched.
  - Removing a track above the current one no longer moves the highlight to the wrong track.
  - The play/pause icon updates when audio focus is refused.
  - Picking a file that's already in the list no longer adds it twice.
  - The visualizer starts animating again when the dashboard comes back.
  - "Sign in" on the sign-in card opens upstream's Microsoft login menu, as described above.
  - Clean under `javac -Xlint:all -Werror`.
- **Patcher:** the `onCreate` hook regex matches only indentation, not blank lines.
- **Workflow:**
  - Empty secrets are unset before Gradle runs. Upstream's `getKeyFromLocal()` treats `""` as a
    real key and skips its fallbacks.
  - The cargo-ndk download fails cleanly under `pipefail`.

## Verification done

- Minecraft-style UI pass (upstream `b8275403`, clean tree via `git checkout . && git clean -fdx`):
  - The patcher exits 0; a second run writes no file (tree hash identical).
  - Negative tests exit 1 with a clear message: a changed patch target in
    `LauncherScreen.kt`, a renamed `AccountsManager.deleteAccount`, and a
    `strings.xml` that still shows "Zalith".
  - Generated XML (themes, colours, vector icon) parses; `tools/java-check/check.sh`
    compiles `NovaModMenu.java` cleanly with `javac -Werror` against the extended stubs.
  - `NovaTheme.kt` and `NovaBranding.kt` compile with `kotlinc 2.2.21 -Werror` against
    material3-android 1.5.0-beta02 / Compose 1.12.0 (the versions upstream pins), with
    a stub `R`. The edits to Theme.kt, MainActivity.kt, LauncherScreen.kt and
    AboutInfoScreen.kt were reviewed by hand but not compiled (needs the full Gradle build).
- Earlier pass:
  - Generated XML resources parse correctly, and the generated MP3s are about
    32 s at 128 kbps.
- **Not verified:** a full Gradle/APK build and running the app on a device.
  Run the workflow to confirm.
