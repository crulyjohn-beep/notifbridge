# -*- coding: utf-8 -*-
import os
import shutil
import time
import urllib.request
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
TC = os.path.join(ROOT, "toolchain")
DL = os.path.join(TC, "_dl")
for d in (TC, DL):
    os.makedirs(d, exist_ok=True)

MIRROR = "https://mirrors.cloud.tencent.com/AndroidSDK/"
GOOGLE = "https://dl.google.com/android/repository/"
JDK_URL = "https://aka.ms/download-jdk/microsoft-jdk-17-windows-x64.zip"

BUILD_TOOLS = ["build-tools_r34-windows.zip"]
PLATFORMS = ["platform-34-ext7_r03.zip", "platform-35_r02.zip"]


def log(*a):
    print(*a, flush=True)


def download(dest, urls):
    if os.path.exists(dest) and os.path.getsize(dest) > 1024 * 1024:
        log("[skip]", os.path.basename(dest), os.path.getsize(dest))
        return dest
    tmp = dest + ".part"
    if os.path.exists(tmp):
        os.remove(tmp)
    last = None
    for url in urls:
        try:
            log("[dl]", url)
            t0 = time.time()
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            with urllib.request.urlopen(req, timeout=30) as r, open(tmp, "wb") as f:
                total = int(r.headers.get("Content-Length") or 0)
                got = 0
                last_report = 0
                while True:
                    chunk = r.read(256 * 1024)
                    if not chunk:
                        break
                    f.write(chunk)
                    got += len(chunk)
                    if time.time() - last_report > 2:
                        last_report = time.time()
                        sp = got / max(0.1, time.time() - t0) / 1048576.0
                        log("   %.1f/%.1f MB  %.1f MB/s" % (got / 1048576.0, total / 1048576.0, sp))
            if total and os.path.getsize(tmp) < total * 0.98:
                raise IOError("size mismatch %d/%d" % (os.path.getsize(tmp), total))
            os.replace(tmp, dest)
            log("[ok]", os.path.basename(dest), os.path.getsize(dest))
            return dest
        except Exception as e:
            last = e
            log("[warn]", url, "->", e)
            if os.path.exists(tmp):
                try:
                    os.remove(tmp)
                except OSError:
                    pass
    raise RuntimeError("all urls failed: %s" % last)


def extract(zip_path, dest_dir):
    if os.path.isdir(dest_dir) and os.listdir(dest_dir):
        log("[skip-extract]", dest_dir)
        return dest_dir
    os.makedirs(dest_dir, exist_ok=True)
    with zipfile.ZipFile(zip_path) as z:
        z.extractall(dest_dir)
    return dest_dir


def find_file(base, name):
    if not os.path.isdir(base):
        return None
    for root, _dirs, files in os.walk(base):
        if name in files:
            return os.path.join(root, name)
    return None


def main():
    # 1. JDK
    jdk_dir = os.path.join(TC, "jdk")
    javac = find_file(jdk_dir, "javac.exe")
    if not javac:
        p = download(os.path.join(DL, "jdk17.zip"), [JDK_URL])
        extract(p, jdk_dir)
        javac = find_file(jdk_dir, "javac.exe")
    if not javac:
        raise RuntimeError("javac not found")
    log("[jdk]", javac)

    # 2. build-tools
    bt_dir = os.path.join(TC, "build-tools")
    if not find_file(bt_dir, "aapt2.exe"):
        p = download(os.path.join(DL, "build-tools.zip"),
                     [MIRROR + f for f in BUILD_TOOLS] + [GOOGLE + f for f in BUILD_TOOLS])
        extract(p, bt_dir)
    aapt2 = find_file(bt_dir, "aapt2.exe")
    d8 = find_file(bt_dir, "d8.bat")
    zipalign = find_file(bt_dir, "zipalign.exe")
    apksigner = find_file(bt_dir, "apksigner.bat")
    log("[aapt2]", aapt2)
    log("[d8]", d8)
    log("[zipalign]", zipalign)
    log("[apksigner]", apksigner)
    if not (aapt2 and d8 and zipalign and apksigner):
        raise RuntimeError("build-tools incomplete")

    # 3. platform
    plat_dir = os.path.join(TC, "platform")
    android_jar = find_file(plat_dir, "android.jar")
    if not android_jar:
        for name in PLATFORMS:
            try:
                p = download(os.path.join(DL, name), [MIRROR + name, GOOGLE + name])
                extract(p, plat_dir)
                android_jar = find_file(plat_dir, "android.jar")
                if android_jar:
                    break
            except Exception as e:
                log("[warn]", name, e)
    if not android_jar:
        raise RuntimeError("android.jar not found")
    log("[android.jar]", android_jar)

    with open(os.path.join(TC, "paths.txt"), "w", encoding="utf-8") as f:
        f.write("JAVAC=%s\n" % javac)
        f.write("AAPT2=%s\n" % aapt2)
        f.write("D8=%s\n" % d8)
        f.write("ZIPALIGN=%s\n" % zipalign)
        f.write("APKSIGNER=%s\n" % apksigner)
        f.write("ANDROID_JAR=%s\n" % android_jar)
        f.write("JDK_HOME=%s\n" % os.path.dirname(os.path.dirname(javac)))
    log("[DONE] toolchain ready")


if __name__ == "__main__":
    main()
