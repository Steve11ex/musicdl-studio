from __future__ import annotations

import ctypes
import json
import os
import socket
import sys
import threading
import time
from pathlib import Path
from typing import Optional

import pystray
import requests
import uvicorn
import webview
from PIL import Image

if getattr(sys, "frozen", False):
    APP_DIR = Path(sys.executable).resolve().parent
    RESOURCE_DIR = Path(getattr(sys, "_MEIPASS", APP_DIR))
else:
    APP_DIR = Path(__file__).resolve().parent
    RESOURCE_DIR = APP_DIR

os.chdir(APP_DIR)
if str(APP_DIR) not in sys.path:
    sys.path.insert(0, str(APP_DIR))


def find_free_port(start_port: int = 18765) -> int:
    for port in range(start_port, start_port + 100):
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            try:
                s.bind(("127.0.0.1", port))
                return port
            except OSError:
                continue
    return start_port


def load_tray_image() -> Image.Image:
    ico_path = RESOURCE_DIR / "assets" / "app.ico"
    if ico_path.exists():
        try:
            return Image.open(str(ico_path))
        except Exception:
            pass
    return Image.new("RGBA", (64, 64), (250, 62, 100, 255))


def start_backend(port: int) -> uvicorn.Server:
    from backend.app import app

    config = uvicorn.Config(app, host="127.0.0.1", port=port, log_level="warning")
    server = uvicorn.Server(config)
    thread = threading.Thread(target=server.run, daemon=True)
    thread.start()

    health_url = f"http://127.0.0.1:{port}/api/health"
    for _ in range(80):
        try:
            if requests.get(health_url, timeout=0.5).status_code == 200:
                break
        except Exception:
            time.sleep(0.1)
    return server


