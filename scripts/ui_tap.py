#!/usr/bin/env python3
"""Tap an element in the running app by its accessibility label.

Usage: ui_tap.py <text|desc> <value>
Exits non-zero when the element is not on screen, so CI fails loudly.
"""
import re
import subprocess
import sys
import xml.etree.ElementTree as ET


def adb(*args: str) -> subprocess.CompletedProcess:
    return subprocess.run(["adb", *args], capture_output=True, text=True)


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    kind, value = sys.argv[1], sys.argv[2]

    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    dump = adb("shell", "cat", "/sdcard/ui.xml").stdout
    try:
        root = ET.fromstring(dump)
    except ET.ParseError as exc:
        print(f"could not parse UI dump: {exc}", file=sys.stderr)
        return 1

    for node in root.iter("node"):
        label = node.get("content-desc") if kind == "desc" else node.get("text")
        if label != value:
            continue
        match = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if not match:
            continue
        x = (int(match.group(1)) + int(match.group(3))) // 2
        y = (int(match.group(2)) + int(match.group(4))) // 2
        adb("shell", "input", "tap", str(x), str(y))
        print(f"tapped {kind}={value} at {x},{y}")
        return 0

    print(f"element not found: {kind}={value}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
