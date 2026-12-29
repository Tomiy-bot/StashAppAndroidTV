# Optional Quick Sync companion for VR180

This is a LAN-only, single-player service for the paired debug APK. It reads a numeric scene ID from the TV, fetches the direct stream from Stash over HTTP, decodes on Intel Quick Sync and uses vpp_qsv to select the requested half before encoding it as fragmented MP4 HLS. The packed reference frame fits inside 3840 × 2160 without enlargement. A 2:1 8K source becomes one 1920 × 1920 eye. Audio uses the first audio track, AAC stereo. The player retains external Stash captions. Changing eyes starts another encode at the playback position.

## Deployment options

For a single Unraid container, use the [stash-s6 integration](STASH-S6.md). It retains the upstream image and adds VR to the startup and health checks. The standalone steps below run VR in a second container. Choose only one deployment per TV and cache.

## Requirements

- A trusted private IPv4 LAN, a stable IP for the TV and no external forwarding of TCP 19998. HTTP carries the pairing header and video in cleartext. Use only where this is acceptable.
- Stash on port 9998 providing direct HTTP playback to the container without a login. This version does not handle authenticated upstream streams. Keep authentication enabled if required and use ordinary Stash playback instead.
- Docker, OpenSSL and an existing hardware-enabled Stash container with Python 3, FFmpeg and ffprobe. The example uses its existing image ID with a different entrypoint, UID 99 and GID 100. The GPU render node must be accessible. Tested with Jellyfin FFmpeg 7.1.4 and an Intel Arc A310.
- One active stream. Starting another replaces the encoder. Source frame rates from 1 through 61 fps and durations up to 24 hours are accepted. Variable rates are converted to a constant average. Seeking can require a new encoder startup. HDR fidelity and alternate audio tracks are unverified.

## Standalone install

Copy eye.py and deploy.sh to a new persistent directory on the Docker host. In that directory run the following, substituting your actual addresses.

```sh
HOST_IP=SERVER_IP TV_IP=STICK_IP APP_DIR="$PWD" STASH_CONTAINER=stash-s6 sh deploy.sh
```

The service mounts only this directory read-only. Keep unrelated files out of it. It generates a key in that directory, requires the paired TV address and key, and uses a 2 GiB RAM-only cache within a 3 GiB container limit. Linux must support tmpfs with noswap. The local Docker volume stash-vr-eye-ram holds mount configuration. The service checks the mount on startup and refuses disk-backed or swappable storage.

## Seek buffer

The server encodes approximately 316 seconds ahead of the most recently requested segment and retains approximately 426 seconds behind it, allowing for about two minutes of player read-ahead. Memory is allocated as fragments arrive. The five-minute window takes time to fill and depends on encoding speed. Seeking beyond cached segments can restart encoding and clear the previous window. The encoder pauses when ahead or idle for 75 seconds. After 375 seconds without requests the cache is discarded. Changing scene, eye or codec replaces the cache. The paired client can read cache.json beside the HLS playlist using the same authentication. It returns the continuous range of completed fragments around the requested segment in milliseconds, or null if unavailable. Polls do not extend the cache lifetime. The VR timeline shows this range separately from media downloaded to the TV. Direct playback and ordinary Stash streams are unchanged.

Install the debug APK first. With an authorized ADB connection, run the following from the vr-server directory on the development machine. Use the same host directory as above. The pairing script requires a trusted SSH host key and read permission on the key file.

```sh
SSH_HOST=user@host HOST_IP=SERVER_IP TV_IP=STICK_IP APP_DIR=/absolute/host/directory sh pair.sh
```

Restart the debug app and use the exact HTTP server address with port 9998. The pairing is in app-private no-backup storage. Reinstalling with adb install -r preserves it. Keep the key out of Git and logs.

## Operate

Use automatic HLS and enable VR180 SBS. Select **Server eye** in VR controls. Auto selects AV1 first, HEVC second and H.264 last. Off restores packed playback. After all automatic choices or a manually selected codec fail, playback returns to the preceding Stash stream. For the standalone installation, if the Stick changes IP, recreate only the companion with the new IP. To update the service, stop and remove only the stash-vr-eye container, replace the scripts and run deploy.sh again with the same directory and key. To remove the service, select Off and remove the stash-vr-eye container. The Stash container and its library do not require changes.

Run `python3 -m unittest` in this directory for local route, geometry and playlist checks.
