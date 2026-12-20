"""DJI Goggles N3 — Windows Virtual 5D Joystick Controller (via ADB sendevent).

Controls:
  - Arrow keys or W/A/S/D : 5D Joystick Up / Down / Left / Right (/dev/input/event3)
  - Enter or Space        : 5D Center / OK (/dev/input/event0)
  - Backspace or Esc      : Back button (/dev/input/event0)
  - Mouse on GUI buttons  : Supports press-and-hold (e.g. hold Back)
"""

from __future__ import annotations

import glob
import os
from pathlib import Path
import shutil
import subprocess
import threading
import tkinter as tk
from tkinter import ttk

# Verified DJI Goggles N3 (e3t_zv300) Linux input mappings
KEYS: dict[str, tuple[str, int]] = {
    "UP":    ("/dev/input/event3", 103),
    "DOWN":  ("/dev/input/event3", 108),
    "LEFT":  ("/dev/input/event3", 105),
    "RIGHT": ("/dev/input/event3", 106),
    "OK":    ("/dev/input/event0", 28),
    "BACK":  ("/dev/input/event0", 158),
}


def find_adb() -> str:
    found = shutil.which("adb")
    if found:
        return found
    local_app = os.environ.get("LOCALAPPDATA", "")
    if local_app:
        sdk_adb = Path(local_app) / "Android" / "Sdk" / "platform-tools" / "adb.exe"
        if sdk_adb.is_file():
            return str(sdk_adb)
        for pat in (
            os.path.join(local_app, "Microsoft", "WinGet", "Packages", "Google.PlatformTools*", "platform-tools", "adb.exe"),
        ):
            matches = sorted(glob.glob(pat), reverse=True)
            if matches:
                return matches[0]
    return "adb"


class AdbInputSession:
    """Maintains a persistent `adb shell` stdin pipe for low-latency sendevent calls."""

    def __init__(self, adb_path: str) -> None:
        self.adb_path = adb_path
        self._lock = threading.Lock()
        self._proc: subprocess.Popen[str] | None = None
        self.serial: str = ""

    def _no_window_flags(self) -> int:
        return getattr(subprocess, "CREATE_NO_WINDOW", 0)

    def connect(self) -> tuple[bool, str]:
        with self._lock:
            self._close_locked()
            try:
                res = subprocess.run(
                    [self.adb_path, "devices"],
                    capture_output=True,
                    text=True,
                    timeout=8,
                    creationflags=self._no_window_flags(),
                )
            except FileNotFoundError:
                return False, f"adb.exe not found ({self.adb_path})"
            except Exception as exc:
                return False, f"ADB error: {exc}"

            devices = []
            for line in res.stdout.splitlines()[1:]:
                parts = line.strip().split()
                if len(parts) >= 2 and parts[1] == "device":
                    devices.append(parts[0])

            if not devices:
                return False, "No ADB device found (is N3 connected with ADB enabled?)"

            # Prefer the N3's default serial if multiple ADB devices are attached
            self.serial = "987654321ABCDEF" if "987654321ABCDEF" in devices else devices[0]
            try:
                self._proc = subprocess.Popen(
                    [self.adb_path, "-s", self.serial, "shell"],
                    stdin=subprocess.PIPE,
                    stdout=subprocess.DEVNULL,
                    stderr=subprocess.DEVNULL,
                    text=True,
                    bufsize=1,
                    creationflags=self._no_window_flags(),
                )
            except Exception as exc:
                return False, f"Failed to open adb shell: {exc}"

            return True, f"Connected ({self.serial})"

    def is_connected(self) -> bool:
        with self._lock:
            return self._proc is not None and self._proc.poll() is None

    def send_cmd(self, cmd: str) -> bool:
        with self._lock:
            if self._proc is None or self._proc.poll() is not None or self._proc.stdin is None:
                return False
            try:
                self._proc.stdin.write(cmd + "\n")
                self._proc.stdin.flush()
                return True
            except OSError:
                self._close_locked()
                return False

    def key_down(self, action: str) -> bool:
        dev, code = KEYS[action]
        return self.send_cmd(f"sendevent {dev} 1 {code} 1; sendevent {dev} 0 0 0")

    def key_up(self, action: str) -> bool:
        dev, code = KEYS[action]
        return self.send_cmd(f"sendevent {dev} 1 {code} 0; sendevent {dev} 0 0 0")

    def key_tap(self, action: str, hold_us: int = 60000) -> bool:
        dev, code = KEYS[action]
        return self.send_cmd(
            f"sendevent {dev} 1 {code} 1; sendevent {dev} 0 0 0; "
            f"usleep {hold_us}; "
            f"sendevent {dev} 1 {code} 0; sendevent {dev} 0 0 0"
        )

    def _close_locked(self) -> None:
        if self._proc is not None:
            try:
                self._proc.terminate()
            except Exception:
                pass
            self._proc = None

    def close(self) -> None:
        with self._lock:
            self._close_locked()


