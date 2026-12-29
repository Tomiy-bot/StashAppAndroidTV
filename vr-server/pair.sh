#!/bin/sh
set -eu
: "${SSH_HOST:?}" "${HOST_IP:?}" "${TV_IP:?}" "${APP_DIR:?}"
case "$APP_DIR" in *[!A-Za-z0-9_./-]*) exit 1;; esac
KEY=$(ssh -o BatchMode=yes -o StrictHostKeyChecking=yes "$SSH_HOST" "cat $APP_DIR/key")
[ "${#KEY}" = 64 ]
printf '%s\n%s\n' "http://$HOST_IP:9998" "$KEY" | adb -s "$TV_IP:5555" shell -T run-as com.github.damontecres.stashapp.debug sh -c "'umask 077; mkdir -p no_backup; cat >no_backup/vr-pair'"
