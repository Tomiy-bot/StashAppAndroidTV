# VR Flat Mode verification

Test date 2026-12-29. Base revision a7038f71. This was a Linux host build with JDK 25, Gradle 9.9.3, API 37.1 and build tools 37. No authorized ADB targets appeared. The requested local footage directories were absent. All video tests used synthetic media outside the checkout.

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

## Device verification still required

The host checks bypass Android MediaCodec, SurfaceTexture lifecycle, Compose focus and real networking. No device FPS, dropped-frame, memory, decoder, thermal or stability results are available. The first-generation Stick 4K Max and the Cube both need the following checks.

1. Install the universal APK, connect to Stash, and open the blue left-eye grid. Confirm that the red eye appears only after changing eyes. Check the center circle, vertical direction, side edges and the 360° seam. Try both a tap and a sustained hold.
2. Pause, pan, zoom, reset and save. Seek in both directions. Check subtitles, audio sync and playback speed with a local sound-and-caption sample. Use Back, ordinary controls and Disable VR. Check an ordinary movie and confirm Stash tracking.
3. Switch playlist scenes and servers, return to a bookmarked scene and compare orientation and time. Background and resume repeatedly while paused and playing. Check for black frames, focus loss and growing memory.
4. Test direct and scaled HLS playback, including oversized sources. Compare both eyes after scaling. Interrupt and restore the network. Check error reporting and restart from the last position.
5. For each device and quality, record decoder, target height, latched FPS and missed frames from the panel after startup and after 20 minutes. Record memory with the following command and repeat after switching modes ten times. Keep all logs local.

```sh
adb -s FIRE_TV_IP:5555 shell dumpsys meminfo com.github.damontecres.stashapp.debug
```
