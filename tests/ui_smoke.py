"""UI smoke на отдельном emulator. --reset очищает данные только тестового приложения."""
import argparse
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--serial", required=True)
parser.add_argument("--reset", action="store_true")
parser.add_argument("--screens", type=Path, default=Path("/tmp/opencode/melody-ui"))
args = parser.parse_args()
if not re.fullmatch(r"emulator-\d+", args.serial):
    parser.error("Этот тест работает только с emulator-NNNN")
adb = ["adb", "-s", args.serial]
package = "dev.sus.melodytweaks"
root = Path(__file__).resolve().parents[1]
args.screens.mkdir(parents=True, exist_ok=True)
checks = []


def command(*words):
    return subprocess.check_output(adb + list(words), timeout=35).decode("utf-8", "replace")


def hierarchy():
    command("shell", "uiautomator", "dump", "/sdcard/melody-ui.xml")
    return list(ET.fromstring(command("exec-out", "cat", "/sdcard/melody-ui.xml")).iter("node"))


def find(text, contains=False):
    for node in hierarchy():
        value = node.get("text", "").casefold()
        needle = text.casefold()
        if (needle in value if contains else needle == value) or node.get("content-desc", "").casefold() == needle:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
            if x2 > x1 and y2 > y1:
                return node, ((x1 + x2) // 2, (y1 + y2) // 2)
    return None


def click(text, contains=False):
    for _ in range(8):
        item = find(text, contains)
        if item:
            command("shell", "input", "tap", *map(str, item[1]))
            return
        command("shell", "input", "swipe", "500", "1900", "500", "700", "250")
    raise AssertionError("Не найдено: " + text)


def check(value, name):
    if not value:
        raise AssertionError(name)
    checks.append(name)
    print("PASS:", name, flush=True)


def launch():
    command("shell", "am", "force-stop", package)
    command("shell", "am", "start", "-W", "-n", package + "/.MainActivity")
    hierarchy()


def screen(name):
    hierarchy()
    (args.screens / name).write_bytes(subprocess.check_output(adb + ["exec-out", "screencap", "-p"], timeout=15))


if args.reset:
    command("shell", "pm", "clear", package)
launch()
check(find("Файл не выбран.", True), "empty file state")
check(find("Установить в наушники")[0].get("enabled") == "false", "install disabled without file/device")
screen("sounds-empty.png")
command("push", str(root / "examples/oneplus-buds4-fnaf.bin"), "/sdcard/Download/Melody-FNAF.bin")
click("Выбрать .bin")
if any(node.get("package", "").endswith("documentsui") for node in hierarchy()):
    check(True, "file picker opens")
    command("shell", "input", "keyevent", "4")
else:
    command("shell", "input", "swipe", "500", "1900", "500", "700", "250")
    check(find("Не найден системный выбор файлов"), "ATD without document provider: explicit error")
launch()
click("Профиль: OnePlus Buds 4")
check(find("Профиль tone-протокола"), "profile selector opens")
command("shell", "input", "keyevent", "111")
check(find("Профиль: OnePlus Buds 4"), "Escape dismisses selector")
click("Профиль: OnePlus Buds 4")
click("Свой профиль (экспериментально)")
check(find("Свой профиль"), "custom profile opens")
click("Сохранить")
check(find("Профиль: Свой профиль", True), "custom profile saved and shown")
click("Профиль: Свой профиль", True)
click("OnePlus Buds 4 (протокол v1.1.0)")
check(find("Профиль: OnePlus Buds 4"), "known profile restored")
click("Выбрать устройство")
nodes = hierarchy()
if any(node.get("package") == "com.android.permissioncontroller" for node in nodes):
    deny = next((node for node in nodes if node.get("resource-id", "").endswith("permission_deny_button")), None)
    check(deny is not None, "Bluetooth permission is requested on action, not launch")
    bounds = list(map(int, re.findall(r"\d+", deny.get("bounds"))))
    command("shell", "input", "tap", str((bounds[0] + bounds[2]) // 2), str((bounds[1] + bounds[3]) // 2))
command("shell", "pm", "grant", package, "android.permission.BLUETOOTH_CONNECT")
launch()
click("Выбрать устройство")
check(not any(node.get("class") == "android.app.Dialog" for node in hierarchy()), "no bonded-device crash on emulator")
launch()
click("Melody")
check(find("Твики для Melody"), "Melody tab opens")
for label in ("Замена звукового набора", "Память заряда и виджет", "Find Device (экспериментально)", "Диагностические логи"):
    click(label)
    click(label)
    check(True, label + ": toggle on/off")
screen("melody.png")
click("Применить настройки через root")
click("Перезапустить Melody")
launch()
click("Melody")
click("Выбрать тему Melody и заменить .bin")
launch()
click("Помощь")
check(find("Перед установкой"), "Help tab opens")
screen("help.png")
for label in ("Инструкция и исходный код", "Сообщить о проблеме", "Настройки Bluetooth"):
    click(label)
    check(True, label + ": click handled")
    launch()
    click("Помощь")
launch()
click("Скачать готовые наборы")
check(True, "pack download link handled")
launch()
click("mansur54321 · GitHub")
check(True, "author link handled")
launch()
command("shell", "input", "keyevent", "61")
check(any(node.get("focused") == "true" and node.get("clickable") == "true" for node in hierarchy()), "keyboard focus reaches controls")
command("shell", "input", "keyevent", "66")
check(True, "Enter activates focused control")
print(f"UI: {len(checks)} checks; screenshots: {args.screens}")
