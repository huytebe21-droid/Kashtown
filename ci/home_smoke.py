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
    result = subprocess.run(list(map(str, args)), stdout=subprocess.PIPE, **kwargs)
    if result.returncode:
        print("Failed command:", args[:6], result.stdout.decode(errors="replace")[-1600:], flush=True)
        result.check_returncode()
    return result.stdout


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
    print(run("adb", "install", "--no-incremental", "-r", apk).decode(), flush=True)


def home(explicit=False):
    args = ("-n", HOME) if explicit else ()
    output = shell("am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME", *args)
    print(output, flush=True)
    assert "Error" not in output and "Exception" not in output


def home_component(*args):
    return shell("cmd", "package", "resolve-activity", "--brief", "-a", "android.intent.action.MAIN",
                 "-c", "android.intent.category.HOME", *args).splitlines()[-1]


def select_home():
    # Launch once before asking RoleManager to select a just-installed package.
    home(explicit=True)
    assert home_component("-p", PACKAGE) == HOME
    action = shell("cmd", "package", "set-home-activity", "--user", "0", PACKAGE)
    current = home_component()
    if current == HOME:
        return True
    # This test models a TV whose effective HOME is already GLASS. Some Google TV
    # images give their built-in launcher a higher priority even after a successful role change.
    # Only the disposable SDK emulator's stock package is eligible for fixture setup.
    if current.split("/")[0] == "com.google.android.tvlauncher" and shell("getprop", "ro.kernel.qemu") == "1":
        shell("pm", "disable-user", "--user", "0", "com.google.android.tvlauncher")
        shell("cmd", "package", "set-home-activity", "--user", "0", PACKAGE)
        if wait_for(lambda: home_component() == HOME):
            print("System default HOME verified on the configured TV emulator", flush=True)
            return True
    print("System picker retained", current, action, flush=True)
    return False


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
    # Follow the focused element one remote press at a time. A television can
    # enter D-pad mode on the first press after a document picker or a pointer.
    for attempt in range(9):
        nodes = ui()
        tags = [(n.get("text") or n.get("content-desc") or "") for n in nodes.iter("node")
                if n.get("focused") == "true"]
        focused = tags[0] if tags else ""
        if focused == "Быстрый запуск":
            key(23)
            find(**{"class": "android.widget.EditText"})
            return
        if focused in ("Избранное", "Все приложения"):
            key(22)
        elif focused in ("VPN", "Фон", "Настройки"):
            key(20)
        else:
            key(19)
    raise AssertionError("Quick launch not reachable with the D-pad")


def main():
    keystore = TEMP / "fixtures.p12"
    run("keytool", "-genkeypair", "-keystore", keystore, "-storepass", "android", "-keypass", "android",
        "-alias", "fixture", "-keyalg", "RSA", "-dname", "CN=Emulator fixture", "-validity", "10")
    fixture("com.happproxy", "Happ", keystore)
    fixture("top.rootu.lampa", "Lampa", keystore)
    shell("settings", "put", "global", "device_provisioned", 1)
    shell("settings", "put", "secure", "user_setup_complete", 1)
    shell("wm", "dismiss-keyguard")
    print("Emulator:", shell("getprop", "ro.build.characteristics"), shell("wm", "size"), flush=True)
    previous = TEMP / "beta1.apk"
    apk = Path("GLASS-TV-2-beta2.apk")
    variant = "alpine_preview.jpg"
    default_before = False
    if previous.is_file():
        assert hashlib.sha256(previous.read_bytes()).hexdigest() == "e7d56de68558154a440dd29841dce04c03169c019c1131bdcf15411286ecabde"
        print(run("adb", "install", "--no-incremental", previous).decode(), flush=True)
        default_before = select_home()
        tap(**{"content-desc": "Фон"})
        tap(text="Green Horizon — UHD")
        variant = "green_photo_preview.jpg"
        check_wallpaper(variant)
        print("Upgrading the installed Alpine APK in place", flush=True)
    print(run("adb", "install", "--no-incremental", "-r", apk).decode(), flush=True)
    if default_before:
        assert home_component() == HOME, home_component()
        system_home = True
    else:
        system_home = select_home()
    print("System HOME before/after APK update:", default_before, system_home, flush=True)
    assert "versionCode=11" in shell("dumpsys", "package", PACKAGE)

    shell("am", "force-stop", PACKAGE)
    home(explicit=not system_home)
    check_wallpaper(variant)
    find(**{"content-desc": "Lampa"})
    open_picker()
    tap(**{"class": "android.widget.EditText"})
    shell("input", "text", "lampa")
    key(66)  # IME search hands focus back to the filtered result list.
    find(text="Найдено: 1")
    tap(text="Lampa")
    wait_for(lambda: any("top.rootu.lampa/" in line for line in shell("dumpsys", "activity", "activities").splitlines()
                         if "ResumedActivity" in line or "topResumedActivity" in line))
    if system_home:
        key(3)
    else:
        home(explicit=True)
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
    home(explicit=not system_home)
    check_wallpaper(variant)
    open_picker()
    find(text="Недавно открытые")
    find(text="Lampa")
    key(4)
    # A lower logical UI size on a higher-resolution display exercises the separate
    # wallpaper surface used by the Xiaomi as well as the ordinary ImageView path above.
    assert shell("getprop", "ro.kernel.qemu") == "1"
    shell("wm", "size", "1280x720")
    try:
        shell("am", "force-stop", PACKAGE)
        home(explicit=not system_home)
        check_wallpaper(variant)
        def uhd_surface():
            return any("SurfaceView" in line and PACKAGE in line for line in
                       shell("dumpsys", "SurfaceFlinger", "--list").splitlines())
        wait_for(uhd_surface)
        key(223)
        time.sleep(1)
        key(224)
        shell("wm", "dismiss-keyguard")
        check_wallpaper(variant)
        print("Separate wallpaper surface and wake verified at 1280x720 on a 1920x1080 display", flush=True)
    finally:
        shell("wm", "size", "reset")
    assert home_component("-p", PACKAGE) == HOME
    if system_home:
        assert home_component() == HOME
    crash = shell("logcat", "-b", "crash", "-d")
    assert "Process: " + PACKAGE + "," not in crash, crash
    print("PASS: chosen wallpaper, D-pad, live search, launch, recents, wake and process recreation", flush=True)


if __name__ == "__main__":
    try:
        main()
    except Exception:
        print("Actual activity:", "\n".join(x for x in shell("dumpsys", "activity", "activities").splitlines()
              if "ResumedActivity" in x or "topResumedActivity" in x), flush=True)
        try:
            print("Visible UI:", [(n.get("text"), n.get("content-desc"), n.get("focused"), n.get("bounds"))
                  for n in ui().iter("node") if n.get("text") or n.get("content-desc")], flush=True)
        except Exception:
            pass
        print("Crash buffer:", shell("logcat", "-b", "crash", "-d")[-4000:], flush=True)
        raise
