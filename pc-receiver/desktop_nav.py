from __future__ import annotations

import ctypes
import sys
from typing import Callable, Optional

from protocol import InputPacket

# XUSB button bitmasks matching ViGEm / WifiXInputProtocol
XUSB_DPAD_UP = 0x0001
XUSB_DPAD_DOWN = 0x0002
XUSB_DPAD_LEFT = 0x0004
XUSB_DPAD_RIGHT = 0x0008
XUSB_START = 0x0010
XUSB_BACK = 0x0020
XUSB_L3 = 0x0040
XUSB_R3 = 0x0080
XUSB_LB = 0x0100
XUSB_RB = 0x0200
XUSB_GUIDE = 0x0400
XUSB_A = 0x1000
XUSB_B = 0x2000
XUSB_X = 0x4000
XUSB_Y = 0x8000

# Windows Virtual Key codes
VK_RETURN = 0x0D
VK_ESCAPE = 0x1B
VK_SPACE = 0x20
VK_LEFT = 0x25
VK_UP = 0x26
VK_RIGHT = 0x27
VK_DOWN = 0x28
VK_A = 0x41
VK_D = 0x44
VK_F = 0x46
VK_M = 0x4D
VK_S = 0x53
VK_W = 0x57
VK_LSHIFT = 0xA0
VK_VOLUME_MUTE = 0xAD
VK_MEDIA_PLAY_PAUSE = 0xB3

_INPUT_KEYBOARD = 1
_KEYEVENTF_KEYUP = 0x0002


def _default_win32_send_key(vk: int, is_down: bool) -> None:
    if not sys.platform.startswith("win"):
        return
    try:
        user32 = ctypes.windll.user32

        class KEYBDINPUT(ctypes.Structure):
            _fields_ = [
                ("wVk", ctypes.c_ushort),
                ("wScan", ctypes.c_ushort),
                ("dwFlags", ctypes.c_uint32),
                ("time", ctypes.c_uint32),
                ("dwExtraInfo", ctypes.c_size_t),
            ]

        class INPUT_UNION(ctypes.Union):
            _fields_ = [("ki", KEYBDINPUT)]

        class INPUT(ctypes.Structure):
            _fields_ = [("type", ctypes.c_uint32), ("union", INPUT_UNION)]

        flags = 0 if is_down else _KEYEVENTF_KEYUP
        scan = user32.MapVirtualKeyW(vk, 0)
        inp = INPUT(
            type=_INPUT_KEYBOARD,
            union=INPUT_UNION(
                ki=KEYBDINPUT(wVk=vk, wScan=scan, dwFlags=flags, time=0, dwExtraInfo=0)
            ),
        )
        user32.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))
    except Exception:
        pass


class DesktopNavigator:
    """
    Translates controller inputs into Windows keyboard navigation (YouTube / Browser /
    Desktop) when toggled ON with the Select+Start chord or `--desktop-nav`.
    """

    STICK_THRESHOLD = 18000

    def __init__(
        self,
        initially_enabled: bool = False,
        send_key: Optional[Callable[[int, bool], None]] = None,
        on_mode_changed: Optional[Callable[[bool], None]] = None,
    ) -> None:
        self.enabled: bool = initially_enabled
        self._send_key = send_key or _default_win32_send_key
        self._on_mode_changed = on_mode_changed
        self._chord_latched: bool = False
        self._chord_release_suppressed: bool = False
        self._active_vks: set[int] = set()

    def release_all(self) -> None:
        try:
            for vk in list(self._active_vks):
                self._send_key(vk, False)
        finally:
            self._active_vks.clear()

    def reset(self) -> None:
        self.release_all()
        self._chord_latched = False
        self._chord_release_suppressed = False

    def _sync_vk(self, vk: int, pressed: bool) -> None:
        if pressed and vk not in self._active_vks:
            self._active_vks.add(vk)
            self._send_key(vk, True)
        elif not pressed and vk in self._active_vks:
            self._active_vks.discard(vk)
            self._send_key(vk, False)

    def process_packet(self, packet: InputPacket) -> bool:
        """
        Process a controller packet. Returns True when Desktop/YouTube Navigation mode is
        currently consuming the packet (caller should keep virtual gamepad neutral).
        """
        chord_mask = XUSB_BACK | XUSB_START
        chord_active = (packet.buttons & chord_mask) == chord_mask
        if chord_active:
            if not self._chord_latched:
                self._chord_latched = True
                if self._active_vks:
                    self.release_all()
            return self.enabled
        elif self._chord_latched:
            self._chord_latched = False
            self.enabled = not self.enabled
            self._chord_release_suppressed = (packet.buttons & chord_mask) != 0
            if not self.enabled:
                self.release_all()
            if self._on_mode_changed is not None:
                self._on_mode_changed(self.enabled)
            return self.enabled or self._chord_release_suppressed

        if self._chord_release_suppressed:
            if (packet.buttons & chord_mask) == 0:
                self._chord_release_suppressed = False
            elif not self.enabled:
                # Hold ViGEm neutral until both chord buttons are released so Back/Start cannot leak into games
                return True

        if not self.enabled:
            if self._active_vks:
                self.release_all()
            return False

        gas_trigger = packet.rt >= 45
        brake_trigger = packet.lt >= 45
        up = ((packet.buttons & XUSB_DPAD_UP) != 0) or packet.ly > self.STICK_THRESHOLD or gas_trigger
        down = ((packet.buttons & XUSB_DPAD_DOWN) != 0) or packet.ly < -self.STICK_THRESHOLD or brake_trigger
        left = ((packet.buttons & XUSB_DPAD_LEFT) != 0) or packet.lx < -self.STICK_THRESHOLD
        right = ((packet.buttons & XUSB_DPAD_RIGHT) != 0) or packet.lx > self.STICK_THRESHOLD

        self._sync_vk(VK_UP, up)
        self._sync_vk(VK_DOWN, down)
        self._sync_vk(VK_LEFT, left)
        self._sync_vk(VK_RIGHT, right)
        self._sync_vk(VK_W, up)
        self._sync_vk(VK_S, down)
        self._sync_vk(VK_A, left)
        self._sync_vk(VK_D, right)
        self._sync_vk(VK_SPACE, ((packet.buttons & XUSB_A) != 0) or ((packet.buttons & XUSB_RB) != 0))
        self._sync_vk(VK_LSHIFT, (packet.buttons & XUSB_LB) != 0)
        self._sync_vk(VK_ESCAPE, (packet.buttons & XUSB_B) != 0)
        self._sync_vk(VK_F, (packet.buttons & XUSB_X) != 0)
        self._sync_vk(VK_RETURN, (packet.buttons & XUSB_Y) != 0)
        self._sync_vk(VK_M, (packet.buttons & XUSB_GUIDE) != 0)
        return True
