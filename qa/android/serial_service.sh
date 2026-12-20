#!/usr/bin/env bash
# Keep the managed WSL regression alive across a terminal disconnect.
set -euo pipefail
cd "$(dirname "$0")/../.."
unit="pawncraft-android-$(date -u +%Y%m%dT%H%M%SZ)-$$.service"
ref=$(git rev-parse HEAD)
# Give the supervisor time to interrupt qa/run.py and stop its own AVD.
# systemd also reaps detached processes if the supervisor itself dies.
systemd-run --unit="$unit" --uid="$(id -u)" --working-directory="$PWD" \
    --property=Type=exec --property=KillMode=mixed --property=TimeoutStopSec=90 \
    --property=LimitCORE=0 --property=RuntimeMaxSec=6000 \
    --setenv="HOME=$HOME" --setenv="PATH=$PATH" \
    --setenv="ANDROID_HOME=${ANDROID_HOME:-/opt/android-sdk}" \
    --setenv="ANDROID_SDK_ROOT=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}" \
    "$(command -v pawncraft-scratch)" run -- "$(command -v python3)" -Bu \
    -m qa.android.serial_regression --source-ref "$ref"
printf 'Started %s for %s\n' "$unit" "$ref"
printf 'Follow with journalctl -u %s -f\n' "$unit"
printf 'Cancel with systemctl stop %s\n' "$unit"
