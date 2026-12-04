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
  archive.org stream URLs or YouTube embeds. The Music tab now plays only the songs
  already on the phone (see the device-test fixes below).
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
  step checks the repo layout and every file the patcher installs. The script also
  checks that every upstream API the dashboard calls is still there. Running it
  again on a patched tree changes nothing.
- **Workflow:**
  - Pins upstream to the version the patches were checked against (now release tag
    `2.9`; previously commit `b8275403…`; override it with the `zalith_ref` input).
  - Adds the Rust toolchain and cargo-ndk that upstream's `PetLib` module needs.
    The old workflow didn't have them, so its builds would fail.
  - Sets up the NDK the same way upstream's CI does, and installs
    `platforms;android-37.2`.
  - Runs `:ZalithLauncher:assembleDebug -Darch=arm64` and uploads
    `NovaLauncher-Debug-<ver>-arm64-v8a.apk`.
  - Reads the keys from secrets and warns when they're missing.
- **NovaModMenu.java** is rewritten in package `com.movtery.zalithlauncher.nova`
  and hooked into `MainActivity.onCreate`.

## Device-test fixes (after build #18) — current

Build #18 was tried on a vivo V2502 (Adreno 810). Taps in inventories didn't register, the game
stuttered, the look and logo didn't land, and the radio wasn't wanted. Same upstream
engine (ZalithLauncher2 tag `2.9`, `96d726a`); no account, sign-in, ownership, demo or offline
logic is touched.

- **Inventory taps:** menus now use upstream's own "click" mouse mode (`ControlSettings.mouseControlMode
  = CLICK`): a tap on a slot moves the cursor there and clicks, press-and-drag drags items. Switched
  once per install while it is still upstream's default (SLIDE); Settings → Controls has a
  **Tap to click in menus** switch either way.
- **Stutter:** Adreno 810 is now a mid-tier GPU. Battery / Balanced / Shaders presets change the
  resolution scale only (Shaders also raises RAM). Removed: sustained-performance mode (it caps
  CPU/GPU clocks), the G1 GC flags, the big MobileGlues shader cache and the automatic switch to
  Turnip 26.2.3 (still offered on Adreno, no longer chosen for you). A one-time reset puts back
  upstream's defaults for any of those values that still hold what build #18 wrote.
- **Radio removed.** No Jamendo, no generated beats, no ffmpeg in CI, no `JAMENDO_CLIENT_ID`
  secret (delete it from the repo secrets if you added it). Nothing streams music.
- **Music tab = the songs on your phone.** `NovaMusicService` lists audio through MediaStore and
  plays it with MediaPlayer in a media foreground service (MediaSession + media notification), so
  songs keep playing while Minecraft runs; pause / skip from the notification. The manifest gains
  `READ_MEDIA_AUDIO` (asked for only when the Music tab is opened; Android 12 and older use the
  `READ_EXTERNAL_STORAGE` upstream already declares), `FOREGROUND_SERVICE_MEDIA_PLAYBACK` and the
  service with `foregroundServiceType="mediaPlayback"`.
- **New home:** Saved **Servers** of the selected version with one-tap **Join** (upstream's own
  `Launch.PlayServer` event, i.e. quick play), **What's new** from Mojang's public launcher feeds
  (`launchercontent.mojang.com/v2/news.json` and `javaPatchNotes.json`), and **Mod updates** for
  Sodium / Iris via Modrinth's version-file lookup. On landscape phones the home shows two servers
  and two news rows so Servers stays on screen.
- **New look:** grainy dark-teal background art (`patches/art/nova_bg.webp`), a heavy melted
  **NOVA** wordmark (`nova_wordmark.png`), new icon (background `#FF0B2A2E`), white type with one
  blue→purple gradient headline line, navy / white rectangular ↗ buttons, frosted teal cards.
  Headlines use **Space Grotesk** (SIL OFL 1.1, `patches/fonts/SpaceGrotesk-OFL.txt`), body text
  stays Inter. Anton and the old hero art are removed. All art is original (`make_art.py`).
