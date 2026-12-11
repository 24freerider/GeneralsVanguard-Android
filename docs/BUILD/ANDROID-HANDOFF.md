# Generals Vanguard Android: early development notes

See the [current Android developer guide](ANDROID-ARCHITECTURE.md) for the launcher, renderer choices, Open World and verification. The notes below record the early bring-up and the issues seen in those builds.

The state of the port as of 9 Dec 2026, for whoever continues it. Branch: `claude/android-crossplay-sync`.
Last good APK: Actions run 48246856770 (build + emulator smoke test passed, SimID pinned).

## What works

- **App flow** (`android/app/src/main/java/org/generalsvanguard/android/`):
  - `SetupActivity`: the launcher menu, in English. Step 1 imports the player's Zero Hour folder or a ZIP of it.
    Step 2 downloads the Vanguard data the way the PC launcher does (`VanguardDownloader`). Then Play.
  - `VanguardDownloader` + `Ed25519`: read the signed manifest `https://dl.wh1ter0se.dev/gxmanifest.txt`
    (`payload|signature`, Ed25519 public key from `scripts/build/windows/launcher/gxlaunch.c`). It downloads the
    `gxreq_/gxopt_/gxmdl_` ZIPs and checks the size and SHA-256 prefix of each.
  - `GameDataImporter`: unpacks them. Windows ZIPs use `\` separators, also on folder entries.
  - `SettingsActivity` + `GameSettings`: write `files/Profile/Options.ini` (the `Key = Value` lines of
    UserPreferences). The frame-rate cap is passed to the game as `-fps N` / `-noFPSLimit` (`GameActivity.getArguments`).
    Settings: frame-rate cap, StaticGameLOD, GXLookGovernor, GXGround, GXFxLight, GXFogInterpolation, ShowMoneyPerMinute,
    GXWheelZoomPercent, DebugMenu, GXTouchOneFingerPan.
  - `Diagnostics`: Settings → Share diagnostics. Sends the device, GPU (GL_RENDERER), Options.ini, the logs and logcat
    as text.
- **Cross-play with PC**: the SimID source ID is pinned to the official release
  (`resources/gitinfo/simsourcedigest_watcher.cmake` `SIMDIGEST_PIN_*`, `scripts/build/android/simid-pin.py`,
  `android/upstream.txt`). The pin applies only while the port's edits to the hashed files equal the reviewed delta
  (`simid-pin.py --check`; `--show-delta`, then `--accept` after review). **Do not edit files listed in the watcher**
  (e.g. `SDL3GameEngine.cpp`, `W3DDisplay.cpp`, `InGameUI.cpp`). Put new code in separate files, as `GXTouchPan.cpp`
  does.
- **Upstream sync**: `.github/workflows/android-upstream-sync.yml` checks daily for a new upstream tag.
- **stderr log** on Android: `files/Profile/generals-stderr.log`, also in logcat with tag `GX`
  (`GeneralsMD/Code/Main/GXStderrLog.cpp`, `__ANDROID__` branch).
- **Touch**: `GeneralsMD/Code/GameEngineDevice/Source/SDL3Device/GameClient/GXTouchPan.cpp` is an SDL event filter in
  front of the stock gesture translator:
  - one finger on the map scrolls the camera,
  - a tap, a held press or two fingers go through unchanged,
  - it is installed in `SDL3Main.cpp` and updated per frame from `SDL3Mouse::update`.

  The S Pen is a mouse (`SDL_HINT_PEN_TOUCH_EVENTS=0`). The player has not confirmed on the phone that either works.

## Open problem: graphics

The renderer is DXVK (d3d8to9 → D3D9 → Vulkan), the Android fork `molotovgit/dxvk` at `b77ea3c`, built by
`scripts/build/android/build-dxvk.sh` with the patches in `Patches/dxvk-android-*.patch`. The player's phone has no
`textureCompressionBC`, so the fork decodes DXT to RGBA8 on the CPU (`src/d3d9/d3d9_device.cpp`
`UpdateTextureFromBuffer`, `src/d3d9/d3d9_bc_decode.h`).

- **Fixed** (`Patches/dxvk-android-bc-upload.patch`): the decode read the whole destination level from the source and
  ignored SrcOffset/DestOffset. Parts of other textures ended up in water, smoke and dialogs (ghost UI atlas, black
  squares). The last screenshot shows grey smoke and the ghost image gone.
- **Still broken** (last screenshot, Zero Hour skirmish):
  - buildings are drawn flat, without textures (solid brown or black sides),
  - the command bar buttons are empty (no cameo icons),
  - the minimap (radar) is black.

  These all suggest textures that never receive data. Candidates to check, in this order:
  1. **Mip levels and textures not filled through `UpdateTextureFromBuffer`.** Managed DXT textures may be uploaded on
     another DXVK path that copies raw BC blocks into the RGBA8 image, or not at all. Look for every use of
     `ConversionFormatInfo` and `MapTexture` in `d3d9_device.cpp` / `d3d9_common_texture.cpp`, e.g.
     `UploadManagedTexture(s)` and `D3D9DeviceEx::UpdateTexture`. Check that each path for DXT on a no-BC device decodes.
  2. **Textures the game creates in D3DPOOL_DEFAULT or as render targets**: the radar is a texture the game draws
     into with LockRect, and the cameo icons come from an atlas. Check `LockRect` on DEFAULT-pool converted textures
     and on `D3DUSAGE_DYNAMIC`.
  3. **Formats the fork maps to VK_FORMAT_UNDEFINED** on Mali/Xclipse (e.g. 16-bit A1R5G5B5, A4R4G4B4, R5G6B5,
     X4R4G4B4). Check `CheckDeviceFormat` answers against what the GPU supports, and look in the DXVK log for
     "unsupported format" lines.
- To see what fails, set `DXVK_LOG_LEVEL=info`. The game sets it to `none` only on iOS. The log goes to
  `files/Profile/dxvk/` and is included in Share diagnostics. Ask the player for the diagnostics text (choose Copy in
  the share sheet).
- **Alternative**: the MYSOREZ Android port (`github.com/MYSOREZ/GeneralsZH-Android-Port`) has a GLES3 D3D8 renderer
  (`Core/Libraries/Source/d3d8gles`). It could be plugged in through `DX8Wrapper::Create8Override`. Large job; check GL
  context thread affinity (dx8wrapper has a render thread).

### Follow-up on `c683b0c1793ac4d0fb642f59ab1e8f8cf062a138`

- `Patches/dxvk-android-textures.patch` uses the physical RGBA8 formats for Vulkan image views and sRGB capability checks while keeping BC layout for D3D locks and pitches. The same upload path handles managed, system-memory and default-pool uploads. It now applies bounds and slice offsets to the BC fallback and preserves compressed blocks when a lockable destination receives a CPU copy. A BC image modified only by the GPU cannot be read back through a compressed lock. That lock returns an error instead of copying RGBA8 into a smaller BC buffer.
- The D3D8 bridge now keeps source and destination in the documented order and invalidates the destination's mapping when needed. DXT memory copies round up partial block rows and use the DXT format's actual block size.
- The ARM64 libraries and the APK built locally with Zero Hour SimID `02449845`. Signature, ARM64 ELF and 16 KiB ZIP alignment checks passed. A standalone Java check accepted a valid cached ZIP payload and rejected truncated, oversized and modified versions. The game screenshots and reuse through Android's document picker still need physical device verification. Packed 16-bit support, the radar with gameplay radar enabled, texture detail on buildings and the cameo atlas need a gameplay check.
- **Choose ZIP storage folder** in setup grants access to a folder such as `Documents/Vanguard`. The app verifies the ZIPs there against the signed manifest before reuse. It saves fresh verified downloads there and reuses the folder after a reinstall once the player grants access again. Installed data stays in app storage and is reused across in-place updates.

### DXVK format discovery on Samsung Xclipse 920

The Android 16 report from the SM-S908B running `0.9.93-android.viewport-test` used Vulkan/DXVK. It recorded `m_windowed=0` in the game and `Windowed: true` in DXVK at 2316×1080. The engine's legacy exclusive-mode search found zero modes and left `DisplayFormat` unknown. In that case `DX8Caps` returns before making texture, render-target and depth-format queries. The report showed every queried texture format as unavailable, radar fallback formats, and a D16 buffer without stencil. The driver also exposed `textureCompressionBC=0`, so compressed Vulkan textures depend on the fork's BC conversion.

Android now selects formats for windowed presentation with a validated D3D `X8R8G8B8` adapter format. The existing alpha-capable backbuffer and depth/stencil probes run against it. DXVK still selects and converts to the actual Android swapchain format. This removes the dependency on an exact fullscreen mode and allows each backend to report its real texture support.

### OpenGL ES renderer

Android defaults to the OpenGL ES renderer from [MYSOREZ v1.4.3](https://github.com/MYSOREZ/GeneralsZH-Android-Port/releases/tag/v1.4.3). The imported source is `Core/Libraries/Source/d3d8gles` at `aeaaf33727eef5e4ba4ab11ccc9a3f7a75867a7e`. Vanguard builds it from `android/renderer/d3d8gles` and uses the platform's EGL and GLES libraries. DXVK is selectable in **Settings → Graphics → Renderer**. The GLES backend advertises the fixed-function path to the engine, which supplies the corresponding render paths for water, terrain and shadows.

Vanguard preserves the original touch fit rectangle while the GLES virtual backbuffer presents the scene and UI together. The Android dispatcher and SDL window use the same backend selection. When S3TC is unavailable, the software BC1 conversion checks all mip levels before choosing a packed format. This preserves cutout alpha when smaller mips are transparent and the top mip is opaque. A DXT1-only extension does not imply DXT3 or DXT5 support.

Run `bash scripts/test/android-gles-render-test.sh` on Linux with SDL3 development files, GLES headers and Mesa. It reads back representative pixels from the actual backend and checks depth occlusion, atlas blending and BC1 mip transparency. It repeats the checks with software BC decoding. The Android emulator smoke checks the default SDL startup path. Full skirmish, menu art, radar, and frame rate on the affected phone need a device check.

#### Scene cut off after a smaller render target pass

The OpenGL ES build `0f5df2d` showed a black lower scene with the HUD still visible. The test reproduces this by leaving old depth in a full-size backbuffer, switching through a half-height render target, then clearing the backbuffer for the next scene. The old backend kept the small viewport on the return, so the clear left old depth in the lower half. Its readback there was black. Resetting the viewport to the new colour target on `SetRenderTarget` makes the lower pixel blue, as expected. Returning from a device reset also rebinds the default target.

The same test checks an opaque atlas cell drawn with zero vertex alpha. `D3DTA_DIFFUSE` has value zero, so it must survive shader key generation. The backend now initializes the texture stage defaults when it creates a device and preserves explicit argument values after that. Unsupported COM interface IDs return `E_NOINTERFACE` so engine feature detection cannot mistake the GLES device for a renderer extension. The framebuffer test passes on Mesa both with S3TC and with software BC decoding.

#### Offscreen texture orientation and reference history

MYSOREZ fixed missing terrain textures and unstable UI buttons in [v1.2.0](https://github.com/MYSOREZ/GeneralsZH-Android-Port/releases/tag/v1.2.0) by initializing the GLES depth state and correcting texture-stage operations and bindings. [v1.4.1](https://github.com/MYSOREZ/GeneralsZH-Android-Port/releases/tag/v1.4.1) hid Vulkan after reports of black textures. [v1.4.2](https://github.com/MYSOREZ/GeneralsZH-Android-Port/releases/tag/v1.4.2) corrected animated texture coordinates, which the imported GLES code already includes. [v1.4.3](https://github.com/MYSOREZ/GeneralsZH-Android-Port/releases/tag/v1.4.3) records separate terrain-detail and fog-of-war fixes.

Vanguard's GLES backend rendered D3D8 texture targets with the same row order as the window. An asymmetric test rendered a blue top and green bottom, and sampled green at the top on the previous code. Texture-backed targets now put the D3D top row at GL texture row zero, matching CPU uploads and readbacks. Viewport and clear rectangles follow the same convention. The backend preserves face culling and front/back stencil classification when switching targets, and the fallback pillarbox blit uses ordinary texture coordinates.

The Mesa regression now checks the top and bottom in both texture sampling and `CopyRects`, in addition to the prior depth, atlas alpha and BC1 mip checks. It passes with native S3TC and with software BC decoding. The ARM64 native library built with Zero Hour SimID `02449845`. Gameplay frames on the Xclipse 920 still need comparison in both renderers, including the exit dialog over the shell map, the minimap with an active radar, the command bar and construction-stage textures in a skirmish, with and without Vanguard packs.

## Build and CI

- `.github/workflows/android-arm64.yml` builds the native engine, DXVK and the APK, then runs
  `scripts/build/android/smoke-test.sh` on an emulator. Run it with
  `gh workflow run android-arm64.yml --ref claude/android-crossplay-sync`. A run takes about 30 min. The APK is the
  `GeneralsVanguard-arm64` artifact.
- When the native build fails, the log prints the `error:` lines (grep in the workflow step).
- The game runs in the `:game` process (`GameActivity`). Saving settings or importing data ends it first.
