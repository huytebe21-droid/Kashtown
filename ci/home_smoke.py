"""Exercise the release APK through Android's HOME resolver and the real UI on a disposable emulator."""
import hashlib
import io
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

from PIL import Image

TEMP = Path(os.environ["RUNNER_TEMP"])
SDK = Path(os.environ["ANDROID_HOME"])
BUILD = SDK / "build-tools/35.0.0"
PACKAGE = "local.glasstv.v2"
HOME = PACKAGE + "/.MainActivity"


def run(*args, **kwargs):
    return subprocess.check_output(list(map(str, args)), **kwargs)


def shell(*args):
    return run("adb", "shell", *args).decode(errors="replace").strip()


def key(*codes):
    shell("input", "keyevent", *codes)


def wait_for(test, seconds=12):
    end = time.monotonic() + seconds
    while True:
        value = test()
        if value:
            return value
        if time.monotonic() >= end:
            raise AssertionError("Timed out waiting for " + getattr(test, "__name__", "condition"))
        time.sleep(.15)


def ui():
    shell("uiautomator", "dump", "/sdcard/window.xml")
    return ET.fromstring(run("adb", "exec-out", "cat", "/sdcard/window.xml"))


def find(**attrs):
    def search():
        return next((n.attrib for n in ui().iter("node") if all(n.get(k) == v for k, v in attrs.items())), None)
    return wait_for(search)


def tap(**attrs):
    node = find(**attrs)
    x, y, r, b = map(int, re.findall(r"\d+", node["bounds"]))
    shell("input", "tap", (x + r) // 2, (y + b) // 2)


def fixture(pkg, label, keystore):
    root = TEMP / pkg
    root.mkdir(exist_ok=True)
    manifest = root / "AndroidManifest.xml"
    manifest.write_text(f'''<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{pkg}">
      <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="34"/>
      <application android:hasCode="false" android:label="{label}">
        <activity android:name="android.app.Activity" android:exported="true">
          <intent-filter><action android:name="android.intent.action.MAIN"/>
          <category android:name="android.intent.category.LEANBACK_LAUNCHER"/></intent-filter>
        </activity>
      </application></manifest>''')
    apk = root / "fixture.apk"
    run(BUILD / "aapt", "package", "-f", "-M", manifest, "-I", SDK / "platforms/android-35/android.jar", "-F", apk)
    run(BUILD / "apksigner", "sign", "--ks", keystore, "--ks-pass", "pass:android", apk)
    run("adb", "install", "-r", apk)


def home():
    output = shell("am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
    print(output, flush=True)
    assert "Error:" not in output


def home_component():
    return shell("cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN",
                 "-c", "android.intent.category.HOME").splitlines()[-1]


def check_wallpaper(reference):
    # These probes are between the tab strip and the favorites. Compare with the same packaged photo.
    ref = Image.open(Path("app/src/main/res/drawable-nodpi") / reference).convert("RGB")
    points = [(x / 100, y / 100) for x in (9, 17, 29, 43, 53, 64, 78, 90) for y in (35, 42, 48, 55)]
    started = time.monotonic()

    def matches():
        frame = Image.open(io.BytesIO(run("adb", "exec-out", "screencap", "-p"))).convert("RGB")
        if frame.width < frame.height:
            return False
        delta = []
        for x, y in points:
            a = frame.getpixel((int(x * frame.width), int(y * frame.height)))
            b = ref.getpixel((int(x * ref.width), int(y * ref.height)))
            delta.extend(abs(i-j) for i, j in zip(a, b))
        return sum(delta) / len(delta) < 23
    wait_for(matches, 6)
    print(f"{reference} matched on screen after capture delay {time.monotonic()-started:.2f}s", flush=True)


def open_picker():
    key(4)  # HOME handles Back by selecting the remembered favorite.
    key(19, 22, 22)
    find(text="Быстрый запуск", focused="true")
    key(23)
    find(text="Быстрый запуск", **{"class": "android.widget.TextView"})


def main():
    keystore = TEMP / "fixtures.p12"
    run("keytool", "-genkeypair", "-keystore", keystore, "-storepass", "android", "-keypass", "android",
        "-alias", "fixture", "-keyalg", "RSA", "-dname", "CN=Emulator fixture", "-validity", "10")
    fixture("com.happproxy", "Happ", keystore)
    fixture("top.rootu.lampa", "Lampa", keystore)
    previous = TEMP / "beta1.apk"
    apk = Path("GLASS-TV-2-beta2.apk")
    variant = "alpine_preview.jpg"
    if previous.is_file():
        assert hashlib.sha256(previous.read_bytes()).hexdigest() == "e7d56de68558154a440dd29841dce04c03169c019c1131bdcf15411286ecabde"
        run("adb", "install", previous)
        shell("cmd", "package", "set-home-activity", "--user", "0", HOME)
        home()
        tap(**{"content-desc": "Фон"})
        tap(text="Green Horizon — UHD")
        variant = "green_photo_preview.jpg"
        check_wallpaper(variant)
        key(3)
        print("Upgrading the installed Alpine APK in place", flush=True)
    run("adb", "install", "-r", apk)
    if not previous.is_file():
        shell("cmd", "package", "set-home-activity", "--user", "0", HOME)
    assert home_component() == HOME, home_component()
    assert "versionCode=11" in shell("dumpsys", "package", PACKAGE)

    shell("am", "force-stop", PACKAGE)
    home()
    check_wallpaper(variant)
    find(**{"content-desc": "Lampa"})
    open_picker()
    tap(**{"class": "android.widget.EditText"})
    shell("input", "text", "lampa")
    find(text="Найдено: 1")
    tap(text="Lampa")
    wait_for(lambda: any("top.rootu.lampa/" in line for line in shell("dumpsys", "activity", "activities").splitlines()
                         if "ResumedActivity" in line or "topResumedActivity" in line))
    key(3)
    check_wallpaper(variant)
    open_picker()
    find(text="Недавно открытые")
    find(text="Lampa")
    key(4)
    key(223)
    time.sleep(1)
    key(224)
    shell("wm", "dismiss-keyguard")
    check_wallpaper(variant)
    shell("am", "force-stop", PACKAGE)
    home()
    check_wallpaper(variant)
    open_picker()
    find(text="Недавно открытые")
    find(text="Lampa")
    assert home_component() == HOME
    crash = shell("logcat", "-b", "crash", "-d")
    assert "Process: " + PACKAGE + "," not in crash, crash
    print("PASS: HOME, chosen wallpaper, D-pad, live search, launch, recents, wake and process recreation", flush=True)


if __name__ == "__main__":
    main()
