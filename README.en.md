# DouyinAutoPlay — No-Root Douyin Auto-Play & Burn-in Guard

**[Download APK](https://github.com/fhqwlt/DouyinAutoPlay/releases/latest)** · No root required

English | [简体中文](README.md)

Two things Douyin doesn't do for you: **keep the feed moving on its own**, and **stop the bottom tab bar from burning into your OLED**.

No root, no Xposed. One accessibility service and a handful of overlay windows.

Package: `DouyinAutoPlay-v1.40.apk` (minSdk 26 / targetSdk 34, signed, ~275 KB)

Since v1.40 there is a Settings entry at the bottom left: light/dark theme, an About section with the author and GitHub page, and an optional donation QR code (saved to the gallery byte-for-byte).

Version history: [CHANGELOG.md](CHANGELOG.md).

---

## 1. What it does

### Auto-play (long-press the right-side button column)

Douyin does have an "Auto-play" toggle, but it is buried on the **second screen of the long-press menu** and it is **session-scoped** — every cold start resets it to off. So you have to long-press, swipe down and tap the switch before each session.

This app maps that whole sequence onto one invisible hot zone: a **transparent vertical band on the right-side button column** (52dp wide, from 36% to 57.5% of screen height), covering the heart / comment count / bookmark / share column. The band's position is fixed — it never follows the content.

| What you do | What actually happens |
|---|---|
| Long-press 0.6 s | Short vibration + toast "Switching auto-play…"; **on release** it auto long-presses the video, swipes the menu down, toggles Auto-play, closes the menu |
| Short tap anywhere on the band | Forwarded via accessibility node click to whatever button was under your finger (like / bookmark / share work as usual) |
| Swipe up or down starting from the band | Normal scrolling, the gesture is not swallowed |

**Long-press is a real toggle**: off → on, on → off. The entry toast appears immediately and every exit path reports its result (enabled / disabled / this menu has no such item / menu could not be opened), so you never get "it buzzed and nothing happened".

The band is deliberately a strip instead of a small square glued to the heart: the right column shifts up and down by 100–200px between videos, and a square cannot keep up — the long-press would land on the video instead of the button. A strip is positioned once and then never re-laid-out, so a press always hits.

### Bottom burn-in guard

OLED panels retain ghost images of static content. Douyin's bottom tab bar (Home / Friends / + / Messages / Me) never moves and is the first thing to burn in.

The app lays a black overlay over the very bottom of the screen:

- Height defaults to **6% of screen height** (~192px on a 3200px panel, exactly one tab bar), adjustable from 3% to 25% for different devices.
- Opacity defaults to **80%** (the buttons underneath stay faintly visible); at **100% it is genuinely pure black**.
- **Doesn't swallow touches** — the tab bar still works while masked (see section 3).
- **Automatically removed in landscape / fullscreen playback**, restored when you rotate back.
- Only mounted while Douyin is in the foreground.

### The mask toggle is hidden on the comment button

Long-press the **comment button** position (52dp zone) to toggle the bottom mask; a short tap still opens the comments. It doesn't clash with the like-area long-press: the band stops at 57.5% of screen height and the comment zone sits below it.

---

## 2. Why 100% opacity needs three overlay windows

Many ROMs (Flyme included) cap a single overlay window at roughly 90% opacity, and are even stricter with non-touchable windows (Flyme logs `setting alpha to 0.80`). With `0xFF000000` as the background, white text underneath still leaks 10–20% of its brightness.

The fix is **three independent overlay windows stacked**, making the leak cubic: at the default 80% the residual is about `0.8³ ≈ 0.5%`, and at 100% it is effectively black. Each layer uses the opacity you set directly, with no square-root compensation, so 80% looks like 80%.

Verified per-pixel on a real device by scanning the max brightness across the bottom 192px: at 100% it is indistinguishable from the panel being off.

---

## 3. How the mask stays black yet remains clickable

This is the trickiest part of the app.

The mask is an overlay window **owned by another app** (this one). Since Android 12, touches that pass through a window you don't own are marked as occluded and dropped before Douyin sees them. What we tried and measured:

- Lowering window alpha from 0.8 to 0.75, then 0.5, then splitting into 4 layers — tab bar still dead
- Adding `FLAG_SLIPPERY` — still dead
- Temporarily disabling this app's accessibility service — tab bar **immediately** worked

Conclusion: it is not about alpha, it is the touch-occlusion rule, and it cannot be bypassed.

Final design:

1. **The mask window stays non-touchable** and only paints black.
2. A **fully transparent but touchable relay window** (`MaskRelay`) is mounted at exactly the same geometry.
3. It catches the tap and injects a gesture at the **exact original coordinates** (an accessibility node click would hit the centre of the whole tab-bar container — that is the "+" button, which is why "Me" used to open the camera). Swipes are turned into equivalent injected gestures.

Touch pass-through (let-through): the moment a finger lands on the mask band, the three black layers drop their **window alpha to 0** (colour alone is not enough — the occlusion rule reads window alpha) and the relay flips to `FLAG_NOT_TOUCHABLE`, so for the next 3 seconds every tap and swipe goes straight to Douyin with zero proxy latency. Let-through never changes window geometry; only flags change, because a geometry change leaves the touch hit-testing stale for a frame or two and the first tap after restore gets lost.

The cost is one extra accessibility hop (a few tens of milliseconds) per bottom-bar tap; the gain is a fully black mask with a working tab bar. Verified: tapping "Me" opens the profile page and "Friends" switches tabs while the mask is on.

---

## 4. Install & grant

1. Install the APK and open it.
2. Tap **"Open accessibility settings"** → enable **"No-Root Douyin Burn-in Guard · Service"**.
3. Tap **"Grant overlay permission"** → allow display over other apps.

Both rows turning green means you're done. Reboots don't require redoing anything.

### Why those two permissions

- **Accessibility service** — replays the gesture chain (long-press → open menu → tap switch → close), detects whether Douyin is in the foreground, and taps the bottom-bar buttons under the mask on your behalf. **No screenshots, no message reading, no network uploads.**
- **Overlay permission** — draws the invisible hot zones, the bottom mask, and the transparent relay layer.

### If the APK won't install

It is self-signed (RSA 2048, valid until 2056) and not on any store:

- **"Install blocked / unknown sources"** — allow your browser or file manager to install.
- **Play Protect "unrecognized app"** — tap "Install anyway"; it only means Google hasn't seen the package.
- **Xiaomi / Redmi / Huawei / Honor "Pure Mode"** — disable it first, otherwise sideloaded APKs are rejected outright.
- **"Package appears invalid" or signature conflict on update** — you have the same package name signed with a different key; uninstall first.

---

## 5. Usage and limits

- **Douyin foreground only.** Switching to WeChat or the launcher removes the hot zones, the mask and the relay layer.
- **Foreground is re-checked right before triggering** — if Douyin isn't in front, the press is ignored.
- **Image sets and livestreams have no "Auto-play" item** in Douyin's menu at all; the app says so explicitly ("this video's menu has no auto-play") instead of tapping something else.
- **No speed-up during the long-press**: gestures injected while your finger is still down get cancelled by the system, so the hot zone owns the long-press and acts only after release. Douyin's own long-press speed-up is unaffected.
- Adding the app to your battery whitelist is recommended (Flyme: Settings → Battery → App background management → allow background running).

### About "advance when the video ends"

The original idea was "go to the next video when playback finishes; 10 seconds for images, livestreams and ads". Real-device testing killed this approach: **Douyin videos loop, there is no "finished" event** (22 frames over ~38 s showed a ~3.7 s loop period in grayscale frame deltas). Inferring completion from screenshot diffs costs battery, misfires, and breaks on livestreams and ads.

So the app instead **drives Douyin's own auto-play**, which keeps the timing native and never mis-advances.

---

## 6. Verified on device

Device: MEIZU 20 Pro (`391QYFDK222MY`), Android 16 (API 36), Flyme 12.6.0.0A, 1440×3200
Douyin: 41.3.0 (versionCode 410301)

| Test | Result |
|---|---|
| Long-press the like band | Vibration + "Switching auto-play…" → "Auto-play enabled" / "Auto-play disabled", both directions |
| Long-press the like band (compilation video) | Same, including the case that used to fail |
| Short tap on the band | Forwarded, like / bookmark / share still work |
| Long-press the comment zone | "Bottom mask: on / off" |
| Short tap the comment zone | Comments open as usual |
| Tap "Me" with mask on | Profile page opens |
| Tap "Friends" with mask on | Tab switches |
| Mask 6% / 80% | Tab bar dimmed, icons still faintly visible |
| Mask 6% / 100% | Entire strip pure black |
| Non-Douyin foreground | Nothing is mounted |

Debugging note: on this Flyme build, `adb shell input swipe x y x y 700` (same-point "long press") **produces no long-press at all**; long presses must be synthesized with `input motionevent DOWN` + `sleep` + `input motionevent UP`. Several earlier "long-press is broken" conclusions were artifacts of that.

---

## 7. Traps that shaped the code

1. **Never trigger while the finger is still down.** Injecting the gesture right at the 600 ms mark got swallowed by the ongoing touch and the follow-up menu swipe landed on the video → accidental page turn. Firing **150 ms after release** fixed it.
2. **Gestures injected under a held finger are cancelled**, so "long-press and speed-up at the same time" is impossible with accessibility; the hot zone owns the long-press exclusively.
3. **A hot zone glued to a button drifts.** The right column moves 100–200px between videos while polling updates only every 800 ms, so the press landed on stale geometry. A fixed band solved it.
4. **Never swipe blindly.** The menu is verified by its own labels ("Report", "Not interested") before scrolling; if it didn't open, the long-press is retried.
5. **Menu items float** — videos with many items push "Auto-play" to a second screen, so the code scrolls up to 4 times to find it.
6. **A busy flag needs a watchdog**: one stuck gesture chain used to keep the app "busy" forever and every later long-press only buzzed. Now an 8-second watchdog clears it.
7. **`uiautomator dump` fails on the video page** (`could not get idle state`) — pause the video first.
8. **Flyme doesn't report the foreground package via `mCurrentFocus`** (it keeps returning `SplashActivity`); `dumpsys activity activities` / `ResumedActivity` is needed.
9. **`onAccessibilityEvent` is never dispatched on Flyme**, so foreground detection is polling.
10. **Toasts from background apps are silently dropped on Android 12+**, hence the self-drawn `Hint` bubble.
11. **Timing cannot live on the main thread**: it performs a full accessibility tree walk every 800 ms and starves the long-press timer. The timer now runs on its own HandlerThread.
12. **`View.setAlpha()` never reaches true black**; alpha must go into the background color, plus multiple windows to bypass the ROM ceiling.

---

## 8. Build it yourself

Fully offline, no Gradle, no Maven:

```
DouyinAutoPlay\
  build.ps1            manual aapt2 → javac → d8 → zipalign → apksigner
  fetch-toolchain.ps1  downloads JDK17 + build-tools 34 + platform 34 (~300 MB)
  keystore.jks         your own signing key (not committed)
  AndroidManifest.xml
  src\com\zbright\douyinplay\
    AutoPlayService.java   accessibility service: foreground polling, gesture chain, mask scheduling
    LikeZone.java          invisible band on the right column (long-press toggles auto-play)
    MaskToggle.java        invisible zone on the comment button (long-press toggles the mask)
    MaskRelay.java         transparent touchable relay under the mask (taps the tab bar for you)
    BottomMask.java        bottom triple-layer black mask
    Hint.java              self-drawn toast bubble
    Timer.java             dedicated thread for long-press timing
    Debug.java             file logging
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

## 9. Related tools

- [AutoBrightnessOffset](https://github.com/fhqwlt/AutoBrightnessOffset) — offset the system brightness curve, no root
- [AppVolume](https://github.com/fhqwlt/AppVolume) — per-app media volume memory, no root

---

## Support

If it saves you some annoyance, you can buy me a coffee — any amount, scan the code:

<p align="center">
  <img src="assets/reward/wechat.png" width="240" alt="WeChat reward QR">
</p>

