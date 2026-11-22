#!/system/bin/sh
# Run one native Linux component under the app UID with private state and sockets.
set -eu
rt=$1
shift
cd "$rt"
export HOME="$rt/home" XDG_RUNTIME_DIR="$rt/run"
export PULSE_RUNTIME_PATH="$rt/run" PULSE_STATE_PATH="$rt/home" PULSE_CONFIG_PATH="$rt/home"
export PULSE_DLPATH="$rt" PULSE_SERVER="unix:$rt/run/pulse" PULSE_SINK=clock
export PULSE_COOKIE="$rt/home/pulse-cookie" PULSE_MEMPOOL_DISABLE=1
export SSL_CERT_FILE="$rt/ca.pem" SPOTIFY_SSL_CERT_FILE="$rt/ca.pem"
export NSS_WRAPPER_PASSWD="$rt/run/passwd" NSS_WRAPPER_GROUP="$rt/run/group"
umask 077
mkdir -p "$HOME" "$XDG_RUNTIME_DIR"
uid=$(id -u)
gid=$(id -g)
printf 'clock:x:%s:%s:LibreThing:%s:/system/bin/sh\n' "$uid" "$gid" "$HOME" > "$NSS_WRAPPER_PASSWD"
printf 'clock:x:%s:\n' "$gid" > "$NSS_WRAPPER_GROUP"
case "$1" in
    pulse)
        shift
        fifo=$1
        export PULSE_CONFIG="$rt/run/daemon.conf"
        echo 'flat-volumes = yes' > "$PULSE_CONFIG"
        printf 'load-module module-pipe-sink sink_name=clock file=%s format=float32le rate=44100 channels=2\nload-module module-clock-volume\nload-module module-native-protocol-unix socket=%s/run/pulse\n' "$fifo" "$rt" > "$rt/run/server.pa"
        if [ -f "$rt/module-suspend-on-idle.so" ]; then
            echo 'load-module module-suspend-on-idle timeout=3' >> "$rt/run/server.pa"
        fi
        set -- pulseaudio --daemonize=no --use-pid-file=no --exit-idle-time=-1 --disable-shm=yes --enable-memfd=no --realtime=no --high-priority=no --log-target=stderr -n -F "$rt/run/server.pa"
        ;;
esac
exe=$1
shift
exec "$rt/ld-linux-armhf.so.3" --library-path "$rt" --preload "$rt/libnss_wrapper.so" "$rt/$exe" "$@"
