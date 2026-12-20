# DJI Goggles N3 Virtual Joystick (Android + Windows)

Broke the 5D joystick on your **DJI Goggles N3**? This app lets you control all goggles menus (both the **stock DJI O4 menu** and **OpenN3Display Analog FPV**) using your **Android phone over USB-C** — designed to be used **blindfolded while wearing the goggles** — or from a **Windows PC**.

<p align="center">
  <img src="docs/android-joystick.png" alt="N3 Joystick Android App" width="280" />
</p>

---

## Easy Step-by-Step Setup Guide (No Coding Needed)

### What you need
- **DJI Goggles N3** *(also works on rooted Goggles 3)*
- A **Windows PC** (only needed once for initial setup)
- An **Android phone** + a **USB-C data cable** *(a charging-only cable won't work)*

---

### Step 1 — Put your Goggles N3 on firmware `01.00.0900` *(one-time)*
1. Download and open **[DJI Assistant 2 (Consumer Drones Series)](https://www.dji.com/downloads/softwares/dji-assistant-2-consumer-drones-series)** on your PC.
2. Turn on your Goggles N3 and plug them into your PC via USB-C.
3. Click your **DJI Goggles N3** → **Firmware Update**.
4. Find **`V01.00.0900`** in the list and click **Upgrade** (or **Downgrade** if you are on a newer version).
   - **Important:** Pick **`V01.00.0900`** specifically — do **not** update to `01.00.1000` or newer.
5. Wait for the update to finish and reboot, then **close DJI Assistant 2**.

---

### Step 2 — Enable Persistent Root with OpenN3Display *(one-time)*
This lets your goggles accept USB-C control automatically every time you turn them on, without needing a PC again.

1. Download the portable Windows ZIP from **[OpenN3Display Releases](https://github.com/nitinbngowda/OpenN3Display/releases)**, unzip it, and open `OpenN3Display.exe`.
2. With your goggles powered on and plugged into your PC:
   - If the app asks to install a USB driver (Zadig), follow its on-screen steps (select **only `Interface 4` / `MI_04` → `WinUSB`**).
   - Click **Connect**.
3. Open the **Analog** tab and click **Install** (make sure the goggles battery is at least 40%).
4. Restart the goggles when prompted.

*(Now your goggles automatically enable USB control ~10 seconds after every power-on — and you also get native 5.8 GHz Analog FPV as a bonus!)*

---

### Step 3 — Install the Joystick App on your Android Phone
1. On your Android phone, open the **[Latest Release](https://github.com/LOFWagner/DJI-Googles-N3-Remote-Joystick/releases/latest)** and download **`N3Joystick.apk`**.
2. Tap the downloaded file to install it *(if Android warns about unknown apps, allow installation from your browser/files app)*.
3. **Recommended if you have DJI Fly installed:** Go to **Phone Settings → Apps → DJI Fly → Open by default → Clear default preferences** (and tap **Force stop**) so DJI Fly doesn't pop up every time you plug in your goggles.

---

### Step 4 — Plug In & Control Your Goggles
1. Turn on your Goggles N3 and **wait ~10 seconds** for them to finish booting.
2. Plug your Android phone into the goggles with a **USB-C data cable** and open **N3 Joystick**.
3. **If the app says *"No USB device seen"* (or DJI Fly tries to open):**
   - Swipe down from the top of your phone screen and tap the **USB notification** (*USB Preferences*).
   - Change **"USB controlled by"** to the other option *(for example, on Google Pixel 10 Pro, selecting **"Connected device"** makes the goggles appear)*.
   - Switch back to **N3 Joystick**, tap **Connect**, and tap **OK** on the USB permission popup.
4. Once the top bar turns green (**Connected to DJI Goggles N3**), put your goggles on and use the phone blindfolded:

| Gesture on phone | Action on goggles |
|---|---|
| **Touch anywhere & pull** Up / Down / Left / Right | Move 5D joystick *(keep holding to scroll; crisp haptic tick on every step)* |
| **Quick tap** anywhere in the middle | **OK** (center press) |
| **Bottom red bar** (feel the bottom edge of your phone) | **Back** *(hold 1.2s until the strong buzz to exit Analog back to O4)* |
| **Two-finger tap** anywhere | **Back** |
| **Phone Volume + / Volume −** buttons | **OK** / **Back** *(physical tactile backup; Vol − is holdable)* |

> **Tip for Analog DVR recording:** While USB is plugged into a phone or PC, the goggles share their SD card over USB, so SD card recording won't start. Use your phone to switch quads, change settings, or launch Analog, then **unplug the USB-C cable before flying/recording**.

---

## Using the Windows PC Joystick Instead

If you just want to control the goggles from a Windows PC (with ADB enabled):
1. Make sure **Python 3** and **ADB** (Android Platform-Tools) are installed.
2. Double-click [`launch.bat`](launch.bat) or run `python n3_joystick.py`.
3. Use **Arrow keys / W A S D** (move), **Enter / Space** (OK), **Esc / Backspace** (Back), or click-and-hold the on-screen buttons.

---

## Technical Details & Building from Source

### How it works
- **Zero UI or `/vendor` mods needed for the joystick:** The app connects directly to the goggles' rooted `adbd` over USB-C using Android's `UsbManager` and ADB `shell,v2,raw:sh`, injecting standard Linux `evdev` events via `sendevent`.
- **Android APK:** ~25 KB pure Java, zero external libraries, keeps screen awake, edge-to-edge safe on Android 15/16, includes a toggleable copyable **Debug Log** (tap **Log** in the top bar).
- **Note on wireless:** The DJI Goggles N3 physically has no Wi-Fi or Bluetooth radio, so phone control requires a USB-C cable (or a separate USB-C Wi-Fi SBC bridge).

### Input mapping (`e3t_zv300` / Goggles N3 & Goggles 3)

| Control | Device | Linux `EV_KEY` code |
|---|---|---|
| Up / Down / Left / Right | `/dev/input/event3` (`omc_keys`) | `103` / `108` / `105` / `106` |
| OK (5D Center) | `/dev/input/event0` (`gpio_keys`) | `28` (`KEY_ENTER`) |
| Back | `/dev/input/event0` (`gpio_keys`) | `158` (`KEY_BACK`) |

### Build the APK locally (no Gradle required)
Requires **JDK 11+** and the **Android SDK** (`build-tools` + `platforms`).

- **Linux / macOS:**
  ```bash
  export ANDROID_HOME=/path/to/android-sdk
  bash android/build_apk.sh
  ```
- **Windows (PowerShell):**
  ```powershell
  powershell -NoProfile -ExecutionPolicy Bypass -File android\build_apk.ps1
  ```

The signed APK is written to `android/N3Joystick.apk`.

### Automated GitHub Actions builds & releases
- Every push and pull request runs [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml) and uploads `N3Joystick.apk` as a workflow artifact.
- Pushing a version tag (e.g. `git tag -a v1.1.0 -m "Release v1.1.0" && git push origin v1.1.0`) automatically builds and publishes a **GitHub Release** with `N3Joystick.apk` attached.
- *(Optional)* To sign CI releases with a consistent key across updates, add repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASS`, `KEY_ALIAS`, and `KEY_PASS`.

---

## Credits & Disclaimer

Built on the open-source DJI Goggles N3 research from [OpenN3Display](https://github.com/nitinbngowda/OpenN3Display) and [OpenDJI](https://github.com/LAP87/OpenDJI). Unofficial community project, not affiliated with DJI — use at your own risk.

Licensed under the [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE).
