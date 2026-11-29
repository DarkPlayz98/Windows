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

## The dashboard (NovaModMenu.java)

- A dark theme with one coral accent (`#FF7A59`), rounded cards (22dp radius,
  14dp for controls), an 8dp spacing grid and a fixed type scale
  (26 / 18 / 14 / 13 / 11 sp). Press states use a ripple plus a slight scale-down.
- The "Sense" look is kept: the orb logo, flowing silk ribbons on the hero
  card, and a bento layout.
- Landscape layout: sidebar (Home / Music / About), a hero card with
  **Play** and **Change version**, a "Nova Radio" now-playing card, and four
  quick actions (Accounts, Versions, Mods, Settings). Below 760dp wide the
  sidebar collapses to icons and the cards stack.
- **It never breaks upstream navigation.** The dashboard sits on top of
  upstream's Compose UI and doesn't replace it.
  - "Open launcher" and the quick actions reveal upstream, and quick actions
    open the matching upstream screen.
  - Upstream's back stack is used for navigation.
  - A draggable floating **Nova** button brings the dashboard back.
  - Back goes Music/About → Home → leaves the app. If the dashboard was opened
    from the floating button, Back returns to the launcher instead.
- **Play sends upstream's own `EventViewModel.Event.Launch.Game` event.**
  Upstream's normal account and ownership handling applies. If there's no
  account, a "Sign in to play" card links to upstream's Microsoft login.
- **Music:** three original ffmpeg-generated beats plus "Add files" (system file
  picker, with persisted access). It pauses when the game starts or the app
  goes to the background, and respects audio focus.
- **First launch** keeps the dashboard hidden so upstream's onboarding and
  legal dialogs aren't covered. It's also skipped when the app opens to import
  a file. Both startup toggles are under About.

## Bug fixes

- **Dashboard (NovaModMenu.java)**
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
- **Patcher:** the `onCreate` hook regex matches only indentation, not blank lines. A new
  preflight check fails if `EXTRA_IMPORT_TYPE` is gone or if the hook would run after
  `handleImportIfNeeded`.
- **Workflow:**
  - Empty secrets are unset before Gradle runs. Upstream's `getKeyFromLocal()` treats `""` as a
    real key and skips its fallbacks.
  - The cargo-ndk download fails cleanly under `pipefail`.

## Verification done

- Cloned upstream at `b8275403` and ran the patcher on a clean tree: exit 0,
  all patches applied. A second run changed nothing. A non-upstream directory
  and an altered patch target both exited 1 with a clear message.
- Generated XML resources parse correctly, and the generated MP3s are about
  32 s at 128 kbps.
- `tools/java-check/check.sh` compiles `NovaModMenu.java` with `javac -Werror`
  against the real `android.jar` (API 36) and real androidx/kotlin jars. Upstream
  classes are stubbed with signatures copied from their Kotlin sources.
- **Not verified:** a full Gradle/APK build and running the app on a device.
  Run the workflow to confirm.
