#!/bin/sh
# Run on the Docker host with the private LAN addresses of Stash and the TV.
set -eu
: "${HOST_IP:?}" "${TV_IP:?}" "${APP_DIR:?}"
IMAGE=$(docker inspect -f '{{.Image}}' "${STASH_CONTAINER:-stash-s6}")
cd "$APP_DIR"
if [ ! -f key ]; then
    umask 077
    openssl rand -hex 32 > key
    chown 99:100 key
    chmod 400 key
fi
chmod 644 eye.py
# The local driver passes noswap through to Linux, unlike Docker's --tmpfs parser.
CACHE=stash-vr-eye-ram
OPTS=rw,noexec,nosuid,nodev,noswap,size=2g,mode=1777
docker volume create --driver local --opt type=tmpfs --opt device=tmpfs --opt "o=$OPTS" "$CACHE" >/dev/null
test "$(docker volume inspect -f '{{.Driver}}:{{.Options.type}}:{{.Options.o}}' "$CACHE")" = "local:tmpfs:$OPTS"
docker run -d --name stash-vr-eye --restart unless-stopped --init \
  --user 99:100 --read-only --cap-drop ALL --security-opt no-new-privileges \
  --mount "type=volume,source=$CACHE,target=/tmp,volume-nocopy" --pids-limit 256 --memory 3g \
  --device /dev/dri/renderD128 --mount "type=bind,src=$APP_DIR,dst=/app,readonly" \
  -e "STASH_URL=http://$HOST_IP:9998" -e "TV_IP=$TV_IP" \
  -p "$HOST_IP:19998:19998" --entrypoint /usr/local/bin/python3 "$IMAGE" /app/eye.py
