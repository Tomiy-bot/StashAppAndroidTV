# VR Flat Mode verification

Test date 2026-12-29. Base revision a7038f71. This was a Linux host build with JDK 25, Gradle 9.9.3, API 37.1 and build tools 37. The initial host checks ran without an ADB target. A subsequent run used an authorized Stick. The requested local footage directories were absent. All video tests used synthetic media outside the checkout.

## Host results

| Check | Result |
| --- | --- |
| Debug APK | Assembled universal, ARMv7 and ARM64 variants. Debug signing only. |
| JVM | 35 existing tests and 9 VR tests passed. Includes 2,812 corner checks across camera angles, FOV, eye packing and swapping, metadata suggestions, hold/release, transport dispatch on a mocked player, bookmarks, server isolation, mode changes and scaled-stream selection. |
| Kotlin style | ktlint 1.8.0 on modified Kotlin files passed. |
| Projection shader | Mesa llvmpipe, surfaceless EGL, GLES2 context, external OES EGL image. Both shaders compiled and linked. Twelve gradient samples matched expected coordinates to within two 8-bit levels. Covered center and edge rays, yaw, pitch, SBS, TB, mono, flat and both fisheye projections. |
| Calibration | FFmpeg sought into and decoded six MP4 files. One decoded frame per file passed through the shader on the host. Blue/red channel dominance matched the expected eye in nine outputs. |
| Stress input | A separate three-second HEVC 3840×2160 30 fps test pattern measured 35.13 Mbps with ffprobe. FFmpeg decoded from a 0.3 s seek without errors. |

All generated grid clips were 4 s at 25 fps, 8-bit yuv420p without audio. Layout came from the generator. No embedded metadata was needed for these tests.

| Calibration | Codec | Dimensions | Measured Mbps |
| --- | --- | --- | --- |
| 180 SBS | AVC | 2160×1080 | 1.93 |
| 180 mono | AVC | 1080×1080 | 1.11 |
| 360 mono | AVC | 2160×1080 | 2.07 |
| 360 SBS | AVC | 4320×1080 | 3.29 |
| 360 TB | HEVC | 2160×2160 | 7.09 |
| Flat | AVC | 1920×1080 | 1.73 |

## Stick 4K Max, first generation (AFTKA, API 28)

Installed the universal debug APK alongside the release app on 2026-12-29. A temporary Android instrumentation package exercised the installed VR surface, camera session, panel, Media3 and ordinary player surface in RootActivity using local calibration clips. No Stash connection was used. The first run exposed reversed Top-Bottom eyes. Revision 4323138f converts the top-left packing coordinates to GL coordinates before the SurfaceTexture matrix. The repeat run passed in 37.5 seconds.

| Input | MediaTek OMX decoder | Latched fps / source fps | Decoder drops | Process PSS (KiB) |
| --- | --- | --- | --- | --- |
| 2160×1080 VR180 SBS | AVC | 24 / 25 | 0 | 210546 |
| 2160×2160 VR360 TB | HEVC | 24 / 25 | 0 | 217902 |
| 3840×2160 stress, 35.13 Mbps | HEVC | 29 / 30 | 5 | 214687 |

These are snapshots from short looping clips, each sampled after 7.2 seconds at a 1080p GL target. The two-second FPS estimate rounds down. The device used OMX.MTK.VIDEO.DECODER.AVC and OMX.MTK.VIDEO.DECODER.HEVC. The test read only synthetic surface colors in memory. Blue minus red averaged +75 on the left and −82 on the right for both stereo layouts. Simulated remote events moved yaw by 24.16° while the paused position stayed at 2891 ms. Panel zoom and reset passed. A seek to 500 ms followed by resume advanced to 1089 ms. Switching to flat playback removed the VR surface and the playhead reached 1833 ms.

## Device verification still required

The Stick run bypassed server login, the normal More menu and physical remote dispatch. Long-term stability, temperature, actual library formats and network behavior remain unverified. The Cube has not been tested. Use the following checklist for a full end-to-end pass.

