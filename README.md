<p align="center">
  <a href="README.zh-CN.md">简体中文</a> · <b>English</b>
</p>

<p align="center">
  <img src="docs/app-icon.png" width="96" alt="Mine App">
</p>

<h1 align="center">Mine App · App Manager</h1>

<p align="center">
  <a href="https://github.com/henry-97/MineApp/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/henry-97/MineApp/total?style=flat-square&amp;color=brightgreen"></a>
  <a href="https://github.com/henry-97/MineApp/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/henry-97/MineApp?style=flat-square&amp;color=gold"></a>
  <a href="https://github.com/henry-97/MineApp/releases/latest"><img alt="Release" src="https://img.shields.io/github/v/release/henry-97/MineApp?style=flat-square"></a>
  <a href="https://github.com/henry-97/MineApp/blob/main/LICENSE"><img alt="License" src="https://img.shields.io/github/license/henry-97/MineApp?style=flat-square"></a>
</p>

<p align="center">
  <a href="https://github.com/henry-97/MineApp/releases/tag/v7.0.6"><img alt="v7.0.6 APKs under 300 KiB" src="https://img.shields.io/badge/v7.0.6%20APKs-%3C300%20KiB-0F6E56?style=flat-square"></a>
  <img alt="Android 7.0 and later" src="https://img.shields.io/badge/Android-7.0%2B-0F6E56?style=flat-square">
  <img alt="targetSdk 35" src="https://img.shields.io/badge/targetSdk-35-0F6E56?style=flat-square">
</p>

<p align="center">
  <a href="https://www.mineapp.download/?lang=en"><b>Official website</b></a> · <a href="https://github.com/henry-97/MineApp/releases/latest"><b>Download APKs</b></a> · <a href="https://www.bilibili.com/video/BV1HdUFz1E96">Video guide (Chinese)</a>
</p>