- **Nova Phone controls v2** (`make_layout.py`, layout version 2):
  - the top row (ESC, CHAT, VIEW, LIST, F3, keyboard, HUD) sits below the status bar / camera,
    right-aligned, so the left of the screen stays clear for the F3 debug text; nothing sits in a
    side cutout;
  - HUD now also hides the top row (read F3 or take a clean screenshot);
  - HIT is moved up and left, with a clear gap from INV and JUMP; every thumb button keeps at
    least ~31 dp from its neighbours;
  - checked for overlap, status bar, side cutout, F3 area and spacing at 20:9 and 2.4:1 (overlap
    also at 16:9);
  - an existing install's Nova Phone file is replaced only if it is byte-for-byte build #18's
    (SHA-256 `33988fb7…1ed71e8`); edited copies and every other layout are left alone.
- **One-tap Iris installs the Sodium that Iris requires.** The installer follows the exact
  `version_id` in the chosen Iris version's Modrinth dependencies instead of taking the newest
  Sodium (for Minecraft 26.3, Iris 1.11.7 requires Sodium 0.9.2, while the newest is 0.9.3). Any
  other Sodium build already in `mods/` is renamed to `.disabled`, not deleted. With Iris installed,
  the home no longer suggests a Sodium update past that version. Still nothing is bundled.
- **Patcher:** installs `patches/java/*.java`, the new art and fonts, patches the manifest, and
  checks the new upstream APIs (`mouseControlMode`, `Launch.PlayServer`); the refresh-rate check
  is gone. The sustained-performance check stays only because the one-time reset uses it.
- **Verified locally:** patcher exits 0 on a clean tag-`2.9` tree (51 files) and a second run
  changes nothing; `javac -Werror` (NovaModMenu, NovaFeeds, NovaMusicService); `kotlinc -Werror`
  (NovaEngine.kt, NovaTheme.kt); the layout checks; no Jamendo / radio / beat-generation code in
  the patched tree; home and Music previews rendered at 873x393 and 914x411 dp (white text ≥ 4.5:1,
  headlines ≥ 3:1). **Not verified:** a device run.

## Rework: drivers, performance presets, shader kit, new UI, Nova Phone controls (build #18; partly superseded above)

Built on the same upstream engine (ZalithLauncher2 tag `2.9`, commit `96d726a`). No account,
sign-in, ownership, demo or offline logic is changed; upstream's sign-in screens only pick up the theme.

- **Bug fixes**
  - **One tap path:** every Nova button, tab, row and picker goes through a single `onTap()`
    helper (Nova click, system click suppressed), so no control plays two sounds or skips its sound.
  - **Dialogs:** only one Nova dialog is open at a time; opening a new one dismisses the old one,
    a dismissed dialog clears itself, and any open dialog is dismissed when the activity is destroyed
    (no leaked windows).
  - **Keyboard rebuild:** when the soft keyboard opens, the height shrinks at the same
    width. The layout no longer rebuilds for that, so the text field keeps focus while typing.
  - **Listener release:** on dispose, the music, shader-kit and performance listeners, the lifecycle
    callbacks, the back callback, the saved-state provider and the hero bitmap are all released.
    The process-wide player is freed only when the launcher really finishes.
  - **Home headline vs. performance tile:** with smaller headlines (most phones) the second
    line ("TO PLAY.") ran into the PERFORMANCE tile. The home now measures both: the line moves
    left of the tile when it still clears the first line, otherwise the band grows.
  - **Contrast on the art:** one scrim (darker at the top and bottom, lighter in the middle),
    stronger text shadows, and full-white tile text, so white headlines stay above 3:1 and small
    copy near 4.5:1 on the hero art (checked on a rendered preview at 851x393, 914x411, 800x360
    and 1280x800 dp).
