# VR Flat Mode for Fire TV

This fork adds a single perspective view to the Compose TV player with the Media3 backend. Choose **ExoPlayer** in playback settings. Legacy Leanback, touch playback and MPV do not have the VR menu. The debug build uses the upstream optional MPV stub and omits the optional native FFmpeg and AV1 extensions. Platform decoders remain available.

## Install

Enable ADB debugging on the TV. Connect from the same trusted network, approve this computer on the TV and use the serial from the device list. The universal debug APK works with both supported ARM ABIs.

```sh
adb connect FIRE_TV_IP:5555
adb devices
adb -s FIRE_TV_IP:5555 install -r StashAppAndroidTV-VR-debug.apk
```

Open the debug copy of Stash. Its package is `com.github.damontecres.stashapp.debug`, separate from the release app. Both have the original branding. If a debug copy already exists, updates require the same signing key. Enter the reachable Stash URL and credentials in the new copy. See [server setup](README.md#setup). Do not use the upstream updater to install this branch.

## First video

Open a VR180 side-by-side scene. Accept the prompt or open the playback controls and select **More → VR Flat Mode**. Set **Sphere**, **180° horizontal**, **180° vertical**, **SBS**, **Left**, **90° field of view** and **100% zoom**. Choose **Look around**. If the scene seems backwards, check eye order and rotation. For two circular pictures try Fisheye with SBS first.

| Remote | In camera mode |
| --- | --- |
| D-pad | Tap to nudge. Hold to accelerate. Release to slow down. Works on a paused image. |
| OK or Menu | Open the VR panel. Use up/down to select, left/right to adjust and OK to activate. |
| Play/Pause | Toggle playback |
| Rewind / Fast Forward | Seek by the player's configured intervals |
| Back | Leave camera control while keeping the projected view. Ordinary playback keys work again. Open More to re-enter. |

The panel includes play, pause and both seek directions for basic remotes. Adjust **Zoom** with left/right. **Reset view** centers the camera and returns zoom to 100%. **Save current view** creates a bookmark independent of the last position. **Restore saved view** recalls it. Back from the panel or 12 seconds of inactivity returns to the camera. **Disable VR • Normal playback** restores the ordinary player surface and remembers that choice for this scene.

Detection defaults to Ask. Off disables prompts and automatic activation. Auto enables strong matches and asks on ambiguous ones. Ignoring a prompt leaves the movie alone. Manual choices and the last camera view are stored locally by server URL and scene ID. The default eye and horizontal field of view apply to new scenes. Sensitivity, inverted vertical movement, detection and quality apply across servers. Use the scene controls to override the defaults.

## Format guide

| Input | Settings | Limits |
| --- | --- | --- |
| VR180 equirectangular | Sphere 180°, SBS or Mono | One eye, perspective corrected, bounded camera |
| VR360 equirectangular | Sphere 360°, Mono, SBS or TB | Continuous yaw, limited pitch |
| Half or full stereo | HalfSBS / SBS or HalfTB / TB | Same normalized eye regions for spherical sources. Flat mode restores packed aspect ratio. |
| Ordinary stereo 3D | Flat, choose packing and eye | Single planar image with zoom. No spherical pan. |
| Equidistant fisheye | Fisheye, Mono or SBS | Experimental. Adjust coverage, rotation and radial correction manually. |
| Front/back fisheye | Dual, Mono | Experimental adjacent 180° lenses. No lens calibration, overlap blending or optical stitching. |
| Ordinary 2D | Disable VR | Original playback surface |

Scene labels, file basenames, tags, dimensions, stereo mode and Media3 projection data inform suggestions. A projection block is a hint. Arbitrary meshes, proprietary MKX200 lens calibration, cubemaps, frame-sequential 3D, protected output and HDR color fidelity through GL are unverified or unsupported. Some servers strip metadata. Select the format manually if needed. The output assumes a 16:9 TV. Large positive lens corrections can reveal black edges.

## Playback and performance

Media3 continues to own the media items, audio clock, captions, speed, seeking and tracking. Its [spherical view](https://developer.android.com/reference/androidx/media3/exoplayer/video/spherical/SphericalGLSurfaceView) uses touch and sensor orientation. This renderer instead uses a remote-driven camera and an external OES texture from a SurfaceTexture. A fragment shader rotates a perspective ray, maps it to the source projection, selects one eye and applies the decoder texture transform. It draws on a new frame or camera update. There is no CPU readback in playback.

Adaptive starts at 1080p and steps down to 720p then 540p after at least six missed frames in a two-second sample. Fixed options are Low (540p), HD (720p), FullHD (1080p) and UHD (2160p), capped by reported display modes. The panel reports the target, decoder name when available, new textures latched per second and estimated misses from decoder drops and coalesced callbacks. These counters do not measure display scanout. Try HD or Low on slower devices.

Above Full HD, automatic stream selection checks hardware decoders for the original dimensions and frame rate on AVC, HEVC, VP9 and AV1. Media3 prefers hardware and retains decoder fallback. A 5K, 6K or 8K source may exceed input limits even at 540p output. Use automatic playback with HLS enabled on Stash. When the source exceeds reported capabilities, the client looks for a scaled stream in the selected format up to 1080p on the short side and checks the corresponding long side. Explicit stream choices and the existing transcode threshold take precedence. Stash must offer a suitable endpoint and have enough encoding capacity. The request keeps the entire packed frame. No extra software on the TV is required. If no suitable stream plays, select a smaller HLS variant manually or create a separate downscaled copy on the server. Keep both eyes and the original aspect ratio. Decoder profiles, bitrate, server output codec and inaccurate capability reports can still cause failures.

[Amazon's device list](https://developer.amazon.com/docs/device-specs/identify-fire-tv-devices.html) identifies the 2021 Max (AFTKA) as Fire OS 7 / API 28. The [first Cube](https://www.developer.amazon.com/docs/device-specs/device-specifications-fire-tv-cube?v=ftvcubegen1) runs Fire OS 6 / API 25 and uses a 32-bit ABI. The project keeps minSdk 24, ARMv7 and ARM64, with no added Play Services dependency. Model names alone do not guarantee codec support.

## Build and test

Use JDK 25 as tested, Android SDK platform 37.1 and build tools 37, with ANDROID_HOME set or sdk.dir in local.properties. Use a full clone with upstream version tags.

```sh
git clone --branch feature/vr-flat-playback https://github.com/Tomiy-bot/StashAppAndroidTV.git
cd StashAppAndroidTV
git remote add upstream https://github.com/damontecres/StashAppAndroidTV.git
git fetch upstream --tags
git submodule update --init --recursive
./gradlew :app:assembleDebug :app:testDebugUnitTest
ls app/build/outputs/apk/debug/
python3 tools/vr-calibration.py /tmp/new-vr-grids
```

Use the APK without an ABI suffix for universal installation. The calibration generator needs Python 3.9+, Pillow, DejaVu Sans and FFmpeg with x264/x265. Use a fresh directory outside the checkout. See [development notes](DEVELOPMENT.md) for optional extensions and [test results](VR-TESTING.md) for remaining checks.
