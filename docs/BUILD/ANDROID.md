# Generals Vanguard for Android

This port builds the Zero Hour engine as an Android `arm64-v8a` APK using the NDK. SDL3 handles the window and input, OpenAL Soft handles audio, and FFmpeg decodes Bink video. The default renderer translates Direct3D 8 to OpenGL ES using the renderer from MYSOREZ v1.4.3. **Settings → Graphics → Renderer** also offers Vulkan through Android DXVK. A renderer change takes effect when the game restarts.

## Install

1. Download `GeneralsVanguard-arm64.apk` from [Android releases](https://github.com/24freerider/GeneralsVanguard-Android/releases). The [Android Actions workflow](https://github.com/24freerider/GeneralsVanguard-Android/actions/workflows/android-arm64.yml) also provides debug-signed APKs for testing. A release update requires a matching signing key.
2. On your computer, prepare a copy of your own *Command & Conquer: Generals — Zero Hour* data. The folder should directly contain `INIZH.big`, the other retail BIG archives and any loose `Data/` files. For Vanguard multiplayer, use the data from your matched desktop installation, including its `GeneralsXPatch/` and its loose simulation overrides. If the desktop layout has a separate patch folder, copy it inside the folder prepared for Android. Keep only one copy of each patch archive.
3. Copy the folder to the phone, or ZIP its **contents** with `INIZH.big` at the archive root. Install and open the APK. Choose **Import Zero Hour folder** or **Import game data (ZIP)**. When the copy to private app storage finishes, select **Play** in the launcher.
4. To add or update Vanguard data later, long-press the app icon and choose **Vanguard data** (see Multiplayer below). To replace the whole import, clear the app's storage in Android Settings and import again; that also removes the private profile, saves, and settings.

The APK contains the engine, native libraries and license notices. Keep your personal data import private. The original source license and credits are in [LICENSE.md](../../LICENSE.md), [SOURCE.md](../../SOURCE.md) and [THIRD_PARTY_NOTICES.txt](../../THIRD_PARTY_NOTICES.txt).

### Hardware and controls

- ARM64 Android 9 or later and **OpenGL ES 3.0**. The optional Vulkan backend requires **Vulkan 1.3** and the driver features DXVK uses. Adreno, Mali and Xclipse devices use the same APK. Physical coverage across Snapdragon, MediaTek, Exynos and Tensor remains to be established.
- Allow space for both the original files and the private copy during import. Moving a large data pack may take several minutes.
- Touch uses the upstream mobile controls. Tap to click, drag with one finger to select, long-press for a right click, and use two fingers to zoom or pan. Physical USB and Bluetooth mouse and keyboard events go through the standard SDL3 bindings. The original game bindings apply.
- The display request targets a mode near 120 Hz at the current panel resolution. Android can choose the refresh rate according to device policy. The game uses a 60 Hz simulation and offers panel-aspect render sizes where the panel permits. Performance depends on GPU, scene, resolution and thermals.

## Multiplayer with desktop players

Before a match, Vanguard compares four identity fields of every peer. The Android build has to agree on all four with the official desktop release:

- **Engine** (rule and build switches, tick rate, network ABI). The Android build uses the desktop presets' settings: 64-bit, `SAGE_USE_GLM=ON`, `GX_LOGIC_60HZ=ON`, `SAGE_USE_DETERMINISTIC_MATH=OFF`, `-ffp-contract=off`.
- **Source** (the text of every file the simulation is built from). The port edits a few of those files for Android (Bionic memory allocation, Android build switches), and the published 0.9.94 Zero Hour binaries use Source ID `991425AD`, while the public tag hashes to `662FDDF6`. The difference is documented in [SOURCE.md](../../SOURCE.md). `scripts/build/android/simid-pin.py` therefore lets the Android build report the source id of the upstream release it is based on (`android/upstream.txt`), but only when both checks pass: the upstream commit still hashes to the recorded tree id, and the port's own edits to hashed files are exactly the reviewed set (`reviewed_delta`). Review a changed set with `simid-pin.py --show-delta`; record it with `simid-pin.py --accept` only when every edit is Android-only and leaves what the simulation computes unchanged. Until then the build prints a warning and the APK joins only peers built from this tree.
- **Data** (loaded INI values and simulation-relevant loose files). The phone needs the same Vanguard data as the desktop, including the release's `gxreq_<id>.zip` and the `gxopt_<id>.zip` and `gxmdl_<id>.zip` when available. The app checks the publisher's [signed manifest](https://dl.wh1ter0se.dev/gxmanifest.txt) using the desktop launcher's Ed25519 public key. It checks the signed size and SHA-256 prefix before installing a downloaded ZIP or reusing a saved one. Installed files and saves remain in place when an APK update uses the same signing key. With no network, the installed data is still available to play.
- **Ordinal** (name registry construction). Matches when the engine and data match.

The Join Failed dialog names the field that differs. `source DIFFERS` means the build was not pinned or the desktop runs another release. `data DIFFERS` means the imported data is not the desktop release's data.

## Keeping Vanguard ZIPs on the phone

In **Vanguard data**, use **Choose Vanguard download folder** to select a folder such as `Documents/Vanguard`. Tap **Download Vanguard ZIPs** to fetch missing archives, then use **Load Vanguard data from folder** to install them. Verified downloads use filenames containing their signed hash. You can also put matching publisher ZIPs with their original filenames into that folder.

Saved ZIPs are in your documents and survive an uninstall. After reinstalling, grant access to the same folder and import your own Zero Hour files again. The app needs the small signed manifest to verify the saved ZIPs. If a debug APK uses a different signing key, Android requires an uninstall and the private profile, saves and base game import need to be restored separately. Old publisher ZIPs in your documents can be removed in your file manager. **Import Vanguard ZIP files** merges the selected archives directly into the game data.

## Browse installed data and import maps

Open **Browse Data** in the launcher to see the locations of the installed base files and Vanguard packs. Tapping a file shows its path and size and lets you save a copy through Android’s picker.

Under **Zero Hour Custom Maps**, use **Import Map or ZIP** or **Import Map Folder**. Pick a ZIP or folder to keep companions such as `map.ini` and preview textures. In the game, choose **Skirmish → Custom Maps**. Open World has a separate custom map location when the module is bundled. [Android architecture and developer guide](ANDROID-ARCHITECTURE.md)

## Vanguard data updates

The launcher checks the signed desktop Vanguard manifest when an existing installation opens the main launcher. Use **Vanguard data → Check for updates** to check on demand. **Download and install data update** downloads the missing or changed ZIPs to the chosen folder, verifies them, and installs them in the same operation. Matching ZIPs already in that folder are reused. The game and Android app can be updated independently.

## Following upstream releases

The **Android ARM64 APK** workflow checks `wh1ter0se69/GeneralsVanguard` every six hours. It can also be started manually with **follow_upstream**. When the latest stable tag is newer than `android/upstream.txt`, it merges the tag in the CI workspace, records both source identities and builds a candidate. The workflow uploads the APK and runs the installation smoke test. An unsuccessful merge fails the candidate job for review.

Review the candidate source and check a match with the released PC build using the same installed Vanguard data. Merge the reviewed port and release record into the Android repository. An `android-v<version>.<revision>` tag then starts the signed release workflow. The tagged job requires a reviewed SimID configuration and a successful smoke test before it signs and publishes an APK. Android's normal update install requires a higher version code and the same release certificate.

The launcher fetches the latest signed Vanguard data manifest independently. A new upstream tag still needs a native Android build for its game engine.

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

On a trusted Linux terminal or GitHub Codespace, sign in with GitHub CLI as the repository owner and run `scripts/build/android/setup-signing.sh`. It generates a key outside the repo, sets the two Actions secrets and certificate fingerprint, and refuses to replace an existing release signing identity. Back up both files listed by the script before deleting the environment. In Codespaces, run **Android: Set Up Release Signing** from **Tasks: Run Task** to do the same setup without pasting a command into the terminal. The manual setup below is also available.

```sh
keytool -genkeypair -keystore vanguard-android.p12 -storetype PKCS12 \
  -alias vanguard-android -keyalg RSA -keysize 3072 -validity 10000
base64 -w0 vanguard-android.p12 | gh secret set ANDROID_KEYSTORE_BASE64 \
  --repo 24freerider/GeneralsVanguard-Android
gh secret set ANDROID_SIGNING_PASSWORD --repo 24freerider/GeneralsVanguard-Android
keytool -list -v -keystore vanguard-android.p12 -alias vanguard-android
```

Set repository Actions variable `ANDROID_SIGNING_SHA256` to the certificate's **SHA256** fingerprint printed by `keytool`. Keep the keystore and password out of Git and chat. The tagged workflow signs the APK with those credentials and verifies the fingerprint before uploading the APK and its SHA-256 checksum. After the branch build and install smoke test pass, an `android-v*` tag runs the signed prerelease job. Upstream version tags continue to identify the original desktop source.

## Provenance and verification

- Upstream `main` and `v0.9.93` were both verified at [`21ff9929c67e7feeffb3c3ec3b27856699f09a30`](https://github.com/wh1ter0se69/GeneralsVanguard/commit/21ff9929c67e7feeffb3c3ec3b27856699f09a30). Android build and import changes were carried forward with attribution from [`65236bfd379cdd37152947328e6ea0d542b8fe17`](https://github.com/24freerider/GeneralsVanguard/commit/65236bfd379cdd37152947328e6ea0d542b8fe17).
- SDL tracks Android native window replacement. DXVK invalidates the old surface and swapchain, keeps the D3D device and its resources, uses drawable pixel dimensions and retries transient WSI errors. Its Android acquire waits are bounded so lifecycle events can be processed after a surface disappears.
- DXVK uses native BC texture compression where the driver exposes it and the reference software decode otherwise. The port scopes the reference clipping, fragment discard and pipeline-optimization workarounds to the affected Mali-G57 driver and restores desktop behavior on capable drivers.
- The [first complete Android CI build](https://github.com/24freerider/GeneralsVanguard-Android/actions/runs/48175209524) cross-compiled the engine and DXVK and packaged a debug APK. Its downloaded artifact passed an independent signature, library and 16 KiB alignment check. The source verifier produced Zero Hour `F968BF84` for the port and `AC404C3C` for the public upstream tag. The ZIP importer and data checklist passed synthetic data tests, and a temporary signing fixture confirmed that signing rejects a different certificate fingerprint.
- The [emulator retest](https://github.com/24freerider/GeneralsVanguard-Android/actions/runs/48180943856) passed APK installation, the first-run import UI and entry into `GameMain`. The updated test reads SDL3's native `SDL/APP` log tag, which the first test filtered out. It uses an empty marker, so the checkpoint precedes asset loading and rendering a game frame.
- Physical phone testing is pending. Validate the menus, camera and cursor alignment, lighting, water, shadows, textures and alpha against the desktop version. Exercise home/resume, lock/unlock, display rotation, keyboard and mouse controls, and a live match with a matched desktop peer. The attached screenshots record reference-branch defects. The Vulkan and shader changes need this device verification before claiming that every depicted artifact is resolved.
