#!/usr/bin/env bash
# End-to-end capture test on a booted emulator.
set -x

PKG=${PKG:-com.zoxo7777.camerar.debug}
ACT=$PKG/com.zoxo7777.camerar.MainActivity
APK=${APK:-app/build/outputs/apk/debug/app-debug.apk}

wait_for() {  # wait_for <grep pattern> <timeout seconds>
    for _ in $(seq 1 "$2"); do
        if adb logcat -d -s CameraR:D | grep -q "$1"; then
            return 0
        fi
        sleep 1
    done
    echo "TIMEOUT waiting for: $1"
    return 1
}

wait_count() {  # wait_count <grep pattern> <count> <timeout seconds>
    for _ in $(seq 1 "$3"); do
        found=$(adb logcat -d -s CameraR:D | grep -c "$1" || true)
        if [ "${found:-0}" -ge "$2" ]; then
            return 0
        fi
        sleep 1
    done
    echo "TIMEOUT waiting for $2 x $1"
    return 1
}

shot() {  # shot <file name>
    adb shell screencap -p "/sdcard/$1.png"
    adb pull "/sdcard/$1.png" "$1.png"
}

adb install -r "$APK"
adb shell pm grant "$PKG" android.permission.CAMERA
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb logcat -c
adb shell am start -n "$ACT"

wait_for "ready for capture" 60
sleep 3
shot 01-photo-mode

# Single photo with AI enhance
python3 scripts/ui_tap.py desc Shutter
sleep 3
shot 02-processing
wait_for "savePhoto IMG_" 240
if adb logcat -d -s CameraR:E | grep -Eq "enhance failed|stack failed|stack OOM"; then
    echo "PROCESSING FAILED"
    exit 1
fi
sleep 3
shot 03-after-photo

# Viewer: last capture opens and can be dismissed
python3 scripts/ui_tap.py desc "Last capture"
sleep 4
shot 03a-viewer
python3 scripts/ui_tap.py desc Close
sleep 2

# 1:1 and 21:9 are real crops of the saved photo
python3 scripts/ui_tap.py desc "Aspect ratio"
sleep 2
shot 03b-aspect-menu
python3 scripts/ui_tap.py text "1:1"
sleep 6
python3 scripts/ui_tap.py desc Shutter
wait_count "savePhoto IMG_" 2 240
sleep 2
shot 03c-square

python3 scripts/ui_tap.py desc "Aspect ratio"
sleep 2
python3 scripts/ui_tap.py text "21:9"
sleep 6
python3 scripts/ui_tap.py desc Shutter
wait_count "savePhoto IMG_" 3 240
sleep 2
shot 03d-wide

adb logcat -d -s CameraR:D > aspect_log.txt || true
python3 - <<'PYCHECK'
import re
s = open('aspect_log.txt').read()
dims = [(int(a), int(b)) for a, b in re.findall(r'savePhoto IMG_.*?\((\d+)x(\d+)\)', s)]
print('photo dimensions:', dims)
if len(dims) < 3:
    raise SystemExit('missing photo dimensions')
if dims[1][0] != dims[1][1]:
    raise SystemExit('1:1 photo was not saved square: %s' % (dims[1],))
ratio = dims[2][0] / max(1, dims[2][1])
if abs(ratio - 21/9) > 0.06:
    raise SystemExit('21:9 photo had ratio %.2f' % ratio)
PYCHECK

python3 scripts/ui_tap.py desc "Aspect ratio"
sleep 2
python3 scripts/ui_tap.py text "3:4"
sleep 6

# Night mode: three stacked frames
python3 scripts/ui_tap.py text NIGHT
wait_for "bound mode=NIGHT" 40
sleep 2
python3 scripts/ui_tap.py desc Shutter
sleep 3
shot 04-night-processing
wait_count "savePhoto IMG_" 4 300
sleep 2
shot 05-after-night

# Select 1080p 60 in settings
python3 scripts/ui_tap.py desc Settings
sleep 2
python3 scripts/ui_tap.py text "1080p 60"
sleep 2
adb shell input keyevent 4
sleep 2
shot 05b-video-settings

# Video record
python3 scripts/ui_tap.py text VIDEO
wait_for "bound mode=VIDEO" 40
sleep 2
python3 scripts/ui_tap.py desc Shutter
sleep 6
shot 06-recording
python3 scripts/ui_tap.py desc "Stop recording"
wait_for "savePhoto VID_" 60
sleep 2
shot 07-after-video
adb logcat -d -s CameraR:D | grep -E "fps=|fellBack" || true

echo "=== files ==="
adb shell ls -l /sdcard/DCIM/CameraR || true
adb shell content query --uri content://media/external/images/media \
    --projection _display_name,_size,width,height || true
adb shell content query --uri content://media/external/video/media \
    --projection _display_name,duration,width,height || true
adb pull /sdcard/DCIM/CameraR ./captured || true

echo "=== app log ==="
adb logcat -d -t 5000 -s CameraR:D CameraR:E CameraX:W Camera2:E AndroidRuntime:E > logcat.txt || true
cat logcat.txt
adb shell pidof "$PKG" || true