1. Install the universal APK, connect to Stash, and open the blue left-eye grid. Confirm that the red eye appears only after changing eyes. Check the center circle, vertical direction, side edges and the 360° seam. Try both a tap and a sustained hold.
2. Pause, pan, zoom, reset and save. Seek in both directions. Check subtitles, audio sync and playback speed with a local sound-and-caption sample. Use Back, ordinary controls and Disable VR. Check an ordinary movie and confirm Stash tracking.
3. Switch playlist scenes and servers, return to a bookmarked scene and compare orientation and time. Background and resume repeatedly while paused and playing. Check for black frames, focus loss and growing memory.
4. Test direct and scaled HLS playback, including oversized sources. Compare both eyes after scaling. Interrupt and restore the network. Check error reporting and restart from the last position.
5. For each device and quality, record decoder, target height, latched FPS and missed frames from the panel after startup and after 20 minutes. Record memory with the following command and repeat after switching modes ten times. Keep all logs local.

```sh
adb -s FIRE_TV_IP:5555 shell dumpsys meminfo com.github.damontecres.stashapp.debug
```

## Performance overlay and fallback verification

The updated suite has 52 JVM tests including six server selection tests. A temporary Android instrumentation package exercised the production switch function on the AFTKA. Two missing local HLS manifests triggered 4K → 1080p → direct. The first AVC frame appeared paused at 2200 ms, matching the starting position. This simulated missing media and did not test a prolonged network stall.

Short local 60 fps measurements with the overlay enabled follow. Normal playback uses Media3 output counters. VR columns show frames acquired by the GL renderer per second. Neither measures physical screen refresh.

| Synthetic input | Normal | VR 1080p | VR 720p | VR 540p | Adaptive |
| --- | ---: | ---: | ---: | ---: | --- |
| AVC 2160×1080, 6.1 Mbps | 60 | 33 | 59 | — | 59 at 720p |
| HEVC 3840×1920, 24.3 Mbps | 60 | 28 | 56 | 54 | 52 at 540p |

The MediaTek hardware decoders delivered about 60 fps with zero reported player drops. The HEVC run used approximately 227–233 MiB PSS. AVC at 1080p VR with the overlay disabled reached 37 fps. The large gap persisted without network activity or server encoding. Frame acquisition and projection could not keep up at Full HD. For this device try fixed HD first. Results vary with source and load.

Separate server-local probes verified Quick Sync H.264 with native Stash v0.32 HLS at original UHD, the scaled 4K preset and Full HD. Short synthetic VAAPI tests also succeeded for HEVC and AV1. The probes did not test streaming the same material through the Stick or sustained encoding under load.

## VR180 shader comparison on the first-generation 4K Max

The new path interpolates texture coordinates from 5,335 vertices instead of evaluating two inverse trigonometric functions for every output pixel. The host GLES2 test used an external gradient texture and checked 73,255 rays at five pitch angles against the analytic projection (error below two 8-bit channel values). It also checked eye selection and rotation. The JVM suite now has 54 tests, including projection path selection and mesh coverage.

A temporary Android instrumentation harness used Media3, the app's VR renderer, a fixed 90° view, the overlay enabled, muted audio and a privacy cover. Stash delivered a native 3840×1920 AVC HLS transcode of an 8192×4096 HEVC source. Quick Sync was observed on the server and the Stick used its MediaTek AVC decoder. Android reported an actual 1280×720 surface. Each run sampled 20 two-second renderer readings. These measure new video images acquired by GL, not physical display refresh. The harness used its own player, so its network byte counter was unavailable. The comparison excludes a separate synthetic test over an ADB tunnel that encountered buffering.

