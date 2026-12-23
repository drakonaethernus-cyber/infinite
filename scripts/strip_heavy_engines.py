#!/usr/bin/env python3
"""Remove native libs of unused engines (KitePlayer, ExoPlayer FFmpeg) from the APK."""
import sys, zipfile, shutil
src, dst = sys.argv[1], sys.argv[2]
drop = ("libkitecodec_jni.so", "libkiteplayer_libass_jni.so", "libffmpegJNI.so")
zin = zipfile.ZipFile(src)
zout = zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED)
removed = 0
for item in zin.infolist():
    if item.filename.startswith("META-INF/") and item.filename.rsplit(".",1)[-1] in ("SF","RSA","DSA","EC","MF"):
        continue
    if any(item.filename.endswith("/"+d) for d in drop):
        removed += item.file_size
        continue
    zout.writestr(item, zin.read(item.filename))
zout.close(); zin.close()
print(f"removed {removed/1048576:.1f} MB of unused engine libs")
