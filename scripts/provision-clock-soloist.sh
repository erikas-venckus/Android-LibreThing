#!/usr/bin/env bash
# Personal provisioning from Ubuntu on a host with Android platform-tools.
# The Spotify executable goes directly from Spotify to this user's clock.
set -euo pipefail
serial=${1:?Pass the adb serial of the connected clock}
pkg=io.github.seky443.librething.clock
adb=(adb -s "$serial")
project=$(cd "$(dirname "$0")/.." && pwd)
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
test "$("${adb[@]}" shell getprop ro.product.cpu.abi | tr -d '\r')" = armeabi-v7a
"${adb[@]}" shell run-as "$pkg" id >/dev/null
sudo_keyring=/usr/share/keyrings/ubuntu-archive-keyring.gpg
test -f "$sudo_keyring"
mkdir -p "$work"/{lists/partial,debs/partial,sysroot,runtime}
touch "$work/status"
for suite in noble noble-updates noble-security; do
    echo "deb [arch=armhf signed-by=$sudo_keyring] https://ports.ubuntu.com/ubuntu-ports $suite main universe"
done > "$work/sources.list"
apt_options=(-o APT::Architecture=armhf -o APT::Architectures=armhf
    -o Dir::Etc::sourcelist="$work/sources.list" -o Dir::Etc::sourceparts=-
    -o Dir::State::lists="$work/lists" -o Dir::State::status="$work/status"
    -o Dir::Cache::archives="$work/debs" -o Debug::NoLocking=1)
apt-get "${apt_options[@]}" update -qq
apt-get "${apt_options[@]}" --no-install-recommends --download-only -y install \
    pulseaudio:armhf pulseaudio-utils:armhf libnss-wrapper:armhf libatomic1:armhf
for deb in "$work"/debs/*.deb; do dpkg-deb -x "$deb" "$work/sysroot"; done
python3 "$project/scripts/clock-audio-runtime.py" "$work/sysroot" "$work/runtime"
curl --fail --location --silent --show-error https://soloist-builds.spotifycdn.com/soloist_release_arm32.tar.gz -o "$work/spotify.tgz"
tar -xzf "$work/spotify.tgz" -C "$work/runtime" soloist THIRD_PARTY_LICENSES.txt
readelf -h "$work/runtime/soloist" | grep -q 'Machine:.*ARM'
cp "$project/app/src/main/assets/clock-runtime.sh" "$work/runtime/launch.sh"
"${adb[@]}" shell run-as "$pkg" mkdir -p files/soloist
tar -czf "$work/runtime.tgz" -C "$work/runtime" .
archive="$work/runtime.tgz"
if adb version | grep -q 'Running on Windows'; then archive=$(wslpath -w "$archive"); fi
remote=$("${adb[@]}" shell mktemp /data/local/tmp/librething-runtime.XXXXXX | tr -d '\r')
[[ "$remote" =~ ^/data/local/tmp/librething-runtime\.[[:alnum:]]{6}$ ]]
trap '"${adb[@]}" shell rm -f "$remote" >/dev/null; rm -rf -- "$work"' EXIT
"${adb[@]}" push "$archive" "$remote"
"${adb[@]}" shell chmod 644 "$remote"
expected=$(sha256sum "$work/runtime.tgz" | cut -d' ' -f1)
actual=$("${adb[@]}" shell sha256sum "$remote" | cut -d' ' -f1)
if [[ "$expected" != "$actual" ]]; then echo "Runtime transfer checksum mismatch." >&2; exit 1; fi
"${adb[@]}" shell am force-stop "$pkg"
"${adb[@]}" shell run-as "$pkg" tar --no-same-owner -xzf "$remote" -C files/soloist
rt=/data/user/0/$pkg/files/soloist
key_size=$("${adb[@]}" shell run-as "$pkg" stat -c %s files/soloist/home/credentials/api_key 2>/dev/null | tr -d '\r' || true)
if ! [[ "$key_size" =~ ^[1-9][0-9]*$ ]]; then
    read -rsp "Personal Spotify Soloist API key: " key </dev/tty
    echo >&2
    printf '%s\n' "$key" | "${adb[@]}" shell -T run-as "$pkg" sh "$rt/launch.sh" "$rt" soloist setup-api-key --data-dir "$rt/home"
    unset key
fi
"${adb[@]}" shell run-as "$pkg" touch files/soloist/enabled
"${adb[@]}" shell am start -n "$pkg/io.github.seky443.librething.MainActivity"
echo 'Start the receiver in LibreThing Clock, then select its device name in Spotify.'