| Build | Mean FPS over 40 s | Mean FPS over final 30 s | Player drops |
| --- | ---: | ---: | ---: |
| Previous shader (095ed3fb) | 52.0 | 53.8 | 0 |
| Mesh and dedicated frame callbacks | 54.4 | 55.7 | 0 |
| Mesh with experimental swap interval and EGL config | 54.7 | 55.7 | 0 |

All three runs delivered about 59.94 fps from Media3 with no rebuffer events. None sustained 60 fps through projection. The experimental EGL changes were discarded because the last 30 seconds showed no additional gain. These are short individual runs, not a thermal soak or a test of every scene. The benchmark forced HD locally and did not change saved user preferences.

## Paired Quick Sync single-eye benchmark

The AFTKA received one 1920 × 1920 eye from the same 8192 × 4096 HEVC test source. This preserves the eye resolution of a 3840 × 1920 SBS transcode with half the decoded pixels. The server used Intel GPU crop, scaling and 12 Mbps encoding. A synthetic left-black/right-white GPU crop test produced mean luma 16 and 235 respectively. A temporary muted and covered Media3 test exercised hardware decoding, the production eye selector and VR renderer at 1280 × 720. No private media was added to the checkout.

| Codec | Mean GL fps over 40 s | Final 20 s | Range of two-second samples | Media3 drops |
| --- | ---: | ---: | ---: | ---: |
| H.264 | 59.7 | 59.7 | 58–60 | 0 |
| HEVC | 56.1 | 59.9 | 40–60 | 0 |
| AV1 | 59.4 | 59.2 | 56–60 | 0 |

All three used the corresponding MediaTek hardware decoder with no rebuffer events in these runs. Independent SurfaceFlinger samples during playback measured 59.74, 59.94 and 59.65 fps respectively over about ten seconds each. The runs were sequential and include different warm-up costs. Small differences between encoders are inconclusive. The comparison with packed playback used the same source, but also changed the HLS implementation and bitrate. H.264 is the conservative default for compatibility.

A separate 70-second automatic H.264 run at 720p averaged 57.6 fps including startup and 59.9 over the final 20 seconds. Media3 delivered 59.94 fps with zero reported drops and no rebuffer events. During a 28.23-second compositor sample including remote camera motion, 1,687 frames were presented at 59.73 fps. Six intervals exceeded 25 ms and the longest was 34.5 ms. This is near source rate after warm-up, with occasional missed refreshes. The player sought while paused to 87 seconds, switched to the right eye at the same position, resumed, and returned to the packed stream paused at 87 seconds. Audio audibility, long-term thermal behavior, other servers and the Cube remain unverified.

A simulated unreachable eye endpoint triggered the production fallback function. The packed Stash stream became ready at 8.4 seconds with pause retained.

## Automatic codec selection and 1080p output

A paired AFTKA ran the same single-eye 1920 × 1920 stream at 12 Mbps using fixed FullHD. SurfaceFlinger confirmed a 1920 × 1080 RGBx output for each codec. The temporary, muted and covered test ran Auto first, then explicit HEVC and H.264. Auto selected the MediaTek AV1 decoder. Each row summarizes 20 two-second GL readings, including startup effects. Media3 dropped zero frames and reported no rebuffer events in these runs.

| Codec | Mean GL fps over 40 s | Final 20 s | Two-second range |
| --- | ---: | ---: | ---: |
| AV1 | 53.45 | 59.5 | 34–60 |
| HEVC | 59.85 | 59.8 | 59–60 |
| H.264 | 59.85 | 59.9 | 59–60 |

AV1 ran first after the application started. The order and warm-up differ so the table does not isolate codec cost. The automatic codec preference is independent of the rendering resolution. FullHD remains selectable and single-eye Adaptive still starts at 720p.

A 70-second AV1 repeat with panning averaged 57.74 fps including startup and 59.9 over the final 20 seconds. A separate SurfaceFlinger sample during this run measured 59.62 fps over 28.35 seconds, with nine intervals over 25 ms and a longest interval of 35.54 ms. These are near-source rates after warm-up, with occasional missed refreshes. The tests do not establish thermal stability for a full movie.

