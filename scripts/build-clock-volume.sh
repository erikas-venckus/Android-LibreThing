#!/usr/bin/env bash
# Ubuntu: gcc-arm-linux-gnueabihf, libpulse-dev, libltdl-dev and apt source pulseaudio.
set -eu
source_dir=${1:?Pass the unpacked PulseAudio 16.1 source directory}
project=$(cd "$(dirname "$0")/.." && pwd)
target="$project/app/src/main/assets/clock-armv7"
mkdir -p "$target"
arm-linux-gnueabihf-gcc -shared -fPIC -O2 -Wall -Werror \
    -DHAVE_ATOMIC_BUILTINS -DHAVE_ATOMIC_BUILTINS_MEMORY_MODEL -DPACKAGE='"pulseaudio"' \
    -DPA_MODULE_NAME=module_clock_volume -I"$source_dir/src" -idirafter /usr/include \
    "$project/scripts/module-clock-volume.c" -o "$target/module-clock-volume.so"