- **Graphics drivers**
  - **Mesa Turnip 26.2.3 for Adreno** ("Stable Turnip v2" by whitebelyash, MIT;
    source `whitebelyash/mesa-unified`, branch `turnip/26.2`). The patcher downloads the pinned
    release zip, checks its SHA-256 (and the library's), and ships the unmodified
    `libvulkan_freedreno.so`. It is registered next to upstream's own Turnip 24.3.4 in
    `DriverPluginManager.initDriver`, offered only on Adreno, and used with Zink. Licence and
    provenance: `patches/drivers/NOTICE.txt` and `MESA-MIT.txt`.
  - **GPU vendor detection:** `GL_RENDERER` from a 1x1 EGL pbuffer, falling back to
    `Build.SOC_MANUFACTURER`. It sets a vendor (Adreno / Mali / other) and a tier (also capped by RAM).
  - **MobileGlues is the default renderer on Mali / MediaTek** (and on Adreno; it is the renderer that
    runs 26.3). Turnip is not offered on Mali.
- **Performance**
  - **Battery / Balanced / Shaders presets** set resolution scale (by GPU tier), RAM (by device RAM,
    capped by upstream's maximum), G1 GC flags and MobileGlues' GLSL shader cache (64 / 128 / 256 MB),
    all through upstream's own settings. Changing any value afterwards shows "Custom".
  - **Shader cache picker** (32 to 512 MB, MobileGlues' `maxGlslCacheSize`) and **ANGLE picker**
    (Auto / Prefer / Never / Always, MobileGlues' `enableANGLE`) on the Settings tab.
- **One-tap Modrinth installs (Mods tab):** Sodium, Iris (installs Sodium too), MakeUp Ultra Fast,
  Complementary Reimagined and Potato Shaders. Files are looked up through Modrinth's API v2 for the
  selected version and loader, downloaded at install time from `cdn.modrinth.com`, and checked against
  Modrinth's SHA-512 before they are moved into place. **Nothing is bundled.** Each project keeps
  its own licence; its Modrinth page is one tap away.
- **New UI** (replaces the Minecraft-style pixel look below)
  - Anton (headlines) and Inter (body), both SIL OFL 1.1, each shipped with its OFL text
    (`patches/fonts/Anton-OFL.txt`, `Inter-OFL.txt`). The Press Start 2P font and its `OFL.txt`
    are removed.
  - Original full-bleed hero art (`patches/art/nova_hero.webp`, a generated voxel landscape, no game
    textures), a new adaptive icon and logo from `make_art.py`.
  - White pill navigation, a black PLAY pill with a round arrow, frosted dark cards (static
    translucent fill plus a once-downscaled copy of the art; nothing blurs live), orange dot accents.
    Upstream's screens get the same palette, fonts and rounded shapes through `NovaTheme.kt`.
- **Nova Phone control layout** (`patches/controls/nova_phone.json`, generated and checked by
  `make_layout.py`): analog joystick with a 0.2 dead zone and push-to-sprint, JUMP / SNEAK / HIT / USE /
  INV / DROP / SWAP under the right thumb, small system pills top-left, a HUD toggle top-right.
  **Zero added input delay:** every key fires on touch-down through upstream's own input path,
  and press animations are off (a press only swaps colours). It is the default for new installs;
  existing installs get it added to the list, unselected, and users' own layouts are untouched.
- **Workflow:** a concurrency group cancels superseded runs (web uploads make one commit per folder). Actions moved to Node 24 versions: `actions/checkout@v7`, `actions/setup-java@v6`,
  `android-actions/setup-android@v4`, `gradle/actions/setup-gradle@v5`, `actions/upload-artifact@v7`.
- **Verified locally:** the patcher exits 0 on a clean tag-`2.9` tree (48 files, Turnip download and
  hashes checked); `NovaModMenu.java` compiles with `javac -Werror`; `NovaEngine.kt` / `NovaTheme.kt`
  compile with `kotlinc -Werror` (`tools/kotlin-check/check.sh`); the control layout passes its
  schema and no-overlap checks at 16:9, 20:9 and 2.4:1. **Not verified:** running on a device.

## Zalith 2.9 base, 26.3 renderer hints, button sounds

- **Upstream base: ZalithLauncher2 release tag `2.9`** (2026-11-29, commit
  `96d726a05d38dfb4d9e3e2811a6d203510c48482`). The workflow builds tag `2.9` by default and
  fails if that tag ever points at another commit. Every patch target and API check passes
  against it unchanged; 2.9 only added APIs the Nova home doesn't use.
- **Renderer picker "26.3+" hint (display only).** On the Settings tab, a renderer
  gets a green `26.3+` tag when Minecraft 26.3 falls inside its declared version range.
  The check uses upstream's own comparator (`isBiggerVer` / `isLowerVer`), which is the
  one upstream's launch flow uses before it warns about an unsupported renderer.
  With 2.9's built-in renderers, only **MobileGlues** is tagged: it has no upper limit.
  Krypton Wrapper, Kopper Zink, Freedreno and VirGL stop at `26.3-snapshot-3` (shown as
  "<= 26.2"), and GL4ES and Panfrost stop at 1.21.4. Renderer plugins are tagged by their
  own declared range. The engine's renderer logic is unchanged.
- **Button sounds.** Every Nova button, tab, list row and picker row plays a short click.
  - No Mojang file ships. At runtime Nova reads the newest `assets/indexes/*.json` under
    the current game directory and looks up `minecraft/sounds/random/click_stereo.ogg`
    (the file behind `ui.button.click`), then `minecraft/sounds/random/click.ogg`. It
    loads the hashed object from `assets/objects/xx/<hash>` with SoundPool, but only if
    its SHA-1 matches. Asset index 34 (Minecraft 26.3) has both files; it has no
    `ui/button/click` file.
  - If the game sounds aren't downloaded yet, Nova uses its own click:
    `patches/sounds/nova_click.ogg`, a short, chunky, lo-fi click synthesised from scratch by
    `patches/sounds/make_click.py` (deterministic). The patcher installs it as
    `assets/nova_sounds/nova_click.ogg`. Nova checks for the game's click again when the
    launcher resumes, at most once a minute.
  - Settings → SOUND → **Button sounds** (default on), stored in the `nova_launcher_prefs`
    SharedPreferences as `button_sounds`.
- **Sign-in and accounts are untouched.** No sign-in, account, ownership, demo or
  offline-account logic is changed, and neither is upstream's account screen behaviour.
  Those screens only pick up the global Nova theme. The patcher's guard now also refuses
  to change any file whose name mentions account, login, sign-in, Microsoft or auth.

## Minecraft-style Nova UI (superseded by the rework above)

- **Nova home (NovaModMenu.java)** is the launcher's home screen. It covers upstream's
  own home (`NormalNavKey.LauncherMain`) and steps aside whenever upstream navigates
  somewhere else (installer, Microsoft login, mod browser, advanced settings).
  - Look: near-black `#0B0B0F`, flat square Minecraft-green `#3DC21B` buttons with a
    darker bottom edge, purple `#7B4DFF` / `#2A1A4A` bands, square corners everywhere,
    and the OFL **Press Start 2P** pixel font for headings, tabs and buttons.
  - Tabs: HOME, VERSIONS, ACCOUNTS, MODS, MUSIC, SETTINGS. Home has the hero
    (PLAY + version picker + status), a music band and three stat tiles.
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

- 2.9 pass (upstream tag `2.9` = `96d726a`, clean tree via `git reset --hard 2.9 && git clean -fdx`):
  - The patcher exits 0 (36 files). A second and third run change no file (tree hash identical).
    No account/login file is touched.
  - Negative test: renaming `getMaxMCVersion` in upstream's `RendererInterface.kt` makes it exit 1.
  - `tools/java-check/check.sh` compiles `NovaModMenu.java` with `javac -Werror`
    (stubs added: `BuildConfig`, `GamePathHomeKt`, `VersionCompareKt`, renderer min/max).
  - Upstream's `GameVersionNumber` (compiled standalone with 2.9's `versions.txt`) ranks
    `26.3` above `26.3-snapshot-3`, so the 26.3 hint matches the launch-time check.
  - `make_click.py` output is byte-identical across runs (Ogg Vorbis, mono, 75 ms).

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
  - Generated XML resources parse correctly.
- **Not verified:** a full Gradle/APK build and running the app on a device.
  Run the workflow to confirm.