A fault injection test made only AV1 and HEVC unavailable to the test player. It requested AV1 → HEVC → H.264 and reached ready while paused at 8.4 seconds. Switching to the right eye kept H.264 without restarting the failed codecs. All 57 JVM tests and three companion tests passed.

## UHD output on the first-generation Stick 4K Max

The paired debug APK (d1df2568) ran fixed UHD at the same 12 Mbps single-eye input as the 1080p comparison. The Stick advertised 3840 × 2160 at 59.94 Hz with a 1920 × 1080 Android UI override. SurfaceFlinger confirmed a separate 3840 × 2160 RGBx video buffer for all three codecs. This increases the resolution of the perspective rendering. The source texture still contains one 1920 × 1920 eye.

Each 40-second test used the hardware decoder with the overlay enabled, a fixed camera, a privacy cover and muted audio. The figures below average 20 two-second GL readings. The first run used Auto and selected AV1, followed by manually selected HEVC and H.264. Startup and test order can affect this comparison.

| Codec | Mean GL fps over 40 s | Final 20 s | Two-second range | Media3 drops |
| --- | ---: | ---: | ---: | ---: |
| AV1 | 50.50 | 56.4 | 32–60 | 16 |
| HEVC | 59.50 | 59.8 | 56–60 | 0 |
| H.264 | 59.85 | 59.7 | 59–60 | 0 |

All three reported zero rebuffer events. Independent compositor readings over shorter windows measured 41.93 fps early and 55.21 later for AV1, 59.06 for HEVC and 59.94 for H.264. The H.264 window covered 611 frames with no interval exceeding 18 ms. These are short trials of one source, with no full-movie thermal test.

A 70-second AV1 repeat without live compositor polling averaged 53.77 fps, with one Media3 drop and no rebuffer events. The first reading was 28 fps. Camera movement coincided with readings down to 49 fps. The last 20 seconds averaged 59.6 fps. The repeat confirms that the first run’s low initial rate was also present without display sampling. For AV1, FullHD provides more consistent performance. For UHD, try HEVC or H.264.

## On-screen VR transport controls

The AFTKA test used a local synthetic 12-second AVC calibration clip, the production VR panel and an isolated focused Compose window. In the initial overlay harness some injected keys did not reach the controls. The focused run used Android D-pad events and confirmed UHD Auto defaults, 2160p rendering, OK to open, pause, timeline preview at 11.3 seconds while the player remained at 1.3 seconds, OK to seek while paused, Back to cancel the next preview, resume, opening VR settings, return to camera and 10-second auto-hide. The test did not exercise the entire library navigation flow or physical remote hardware. JVM tests also cover hold acceleration, clamping, time labels and direct seek dispatch.

### VR session recovery on AFTKA

An injected surface failure during synthetic AVC playback left the replacement Android view without a texture for three seconds. Recreating EGL in the existing view delivered frames by the first 250 ms sample. The 2160p target, paused seek from 1.3 to 11.3 seconds, cancel, resume, menu and return to camera after timeout passed with injected keys. This isolates rendering recovery and does not establish what originally disabled VR for a scene or test AV1 network recovery.

### High pitch on Fire TV Stick 4K Max (AFTKA)

With a looping synthetic 2160 × 1080 AVC 60 fps clip, no controls visible and a 3840 × 2160 render target, the last two-second GL sample from each 6.5-second interval was as follows. Moving pitch ranged from 34° to 58° in each direction.

| View | Previous fps | Updated fps |
| --- | ---: | ---: |
| Fixed +58° | 10 | 59 |
| Fixed −58° | 10 | 43 |
| Level | 47 | 46 |
| Horizontal movement | 39 | 45 |
| Upward region, moving | 9 | 56 |
| Downward region, moving | 9 | 56 |

