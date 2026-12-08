# Generals Vanguard for Android

This port builds the Zero Hour engine as an Android `arm64-v8a` APK using the NDK. SDL3 handles the window and input, Android DXVK translates Direct3D 8 to Vulkan, OpenAL Soft handles audio, and FFmpeg decodes Bink video. The Android app opens the game directly after the one-time Android file import.

## Install

1. Download `GeneralsVanguard-arm64.apk` from [Android releases](https://github.com/24freerider/GeneralsVanguard-Android/releases). The [Android Actions workflow](https://github.com/24freerider/GeneralsVanguard-Android/actions/workflows/android-arm64.yml) also provides debug-signed APKs for testing. A release update requires a matching signing key.
2. On your computer, prepare a copy of your own *Command & Conquer: Generals — Zero Hour* data. The folder should directly contain `INIZH.big`, the other retail BIG archives and any loose `Data/` files. For Vanguard multiplayer, use the data from your matched desktop installation, including its `GeneralsXPatch/` and its loose simulation overrides. If the desktop layout has a separate patch folder, copy it inside the folder prepared for Android. Keep only one copy of each patch archive.
3. Copy the folder to the phone, or ZIP its **contents** with `INIZH.big` at the archive root. Install and open the APK. Choose **Import folder** or **Import game data**. Android copies the selected files into private app storage and opens the game when import finishes.
4. To replace an existing import, clear the app's storage in Android Settings and import again. Clearing storage also removes the private profile, saves, and settings.

The APK contains the engine, native libraries and license notices. Keep your personal data import private. The original source license and credits are in [LICENSE.md](../../LICENSE.md), [SOURCE.md](../../SOURCE.md) and [THIRD_PARTY_NOTICES.txt](../../THIRD_PARTY_NOTICES.txt).

### Hardware and controls

- ARM64 Android 9 or later and a **Vulkan 1.3** hardware driver with the device features required by the DXVK backend. The actual driver feature set determines compatibility. Adreno, Mali and Xclipse devices use the same APK. Physical coverage across Snapdragon, MediaTek, Exynos and Tensor remains to be established.
- Allow space for both the original files and the private copy during import. Moving a large data pack may take several minutes.
- Touch uses the upstream mobile controls. Tap to click, drag with one finger to select, long-press for a right click, and use two fingers to zoom or pan. Physical USB and Bluetooth mouse and keyboard events go through the standard SDL3 bindings. The original game bindings apply.
- The display request targets a mode near 120 Hz at the current panel resolution. Android can choose the refresh rate according to device policy. The game uses a 60 Hz simulation and offers panel-aspect render sizes where the panel permits. Performance depends on GPU, scene, resolution and thermals.

## Multiplayer

Rebuild the Android and desktop binaries **from the same commit of this repository**. Use 64-bit Release or RelWithDebInfo configurations, `SAGE_USE_GLM=ON`, `GX_LOGIC_60HZ=ON` and `SAGE_USE_DETERMINISTIC_MATH=OFF` on both peers. Linux's `linux64-deploy`, macOS's `macos-vulkan` and Windows's `win64` presets are the starting points for the desktop side.

- **Engine** includes the rule and build switches, tick rate and network ABI. The Android reference set `SAGE_USE_DETERMINISTIC_MATH=ON`. At the pinned revision, that option defines a hashed macro but its fetched source has no `Core/GameMath` target. The upstream simulation already uses its in-tree GameMath for deterministic trigonometry. Android now uses the same setting as the desktop presets.
- **Source** covers the actual simulation sources and tracked build recipes. Upstream's published 0.9.93 desktop build uses source ID `02449845` for Zero Hour, while the public `v0.9.93` source snapshot already has a different ID. This port cannot join that published binary. A desktop rebuild from this port's source is required until upstream and Android publish a coordinated build.
- **Data** covers loaded INI values and simulation-relevant loose files. Use the same Vanguard patch archives, `Data/INI/Multiplayer.ini`, generated `Data/INI/Weapon.ini`, scripts and other loose overrides on both peers. A retail-only install can be playable offline while yielding a different data ID. Run `scripts/build/android/check-game-data.sh /path/to/import-folder` for a file-presence and duplication check. The runtime SimID comparison checks the loaded content.
- **Ordinal** covers name registry construction. All four join checks remain active.

Verify identical engine, source, data and ordinal IDs before testing a cross-platform match. A match admission is the first check. Run the same replay and an extended Android-to-desktop match and compare the simulation CRC traces as well.

## Build from source

Use Linux x86_64 with JDK 17, Gradle 8.10.2, Python 3, Meson, Ninja, glslangValidator, pkg-config, curl and GNU Make. Install Android SDK Platform 35, Build Tools 35.0.0, NDK `27.2.12479018` and CMake `3.31.5`. Set `ANDROID_HOME` and put SDK CMake and Ninja on `PATH`.

```sh
git submodule update --init references/fbraz3-dxvk
git -C references/fbraz3-dxvk submodule update --init include/native/directx include/vulkan include/spirv
scripts/build/android/build-native.sh
scripts/build/android/build-dxvk.sh
scripts/build/android/build-apk.sh
```

The build produces a debug-signed `build/android-arm64/GeneralsVanguard-arm64.apk` and a separate unsigned release input. The verifier checks the APK's signature, ZIP alignment, dependencies, expected native entry points, ARM64 ELF headers and 16 KiB page alignment. The renderer uses SDL `3.4.2`, the [Android DXVK revision `b77ea3c`](https://github.com/molotovgit/dxvk/tree/b77ea3c558a342f1e344a0d1ec5840216eae9b52), the patches in this repository and the upstream headers submodule. FFmpeg `7.1.6` is fetched with a pinned digest.

## Release signing

The repository owner creates and backs up one PKCS12 key using alias `vanguard-android`. Use the same key for each official release.

On a trusted Linux terminal or GitHub Codespace, sign in with GitHub CLI as the repository owner and run `scripts/build/android/setup-signing.sh`. It generates a key outside the repo, sets the two Actions secrets and certificate fingerprint, and refuses to replace an existing release signing identity. Back up both files listed by the script before deleting the environment. In Codespaces, run **Android: Nastavit podpis vydania** from **Tasks: Run Task** to do the same setup without pasting a command into the terminal. The manual setup below is also available.

```sh
keytool -genkeypair -keystore vanguard-android.p12 -storetype PKCS12 \
  -alias vanguard-android -keyalg RSA -keysize 3072 -validity 10000
base64 -w0 vanguard-android.p12 | gh secret set ANDROID_KEYSTORE_BASE64 \
  --repo 24freerider/GeneralsVanguard-Android
gh secret set ANDROID_SIGNING_PASSWORD --repo 24freerider/GeneralsVanguard-Android
keytool -list -v -keystore vanguard-android.p12 -alias vanguard-android
```

Set repository Actions variable `ANDROID_SIGNING_SHA256` to the certificate's **SHA256** fingerprint printed by `keytool`. Keep the keystore and password out of Git and chat. The tagged workflow signs the APK with those credentials and verifies the fingerprint before uploading the APK and its SHA-256 checksum. After the branch build and install smoke test pass, an `android-v*` tag runs the signed prerelease job. The upstream `v0.9.93` tag continues to point to upstream.

## Provenance and verification

- Upstream `main` and `v0.9.93` were both verified at [`21ff9929c67e7feeffb3c3ec3b27856699f09a30`](https://github.com/wh1ter0se69/GeneralsVanguard/commit/21ff9929c67e7feeffb3c3ec3b27856699f09a30). Android build and import changes were carried forward with attribution from [`65236bfd379cdd37152947328e6ea0d542b8fe17`](https://github.com/24freerider/GeneralsVanguard/commit/65236bfd379cdd37152947328e6ea0d542b8fe17).
- SDL tracks Android native window replacement. DXVK invalidates the old surface and swapchain, keeps the D3D device and its resources, uses drawable pixel dimensions and retries transient WSI errors. Its Android acquire waits are bounded so lifecycle events can be processed after a surface disappears.
- DXVK uses native BC texture compression where the driver exposes it and the reference software decode otherwise. The port scopes the reference clipping, fragment discard and pipeline-optimization workarounds to the affected Mali-G57 driver and restores desktop behavior on capable drivers.
- The [first complete Android CI build](https://github.com/24freerider/GeneralsVanguard-Android/actions/runs/48175209524) cross-compiled the engine and DXVK and packaged a debug APK. Its downloaded artifact passed an independent signature, library and 16 KiB alignment check. The source verifier produced Zero Hour `F968BF84` for the port and `AC404C3C` for the public upstream tag. The ZIP importer and data checklist passed synthetic data tests, and a temporary signing fixture confirmed that signing rejects a different certificate fingerprint.
- The [emulator retest](https://github.com/24freerider/GeneralsVanguard-Android/actions/runs/48180943856) passed APK installation, the first-run import UI and entry into `GameMain`. The updated test reads SDL3's native `SDL/APP` log tag, which the first test filtered out. It uses an empty marker, so the checkpoint precedes asset loading and rendering a game frame.
- Physical phone testing is pending. Validate the menus, camera and cursor alignment, lighting, water, shadows, textures and alpha against the desktop version. Exercise home/resume, lock/unlock, display rotation, keyboard and mouse controls, and a live match with a matched desktop peer. The attached screenshots record reference-branch defects. The Vulkan and shader changes need this device verification before claiming that every depicted artifact is resolved.
