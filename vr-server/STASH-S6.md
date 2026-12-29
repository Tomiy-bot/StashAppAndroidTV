# One-container VR playback on Unraid

This integration uses the upstream [stash-s6 hwaccel image](https://github.com/feederbox826/stash-s6/tree/91faa9ab55ec67a51f6e00e1eb920d0f239ed903). It was tested with revision 91faa9a, Stash v0.32.0, Docker bridge networking and Intel Quick Sync. It needs Python 3, setpriv, /dev/dri/renderD128, and a Linux kernel with tmpfs noswap. The integration uses the image's root startup mode. Keep the existing PUID and PGID for Stash.

The Unraid user template runs a small supervisor under Docker's init process. It starts the original /opt/entrypoint.sh and a separate unprivileged VR worker. The worker talks to Stash over loopback. A worker exit triggers a restart after five seconds. A Stash exit ends the container. Docker health checks probe both HTTP services. The check covers service availability. It does not start a GPU encode.

## Migration from the paired companion

Use a trusted LAN. Retain the Stash URL, TV IP, server IP and key. The paired client uses port 9998 for Stash and 19998 for VR. The VR server checks the TV address and pairing header. Keep both services private. Direct HTTP streams must be accessible to the worker on loopback. This setup shares a container and GPU with Stash. It has no separate container memory or PID limit for the worker. Use the [standalone deployment](README.md) if separate isolation is required.

1. Back up the current user template and Stash configuration. Check that the existing volume is a local tmpfs with noswap. If it is missing, create it using the command below. Ensure that no other service uses this cache concurrently.
2. On the Docker host, copy the two Python programs from this directory into a dedicated, root-controlled directory separate from the Stash library and config. Preserve the existing key. These commands assume the prior companion used the directory shown.

```sh
docker volume create --driver local --opt type=tmpfs --opt device=tmpfs \
  --opt o=rw,noexec,nosuid,nodev,noswap,size=2g,mode=1777 stash-vr-eye-ram
docker volume inspect stash-vr-eye-ram --format '{{.Options}}'
dir=/mnt/user/appdata/stash-s6-vr
install -d -m 755 -o root -g root "$dir"
install -m 644 -o root -g root eye.py supervise.py "$dir/"
install -m 440 -o root -g 65534 /mnt/user/appdata/stash-vr-eye/key "$dir/key"
```

3. Generate an updated user template on a machine with Python 3. Use your actual IP addresses and the existing user XML. Treat the XML as private. The generator rejects incompatible images, networks and existing command overrides. Inspect the changes before applying them.

```sh
umask 077
python3 unraid.py SERVER_IP TV_IP /mnt/user/appdata/stash-s6-vr < original.xml > integrated.xml
```

4. In Unraid, stop the old companion and disable its autostart and restart policy. Edit **stash-s6** in Advanced View. Copy the generated **Extra Parameters** and **Post Arguments** and add the **VR_TV_IP** environment variable from the XML. Keep all existing settings. Apply to recreate the container. Alternatively install the generated XML as the user template and recreate from it. Updating XML alone does not recreate a running container.
5. Check health and the RAM mount. Play a VR180 SBS scene with Server eye set to Auto. Verify that the player reports a single eye and that the server RAM line grows. Keep the old scripts and template for rollback. Remove the stopped old container once verified, preserving appdata and the named volume.

```sh
docker inspect -f '{{.State.Health.Status}}' stash-s6
docker exec stash-s6 /usr/local/bin/python3 -I -B /opt/stash-vr/supervise.py --health
docker exec stash-s6 grep ' /run/stash-vr ' /proc/mounts
docker exec stash-s6 du -sh /run/stash-vr
```

## Maintenance

- Docker image updates still use the upstream hwaccel tag. Check the startup command and dependencies after an upstream change. The two VR programs live in the separate directory mounted read-only at /opt/stash-vr. Update them together and restart stash-s6. Keep the key and template.
- The VR worker runs as UID/GID 65534 with the render device group and no new privileges. Keep the script directory protected against edits by other users. The key stays outside the template, image and environment. Use the integrated directory for pair.sh if pairing a replacement TV.
- The VR cache mounts at /run/stash-vr with a 2 GiB limit and noswap. It is separate from the ordinary Stash transcode directory. If the mount is missing or swappable, the VR worker refuses to start.
- To roll back, stop the integrated container, restore the original template and recreate Stash. Start the previous companion with its original key and the same RAM volume. Never run two Stash instances against the same database.
