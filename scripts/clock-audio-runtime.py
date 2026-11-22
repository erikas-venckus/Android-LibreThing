"""Stage ARMhf PulseAudio and its dependency closure from an extracted Ubuntu sysroot.

For a personal install on the Android 9 clock. Spotify Soloist is obtained separately.
"""
import re
import shutil
import subprocess
import sys
from pathlib import Path

root, target = map(Path, sys.argv[1:])
lib = root / "usr/lib/arm-linux-gnueabihf"
modules, = (root / "usr/lib").glob("pulse-*/modules")
target.mkdir(parents=True, exist_ok=True)
search = [lib, lib / "pulseaudio", modules]
pending = [
    root / "usr/bin/pulseaudio", root / "usr/bin/pactl",
    lib / "ld-linux-armhf.so.3", lib / "libatomic.so.1", lib / "libnss_wrapper.so",
    lib / "libpulse.so.0", lib / "libpthread.so.0", lib / "libdl.so.2", lib / "librt.so.1",
    modules / "module-native-protocol-unix.so", modules / "module-pipe-sink.so",
    modules / "module-suspend-on-idle.so",
]
seen = set()
while pending:
    path = pending.pop()
    if path.name in seen:
        continue
    seen.add(path.name)
    shutil.copy2(path, target / path.name)
    headers = subprocess.check_output(["readelf", "-d", path], text=True)
    for soname in re.findall(r"\(NEEDED\).*?\[(.*?)\]", headers):
        pending.append(next(directory / soname for directory in search if (directory / soname).is_file()))

# Bionic uses netd. The private glibc runtime reads a resolv.conf instead.
# Redirect that single fixed-size pathname into its working directory, where
# ClockSoloist writes the active network's DNS servers. Avoid changing /system.
libc = target / "libc.so.6"
contents = libc.read_bytes()
system = b"/etc/resolv.conf\0"
private = b"./net/resolv.cfg\0"
if len(private) != len(system) or contents.count(system) != 1:
    raise RuntimeError("Unexpected glibc resolver path; refusing to stage this version.")
libc.write_bytes(contents.replace(system, private))
shutil.copyfile("/etc/ssl/certs/ca-certificates.crt", target / "ca.pem")