A preliminary run stopped in Android's RenderThread while allocating a hardware bitmap (fence wait failure). The paired runs completed. These samples measure new textures latched, not display scanout or sustained throughput. Loop boundaries, background work and GPU load can affect results. No AV1 server stream was involved in this comparison.

The graded 128 × 72 mesh passed a host GLES2 gradient test of 893,711 rays at 61 pitches from −60° to +60° and a JVM triangle-centre longitude check at 58°. The fast path covers bounded spherical VR180 with lens correction set to zero.

### VR timeline thumbnails

On the AFTKA, a 1440 × 720 synthetic sheet used 160 × 80 stereo tiles in the first and last grid cells. Pixel checks on the synthetic test window verified the first left-eye tile, the last left-eye tile and the last right-eye tile. Scrubbing from 1.3 to 11.3 seconds held playback at 1.3 seconds until OK. The focused remote test also passed cancellation and auto-hide. The device test supplied synthetic cue data directly. Real Stash VTT metadata was checked separately without displaying private images. JVM tests cover exact cue boundaries, the duration endpoint, mono, swapped eyes, top-bottom and missing cues.

### Server RAM progress

On the Stick, a synthetic interval from 1 to 11 seconds on a 12-second clip produced the turquoise timeline strip. Pixel checks, thumbnails, cancellation, paused seek and auto-hide passed. A separate paired AV1 test could not initialize the first scene. A second scene returned HTTP 200 and reported cache endpoints of 2.002 and 12.012 seconds five seconds apart. The wrong eye returned no interval. The test did not wait for a full five-minute cache. Server tests cover incomplete fragments, gaps, authentication and isolation from other streams. Client tests check time ahead, invalid ranges and missing data.

### Adaptive local buffering on the 2021 Fire TV Stick 4K Max

Instrumentation used the production load control, the paired AV1 stream, the MediaTek hardware decoder and a covered, muted 2160p VR view. The AV1 input was a single 1920 × 1920 eye at approximately 12 Mbps. The client target is 120 seconds. HLS loads whole fragments, so measured time can slightly exceed the target.

In the pause test, loading slowed near 57 seconds as available memory approached the Fire OS threshold of 144 MiB. It continued when memory became available and reached 121.181 seconds with 170 MiB allocated to samples, 207 MiB of 384 MiB managed heap in use and 302 MiB available system-wide. After seeking forward 30 seconds and resuming, the first sample showed 103.762 seconds buffered. It refilled to 117.764 seconds after another 12 seconds. The final GL samples were 59–60 fps. No forced out-of-memory condition was induced. Unit tests cover the low-memory response.

In a second run with a warm server cache and no pause, the Stick reached 120.748 seconds buffered at playback position 31.421 seconds. Three additional four-second samples remained above 120 seconds. Four seconds after a 30-second forward seek it had 121.420 seconds available locally. The decoder averaged 59.25 fps across the measurement including the seek, with zero reported decoder drops. The overlay counted one buffering event during the run, which included the seek. These short tests do not establish long-term thermal stability or performance on other devices.

### Integrated stash-s6 hwaccel deployment

A temporary container using stock revision 91faa9a and disposable storage passed combined health checks. Quick Sync produced AV1, HEVC and H.264 streams from a synthetic 1280 × 640 input. Each first fragment decoded as 120 frames at 640 × 640. Terminating just the VR worker produced a new worker while the Stash process remained unchanged.

The Unraid-generated Docker configuration preserved the image ID, all existing environment variables, labels, bind mounts and render device. The live Stash version and scene count matched before and after the migration. The existing Fire TV pairing retrieved an AV1 playlist, initialization data and media fragments over the LAN. An incorrect key returned HTTP 403. The integrated worker encoded 158 consecutive fragments (316.316 seconds) beyond the last downloaded fragment in noswap tmpfs. The fragment five minutes ahead decoded as 120 AV1 frames at 1920 × 1920. This test used requests from the Stick and server-side decoding. A host reboot, future upstream image updates and the complete rollback procedure were not exercised.