> **Mine App helps you manage background activity and archive unused apps on Android 7.0 and later.** The Classic edition works without root or Shizuku.
>
> - **Small downloads.** In [v7.0.6](https://github.com/henry-97/MineApp/releases/tag/v7.0.6), Classic is **257.2 KiB** and Multi-Channel is **269.2 KiB**. Both use platform APIs and ship without native `.so` libraries.
> - **Zero-PC Wireless Auto-Pairing & Hardened Boot Auto-Recover**: On Android 11+, Mine App pairs Wireless debugging right on the phone in ~6–7 seconds and promotes it to a persistent local `127.0.0.1:5555` channel. Enable **Boot Auto-Recover** (with trusted-BSSID reboot hardening in 7.0) and the channel restores automatically (~2 s) once Wi-Fi connects after a reboot, with zero idle drain outdoors.
> - **Restrictions survive a reboot**: **set it once, and it's permanent**. Archive and restrict are written into system state, so they **stay in effect after the phone reboots** — even if ADB has not reconnected yet.
> - **Faster, Lighter & Quieter**: Pair the OS-agnostic **4-tier L1–L4 Archive engine** + **Home-Screen Archive Shortcuts** (with opt-in **Pin screen-on keep-alive** and **Clean memory after screen off**), 3-step deep Restrictions, and a rootless **Cached Apps Freezer** toggle. **Dynamic Zero-Event Accessibility** stays at `eventTypes = 0` 99.9% of the time (no privacy-log spam); RAM & live power polling use system APIs with zero shell forks in 45 s background tests.
> - **"Performance" mode is not a battery hog**: it only lifts the CPU's peak-frequency cap — it does not pin the CPU at full tilt, and clocks drop back down as soon as foreground work is done. The real standby drain is background wakeups, so we recommend **Performance + Restrict**: faster *and* thriftier than capping the CPU.
> - **Low-Level Acceleration & Daily Utilities**: Built-in Android AOT Speed per-app/batch compilation + **Nightly AOT Keeper** (02:00–05:00 while fully charged & screen off), 105,000-app risk DB (pruned strictly to locally installed apps) + Exclusive User Feedback, zero-copy APK sharing, local `.apk`/`.apk.1` ADB installer, and zero-permission archive/restrict list backup & restore.

---

## What is this

The usual way to keep an unused app completely silent on Android is to freeze it. Most solutions
require root, or drag in a whole stack of Shizuku / Ice Box / Hail — **several apps that make
already-tight storage even tighter**.

Mine App takes a different route: **single-app deployment, without giving up an ounce of lightness.**

**The phone connects to its own adbd — and since 6.0, no PC is even required.**

- **Android 11+ (Recommended)**: Mine App ships a pure-Java RFC 8446 TLS 1.3 pairing client (`PairTls.java`, 64–101 ms handshake, 0 native `.so` files). It automatically pairs Wireless debugging right on the phone in ~6–7 s and promotes the session to a persistent local `127.0.0.1:5555` channel. Turn on **Boot Auto-Recover** under Performance Tuning and the channel restores automatically once Wi-Fi connects after a reboot.
- **Android 7–10 or without accessibility**: Run `adb tcpip 5555` once via USB or PC Wireless debugging (see **First-time setup** below).

The app ships a minimal ADB client (with shell v2 transport), authenticates with an RSA key kept in its private storage, and talks to `pm` / `am` / `cmd` directly. That key survives a covering install untouched — **so updates inherit the authorization automatically**.

**After that the PC is completely out of the picture** — 4-tier L1–L4 archiving, home-screen archive shortcuts, deep restrictions, Cached Apps Freezer toggle, screen-off memory cleanup, AOT compilation, local APK install, and performance profiles all happen on the phone. Even before re-connecting after a reboot, every archive and restriction remains active in Android system state.

The Classic edition handles these tasks on its own. Its ongoing notification shows battery and memory use.

<p align="center">
  <img src="docs/main-en.jpg" width="320" alt="Main screen">
</p>

### Polling: minimal load, without letting the data go stale

A resident tool is at risk of becoming the very thing it is meant to fix. Mine App's rule is
**use a system API instead of a shell command, and run it as rarely as the data allows**:

| Frequency | What is fetched | How |
|---|---|---|
| **Every 3 s while the screen is on / every 60 s while off** | Memory usage | `ActivityManager.MemoryInfo` — **no shell command at all** |
| **Every 3 min while the screen is on / every 30 min while off** | Battery health, archive count, restriction count, **restriction re-assert** | `dumpsys battery` + `dumpsys batterystats` + four `pm` / `appops` calls + one `ps` + batched `am set-standby-bucket` |

Four notes:

- **Memory no longer goes through a shell.** Earlier builds ran `cat /proc/meminfo` every 3 s — over
  Shizuku / ADB that means forking a process every 3 s, which was the single biggest standby drain.
  It now reads the same numbers from the system API, with zero process overhead.
- **Frequency follows the screen, not the foreground state.** As long as the screen is on you may pull
  down the notification shade at any moment, so memory refreshes every 3 s whether the app is in front
  or not. When the screen is off nobody can see it, so it drops to 60 s. Turning the screen back on
  triggers an immediate refresh — you never see a stale number.
- **Heavy work stays rare.** Battery health and archive/restriction counts need `dumpsys` and `pm`,
  so they run every 3 minutes on-screen and every 30 minutes off-screen.
- **The restriction re-assert rides the full refresh.** An app's **standby bucket** is reset whenever
  you launch it — one launch puts it back in an active bucket and the restriction silently stops
  working. So every full refresh re-applies the strictest bucket to each **restricted app that
  currently has a process**. Typically around 38 packages, batched into a single shell call, roughly
  1.7 s. Packages with no running process are skipped (nothing is running, and the next round catches
  them once they start). There is **no separate timer** here — change `FULL_GAP` and this follows
  automatically.

Turning the screen back on also refreshes immediately, so you will never be looking at pre-sleep numbers.

There is also a **manual refresh button**: besides reloading the list, it forces an immediate full
refresh of the notification's battery / archive / restriction figures, so you never wait for the
timer.

In short: **poll the lightest metric often, do the heavy work rarely, and do almost nothing with the
screen off.**

### Compared to the usual options

| | **Mine App** | Built-in "Force stop" | Ice Box | Hail |
|---|---|---|---|---|
| Needs root | **No** | No | No | No |
| Requires Shizuku | **No ✓** | No | Yes | Yes |
| Ships its own ADB client | **Yes (incl. pure-Java Wireless Pairing) ✓** | — | No (uses Shizuku) | No (uses Shizuku) |
| Needs a background daemon | **Notification only ✓** | No | Yes (Shizuku running) | Yes (Shizuku running) |
| APK size | **257.2 KiB Classic ✓** | Built in | Several MB | Several MB |
| Batch freeze / unfreeze | **Yes** | — | Yes | Yes |
| Archive shortcuts + auto re-archive | **Yes ✓** | — | Partial | Partial |
| Survives a reboot | **Yes (+ Boot Auto-Recover) ✓** | No | Yes | Yes |
| Performance profile & Freezer toggle | **Yes ✓** | — | — | — |
| Per-app AOT & Nightly Keeper | **Yes ✓** | — | — | — |
| PSS memory sorting | **Yes ✓** | — | — | — |
| Per-process details (CPU / RAM / oom / wakeups) | **Yes ✓** | — | — | — |

> **✓** marks where Mine App has the edge.
> "Ships its own ADB client" means the app implements the ADB protocol itself (CNXN / AUTH / OPEN /
> WRTE) and talks straight to the phone's local adbd — so no Shizuku or other external tool is
> needed, and it runs standalone after a one-time authorization.
> The Ice Box / Hail columns are based on their public documentation and common usage;
> refer to their own docs for details.

## Project adoption and maintenance

As of December 25, 2026, Mine App had **400 stars** and **13,139 APK downloads** across [139 GitHub releases](https://github.com/henry-97/MineApp/releases). The count includes updates and repeat downloads. It excludes downloads from the project website.

[Henry](https://github.com/henry-97) maintains both editions. At the [v7.0.6 snapshot](https://github.com/henry-97/MineApp/commits/1343935d1e20cf44b574cdb079270131d5cb1f8d/), the project had 276 commits and the maintainer had replied to all 11 public issues.

| Community request | What shipped |
|---|---|
| [Support older phones (#12)](https://github.com/henry-97/MineApp/issues/12) | [v6.7.6](https://github.com/henry-97/MineApp/releases/tag/v6.7.6) lowered the minimum Android API level from 26 to 24 and fixed rendering on older WebViews. |
| [Choose a custom ADB port (#1)](https://github.com/henry-97/MineApp/issues/1#issuecomment-6537416510) | [v3.8.2](https://github.com/henry-97/MineApp/releases/tag/v3.8.2) added a port setting that Mine App remembers on the device. |

## Contributing

[Report a bug or suggest a feature](https://github.com/henry-97/MineApp/issues) in English or Chinese. For compatibility reports, include the device model, Android and ROM versions, Mine App version and edition, and steps to reproduce. Redact personal details from logs and screenshots.

[Pull requests](https://github.com/henry-97/MineApp/pulls) are welcome for code, translations and documentation. Keep each change focused, link the relevant issue if one exists, and describe what you tested. For changes affecting both editions, state which ones you checked.

## Features

| Feature | What it does |
|---|---|
| **On-device wireless pairing & Boot Auto-Recover** (6.0–7.0) | Pure-Java RFC 8446 TLS 1.3 pairing (64–101 ms, 0 `.so`) pairs Android 11+ Wireless debugging in ~6–7 s and promotes to persistent `127.0.0.1:5555`; optional Boot Auto-Recover restores `5555` once Wi-Fi connects after reboot (7.0 adds a strict 5-gate trusted-BSSID allowlist fallback inside a 10 s recovery window for Android 11/12 & OEM ROMs that drop `<wifiAP>` trust, hard-rejecting USB/RSA dialogs) |
| **Anti-brick redlines, 105k DB & Exclusive Feedback** (6.1–6.5.1) | Built-in live Home/IME guard + cross-ROM anti-brick redlines (offline), plus an optional on-demand public DB (105,096 apps, SHA-256 verified, zero telemetry). **After download, the DB is pruned strictly to packages installed on this device** so un-installed rules waste zero storage. Includes **Exclusive User Feedback** (`ExclusiveClient`, Keystore P-256 signed per-package lookups, human-reviewed community overrides) and full Android 7–17 back-gesture support |
| **Live battery power & drain ranking** (6.1–7.0.2) | Native `BatteryManager` live power readout (0 shell, skipped when screen is off, with 7.0.2 physics-based `µA/mA` auto-calibration for ColorOS/Oplus/Samsung HALs) shown beside temperature and in the notification (`Power / Chg / Full`); Battery details modal adds a ~0.6 s on-demand per-app power drain ranking and persistent custom design-capacity calibration |
| **Power estimates and list controls** (7.0.4–7.0.5) | Sort running apps by estimated power in watts. In the default view, expand archived and restricted groups separately. Turn off **Show tags** in Settings → Rules & Perms to make room for long app names. Safety checks stay active. |
| **AppOps controls & activity timeline** (6.1) | Tap inline **Perms** to toggle 5 background/wake ops and audit recent sensitive access; the **Rules & Perms → Perms** tab reads `dumpsys appops` on demand (~0.6 s, zero background cost) for a newest-first device-wide access/block timeline |
| **4-tier automatic escalation Archive (`L1 → L2 → L3 → L4`)** (6.7+) | OS-agnostic, outcome-driven escalation without hardcoding ROMs: **L1** `pm disable-user --user 0` (all apps, keeps APK & data); fail-closed system-only **L2** `pm uninstall --user 0`; fail-closed system-only **L3** direct Binder `IPackageManager.deletePackageVersioned` via bundled `BinderUninstaller` + `app_process` (bypasses OEM CLI blocks such as HyperOS 4 on ADB/Shizuku, restorable via `cmd package install-existing`); and **L4** universal non-destructive fallback `am force-stop` + `cmd package suspend --user 0` (`Suspended` badge, one-tap `unsuspend` restore) |
| **Archive Shortcut & Pin screen-on keep-alive** (6.0–7.0.1) | Pin a lock-badged shortcut for any archived app on your home screen; tap to thaw & launch; auto re-archives after leaving/locking (30 s default, configurable 1 s–6 h). Enable opt-in **Pin screen-on keep-alive** (7.0.1) under Performance Tuning to keep shortcut-launched apps awake while the screen is on (zero foreground polling / `MODE_IDLE`), starting the countdown only after screen off via inexact `AlarmManager.setAndAllowWhileIdle` and cancelling on early wake |
| **Clean memory after screen off** (7.0.1) | Opt-in switch under Performance Tuning (OFF by default, customizable `1–180` min delay, presets `1m/5m/10m/30m`, default `5m`). Schedules one inexact alarm on screen off, cancels immediately on early wake, fires at most once per screen-off session via safe `am kill-all` (never kills music, navigation, VPN, alarms, push, or MineApp itself; never opens wireless-ADB prompts or interrupts AOT) |
| **Restrict** | Three steps in one go: **remove it from the system battery-optimisation allowlist** → write the system's **strictest background bucket** (`set-standby-bucket restricted`, skipped on `< API 28`) → apply four background permissions (background run / run-any-in-background / start foreground service / wake lock), with a pure-Java `dumpsys appops` fallback on Android 7–9 (no `awk` needed). Skipping the allowlist removal makes everything else a no-op: an allowlisted app sits permanently in `EXEMPTED`, where every write **fails silently**. Opening the app resumes **the same process** |
| **Instant APK share** (6.7.5–6.7.6) | Selecting any app (including system or archived apps) turns its inline locate button into a matching wireframe **Share APK** button: single-APK apps stream zero-copy via `LogShareProvider` without duplicating files on disk; Split APKs are packed uncompressed as `.apks`. Temporary share/install caches auto-clear on every version upgrade (6.7.7) |
| **Local `.apk` / `.apk.1` ADB installer** (6.7.3–6.7.5) | Under Settings → **App install & authorization**, pick local `.apk` or WeChat/QQ `.apk.1` files via Android's document picker (no storage permission), verify ZIP & `AndroidManifest.xml` integrity, and install directly via `pm install -r` (auto `--bypass-low-target-sdk-block` on Android 14+) to bypass ROM sideload blocks; result card auto-clears after 5 s |
| **Archive & Restrict list backup / restore** (6.7.5) | Operation History sheet exports your archive & restrict lists to `Download/MineApp/` with zero storage permissions (custom SAF folder supported), shares backup JSONs, and imports from anywhere with an itemized preview and MineApp self-exclusion for one-tap restore |
| **Cached Apps Freezer toggle** (6.0+) | Toggle Android's native `cached_apps_freezer` without root; accurate cross-version detection across Android 11–17 (`Settings.Global` + `dumpsys activity cao/settings` + `device_config`), explicit `disabled` anti-bounce, and transparent notice that some ROMs (e.g. HyperOS / MIUI Millet) override on boot |
| **Dynamic Zero-Event Accessibility** (6.0) | Stays at `eventTypes = 0` 99.9% of the time, enabling briefly only during auto-pairing or archive-shortcut countdown and resetting immediately after — zero screen-read spam in Android privacy logs |
| **Process details & wakeups** (5.0+) | `Nprocs ›` after the timestamp; tap it to see each process: sub-process name, cumulative CPU time, RSS memory, system oom level, weekly wakeup count, and which ones are still active. Cloned/dual-app processes are tagged `·dual`. **Queried only on expand — never polled in the background** |
| **App finder** (since 3.8) | Tap the locate button on any row and it jumps straight to that app's home-screen page and opens the folder — find any app no matter how many you have. The index only needs building once; if there is none yet, or it is incomplete, a hint above the list takes you to Settings to build it |
| **Allowlist (exempt)** | Adds an app to the system doze / standby allowlist (`MILLET_NO_RESTRICT_APP`), so the OS stops throttling it as "unused". **Note this is not the same as MIUI's *Battery saver → No restrictions*** — that toggle is separate state kept by `com.miui.powerkeeper`, cannot be written through `settings`, and has to be set on the app-info page. Allowlisted apps get a pill and sort to the top; the footer totals the PSS of everything you have ticked. **Hitting Restrict on an allowlisted app removes it from the allowlist first** (the restriction cannot be written otherwise); unrestricting adds it back |
| **AOT compile & Nightly Keeper** | `cmd package compile -m speed` — pre-compiles dex to native code for faster cold starts (**per-app or in bulk**) and auto-detects existing AOT states from `dumpsys package dexopt`. **Nightly AOT Keeper** runs strictly between 02:00–05:00 while fully charged & screen off, recompiling only updated apps and never overriding manually disabled apps |
| **Performance tuning & safe reboot** | One-tap system performance governor, automatically re-applied if the ROM reverts it; in-app reboot performs `sleep 1; sync;` before rebooting to flush recent `SettingsProvider` writes |
| **Memory sort** | Sort by PSS to see exactly what is eating RAM; the footer shows live system-wide memory usage |
| **Activity monitor** | A **pulsing green dot** on the memory line marks apps that are actually running (based on the system's oom adj — only pure cached processes are excluded) |
| **Per-app cleanup** | An **×** on every row runs `am force-stop`, stopping **every** process of that app and clearing its recents card too (`am stack remove`). The label clears instantly, the row leaves the list after 0.8 s, and the kill runs asynchronously in the background |
| **Real app names** | Resolved in two passes — launcher-activity labels, then application labels — so every installed app shows its real name instead of its package name |
| **Batch actions & drag multi-select** | Once ≥1 app is selected, drag along the left checkbox column to batch select/deselect and archive / restore / restrict / unrestrict in one go; disabling Hints auto-hides the bottom bar until selected |
| **Ongoing notification** | Shows live power (`Power / Chg / Full`), temperature, memory usage, and archive/restrict counts; memory & power read native system APIs (0 shell, power skipped while screen off) for near-zero standby cost |
| **Appearance, site updates & log share** | 6 icon sets (blocks / clover × green / gold / black), two app names, light & dark theme, Chinese & English, official-site SHA-256 update checks, and triple-tap version number to share own-UID logs offline |
| **List cache** | The fetched list is cached locally; re-entering within a minute does not refetch |

> **Three things that are easy to mix up — one table:**
>
> | Where you touch it | What it actually changes | Which layer it governs |
> |---|---|---|
> | This app → **Restrict** | Strictest standby bucket (`restricted`) + four background permissions | Background processes get frozen and background services / alarms cannot start; foreground use is unaffected |
> | This app → **Allowlist** | The system doze / standby allowlist (`EXEMPTED`) | Whether the system throttles it as "unused" |
> | MIUI Settings → **Battery saver** | Private state kept by `com.miui.powerkeeper` | MIUI's own power logic |
>
> The first two pull in opposite directions — **the allowlist loosens, Restrict tightens** — and
> they are mutually exclusive: hitting Restrict on an allowlisted app removes it from the allowlist
> first (the restriction cannot be written otherwise), and unrestricting adds it back. Only one of
> them is ever in effect.
>
> The third one we cannot write — to make MIUI's UI show "No restrictions", pick it once on the
> app-info page.

> **Why does a process show more memory than the whole app?**
>
> The number in the list is **PSS**; the number in the process rows is **RSS**. They treat shared
> libraries differently:
>
> | Metric | How shared libraries count | The question it answers |
> |---|---|---|
> | **PSS** (app row) | **Split** across the processes using it | How much physical memory this app really accounts for |
> | **RSS** (process row) | **Full size for every** process | How many physical pages this process maps |
>
> Example: a 200 MB shared library used by 10 processes is counted as 200 MB in every process's RSS,
> but only 20 MB in PSS. So **a single process's RSS can exceed the app's total PSS — even for a
> single-process app**. Both numbers are correct, they just answer different questions: use PSS (the
> list) to compare apps, use RSS to see how much a specific process touches.

> **On "Performance" mode: it is not actually a battery hog**
>
> It sounds like one, but the opposite is true — it only **lifts the CPU's peak-frequency cap**;
> it does not pin the CPU at full tilt. The CPU is demand-driven: foreground work finishes in
> seconds and drops back to low clocks, which costs less than grinding along under a cap.
>
> What really drains a phone on standby is **background apps waking, going online and refreshing** —
> not peak frequency. Traditional battery-saver / balanced modes cap the CPU, so the foreground
> takes longer to do the same work while the background keeps waking: **slower and just as thirsty**.
>
> So the recommendation is a combination:
>
> | Action | What it does |
> |---|---|
> | Turn on **Performance** | Lifts the CPU cap, so foreground work finishes and exits quickly |
> | **Restrict** the apps you don't need | Puts the background to sleep and removes the wakeups |
>
> Fast foreground, quiet background — you save on both ends.

<p align="center">
  <img src="docs/tune-en.jpg" width="320" alt="Performance tuning">
</p>

<p align="center">
  <img src="docs/settings-en.jpg" width="320" alt="Settings">
</p>

<p align="center">
  <img src="docs/icon-set.png" width="760" alt="Six icon sets">
</p>

<p align="center">
  <sub>Customisable icons: six built-in sets (square / clover × green / gold / black), switchable
  together with the app name from Settings — the first three show by default, "More" reveals the rest.<br>
  To contribute an icon, include its source and licence with your pull request.</sub>
</p>

## Official site & direct download

**<https://www.mineapp.download/?lang=en>** — **Starting with 6.0, APKs are hosted directly on the official site (no GitHub redirect required)**, alongside the bilingual changelog, UI previews, SHA-256 checksums, and setup guide.
[GitHub Releases](https://github.com/henry-97/MineApp/releases) remains synced as the open-source mirror and release archive.

## Requirements

- Android 7.0 (API 24) or newer, targetSdk 35 (verified on Android 7.0, AOSP Android 17, and HyperOS 4)
- Android 11+: Developer options enabled for on-device wireless auto-pairing (no PC required)
- Android 7–10: Developer options → **USB debugging** enabled (one-time `adb tcpip 5555` via PC)
- No root

## Install & Choosing an Edition

1. Download the right APK directly from **[the official site](https://www.mineapp.download/?lang=en#download)** (or the [GitHub Releases](https://github.com/henry-97/MineApp/releases) mirror):

> **Recommendation: Most users should install the Classic Edition.**

| Edition | Package / File | Highlights | Best for |
|---|---|---|---|
| **Classic (recommended)** | `com.henry.appmanager`<br>`MineApp-7.0.6.apk` | Wireless or local ADB, **257.2 KiB** | Most users, including those without root or Shizuku |
| **Multi-Channel** | `com.henry.appmanager.multi`<br>`MineApp-7.0.6-multi.apk` | All Classic features plus optional Shizuku and root support, **269.2 KiB** | Users who already use Shizuku or root |

   - Both editions share identical core features and version tags with separate package IDs; see "Extended edition" below for details.
2. Or build it yourself from source (see below).

### First-time setup (once only)

The app talks to the adbd listening on **port 5555 of the same device** (a custom port is also
supported), so adbd has to be told to listen on TCP. Do this **once, at install time** — after that
it is all taps inside the app, with no PC involved.

> **Configure once, permanent effect**: every archive and restriction you set in the app is written into system state and **survives a reboot**. A reboot only means the list can't be read for now and no new restrictions can be applied — apps you already restricted or archived keep their state.

#### New in 6.0: On-Device Accessibility Auto-Pairing (Android 11+, No PC — Recommended)

On Android 11 and newer, the first screen guides you through on-device wireless auto-pairing — **no USB cable and no PC required**:

1. **Connect to any WLAN**: Enable Developer options and connect to any Wi-Fi network or external hotspot (**no internet access needed** — pairing only uses local loopback and LAN mDNS; a Wi-Fi switch with no AP association or a self-hosted hotspot alone does not satisfy Android's Wireless debugging gate, so the app prompts upfront with a one-tap **Open WLAN settings** button).
2. **Enable accessibility & auto-pair**: Follow the prompt to enable **MineApp Accessibility** in system Settings, then return to the app. Mine App automatically pairs Wireless debugging in ~6–7 s and promotes the session to a persistent local `tcpip:5555` channel (which stays online until reboot even if the OS later turns off Wireless debugging, disconnects Wi-Fi, or unbinds accessibility).
3. **Vendor Settings fallback**: If a vendor's Settings layout cannot be detected automatically, the app stops tapping and asks you to open **Wireless debugging → Pair device with pairing code** manually; once the pairing-code dialog is open, Mine App still reads the code and completes pairing automatically (rate-limited Toasts remind you not to leave the page).

> **Accessibility greyed out / "Restricted setting" dialog on Android 13–15+?** (Common on Lenovo ZUI, Pixel, OnePlus, Samsung sideloads)
> This is Android 13+'s built-in *Restricted Settings* guard for sideloaded APKs and takes 30 seconds to unlock: tap the greyed-out **MineApp Accessibility** item once to trigger the dialog → open **Settings → Apps → App Manager (MineApp)** → tap the top-right `⋮` menu (**or scroll to the bottom on Android 15+**) → enable **Allow restricted settings** → return to Accessibility and turn it on.

> **Architecture Note — Pure-Java TLS 1.3 Wireless Pairing & Lean Footprint**: Earlier versions avoided on-device wireless pairing because a native TLS library (554 KB wolfSSL `libpairtls.so`) would have dominated the APK. In 6.0, Mine App implemented RFC 8446 TLS 1.3 handshake + RFC 5705 key export purely in Java on top of Android's Conscrypt (`PairTls.java`, **64–101 ms**, **0 native `.so`**), initially bringing 6.0 Classic down to 181 KB. See the [release archive](https://github.com/henry-97/MineApp/releases) for current APK sizes.

#### Classic Compatibility Setup Paths (PC Authorization · Android 7–10 or without Accessibility)

On Android 7–10 (which lack Wireless debugging), or if you prefer not to enable accessibility, choose any of the three classic PC authorization paths below (each boils down to a single `adb tcpip 5555` command):

##### Path A — let an AI agent do it (zero-friction, best for beginners)

You don't need to know adb, and you don't type any commands — do the phone-side prep, then hand the
rest to any AI agent (ChatGPT / Claude / Gemini / Cursor — whatever you use).

**Step 1 — enable Developer options and USB debugging on the phone**

1. Settings → About phone → tap **"OS version" seven times** until it says developer mode is enabled
2. Back out → Additional settings → **Developer options** → turn on **USB debugging**
3. Plug into the computer; when the phone asks "Allow USB debugging?", tick
   **"Always allow from this computer"** → OK

**Step 2 — paste this into your AI agent**

> Install and set up Mine App (an Android app manager) on this computer for me.
> Project: <https://github.com/henry-97/MineApp>
>
> Read the "First-time setup" section of the README first, then do the following in order:
> ① confirm `adb devices` lists my phone (install platform-tools first if adb is missing; if the command is still not found afterwards, use the full path or add it to PATH as described under "Make sure `adb` works");
> ② run `adb tcpip 5555`;
> ③ download the latest Classic Edition APK from the official site (<https://www.mineapp.download/?lang=en#download>) or GitHub Releases and `adb install -r` it;
> ④ open the app on my phone and prompt me to tap "Allow" if an ADB authorisation dialog appears;
> ⑤ confirm the app can list my installed apps.
>
> Explain what you're about to do before each step; if something fails, diagnose it rather than asking
> me to type commands.

The agent downloads platform-tools, runs adb and installs the APK. All you tap is "Allow", twice.

**Path B / C: manual install is easy too — once `adb` is set up it comes down to a single command, `adb tcpip 5555`.**

##### Make sure `adb` works (both Path B and C need this)

**Case 1: `adb devices` lists your device** → run this one command and you're done:

```bash
adb tcpip 5555
```

Unplug → open the app → tick "Always allow" → Allow.

> Want to walk through it yourself, or have no cable? See **Path B** (USB) and **Path C**
> (wireless debugging) below for the full flow. You can also hand the whole thing to an
> AI agent (**Path A**).

**Case 2: `'adb' is not recognized` / `command not found`** → not installed, or not on PATH.
Fix it with the steps below, then come back and run the command above.

**Not installed**: download [platform-tools](https://developer.android.com/tools/releases/platform-tools)
and extract it to a fixed folder — `C:\platform-tools` on Windows, `~/platform-tools` on macOS / Linux.

**Installed but still not found**, add it to PATH:

```powershell
# Windows PowerShell — current window only, gone once you close it
$env:Path += ";C:\platform-tools"
adb devices
```

```bash
# macOS / Linux
export PATH="$HOME/platform-tools:$PATH"
adb devices
```

To make it permanent (Windows, current user only — does not touch the system PATH):

```powershell
[Environment]::SetEnvironmentVariable("Path",
  [Environment]::GetEnvironmentVariable("Path","User") + ";C:\platform-tools", "User")
```

> You must **close and reopen the terminal** afterwards — already-open windows keep the old PATH.
> On macOS / Linux, add the `export` line to `~/.zshrc` or `~/.bashrc`.

**Don't want to touch PATH?** Call it by full path instead (the leading `&` is required on Windows):

```powershell
& "C:\platform-tools\adb.exe" tcpip 5555
```

```bash
~/platform-tools/adb tcpip 5555
```

##### Path B — you have a USB cable (type one command yourself)

```bash
# 1. Plug the phone into a PC
adb tcpip 5555

# 2. Unplug. Open the app; the phone shows the ADB dialog → tick "Always allow" → Allow
```

Done.

##### Path C — no cable (borrow the PC's Wireless debugging to run that one command)

Phone and PC on the **same Wi-Fi**:

```bash
# 1. Phone: Settings → Developer options → Wireless debugging → "Pair device with pairing code"
#    The screen shows an IP, a pairing port, and a 6-digit code

# 2. PC: pair first (this is the PAIRING port, not the debug port)
adb pair 192.168.1.23:37123
#    Enter the 6-digit code when prompted

# 3. PC: connect (this time the DEBUG port — it differs from the pairing port)
adb connect 192.168.1.23:40555

# 4. PC: the one command that matters
adb tcpip 5555

# 5. You can now turn Wireless debugging off — the app does not need it either way
```

Then open the app and tick "Always allow" on the phone.

#### After a reboot

- **Android 11+ with Boot Auto-Recover enabled (Recommended)**: Once the phone reconnects to any saved Wi-Fi network after rebooting, Mine App restores the local `5555` channel automatically (~2 s) with no PC or manual re-pairing (with 7.0's trusted-BSSID fallback for ROMs that clear `<wifiAP>` trust on reboot); when outdoors without Wi-Fi it stays completely idle with zero polling drain.
- **Android 7–10 or without Auto-Recover**: Port 5555 closes on reboot (`persist.adb.tcp.port` cannot be written without root); simply tap auto-pair in-app or run `adb tcpip 5555` again whenever convenient.

**Either way, every restriction and archive you already set is permanent**: they live in Android system state, so one reboot or ten makes no difference. Only the channel to refresh/edit the list needs restoring.

## Build from source

No Gradle, no Android Studio — just JDK + Android SDK build-tools + python3:

```bash
git clone https://github.com/henry-97/MineApp.git
cd MineApp/appmanager

cp local.env.example local.env     # point it at your SDK / JDK
bash build.sh                      # output: out/app-manager.apk
```

You need:

- JDK 17
- Android SDK: `build-tools;35.0.0`, `platforms;android-35`
- Python 3 + Pillow (for icon generation)

`build.sh` generates a self-signed key on first run, so there is nothing to prepare.
Every path can be overridden via environment variables — see the header of `build.sh`.

> An APK you build yourself is signed with a different key and **cannot be installed over** the
> official release — uninstall first. Conversely, nobody can ship an update over the official
> release either. That is exactly what a release key is for.

### Package names and local builds

Both editions share a version number and can be installed side by side. Each edition keeps its own settings and authorizations.

| Edition | Package name | Local build output |
|---|---|---|
| Classic | `com.henry.appmanager` | `out/app-manager.apk` |
| Multi-Channel | `com.henry.appmanager.multi` | `out/app-manager-multi.apk` |

## Project layout

```
MineApp/
├── appmanager/                         Android project (no Gradle)
│   ├── build.sh                        aapt2 → javac → R8/d8 → zipalign → apksigner (main / multi)
│   ├── src/java/com/henry/appmanager/
│   │   ├── AdbClient.java              ADB protocol (CNXN/AUTH/OPEN/WRTE/OKAY/CLSE + shell v2)
│   │   ├── AdbKey.java / AdbPty.java   Thread-safe private RSA key & persistent PTY session
│   │   ├── PairTls.java                Pure-Java RFC 8446 TLS 1.3 + RFC 5705 export (0 native .so)
│   │   ├── PairClient.java / Spake2.java / Ed25519.java / Mdns.java
│   │   │                               Wireless debugging SPAKE2 pairing & local mDNS discovery
│   │   ├── AutoPair.java               Android 11+ on-device wireless auto-pairing orchestrator
│   │   ├── AdbAutoRecover.java / AdbRecoverJobService.java / BootReceiver.java
│   │   │                               Automatic local 5555 recovery on Wi-Fi connect + trusted BSSID fallback
│   │   ├── AdbService.java             Core logic: list, L1–L4 archive, 3-step restrict, freezer, AOT, stats
│   │   ├── BinderUninstaller.java      L3 direct Binder system-app archive helper via app_process
│   │   ├── ArchiveShortcut.java / LaunchProxyActivity.java
│   │   │                               Home-screen archive shortcuts, screen-on keep-alive & auto re-archive
│   │   ├── ScreenOffCleaner.java       Opt-in one-shot screen-off safe memory cleanup (am kill-all)
│   │   ├── AppOpsPower.java            Live BatteryManager power, drain ranking & AppOps timeline
│   │   ├── PkgSafety.java / ExclusiveClient.java
│   │   │                               105k public risk DB (local-only pruned) & P-256 signed exclusive feedback
│   │   ├── BackupStore.java / LogShareProvider.java
│   │   │                               Zero-permission list backup/restore & zero-copy APK/log sharing
│   │   ├── AotKeeper.java              Nightly (02:00–05:00 charged & screen-off) AOT keeper
│   │   ├── MineAppAccessibilityService.java / A11yService.java
│   │   │                               Dynamic zero-event accessibility (auto-pair / shortcut / finder)
│   │   ├── RootShell.java / ShizukuShell.java / BuildCfg.java
│   │   │                               Multi-Channel execution backends (stubbed out in Classic)
│   │   ├── Bridge.java / MainActivity.java / OpHistory.java / MiniSqlite.java / AppNames.java
│   │   └── KeepAliveService.java       Ongoing notification, restriction re-assert & screen-off hooks
│   ├── res/                            Static resources (values / xml; lossless WebP via gen_icon.py)
│   ├── assets/                         Minified front-end bundled into APK (generated, don't edit)
│   └── tools/
│       ├── gen_assets.py               Extracts & minifies UI + injects version metadata
│       ├── gen_icon.py                 Generates the 6 adaptive lossless-WebP icon sets
│       ├── gen_manifest.py             Generates main/multi manifest & 12 activity-aliases
│       └── check_js_iface.py           Compile-time @JavascriptInterface completeness check
├── termux/webui/
│   └── frontend.py                     Single source of truth for the UI (HTML/CSS/JS inlined)
├── ext-lsposed/                        LSPosed module source (community, MIT, not part of this build)
├── docs/                               Per-release notes, icons and screenshots
└── dist/                               Release build artifacts (APK)
```


> This project does not require Termux. The `termux/` folder name is historical: an early
> distribution ran the app as a Termux + Python script without root. It now only holds the
> front-end source and is no longer shipped.

## Extended edition: Multi-Channel Edition (Compatibility Build)

> **Which edition to pick**: For everyday use, **Classic Edition (`com.henry.appmanager`) is strongly recommended** — pure Wireless ADB with zero external dependencies, stress-tested authorization & boot auto-recovery, and the smallest APK size.

The **Multi-Channel Edition** (`com.henry.appmanager.multi`, slightly larger APK — referencing part of a repo by GitHub developer
[MiaoluoYuanlina](https://github.com/MiaoluoYuanlina) — [upstream](https://github.com/MiaoluoYuanlina/MineApp-LSPosed))
is provided as a dedicated **compatibility edition**. While retaining the full Wireless ADB channel, it adds **Shizuku** and **Root** authorization backends under *Settings → Execution channel*:

| Execution channel | What it does |
|---|---|
| Wireless ADB / Local ADB | Same standalone on-device channel as Classic Edition, including Boot Auto-Recover |
| Shizuku | Requests Shizuku authorization directly as Mine App — ideal if you manage permissions via Shizuku |
| Root | Requests `su` directly (Magisk / KernelSU prompt shows Mine App) — ideal for rooted devices |

In short, the **Multi-Channel Edition is tailored for users accustomed to Root or Shizuku authorization**; if you don't need those backends, stick with **Classic Edition**. Both editions share the same version tag and are published side by side on the official site and GitHub Releases; their package names differ, so neither overwrites the other.

Attribution:

- **Third-party components**: this repository as a whole is GPL-3.0 (see the root `LICENSE`); third-party
  components are independent works by their authors — using their content is subject to their original licences.
  See `THIRD-PARTY-NOTICES.md` for the third-party inventory.

## Known limitations

- **Port 5555 recovery after reboot.** Without root, Android closes TCP port 5555 on reboot (SELinux blocks the shell user from writing `persist.adb.tcp.port`). On Android 11+, enabling **Boot Auto-Recover** restores the local 5555 channel automatically once Wi-Fi connects (7.0 also adds a strict trusted-BSSID fallback for ROMs that drop `<wifiAP>` trust on reboot); on Android 7–10 (or if disabled), run auto-pair or `adb tcpip 5555` again whenever convenient. **This never affects already-applied restrictions or archives**, which remain active in system state across any number of reboots.
- **Cached Apps Freezer on vendor ROMs.** Some ROMs (e.g. HyperOS / MIUI with its built-in Millet freezer) forcibly reset AOSP `cached_apps_freezer` on boot to avoid dual-freezer conflicts; the UI explicitly notes *"Some ROMs forcibly override this setting"*.
- **Full AOT compilation is memory-hungry.** dex2oat can peak above 2 GB, so the app refuses to start
  below ~2.5 GB of free memory and tells you why. A few very large apps (many plugin dex files, e.g.
  TikTok Lite) may be abandoned by dex2oat even with plenty of RAM, leaving the status at `speed-profile`.
- After archiving, the **launcher icon disappears entirely** (MIUI / HyperOS doesn't show a
  greyed-out disabled state). That's system behaviour, not an uninstall — tap "Restore" in the
  app and it returns to its original spot.

- **In 5.0.8 the "Restrict" button got a new implementation**, because the old approach had two
  real-world traps. The old `am set-inactive` really just wrote the app's **standby bucket** to the
  "rare" tier — but as long as the app is on the system **battery-optimisation allowlist** (you gave
  it "No restrictions" somewhere), its bucket is pinned to `EXEMPTED` and every write afterwards
  **fails silently**: no error, no state change, while the UI happily kept showing "Restricted".

  It now does three steps: remove the app from the battery-optimisation allowlist → write the
  system's strictest tier (`restricted`) → apply four background permissions (background run /
  run-any-in-background / start foreground service / wake lock). The system's own enforcement point
  for the strictest tier is that run-any-in-background permission, so it doubles as the fallback.

  Worth knowing: **the OS refuses to demote an app that was used within the last few minutes** — in
  practice a dozen or so of 60 restricted apps never reach the strictest tier. In that case the
  bucket write is dropped, but the background permissions still land and are not rolled back, so
  background services and alarms stay blocked.

  **Restrictions from the old mechanism are migrated automatically** after upgrading; you don't need
  to re-apply anything. The migration runs exactly once and never repeats.

  If an app misbehaves after being restricted (missing messages, broken background tasks), tap
  "Unrestrict" in the app. The restriction only affects the background — opening and using the app
  works normally.

- **Never approve an unexpected "Allow USB debugging?" dialog on a public network.**
  `adb tcpip 5555` makes adbd listen on all interfaces, so anyone on the same network can trigger
  that dialog; tapping Allow hands them control of your phone and can leak your data. Deny anything
  you did not initiate.

<a id="sponsor"></a>

## Sponsorship

If this project helped you, you can buy me a coffee. **Entirely optional — no feature is gated.**

The [sponsorship page](https://www.mineapp.download/sponsor.html) lists all options. Since v7.0.6, the Sponsor button in Settings opens this page.

**Preferred: [GitHub Sponsors](https://github.com/sponsors/henry-97)** — monthly or one-off,
publicly recorded, and easy for me to thank you properly.

Or scan directly:

<div align="center">
  <table>
    <tr>
      <td align="center"><b>WeChat Pay</b></td>
      <td align="center"><b>Alipay</b></td>
    </tr>
    <tr>
      <td><img src="docs/sponsor-wechat.png" width="260" alt="WeChat Pay"></td>
      <td><img src="docs/sponsor-alipay.png" width="260" alt="Alipay"></td>
    </tr>
  </table>
</div>

You can also help by reporting compatibility issues or contributing translations.

**Leaflow sponsorship application** — The program requires this badge before review. No sponsorship has been awarded yet.

<a href="https://leaflow.net/">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://leaflow.net/badges/sponsored-en-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="https://leaflow.net/badges/sponsored-en-light.svg" />
    <img alt="Leaflow sponsorship application" src="https://leaflow.net/badges/sponsored-en-light.svg" height="40" />
  </picture>
</a>

## License

[GPL-3.0](LICENSE). Use it, modify it, redistribute it — but **derivatives must stay open source;
repackaging it with ads and shipping it closed-source is strictly prohibited**. If you need it inside a
proprietary product, open an issue to discuss a licence.

## Usage notes

This app drives the system `pm` / `am` / `cmd` commands directly through ADB — it is **genuinely powerful**.

**Do not freeze or restrict components the system depends on** (Clock, the launcher, the keyboard,
Phone / Messaging, …). Doing so can stop alarms, break the home screen, block incoming calls, and more.

**The risk of restricting or archiving system apps is unknown — evaluate carefully before doing it.**

If you lock yourself out and the app can no longer be opened, connect the phone to a PC:

```bash
# Undo a restriction (package name appears once)
adb shell 'P=<package>; am set-standby-bucket $P active; cmd appops set $P RUN_ANY_IN_BACKGROUND allow; cmd appops set $P START_FOREGROUND default; cmd appops set $P WAKE_LOCK default; cmd appops set $P RUN_IN_BACKGROUND allow'

# Undo an archive (covers L1 disable, L2/L3 system uninstall, and L4 suspend)
adb shell 'P=<package>; pm enable $P; cmd package install-existing $P; cmd package unsuspend --user 0 $P'
```

> **Why a restriction needs three layers cleared**: `set-standby-bucket active` puts the app back in
> an active bucket (that is what unfreezes it), the four `appops` calls restore background
> permissions, and `RUN_IN_BACKGROUND=allow` clears the index — this app uses `appops query-op` to
> list every restricted package in one command. Unfreezing without clearing the marker leaves the app
> listed under "lift every restriction" forever.
>
> **Why restoring tries both**: `pm disable-user` disables the app outright, undone with `pm enable`;
> when the ROM refuses to disable a system app it falls back to `pm uninstall --user 0`, which only
> removes it for the current user (the APK stays in the system partition) — that one is restored with
> `cmd package install-existing`. Running both covers either case.

**Restore every archived app**:

```bash
adb shell 'pm list packages -d | sed "s/package://" | while read p; do pm enable $p; done; pm list packages -u --user 0 | sed "s/package://" | sort > /data/local/tmp/aa.txt; pm list packages --user 0 | sed "s/package://" | sort > /data/local/tmp/bb.txt; comm -23 /data/local/tmp/aa.txt /data/local/tmp/bb.txt | while read p; do cmd package install-existing $p; done; rm -f /data/local/tmp/aa.txt /data/local/tmp/bb.txt'
```

**Lift every restriction**:

```bash
adb shell 'cmd appops query-op RUN_IN_BACKGROUND ignore | while read p; do am set-standby-bucket $p active; cmd appops set $p RUN_ANY_IN_BACKGROUND allow; cmd appops set $p START_FOREGROUND default; cmd appops set $p WAKE_LOCK default; cmd appops set $p RUN_IN_BACKGROUND allow; done'
```

> `$P` is a variable for the **phone-side** shell; the outer quotes keep your local terminal from
> expanding it. Use single quotes in PowerShell / macOS / Linux / Git Bash; on Windows CMD swap them
> for double quotes.

**The author is not liable for data loss or device misbehaviour caused by misuse.**
