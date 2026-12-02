# -*- coding: utf-8 -*-
import glob
import io
import os
import shutil
import subprocess
import sys
import zipfile

ROOT = os.path.dirname(os.path.abspath(__file__))
TC = os.path.join(ROOT, "toolchain")
APP = os.path.join(ROOT, "app")
BUILD = os.path.join(ROOT, "build")


def log(*a):
    print(*a, flush=True)


def read_paths():
    d = {}
    with open(os.path.join(TC, "paths.txt"), encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if "=" in line:
                k, v = line.split("=", 1)
                d[k] = v
    return d


def run(cmd, env=None, cwd=None, allow_fail=False):
    shown = " ".join(cmd) if isinstance(cmd, (list, tuple)) else str(cmd)
    log(">> " + (shown if len(shown) < 500 else shown[:500] + " ..."))
    p = subprocess.run(cmd, env=env, cwd=cwd,
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    out = (p.stdout or b"").decode("utf-8", "replace").strip()
    if out:
        log(out[:3000])
    if p.returncode != 0 and not allow_fail:
        raise SystemExit("命令失败 (%d): %s" % (p.returncode, shown))
    return p.returncode, out


def main():
    P = read_paths()
    javac = P["JAVAC"]
    aapt2 = P["AAPT2"]
    d8 = P["D8"]
    zipalign = P["ZIPALIGN"]
    ajar = P["ANDROID_JAR"]
    jdk_bin = os.path.dirname(javac)
    bt_dir = os.path.dirname(d8)
    keytool = os.path.join(jdk_bin, "keytool.exe")

    env = dict(os.environ)
    env["JAVA_HOME"] = P["JDK_HOME"]
    env["PATH"] = jdk_bin + os.pathsep + env.get("PATH", "")

    log("[1/7] 清理 build/")
    if os.path.isdir(BUILD):
        shutil.rmtree(BUILD, ignore_errors=True)
    os.makedirs(BUILD)

    log("[2/7] aapt2 compile 资源")
    res_zip = os.path.join(BUILD, "res.zip")
    run([aapt2, "compile", "--dir", os.path.join(APP, "res"), "-o", res_zip])

    log("[3/7] aapt2 link 生成基础 APK")
    base_apk = os.path.join(BUILD, "base.apk")
    gen = os.path.join(BUILD, "gen")
    os.makedirs(gen, exist_ok=True)
    run([aapt2, "link",
         "-o", base_apk,
         "-I", ajar,
         "--manifest", os.path.join(APP, "AndroidManifest.xml"),
         "-R", res_zip,
         "--java", gen,
         "--min-sdk-version", "26",
         "--target-sdk-version", "34",
         "--version-code", "15",
         "--version-name", "2.5",
         "--auto-add-overlay"])

    log("[4/7] javac 编译 Java")
    srcs = []
    for root, _d, files in os.walk(os.path.join(APP, "src")):
        for f in files:
            if f.endswith(".java"):
                srcs.append(os.path.join(root, f))
    for root, _d, files in os.walk(gen):
        for f in files:
            if f.endswith(".java"):
                srcs.append(os.path.join(root, f))
    log("    源文件 %d 个" % len(srcs))
    classes = os.path.join(BUILD, "classes")
    os.makedirs(classes, exist_ok=True)
    run([javac, "-J-Duser.language=en", "-source", "11", "-target", "11", "-encoding", "UTF-8",
         "-proc:none", "-nowarn", "-Xlint:-options",
         "-classpath", ajar, "-d", classes] + srcs)

    log("[5/7] d8 转 dex")
    dexdir = os.path.join(BUILD, "dex")
    os.makedirs(dexdir, exist_ok=True)
    class_files = sorted(glob.glob(os.path.join(classes, "**", "*.class"), recursive=True))
    log("    class 文件 %d 个" % len(class_files))
    # 打成 jar 再交给 d8：Windows 命令行有 8191 字符上限，直接列 class 会超
    jar = os.path.join(BUILD, "app.jar")
    with zipfile.ZipFile(jar, "w", zipfile.ZIP_DEFLATED) as z:
        for f in class_files:
            z.write(f, os.path.relpath(f, classes))
    run(["cmd", "/c", "d8.bat", "--release", "--min-api", "26", "--lib", ajar,
         "--output", dexdir, jar], env=env, cwd=bt_dir)
    dex = os.path.join(dexdir, "classes.dex")
    if not os.path.exists(dex):
        raise SystemExit("classes.dex 未生成")
    log("    classes.dex %d 字节" % os.path.getsize(dex))

    log("[6/7] 打包 + 对齐 + 签名")
    unsigned = os.path.join(BUILD, "unsigned.apk")
    shutil.copyfile(base_apk, unsigned)
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as z:
        z.write(dex, "classes.dex")

    aligned = os.path.join(BUILD, "aligned.apk")
    run([zipalign, "-f", "4", unsigned, aligned])

    root_dir = os.path.dirname(os.path.abspath(__file__))
    props = os.path.join(root_dir, "keystore.properties")
    if os.path.exists(props):
        cfg = {}
        for line in io.open(props, encoding="utf-8"):
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                cfg[k.strip()] = v.strip()
        ks = os.path.join(root_dir, cfg.get("storeFile", "release.keystore"))
        store_pass = cfg.get("storePassword", "")
        key_pass = cfg.get("keyPassword", store_pass)
        alias = cfg.get("keyAlias", "notifbridge")
        log("    使用自有签名：" + os.path.basename(ks))
    else:
        ks = os.path.join(BUILD, "debug.keystore")
        store_pass = "android"
        key_pass = "android"
        alias = "androiddebugkey"
        if not os.path.exists(ks):
            run([keytool, "-genkeypair", "-keystore", ks,
                 "-storepass", "android", "-keypass", "android",
                 "-alias", "androiddebugkey", "-keyalg", "RSA", "-keysize", "2048",
                 "-validity", "10000", "-dname", "CN=Android Debug,O=Android,C=US"])
        log("    警告：没有 keystore.properties，仍用 debug 证书")

    signed = os.path.join(BUILD, "signed.apk")
    run(["cmd", "/c", "apksigner.bat", "sign",
         "--ks", ks, "--ks-pass", "pass:" + store_pass, "--key-pass", "pass:" + key_pass,
         "--ks-key-alias", alias,
         "--out", signed, aligned], env=env, cwd=bt_dir)

    log("[7/7] 校验")
    run(["cmd", "/c", "apksigner.bat", "verify", "--verbose", signed], env=env, cwd=bt_dir)
    run([aapt2, "dump", "badging", signed], allow_fail=True)

    dist = os.path.join(ROOT, "dist")
    os.makedirs(dist, exist_ok=True)
    final = os.path.join(dist, "NotifBridge-2.5.apk")
    shutil.copyfile(signed, final)
    log("")
    log("=== 构建成功 ===")
    log("APK: %s  (%.1f KB)" % (final, os.path.getsize(final) / 1024.0))


if __name__ == "__main__":
    main()
