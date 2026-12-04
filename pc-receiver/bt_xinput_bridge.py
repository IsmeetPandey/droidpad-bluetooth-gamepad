from __future__ import annotations

import ctypes
from dataclasses import dataclass
import sys
import threading
import time
from typing import Callable, Optional

import desktop_nav as dnav
from protocol import FLAG_INPUT, InputPacket

_MICROSOFT_VID = 0x045E
_XBOX360_PID = 0x028E
_JOYCAPS_HASPOV = 0x0010
_JOY_RETURNALL = 0x000000FF
_JOYERR_NOERROR = 0
_JOY_POVCENTERED = 0xFFFF


@dataclass(frozen=True)
class WinmmDeviceCaps:
    joy_id: int
    mid: int
    pid: int
    name: str
    num_buttons: int
    num_axes: int
    has_pov: bool
    x_range: tuple[int, int] = (0, 65535)
    y_range: tuple[int, int] = (0, 65535)
    z_range: tuple[int, int] = (0, 65535)
    r_range: tuple[int, int] = (0, 65535)
    u_range: tuple[int, int] = (0, 65535)
    v_range: tuple[int, int] = (0, 65535)


def is_eligible_droidpad_bt_device(caps: WinmmDeviceCaps) -> bool:
    """
    Match DroidPad's Bluetooth HID DirectInput device while strictly excluding Microsoft
    XInput/ViGEmBus controllers (`VID_045E`) to guarantee zero feedback loop or mirroring.
    """
    if caps.mid == _MICROSOFT_VID:
        return False
    if "Xbox 360 For Windows" in caps.name:
        return False
    return caps.num_buttons >= 14 and caps.num_axes >= 4 and caps.has_pov


def _normalize_axis_bounds(raw_val: int, axis_range: tuple[int, int]) -> float:
    lo, hi = int(axis_range[0]), int(axis_range[1])
    if hi <= lo:
        lo, hi = 0, 65535
    clamped = max(lo, min(hi, int(raw_val)))
    return ((clamped - lo) / float(hi - lo)) * 2.0 - 1.0


def _winmm_axis_to_xinput_x(raw_u16: int, axis_range: tuple[int, int] = (0, 65535)) -> int:
    norm = _normalize_axis_bounds(raw_u16, axis_range)
    val = int(round(norm * 32767))
    if abs(val) < 1200:
        return 0
    return max(-32767, min(32767, val))


def _winmm_axis_to_xinput_y(raw_u16: int, axis_range: tuple[int, int] = (0, 65535)) -> int:
    return -_winmm_axis_to_xinput_x(raw_u16, axis_range)


def _winmm_trigger_to_byte(raw_u16: int, axis_range: tuple[int, int] = (0, 65535)) -> int:
    lo, hi = int(axis_range[0]), int(axis_range[1])
    if hi <= lo:
        lo, hi = 0, 65535
    clamped = max(lo, min(hi, int(raw_u16)))
    val = int(round(((clamped - lo) / float(hi - lo)) * 255.0))
    return max(0, min(255, val))


