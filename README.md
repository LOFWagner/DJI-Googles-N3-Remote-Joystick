# DJI Goggles N3 Virtual Joystick (Android + Windows)

Control a **DJI Goggles N3** (even with a broken physical 5D joystick) over USB-C using an **eyes-free Android touch joystick** or a **Windows keyboard/GUI remote**.

Works natively with both the **stock DJI O4 menu** and **[OpenN3Display](https://github.com/nitinbngowda/OpenN3Display) Analog FPV menus** — with zero `/vendor` or UI modifications required. *(Also uses the same Linux input keycodes as a rooted DJI Goggles 3.)*

---

## Features

### Android App (`N3Joystick.apk`)
Built to be used **blindfolded while wearing your goggles**:
- **Dynamic-anchor touchfield:** Touch anywhere on the main pad to set the virtual stick center under your thumb — no need to hunt for buttons.
- **Pull Up / Down / Left / Right** past the deadzone to step through menus with crisp haptic feedback (hold pulled out to auto-repeat, recenter or lift to stop).
- **Quick tap anywhere** → **OK / Center** (`event0`, key `28`).
- **Two-finger tap anywhere** → **Back** (`event0`, key `158`).
- **Full-width bottom bezel Back bar** → tap for **Back**, or **press & hold** (buzzes at `1.2 s` to confirm long-press to exit Analog back to O4).
- **Physical Volume buttons** → tactile eyes-free backup: **Vol +** = OK, **Vol −** = Back (holdable).
- **Pure USB-C ADB (`shell,v2,raw:sh`):** Zero external dependencies (~25 KB APK), keeps screen awake, edge-to-edge safe on Android 15/16, includes a toggleable copyable **Debug Log**.

### Windows App (`n3_joystick.py`)
- Persistent `adb shell` pipe for instant, low-latency input.
- **Arrow keys / W A S D** → Up / Down / Left / Right.
- **Enter / Space** → OK.
- **Esc / Backspace** → Back.
- Click-and-hold any on-screen button for real press-and-hold behavior.

---

## Prerequisites

1. **Rooted DJI Goggles N3** with ADB enabled:
   - Recommended: **firmware `01.00.0900`** with **Persistent Root** installed via [OpenN3Display](https://github.com/nitinbngowda/OpenN3Display) (or [OpenDJI](https://github.com/LAP87/OpenDJI)), so root ADB comes up automatically ~8 seconds after every boot with no PC needed.
   - *(Note: DJI Goggles N3 has no Wi-Fi or Bluetooth hardware, so connection is over USB-C.)*
2. A **USB-C data cable** between your Android phone (or Windows PC) and the goggles.

---

## Download & Install (Android)

1. Download **`N3Joystick.apk`** from the latest **[GitHub Release](../../releases)** (or from the **Actions** tab workflow artifacts).
2. Install the APK on your Android phone.
3. Power on the Goggles N3 and **wait ~8–10 seconds** for Persistent Root to enable ADB.
4. Plug the goggles into your phone via USB-C and open **N3 Joystick**.

### Android USB-C connection tips
- **If DJI Fly keeps popping up:** Go to **Android Settings → Apps → DJI Fly → Open by default → Clear default preferences** and force-stop DJI Fly.
- **If the app says "No USB device seen":** Swipe down the Android notification shade, tap the **USB Preferences** notification, and toggle **"USB controlled by"** (for example, on Pixel 10 Pro switching to **"Connected device"** brings up `2ca3:0020 (adb=Y)`). Then tap **Connect** in N3 Joystick.
- **Analog DVR note:** While USB is plugged into a phone or PC, the goggles expose their SD card as USB Mass Storage, so unplug USB before starting SD card DVR recording.

---

## Usage (Windows)

Make sure Python 3 and `adb` (Android Platform-Tools) are installed, then double-click [`launch.bat`](launch.bat) or run:

```powershell
python n3_joystick.py
```

---

## Building the APK from source

No Gradle or external libraries needed — only **JDK 11+** and the **Android SDK** (`build-tools` + `platforms`).

### Linux / macOS
```bash
export ANDROID_HOME=/path/to/android-sdk
bash android/build_apk.sh
```

### Windows (PowerShell)
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File android\build_apk.ps1
```

The signed APK is written to `android/N3Joystick.apk`.

### Automated GitHub Actions builds & releases
- Every push and pull request runs `.github/workflows/build-apk.yml` and uploads `N3Joystick.apk` as a build artifact.
- Pushing a version tag (e.g. `git tag v1.0.0 && git push --tags`) automatically builds and publishes a **GitHub Release** with `N3Joystick.apk` attached.
- *(Optional)* For consistent release signatures across updates, add repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASS`, `KEY_ALIAS`, and `KEY_PASS`.

---

## Input mapping reference (N3 `e3t_zv300`)

| Control | Device | Linux `EV_KEY` code |
|---|---|---|
| Up / Down / Left / Right | `/dev/input/event3` (`omc_keys`) | `103` / `108` / `105` / `106` |
| OK (5D Center) | `/dev/input/event0` (`gpio_keys`) | `28` (`KEY_ENTER`) |
| Back | `/dev/input/event0` (`gpio_keys`) | `158` (`KEY_BACK`) |

---

## Credits & Disclaimer

Built on the open-source DJI Goggles N3 research from [OpenN3Display](https://github.com/nitinbngowda/OpenN3Display) and [OpenDJI](https://github.com/LAP87/OpenDJI). Unofficial community project, not affiliated with DJI — use at your own risk.

Licensed under the [MIT License](LICENSE).