class Win32WindowAnimator:
    """Native Windows DWM rounded corners, transition enablement, and silky alpha fades."""

    GWL_EXSTYLE = -20
    WS_EX_LAYERED = 0x00080000
    WS_EX_TOOLWINDOW = 0x00000080
    WS_EX_APPWINDOW = 0x00040000
    LWA_ALPHA = 0x00000002
    DWMWA_TRANSITIONS_FORCEDISABLED = 3
    DWMWA_WINDOW_CORNER_PREFERENCE = 33
    DWMWCP_ROUND = 2

    def __init__(self, title: str) -> None:
        self._title = title
        self._hwnd: int = 0
        self._lock = threading.Lock()
        self._enabled = os.name == "nt"

    def find_hwnd(self, retries: int = 40) -> int:
        if not self._enabled:
            return 0
        if self._hwnd and ctypes.windll.user32.IsWindow(self._hwnd):
            return self._hwnd
        user32 = ctypes.windll.user32
        for _ in range(retries):
            hwnd = user32.FindWindowW(None, self._title)
            if hwnd:
                self._hwnd = hwnd
                return hwnd
            time.sleep(0.05)
        return 0

    def configure_dwm(self) -> None:
        hwnd = self.find_hwnd()
        if not hwnd:
            return
        try:
            dwmapi = ctypes.windll.dwmapi
            # Enable Windows 11 native rounded corners for frameless window
            pref = ctypes.c_int(self.DWMWCP_ROUND)
            dwmapi.DwmSetWindowAttribute(
                hwnd, self.DWMWA_WINDOW_CORNER_PREFERENCE, ctypes.byref(pref), ctypes.sizeof(pref)
            )
            # Ensure native DWM minimize/maximize/restore transitions are enabled
            disable_trans = ctypes.c_int(0)
            dwmapi.DwmSetWindowAttribute(
                hwnd, self.DWMWA_TRANSITIONS_FORCEDISABLED, ctypes.byref(disable_trans), ctypes.sizeof(disable_trans)
            )
        except Exception:
            pass

    def _set_alpha(self, hwnd: int, alpha: int, keep_layered: bool = True) -> None:
        user32 = ctypes.windll.user32
        ex_style = user32.GetWindowLongW(hwnd, self.GWL_EXSTYLE)
        if keep_layered:
            if not (ex_style & self.WS_EX_LAYERED):
                user32.SetWindowLongW(hwnd, self.GWL_EXSTYLE, ex_style | self.WS_EX_LAYERED)
            user32.SetLayeredWindowAttributes(hwnd, 0, max(0, min(255, alpha)), self.LWA_ALPHA)
        else:
            if ex_style & self.WS_EX_LAYERED:
                user32.SetLayeredWindowAttributes(hwnd, 0, 255, self.LWA_ALPHA)
                user32.SetWindowLongW(hwnd, self.GWL_EXSTYLE, ex_style & ~self.WS_EX_LAYERED)

    def fade_in(self, duration_ms: int = 190) -> None:
        if not self._enabled:
            return
        hwnd = self.find_hwnd()
        if not hwnd:
            return
        with self._lock:
            steps = 16
            step_sleep = (duration_ms / 1000.0) / steps
            try:
                for i in range(1, steps + 1):
                    t = i / steps
                    # Cubic ease-out for silky spring-like arrival
                    eased = 1.0 - (1.0 - t) ** 3
                    self._set_alpha(hwnd, int(255 * eased), keep_layered=True)
                    time.sleep(step_sleep)
                # Remove WS_EX_LAYERED after fade completes so WebView2 keeps full GPU fast-path
                self._set_alpha(hwnd, 255, keep_layered=False)
            except Exception:
                pass

    def fade_out(self, duration_ms: int = 135) -> None:
        if not self._enabled:
            return
        hwnd = self.find_hwnd(retries=2)
        if not hwnd:
            return
        with self._lock:
            steps = 12
            step_sleep = (duration_ms / 1000.0) / steps
            try:
                for i in range(1, steps + 1):
                    t = i / steps
                    eased = (1.0 - t) ** 2
                    self._set_alpha(hwnd, int(255 * eased), keep_layered=True)
                    time.sleep(step_sleep)
            except Exception:
                pass

    def configure_tool_overlay(self, alpha: int = 236) -> None:
        """Configure floating desktop lyric window: rounded corners, no taskbar icon, translucent."""
        hwnd = self.find_hwnd(retries=50)
        if not hwnd:
            return
        self.configure_dwm()
        try:
            user32 = ctypes.windll.user32
            ex_style = user32.GetWindowLongW(hwnd, self.GWL_EXSTYLE)
            new_style = (ex_style | self.WS_EX_TOOLWINDOW | self.WS_EX_LAYERED) & ~self.WS_EX_APPWINDOW
            user32.SetWindowLongW(hwnd, self.GWL_EXSTYLE, new_style)
            user32.SetLayeredWindowAttributes(hwnd, 0, max(120, min(255, alpha)), self.LWA_ALPHA)
        except Exception:
            pass

    def restore_opaque(self) -> None:
        if not self._enabled:
            return
        hwnd = self.find_hwnd(retries=2)
        if hwnd:
            try:
                self._set_alpha(hwnd, 255, keep_layered=False)
            except Exception:
                pass


