# Camera R

A native Android camera built for the **Redmi Note 10S** (and any Android 8+ phone), with an iOS-style interface and real, on-device computational photography.

<p align="center"><img src="docs/screenshot.png" width="300" alt="Camera R running on a Pixel 6 emulator"></p>

**Download the APK:** [github.com/zoxo7777/AI-Camera-R/releases/latest](https://github.com/zoxo7777/AI-Camera-R/releases/latest) → `CameraR.apk`

> GitHub Actions builds every push to `main` and replaces the APK in the `latest` release.

---

## What it does

### Photos
- **64MP mode** — asks the camera for the largest JPEG stream the sensor exposes instead of a 12MP upscale. On the Note 10S that is the 64MP HM2 mode when MIUI exposes it to third-party apps; the app always reports the resolution it actually saved, so you can see if the phone handed back less.
- **AI Enhance** — a real pixel pipeline, 100% offline:
  - auto white balance measured from near-grey pixels, so skin and whites stay neutral and a colourful scene cannot tint them
  - filmic tone curve with a soft highlight shoulder
  - vibrance weighted toward muted colors
  - luminance unsharp mask for detail without color fringing
- **Night mode** — captures **3 frames**, estimates handheld movement with a coarse-to-fine luma search, then merges them with a per-pixel **median** so noise drops and moving objects do not ghost. Frames that moved too far to align are dropped instead of blended, then a low-contrast, shadow-lifted tone map is applied.
- 4:3 / 16:9, tap to focus, drag exposure, pinch zoom, timer, grid, selfie mirror preview, flash off/auto/on.

### Video
- **1080p 30 · 1080p 60 · 4K 30 · 4K 60** selectable chips.
- **1080p 60 is enabled whenever the phone's H.264 encoder supports it**, even when MIUI's camera HAL under-reports the stream as 30 fps — which is exactly what happens on the Note 10S, whose stock camera records 1080p60. If the HAL then refuses the request, the app records at 30 and says so; it never calls 30 fps "60".
- 4K 60 stays strict: it needs a dedicated 4K60 stream, and the Note 10S does not have one.
- Pause / resume, torch while recording, stabilization toggle, optional audio.
- Saves to `DCIM/CameraR`, playable everywhere.

### Interface
- Full-bleed preview, glass controls, yellow accents, iOS-style mode carousel (`NIGHT · VIDEO · PHOTO · 64MP`).
- Top: flash, timer, grid, settings. Bottom: zoom pills, shutter, last-shot thumbnail, flip.
- Settings sheet exposes every option and reports what this specific phone can actually do.

---

## Honest hardware notes

| Claim | Reality |
|---|---|
| 64MP stills | Yes, via the sensor's full-resolution JPEG stream. Enhance runs at full resolution when the heap allows; if a 64MP bitmap would not fit in memory the app saves the untouched 64MP capture and says so, rather than downscaling or dropping the shot. |
| 1080p 60 | Supported on the Note 10S, as in the stock camera app. Enabled from the encoder's capabilities even if the HAL reports a 30 fps stream; a refused request falls back to 30 fps with an on-screen notice. |
| 4K 60 | The Note 10S (Helio G95) does **not** support 4K 60 recording. The chip is disabled and labelled "Not supported". |
| "AI" | Local computational photography — no cloud, no account, no network permission. |
| Night mode | Real 3-frame merge, not a brightness filter. Hold still for about a second. |

The app reads the device's own camera and codec capabilities at launch, so the same APK adapts on other phones.

---

## Install

1. Open the [latest release](https://github.com/zoxo7777/AI-Camera-R/releases/latest).
2. Download `CameraR.apk`.
3. Open it and allow install from unknown sources when Android asks.
4. Grant Camera and Microphone (microphone is only used when recording with sound).

Requires Android 8.0 (API 26) or newer. Tested target: Redmi Note 10S, MIUI 14 / Android 13.

## Build

The repo ships without a Gradle wrapper; CI downloads Gradle 8.9.

```bash
# with Android SDK 35 and JDK 17 installed
gradle :app:assembleRelease
```

APK: `app/build/outputs/apk/release/app-release.apk`

Every push to `main` builds and publishes automatically via `.github/workflows/build.yml`.

## Project layout

```
app/src/main/java/com/zoxo7777/camerar/
  camera/CameraController.kt   CameraX bindings, capture, video, focus, zoom
  camera/Capabilities.kt       sensor + encoder capability probing
  photo/PhotoProcessor.kt      white balance, tone curve, night stacking
  media/MediaSaver.kt          MediaStore (DCIM/CameraR), thumbnails
  ui/CameraScreen.kt           camera UI and capture flow
  ui/Components.kt             glass controls, shutter, overlays
  ui/Sheets.kt                 settings and full-screen viewer
```

## Privacy

No analytics. No network code. No cloud. Photos and videos are written only to your gallery.

## License

MIT — see [LICENSE](LICENSE).