class JoystickApp:
    BG = "#16181d"
    PANEL = "#20242c"
    BTN = "#2b313c"
    BTN_ACTIVE = "#3f7ee8"
    BTN_OK = "#2d6cdf"
    BTN_BACK = "#4b3035"
    BTN_BACK_ACTIVE = "#a8384a"
    FG = "#eef1f6"
    MUTED = "#8d96a5"
    GREEN = "#4cc38a"
    RED = "#e56b6f"

    def __init__(self, root: tk.Tk) -> None:
        self.root = root
        self.root.title("DJI Goggles N3 — Virtual Joystick")
        self.root.configure(bg=self.BG)
        self.root.resizable(False, False)

        self.session = AdbInputSession(find_adb())
        self._held_mouse_action: str | None = None
        self._buttons: dict[str, tk.Button] = {}

        self._build_ui()
        self._bind_keyboard()
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)
        self.reconnect()

    def _build_ui(self) -> None:
        top = tk.Frame(self.root, bg=self.PANEL, padx=14, pady=10)
        top.pack(fill="x")

        self.status_dot = tk.Label(top, text="●", bg=self.PANEL, fg=self.MUTED, font=("Segoe UI", 11))
        self.status_dot.pack(side="left")
        self.status_lbl = tk.Label(top, text="Connecting...", bg=self.PANEL, fg=self.FG, font=("Segoe UI", 10, "bold"))
        self.status_lbl.pack(side="left", padx=(6, 12))

        tk.Button(
            top,
            text="Reconnect",
            command=self.reconnect,
            bg=self.BTN,
            fg=self.FG,
            activebackground=self.BTN_ACTIVE,
            activeforeground="#ffffff",
            relief="flat",
            padx=10,
            pady=3,
            font=("Segoe UI", 9),
            cursor="hand2",
        ).pack(side="right")

        pad = tk.Frame(self.root, bg=self.BG, padx=24, pady=20)
        pad.pack()

        # 3x3 D-pad grid
        self._make_btn(pad, "UP",    "▲\nUp",    0, 1, self.BTN, self.BTN_ACTIVE)
        self._make_btn(pad, "LEFT",  "◀\nLeft",  1, 0, self.BTN, self.BTN_ACTIVE)
        self._make_btn(pad, "OK",    "●\nOK",    1, 1, self.BTN_OK, self.BTN_ACTIVE)
        self._make_btn(pad, "RIGHT", "▶\nRight", 1, 2, self.BTN, self.BTN_ACTIVE)
        self._make_btn(pad, "DOWN",  "▼\nDown",  2, 1, self.BTN, self.BTN_ACTIVE)

        # Back row (tap or hold)
        bottom = tk.Frame(self.root, bg=self.BG, padx=24)
        bottom.pack(fill="x", pady=(0, 14))

        back_btn = tk.Button(
            bottom,
            text="↩  Back  (Esc / Backspace) — holdable",
            bg=self.BTN_BACK,
            fg=self.FG,
            activebackground=self.BTN_BACK_ACTIVE,
            activeforeground="#ffffff",
            relief="flat",
            height=2,
            font=("Segoe UI", 10, "bold"),
            cursor="hand2",
        )
        back_btn.pack(fill="x")
        back_btn.bind("<ButtonPress-1>", lambda _e: self._mouse_down("BACK"))
        back_btn.bind("<ButtonRelease-1>", lambda _e: self._mouse_up("BACK"))
        self._buttons["BACK"] = back_btn

        self.last_lbl = tk.Label(
            self.root,
            text="Keys: Arrows / WASD · Enter / Space = OK · Esc / Backspace = Back",
            bg=self.BG,
            fg=self.MUTED,
            font=("Segoe UI", 8),
            pady=8,
        )
        self.last_lbl.pack()

    def _make_btn(self, parent: tk.Frame, action: str, label: str, row: int, col: int, bg: str, active_bg: str) -> None:
        btn = tk.Button(
            parent,
            text=label,
            width=8,
            height=3,
            bg=bg,
            fg=self.FG,
            activebackground=active_bg,
            activeforeground="#ffffff",
            relief="flat",
            font=("Segoe UI", 11, "bold"),
            cursor="hand2",
        )
        btn.grid(row=row, column=col, padx=6, pady=6)
        btn.bind("<ButtonPress-1>", lambda _e, a=action: self._mouse_down(a))
        btn.bind("<ButtonRelease-1>", lambda _e, a=action: self._mouse_up(a))
        self._buttons[action] = btn

    def _bind_keyboard(self) -> None:
        key_map = {
            "<Up>": "UP", "<w>": "UP", "<W>": "UP",
            "<Down>": "DOWN", "<s>": "DOWN", "<S>": "DOWN",
            "<Left>": "LEFT", "<a>": "LEFT", "<A>": "LEFT",
            "<Right>": "RIGHT", "<d>": "RIGHT", "<D>": "RIGHT",
            "<Return>": "OK", "<space>": "OK",
            "<BackSpace>": "BACK", "<Escape>": "BACK",
        }
        for seq, action in key_map.items():
            self.root.bind(seq, lambda _e, a=action: self._keyboard_tap(a))

    def _flash_button(self, action: str) -> None:
        btn = self._buttons.get(action)
        if not btn:
            return
        orig = self.BTN_OK if action == "OK" else (self.BTN_BACK if action == "BACK" else self.BTN)
        hi = self.BTN_BACK_ACTIVE if action == "BACK" else self.BTN_ACTIVE
        btn.configure(bg=hi)
        self.root.after(110, lambda: btn.configure(bg=orig))

    def _mouse_down(self, action: str) -> None:
        self._held_mouse_action = action
        ok = self.session.key_down(action)
        self._report_send(action, "down", ok)

    def _mouse_up(self, action: str) -> None:
        if self._held_mouse_action == action:
            self._held_mouse_action = None
        ok = self.session.key_up(action)
        self._report_send(action, "up", ok)

    def _keyboard_tap(self, action: str) -> None:
        self._flash_button(action)
        ok = self.session.key_tap(action)
        self._report_send(action, "tap", ok)

    def _report_send(self, action: str, kind: str, ok: bool) -> None:
        if ok:
            self.last_lbl.configure(text=f"Sent: {action} ({kind})", fg=self.MUTED)
        else:
            self.status_dot.configure(fg=self.RED)
            self.status_lbl.configure(text="Disconnected")
            self.last_lbl.configure(text="Not connected — click Reconnect", fg=self.RED)

    def reconnect(self) -> None:
        self.status_dot.configure(fg=self.MUTED)
        self.status_lbl.configure(text="Connecting...")

        def worker() -> None:
            ok, msg = self.session.connect()
            self.root.after(0, lambda: self._on_connect_result(ok, msg))

        threading.Thread(target=worker, daemon=True).start()

    def _on_connect_result(self, ok: bool, msg: str) -> None:
        self.status_dot.configure(fg=self.GREEN if ok else self.RED)
        self.status_lbl.configure(text=msg)
        if ok:
            self.last_lbl.configure(
                text="Ready! Arrows / WASD · Enter / Space = OK · Esc / Backspace = Back",
                fg=self.MUTED,
            )

    def _on_close(self) -> None:
        self.session.close()
        self.root.destroy()


def main() -> None:
    root = tk.Tk()
    JoystickApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
