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
| OK | Open the playback bar with Play/Pause selected. Left/Right moves between actions and OK activates the selected button. |
| Up from the bar | Focus the timeline. Left/Right previews a new time and thumbnail. OK jumps. Back or Down cancels. |
| Menu | Open VR settings. Up/Down selects a setting, Left/Right adjusts it and OK activates it. |
| Play/Pause | Toggle playback |
| Rewind / Fast Forward | Seek by the player's configured intervals |
| Back | Leave camera control while keeping the projected view. Ordinary playback keys work again. Open More to re-enter. |

With the paired single-eye server, press **OK** to see a turquoise line under the timeline. It covers the actual range in server RAM, including retained video behind the playhead. **Server RAM** and **Fire TV** show how much is ready ahead of the current playback position. These times overlap. A dash means no current server report. The server range refreshes about every two seconds while the controls or performance overlay are visible.

The Fire TV aims to hold 120 seconds of compressed media for paired single-eye streams. Startup and rebuffer thresholds stay at Media3 defaults. The loading budget is at most 192 MiB or half the app heap, whichever is smaller. It also accounts for current heap use and system memory pressure. At least the first three seconds can load for playback recovery, and a segment already in flight can cross a threshold. A lower time is expected with high bitrates, a slow encoder, little available memory or near the end. Normal playback and packed fallbacks retain standard buffering.

The playback bar shows elapsed time, total duration, played and buffered progress. Use the rewind and forward buttons for the configured intervals. On the timeline, tap for 10-second steps or hold to increase steps to 30 and then 60 seconds. Stash supplies thumbnails at intervals. The preview follows the cursor and shows the selected eye from the original frame, independent of camera tilt and zoom. Missing thumbnails and marker playlists use the time readout alone. Only OK commits the preview. Paused playback stays paused. The bar returns to the camera after 10 seconds of inactivity and discards any pending jump. Seeking requires a seekable item with a known duration.

Select **VR settings** on the bar for the full panel, including on remotes without Menu. Adjust **Zoom** with left/right. **Reset view** centers the camera and returns zoom to 100%. **Save current view** creates a bookmark independent of the last position. **Restore saved view** recalls it. Back from the panel or 12 seconds of inactivity returns to the camera. **Disable VR • Normal playback** restores the ordinary player surface and remembers that choice for this scene.

Detection defaults to Ask. Off disables prompts and automatic activation. Auto enables strong matches and asks on ambiguous ones. Auto recognizes Virtual Reality with 180° or 360° tags. Back or a timeout dismisses the prompt for this session. A rendering failure retries the VR surface once and preserves the saved view even if playback has to continue in the ordinary player. Manual choices and the last camera view are stored locally by server URL and scene ID. The default eye and horizontal field of view apply to new scenes. Sensitivity, inverted vertical movement, detection and quality apply across servers. Use the scene controls to override the defaults.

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

Media3 continues to own the media items, audio clock, captions, speed, seeking and tracking. Its [spherical view](https://developer.android.com/reference/androidx/media3/exoplayer/video/spherical/SphericalGLSurfaceView) uses touch and sensor orientation. This renderer instead uses a remote-driven camera and an external OES texture from a SurfaceTexture. For standard 180° × 180° spherical video, a vertex shader maps a 128 × 72 grid of cells with extra detail near the top and bottom centre to the selected eye and applies the decoder texture transform. The fragment shader samples the interpolated texture coordinates. This path stays active throughout the bounded VR180 pitch range. With lens correction, on incompatible shader implementations and for other projections, the renderer calculates each ray per pixel. Camera changes use incoming video frames during active playback. Paused and stalled views can redraw immediately. There is no CPU readback in playback.

### Live performance overlay

The overlay starts visible on TV. Toggle it under **More → Hide performance / Show performance** in ordinary playback or **OK → VR settings → Performance overlay** in camera mode. The choice persists locally. It updates every two seconds and reports technical data only.

- **Direct play / Transcode request** shows what the app requested. A server may remux, copy a track or reuse a previously generated file. This is not a server process monitor.
- **File** comes from Stash. **Input** is the track received by Media3, with nominal frame rate and average bitrate when available. The final line names the decoder.
- **Network** measures this player's HTTP payload received in the sample interval. HLS transfers in bursts. Zero network traffic with a full buffer can be normal. Buffering events can include seeks.
- **Player** counts frames sent to the video surface and drops reported by Media3. **Output** shows the VR target, new images latched per second and estimated misses, excluding camera-only redraws. A persistent gap with a healthy buffer points to VR rendering. Neither counter measures TV scanout.

UHD (2160p) is the default VR output, capped by the available display modes. When explicitly selected, Adaptive for packed sources starts at 1080p and can step down to 720p then 540p. After warm-up it looks for two consecutive slow two-second samples while the player is running with more than 500 ms buffered. It now catches silent frame loss when the renderer takes fewer than 92% of sent frames, as well as six or more coalesced callbacks per interval. Fixed options are Low (540p), HD (720p), FullHD (1080p) and UHD (2160p), capped by reported display modes. For 60 fps material on a first-generation Max, try HD to skip the initial adjustment.

### Single-eye server playback

For a paired TV using automatic HLS, choose Sphere, 180° horizontal and SBS or HalfSBS. Press OK in camera mode, select **VR settings** and adjust **Server eye • VR180 SBS**. Auto (default) tries AV1, then HEVC (H.265), then H.264. A playback error or about 20 seconds of continuous buffering while playing advances to the next codec at the same position. The current item keeps its working codec across eye changes. A lower rendering frame rate alone does not trigger a codec switch. Selecting AV1, HEVC or H264 manually pins that codec. Off disables extraction. The setting is saved. The overlay displays the active codec and physical eye. Eye selection and swapping request a new stream. Switching or seeking can take a few seconds. Off, disabling VR or selecting a different projection restores the original packed source.

On Unraid, the [single-container installation](vr-server/STASH-S6.md) runs the VR worker inside the upstream stash-s6 hwaccel image. The [optional Intel Quick Sync companion](vr-server/README.md) crops the selected eye before encoding. The TV receives 1920 × 1920 for a 3840 × 1920 packed reference, then performs perspective correction at the selected output quality. Adaptive starts at 720p on this path and waits for 20 seconds of playback before considering 540p. Choose HD for fixed 720p. After the available codecs fail the player returns to Stash, leaving the server-eye option off for that scene session until selected again. Unpaired installations use standard playback.

### Automatic server playback

Use Compose TV, ExoPlayer, HLS, automatic playback and an unspecified transcode threshold. For scenes with at least 1080 pixels on the shorter side, including playlists, the app requests native Stash streams in descending order. It tries 4K, 1440p if offered, then 1080p and finally the direct URL if available. A manual stream, forced direct play or explicit transcode threshold takes precedence. Smaller sources retain the existing selection behavior.

Stash v0.32 has no native 1440p endpoint. Its 4K preset uses a 1920-pixel short edge. For sources that fit within UHD the app prefers original-size HLS to preserve the full frame. For larger sources it checks the estimated packed dimensions and frame rate against the device's AVC hardware support. A 2:1 frame scaled to 1920 pixels high still needs a 3840-pixel-wide decoder. The TV decodes every stream. Native HLS typically uses H.264 even if the source is HEVC or AV1.

A playback error or about 20 seconds of continuous buffering while trying to play advances to the next option at the current position. Each option is tried once. A slow VR renderer adjusts its own output independently. Direct playback can still fail for oversized originals. If needed, choose a smaller stream manually or prepare a scaled server copy preserving both eyes and aspect ratio.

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