def _map_winmm_pov_to_xusb(pov: int) -> int:
    if pov == _JOY_POVCENTERED or pov < 0 or pov > 36000:
        return 0
    sector = int(((pov / 100.0) + 22.5) // 45.0) % 8
    mapping = (
        dnav.XUSB_DPAD_UP,
        dnav.XUSB_DPAD_UP | dnav.XUSB_DPAD_RIGHT,
        dnav.XUSB_DPAD_RIGHT,
        dnav.XUSB_DPAD_DOWN | dnav.XUSB_DPAD_RIGHT,
        dnav.XUSB_DPAD_DOWN,
        dnav.XUSB_DPAD_DOWN | dnav.XUSB_DPAD_LEFT,
        dnav.XUSB_DPAD_LEFT,
        dnav.XUSB_DPAD_UP | dnav.XUSB_DPAD_LEFT,
    )
    return mapping[sector]


def map_winmm_state_to_input_packet(
    seq: int,
    x_pos: int,
    y_pos: int,
    z_pos: int,
    r_pos: int,
    u_pos: int,
    v_pos: int,
    pov: int,
    buttons: int,
    x_range: tuple[int, int] = (0, 65535),
    y_range: tuple[int, int] = (0, 65535),
    z_range: tuple[int, int] = (0, 65535),
    r_range: tuple[int, int] = (0, 65535),
    u_range: tuple[int, int] = (0, 65535),
    v_range: tuple[int, int] = (0, 65535),
    num_axes: int = 6,
) -> InputPacket:
    """
    Convert Windows `winmm.joyGetPosEx` state from DroidPad's 9-byte Bluetooth HID
    report (Buttons 1..16, Hat, X/Y/Z/Rz sticks, Brake/Accel triggers) into an Xbox `InputPacket`.
    """
    xusb = _map_winmm_pov_to_xusb(pov)
    if buttons & (1 << 0):
        xusb |= dnav.XUSB_A
    if buttons & (1 << 1):
        xusb |= dnav.XUSB_B
    if buttons & (1 << 2):
        xusb |= dnav.XUSB_X
    if buttons & (1 << 3):
        xusb |= dnav.XUSB_Y
    if buttons & (1 << 4):
        xusb |= dnav.XUSB_LB
    if buttons & (1 << 5):
        xusb |= dnav.XUSB_RB
    if buttons & (1 << 8):
        xusb |= dnav.XUSB_BACK
    if buttons & (1 << 9):
        xusb |= dnav.XUSB_START
    if buttons & (1 << 10):
        xusb |= dnav.XUSB_L3
    if buttons & (1 << 11):
        xusb |= dnav.XUSB_R3
    if buttons & (1 << 12):
        xusb |= dnav.XUSB_GUIDE

    lt = _winmm_trigger_to_byte(u_pos, u_range) if (num_axes >= 6 and u_range[1] > u_range[0]) else 0
    rt = _winmm_trigger_to_byte(v_pos, v_range) if (num_axes >= 6 and v_range[1] > v_range[0]) else 0
    if lt == 0 and (buttons & (1 << 6)):
        lt = 255
    if rt == 0 and (buttons & (1 << 7)):
        rt = 255

    return InputPacket(
        version=2,
        flags=FLAG_INPUT,
        seq=seq,
        buttons=xusb,
        lx=_winmm_axis_to_xinput_x(x_pos, x_range),
        ly=_winmm_axis_to_xinput_y(y_pos, y_range),
        rx=_winmm_axis_to_xinput_x(z_pos, z_range),
        ry=_winmm_axis_to_xinput_y(r_pos, r_range),
        lt=lt,
        rt=rt,
    )


class WinmmBluetoothBridge:
    """
    Polls a connected Bluetooth DirectInput HID gamepad via Windows `winmm.dll` and forwards
    live frames at ~120 Hz into the XInput backend (Plan B zero-Wi-Fi Bluetooth bridge).
    """

    def __init__(
        self,
        on_packet: Callable[[InputPacket], None],
        on_disconnect: Optional[Callable[[], None]] = None,
        on_connected: Optional[Callable[[WinmmDeviceCaps], None]] = None,
        poll_interval_sec: float = 1.0 / 120.0,
    ) -> None:
        self._on_packet = on_packet
        self._on_disconnect = on_disconnect
        self._on_connected = on_connected
        self._poll_interval_sec = poll_interval_sec
        self._stop_event = threading.Event()
        self._thread: Optional[threading.Thread] = None

    def start(self) -> None:
        if not sys.platform.startswith("win"):
            return
        if self._thread is not None and self._thread.is_alive():
            return
        self._stop_event.clear()
        self._thread = threading.Thread(target=self._run_loop, name="DroidPad-BtWinmmBridge", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None:
            self._thread.join(timeout=1.0)
            self._thread = None

    def _run_loop(self) -> None:
        winmm = ctypes.windll.winmm

        class JOYCAPSW(ctypes.Structure):
            _fields_ = [
                ("wMid", ctypes.c_ushort),
                ("wPid", ctypes.c_ushort),
                ("szPname", ctypes.c_wchar * 32),
                ("wXmin", ctypes.c_uint32),
                ("wXmax", ctypes.c_uint32),
                ("wYmin", ctypes.c_uint32),
                ("wYmax", ctypes.c_uint32),
                ("wZmin", ctypes.c_uint32),
                ("wZmax", ctypes.c_uint32),
                ("wNumButtons", ctypes.c_uint32),
                ("wPeriodMin", ctypes.c_uint32),
                ("wPeriodMax", ctypes.c_uint32),
                ("wRmin", ctypes.c_uint32),
                ("wRmax", ctypes.c_uint32),
                ("wUmin", ctypes.c_uint32),
                ("wUmax", ctypes.c_uint32),
                ("wVmin", ctypes.c_uint32),
                ("wVmax", ctypes.c_uint32),
                ("wCaps", ctypes.c_uint32),
                ("wMaxAxes", ctypes.c_uint32),
                ("wNumAxes", ctypes.c_uint32),
                ("wMaxButtons", ctypes.c_uint32),
                ("szRegKey", ctypes.c_wchar * 32),
                ("szOEMVxD", ctypes.c_wchar * 260),
            ]

        class JOYINFOEX(ctypes.Structure):
            _fields_ = [
                ("dwSize", ctypes.c_uint32),
                ("dwFlags", ctypes.c_uint32),
                ("dwXpos", ctypes.c_uint32),
                ("dwYpos", ctypes.c_uint32),
                ("dwZpos", ctypes.c_uint32),
                ("dwRpos", ctypes.c_uint32),
                ("dwUpos", ctypes.c_uint32),
                ("dwVpos", ctypes.c_uint32),
                ("dwButtons", ctypes.c_uint32),
                ("dwButtonNumber", ctypes.c_uint32),
                ("dwPOV", ctypes.c_uint32),
                ("dwReserved1", ctypes.c_uint32),
                ("dwReserved2", ctypes.c_uint32),
            ]

        active_caps: Optional[WinmmDeviceCaps] = None
        seq = 1
        try:
            while not self._stop_event.is_set():
                if active_caps is None:
                    num_devs = int(winmm.joyGetNumDevs())
                    info = JOYINFOEX(dwSize=ctypes.sizeof(JOYINFOEX), dwFlags=_JOY_RETURNALL)
                    caps_struct = JOYCAPSW()
                    for jid in range(min(num_devs, 16)):
                        if winmm.joyGetDevCapsW(jid, ctypes.byref(caps_struct), ctypes.sizeof(JOYCAPSW)) != _JOYERR_NOERROR:
                            continue
                        candidate = WinmmDeviceCaps(
                            joy_id=jid,
                            mid=int(caps_struct.wMid),
                            pid=int(caps_struct.wPid),
                            name=str(caps_struct.szPname),
                            num_buttons=int(caps_struct.wNumButtons),
                            num_axes=int(caps_struct.wNumAxes),
                            has_pov=(int(caps_struct.wCaps) & _JOYCAPS_HASPOV) != 0,
                            x_range=(int(caps_struct.wXmin), int(caps_struct.wXmax)),
                            y_range=(int(caps_struct.wYmin), int(caps_struct.wYmax)),
                            z_range=(int(caps_struct.wZmin), int(caps_struct.wZmax)),
                            r_range=(int(caps_struct.wRmin), int(caps_struct.wRmax)),
                            u_range=(int(caps_struct.wUmin), int(caps_struct.wUmax)),
                            v_range=(int(caps_struct.wVmin), int(caps_struct.wVmax)),
                        )
                        if not is_eligible_droidpad_bt_device(candidate):
                            continue
                        if winmm.joyGetPosEx(jid, ctypes.byref(info)) == _JOYERR_NOERROR:
                            active_caps = candidate
                            if self._on_connected is not None:
                                self._on_connected(candidate)
                            break
                    if active_caps is None:
                        self._stop_event.wait(0.75)
                        continue

                info = JOYINFOEX(dwSize=ctypes.sizeof(JOYINFOEX), dwFlags=_JOY_RETURNALL)
                if winmm.joyGetPosEx(active_caps.joy_id, ctypes.byref(info)) != _JOYERR_NOERROR:
                    active_caps = None
                    if self._on_disconnect is not None:
                        self._on_disconnect()
                    self._stop_event.wait(0.5)
                    continue

                pkt = map_winmm_state_to_input_packet(
                    seq=seq,
                    x_pos=int(info.dwXpos),
                    y_pos=int(info.dwYpos),
                    z_pos=int(info.dwZpos),
                    r_pos=int(info.dwRpos),
                    u_pos=int(info.dwUpos),
                    v_pos=int(info.dwVpos),
                    pov=int(info.dwPOV),
                    buttons=int(info.dwButtons),
                    x_range=active_caps.x_range,
                    y_range=active_caps.y_range,
                    z_range=active_caps.z_range,
                    r_range=active_caps.r_range,
                    u_range=active_caps.u_range,
                    v_range=active_caps.v_range,
                    num_axes=active_caps.num_axes,
                )
                seq += 1
                self._on_packet(pkt)
                self._stop_event.wait(self._poll_interval_sec)
        finally:
            if active_caps is not None and self._on_disconnect is not None:
                active_caps = None
                self._on_disconnect()
