#!/usr/bin/env python3
"""Check that the Android release contains both supported playback stacks."""
from argparse import ArgumentParser
from zipfile import ZipFile

parser = ArgumentParser()
parser.add_argument("apk")
args = parser.parse_args()
abis = ("arm64-v8a", "armeabi-v7a")
libraries = ("libtorrserver.so", "libffmpegJNI.so", "libvlc.so", "libvlcjni.so", "libc++_shared.so")
with ZipFile(args.apk) as apk:
    missing = [f"lib/{abi}/{library}" for abi in abis for library in libraries
               if f"lib/{abi}/{library}" not in apk.namelist()]
    if missing:
        parser.exit(1, "Missing from universal APK:\n" + "\n".join(missing) + "\n")
print("TorrServer, FFmpeg and LibVLC are present for ARM64 and ARMv7.")