class DesktopBridge:
    def __init__(self, server: uvicorn.Server, port: int, window_title: str = "MusicDL Studio") -> None:
        self._server = server
        self._port = port
        self._window: Optional[webview.Window] = None
        self._lyric_window: Optional[webview.Window] = None
        self._tray: Optional[pystray.Icon] = None
        self._animator = Win32WindowAnimator(window_title)
        self._lyric_animator = Win32WindowAnimator("MusicDL 桌面歌词")
        self._desktop_lyric_open = False
        self._last_lyric_state = ("MusicDL Studio · 桌面歌词已开启", "按住任意空白处可自由拖动位置", "MusicDL Studio", False)
        self._is_maximized = False
        self._quitting = False

    def attach(self, window: webview.Window) -> None:
        self._window = window

    def on_window_shown(self) -> None:
        def _init_fx():
            self._animator.configure_dwm()
            self._animator.fade_in(200)

        threading.Thread(target=_init_fx, daemon=True).start()

    def on_window_closing(self):
        """Intercept native WM_CLOSE (e.g. taskbar right-click Close / Alt+F4) to respect user preference."""
        if self._quitting:
            return True
        try:
            from backend.storage import storage

            pref = storage.get_settings().get("close_action", "ask")
        except Exception:
            pref = "ask"

        if pref == "tray":
            threading.Thread(target=self.hide_to_tray, daemon=True).start()
            return False
        if pref == "exit":
            threading.Thread(target=self.quit_app, daemon=True).start()
            return False

        # "ask": restore window to front if minimized/hidden and trigger in-app close confirmation modal
        def _prompt():
            if self._window:
                try:
                    self._window.show()
                    self._window.restore()
                    self._animator.restore_opaque()
                    self._window.evaluate_js(
                        "window.__handleNativeCloseRequest && window.__handleNativeCloseRequest()"
                    )
                except Exception:
                    pass

        threading.Thread(target=_prompt, daemon=True).start()
        return False

    def start_tray(self) -> None:
        if self._tray is not None:
            return
        menu = pystray.Menu(
            pystray.MenuItem("显示 MusicDL Studio", self._on_tray_show, default=True),
            pystray.MenuItem("开关桌面歌词", self._on_tray_toggle_lyric),
            pystray.MenuItem("退出程序", self._on_tray_quit),
        )
        self._tray = pystray.Icon(
            "MusicDLStudio",
            load_tray_image(),
            "MusicDL Studio",
            menu,
        )
        threading.Thread(target=self._tray.run, daemon=True).start()

    def _on_tray_show(self, icon=None, item=None) -> None:
        if self._window:
            try:
                self._window.show()
                self._window.restore()
                threading.Thread(target=self._animator.fade_in, args=(180,), daemon=True).start()
            except Exception:
                pass

    def _on_tray_toggle_lyric(self, icon=None, item=None) -> None:
        self.toggle_desktop_lyric()

    def _on_tray_quit(self, icon=None, item=None) -> None:
        self.quit_app()

    def _sync_lyric_button_to_main(self) -> None:
        if self._window:
            try:
                flag = "true" if self._desktop_lyric_open else "false"
                self._window.evaluate_js(
                    f"window.__onDesktopLyricState && window.__onDesktopLyricState({flag})"
                )
            except Exception:
                pass

    def _push_lyric_to_overlay(self) -> None:
        if not self._lyric_window or not self._desktop_lyric_open:
            return
        main_line, sub_line, song_meta, is_playing = self._last_lyric_state
        js = (
            f"window.__setDesktopLyric && window.__setDesktopLyric("
            f"{json.dumps(main_line)}, {json.dumps(sub_line)}, "
            f"{json.dumps(song_meta)}, {'true' if is_playing else 'false'})"
        )
        try:
            self._lyric_window.evaluate_js(js)
        except Exception:
            pass

    def _on_lyric_window_shown(self) -> None:
        def _setup():
            self._lyric_animator.configure_tool_overlay(alpha=236)
            self._push_lyric_to_overlay()

        threading.Thread(target=_setup, daemon=True).start()

    def _on_lyric_window_closing(self):
        if self._quitting:
            return True
        self.toggle_desktop_lyric(False)
        return False

    # JS-exposed APIs
    def toggle_desktop_lyric(self, force: Optional[bool] = None) -> bool:
        target = (not self._desktop_lyric_open) if force is None else bool(force)
        if target:
            if self._lyric_window is None:
                # Place bottom-center above Windows taskbar
                win_w, win_h = 760, 96
                pos_x, pos_y = 260, 760
                if os.name == "nt":
                    try:
                        user32 = ctypes.windll.user32
                        sw = user32.GetSystemMetrics(0)
                        sh = user32.GetSystemMetrics(1)
                        pos_x = max(20, (sw - win_w) // 2)
                        pos_y = max(40, sh - win_h - 86)
                    except Exception:
                        pass
                self._lyric_window = webview.create_window(
                    title="MusicDL 桌面歌词",
                    url=f"http://127.0.0.1:{self._port}/desktop-lyric",
                    width=win_w,
                    height=win_h,
                    x=pos_x,
                    y=pos_y,
                    resizable=False,
                    frameless=True,
                    on_top=True,
                    easy_drag=True,
                    background_color="#0d1018",
                    js_api=self,
                )
                self._lyric_window.events.shown += self._on_lyric_window_shown
                self._lyric_window.events.closing += self._on_lyric_window_closing
            else:
                try:
                    self._lyric_window.show()
                    threading.Thread(
                        target=self._lyric_animator.configure_tool_overlay, args=(236,), daemon=True
                    ).start()
                except Exception:
                    pass
            self._desktop_lyric_open = True
            threading.Timer(0.25, self._push_lyric_to_overlay).start()
        else:
            self._desktop_lyric_open = False
            if self._lyric_window is not None:
                try:
                    self._lyric_window.hide()
                except Exception:
                    pass
        self._sync_lyric_button_to_main()
        return self._desktop_lyric_open

    def update_desktop_lyric(
        self,
        main_line: str = "",
        sub_line: str = "",
        song_meta: str = "",
        is_playing: bool = False,
    ) -> bool:
        self._last_lyric_state = (main_line, sub_line, song_meta, bool(is_playing))
        if self._desktop_lyric_open and self._lyric_window is not None:
            self._push_lyric_to_overlay()
        return True

    def desktop_lyric_control(self, action: str) -> bool:
        if not self._window:
            return False
        try:
            self._window.evaluate_js(
                f"window.__desktopLyricControl && window.__desktopLyricControl({json.dumps(action)})"
            )
            return True
        except Exception:
            return False

    def minimize(self) -> bool:
        if self._window:
            self._animator.fade_out(120)
            self._window.minimize()
            # Restore full opacity in background so taskbar restore is immediately visible
            threading.Timer(0.18, self._animator.restore_opaque).start()
        return True

    def toggle_maximize(self) -> bool:
        if not self._window:
            return False
        if self._is_maximized:
            self._window.restore()
            self._is_maximized = False
        else:
            self._window.maximize()
            self._is_maximized = True
        return self._is_maximized

    def hide_to_tray(self) -> bool:
        self.start_tray()
        if self._window:
            self._animator.fade_out(135)
            self._window.hide()
        return True

    def quit_app(self) -> bool:
        if self._quitting:
            return True
        self._quitting = True
        self._animator.fade_out(130)
        if self._lyric_window:
            try:
                self._lyric_window.destroy()
            except Exception:
                pass
        if self._tray:
            try:
                self._tray.stop()
            except Exception:
                pass
        self._server.should_exit = True
        if self._window:
            try:
                self._window.destroy()
            except Exception:
                pass
        os._exit(0)


def main() -> None:
    if os.name == "nt":
        try:
            ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID("MusicDL.Studio.Desktop.1")
        except Exception:
            pass

    port = find_free_port(18765)
    server = start_backend(port)
    bridge = DesktopBridge(server, port=port, window_title="MusicDL Studio")
    url = f"http://127.0.0.1:{port}"

    window = webview.create_window(
        title="MusicDL Studio",
        url=url,
        width=1260,
        height=820,
        min_size=(960, 640),
        background_color="#08090d",
        frameless=True,
        easy_drag=False,
        text_select=False,
        js_api=bridge,
    )
    bridge.attach(window)
    window.events.shown += bridge.on_window_shown
    window.events.closing += bridge.on_window_closing
    bridge.start_tray()

    try:
        webview.start(gui="edgechromium", debug=False)
    finally:
        bridge.quit_app()


if __name__ == "__main__":
    main()
