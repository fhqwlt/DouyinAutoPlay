# DouyinAutoPlay — No-Root Douyin Auto-Play & Burn-in Guard

**[Download APK](https://github.com/fhqwlt/DouyinAutoPlay/releases/latest)** · No root required

English | [简体中文](README.md)

Two things Douyin doesn't do for you: **advance to the next video automatically**, and **stop the bottom tab bar from burning into your OLED**.

No root, no Xposed. Just one accessibility service and one overlay layer.

Package: `DouyinAutoPlay.apk` (minSdk 26 / targetSdk 34, signed, ~29 KB)

---

## 1. What it does

### Auto-play (long-press the heart button)

Douyin does have an "Auto-play" toggle, but it's buried on the **second screen of the long-press menu**, and it is **session-scoped** — every cold start resets it to off. So you have to long-press, swipe down, and tap the switch again each time.

This app maps that whole sequence onto an invisible hot zone: a **40dp transparent square sitting exactly on the right-side heart (like) button**.

| What you do | What actually happens |
|---|---|
| Short tap | Forwarded to Douyin → normal like (heart turns red) |
| Long-press 0.6 s | One short vibration → **on release** it auto long-presses, swipes the menu down, **toggles** Auto-play (on → off, off → on), closes the menu |
| Swipe up starting from the hot zone | Normal next-video swipe, gesture is not swallowed |

**There is no visible icon at all.** While watching, you cannot see it. Only you know to press that spot.

One press after each cold start is enough for the whole session.

### Bottom burn-in guard

OLED panels retain ghost images of static content. Douyin's bottom tab bar (Home / Friends / + / Messages / Me) never moves and is the first thing to burn in.

The app lays a pure black overlay over the very bottom of the screen:

- Height defaults to **6% of screen height** (~192px on a 3200px panel, exactly one tab bar), adjustable from 3% to 25%.
- Opacity defaults to **80%** (the buttons underneath stay faintly visible); at **100% it is genuinely pure black**.
- **Not touchable** — everything underneath still works, it is just dimmed.
- **Automatically removed in landscape / fullscreen playback**, restored when you rotate back.

---

## 2. Why 100% opacity needs two overlay windows

Many ROMs (Flyme included) cap a single overlay window at roughly **90% opacity** — even with `0xFF000000`, white text underneath still leaks about 10% of its brightness.

The fix is **two independent overlay windows stacked**, turning the leak quadratic: `0.1 × 0.1 ≈ 1%`. Each layer's alpha is square-root compensated (55% per layer for an 80% setting), so dragging to 80% still looks like 80% instead of 96%.

Measured on a real device (max brightness scanned across the bottom 192px):

| Opacity | Max brightness (0–255) | Looks like |
|---|---|---|
| Off | 255 | Original |
| 80% | 43–47 | Icons faintly readable |
| 100% | **6** | Pure black |

---

## 3. Install & grant

1. Install `DouyinAutoPlay.apk` and open it.
2. Tap **"Open accessibility settings"** → enable **"No-Root Douyin Burn-in Guard · Service"**.
3. Tap **"Grant overlay permission"** → allow display over other apps.

Both rows turning green means you're done. Reboots don't require redoing anything.

### Why those two permissions

- **Accessibility service** — replays the gesture chain (long-press → swipe down → toggle → close menu) and reads which app is in the foreground. **No screenshots, no message reading, no network uploads.**
- **Overlay permission** — draws the invisible hot zone and the bottom mask.

### If the APK won't install

It is self-signed (RSA 2048, valid until 2056) and not on any store:

- **"Install blocked / unknown sources"** — allow your browser or file manager to install.
- **Play Protect "unrecognized app"** — tap "Install anyway"; it only means Google hasn't seen the package.
- **Xiaomi / Redmi / Huawei / Honor "Pure Mode"** — disable it first, otherwise sideloaded APKs are rejected outright.
- **"Package appears invalid" or signature conflict on update** — you have the same package name signed with a different key; uninstall first.

---

## 4. Usage and limits

- **Douyin foreground only.** Switching to WeChat or the launcher removes the hot zone and the mask.
- **Foreground is re-checked right before triggering** — if Douyin isn't in front, the press is ignored.
- **Landscape content pages** shift the right-side buttons up by about 9% of the screen height, so the hot zone (placed by portrait ratio) usually misses there — deliberately. A no-op is better than a wrong tap.
- The hot zone is 40dp wide, so in landscape it can at worst land on the like count, never open the comments panel.
- Adding the app to your battery whitelist is recommended (Flyme: Settings → Battery → App background management → allow background running).

### About "advance when the video ends"

The original idea was "go to the next video when playback finishes; 10 seconds for images, livestreams and ads". Real-device testing killed this approach: **Douyin videos loop, there is no "finished" event** (22 frames over ~38 s showed a ~3.7 s loop period in grayscale frame deltas). Inferring completion from screenshot diffs costs battery, misfires, and breaks on livestreams and ads.

So the app instead **drives Douyin's own auto-play**, which keeps the timing native and never mis-advances.

---

## 5. Verified on device

Device: MEIZU 20 Pro (`391QYFDK222MY`), Android 16 (API 36), Flyme 12.6.0.0A, 1440×3200
Douyin: 41.3.0 (versionCode 410301)

| Test | Result |
|---|---|
| Short tap on hot zone | Heart turns red, like registered, exact hit |
| Long-press 0.9 s | One vibration, toast "Auto-play enabled / disabled", menu closed, video stays put |
| Swipe up from hot zone | Advances normally, gesture not swallowed |
| Mask 6% / 80% | Tab bar dimmed, icons still faintly visible |
| Mask 6% / 100% | Entire strip pure black, max pixel brightness 6/255 |
| Mask height 25% | Covers the "Collection · …" row too |
| Non-Douyin foreground | Neither hot zone nor mask appears |

---

## 6. Traps that shaped the code

1. **Never trigger while the finger is still down.** Injecting the gesture right at the 600 ms mark got swallowed by the ongoing touch, and the follow-up menu swipe landed on the video stream → accidental page turn. Firing **150 ms after the finger lifts** fixed it.
2. **Never swipe blindly.** The menu is verified by its own labels ("Report", "Not interested") before scrolling; if it didn't open, the long-press is retried.
3. **`uiautomator dump` fails on the video page** (`could not get idle state`) — pause the video first.
5. **Flyme doesn't report the foreground package via `mCurrentFocus`** (it keeps returning `SplashActivity`); `dumpsys activity activities` / `ResumedActivity` is needed.
5. **`onAccessibilityEvent` is never dispatched on Flyme**, so foreground detection is polling (a 600 ms string comparison, no screenshots).
6. **Three hand-drawn Canvas arrow versions all failed** (overlap highlights, wrong geometry, looked like hooks) — which is why the final design is an invisible hot zone.
7. **`View.setAlpha()` never reaches true black**; alpha must go into the background color, plus two windows to bypass the ROM's 90% ceiling.

---

## 7. Build it yourself

Fully offline, no Gradle, no Maven:

```
DouyinAutoPlay\
  build.ps1            manual aapt2 → javac → d8 → zipalign → apksigner
  fetch-toolchain.ps1  downloads JDK17 + build-tools 34 + platform 34 (~300 MB)
  keystore.jks         your own signing key (not committed)
  AndroidManifest.xml
  src\com\zbright\douyinplay\
    AutoPlayService.java   accessibility service: foreground watch, gesture chain, mask scheduling
    OverlayBall.java       40dp invisible hot zone (tap / swipe / long-press)
    BottomMask.java        bottom double-layer black mask
    MainActivity.java      settings screen (built in code, no XML layout)
  res\...
```

```
pwsh -NoProfile -File .\fetch-toolchain.ps1
pwsh -NoProfile -File .\build.ps1
adb install -r DouyinAutoPlay.apk
```

Always sign updates with the same `keystore.jks`, otherwise Android refuses the update (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`).

---

## 8. Related tools

- [AutoBrightnessOffset](https://github.com/fhqwlt/AutoBrightnessOffset) — offset the system brightness curve, no root
- [AppVolume](https://github.com/fhqwlt/AppVolume) — per-app media volume memory, no root

---

## Support

If it saves you some annoyance, you can buy me a coffee — any amount, scan the code:

<p align="center">
  <img src="assets/reward/wechat.png" width="240" alt="WeChat reward QR">
</p>
