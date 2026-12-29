"""PC <-> Phone live audio streaming (WASAPI Loopback / PipeWire -> streaming WAV, and Phone Mic -> PC winmm/PipeWire)."""
from __future__ import annotations

import array
import ctypes
import ctypes.wintypes as wintypes
import os
import shutil
import struct
import subprocess
import threading
import time
import uuid

MAX_MIC_CHUNK_BYTES = 262144

# Optional test overrides
_PCM_SOURCE_OVERRIDE = None
_MIC_WRITE_OVERRIDE = None


class _GUID(ctypes.Structure):
    _fields_ = [
        ("Data1", ctypes.c_uint32),
        ("Data2", ctypes.c_uint16),
        ("Data3", ctypes.c_uint16),
        ("Data4", ctypes.c_ubyte * 8),
    ]

    @classmethod
    def from_str(cls, text: str) -> "_GUID":
        u = uuid.UUID(text)
        d1, d2, d3 = u.fields[:3]
        return cls(d1, d2, d3, (ctypes.c_ubyte * 8)(*u.bytes[8:]))


def _vtable_func(obj_ptr: ctypes.c_void_p, slot: int, restype, *argtypes):
    vtbl = ctypes.cast(obj_ptr, ctypes.POINTER(ctypes.POINTER(ctypes.c_void_p))).contents
    fn_type = ctypes.WINFUNCTYPE(restype, ctypes.c_void_p, *argtypes)
    return fn_type(vtbl[slot])


def build_streaming_wav_header(sample_rate: int = 24000, channels: int = 1, bits_per_sample: int = 16) -> bytes:
    """Build a standard 44-byte RIFF/WAVE PCM header suitable for continuous HTTP streaming."""
    sr = max(8000, min(48000, int(sample_rate)))
    ch = max(1, min(2, int(channels)))
    bps = 16 if int(bits_per_sample) != 8 else 8
    block_align = ch * (bps // 8)
    byte_rate = sr * block_align
    data_size = 0x7FFFF000
    riff_size = data_size + 36
    return struct.pack(
        "<4sI4s4sIHHIIHH4sI",
        b"RIFF",
        riff_size,
        b"WAVE",
        b"fmt ",
        16,
        1,  # PCM
        ch,
        sr,
        byte_rate,
        block_align,
        bps,
        b"data",
        data_size,
    )


def get_audio_stream_capabilities() -> dict:
    """Report PC loopback & phone-mic playback capabilities without blocking."""
    if os.name == "nt":
        loopback_ok, loopback_method = True, "wasapi_loopback"
        mic_ok, mic_method = True, "winmm_waveout"
    else:
        if shutil.which("pw-cat"):
            loopback_ok, loopback_method = True, "pipewire"
            mic_ok, mic_method = True, "pipewire"
        elif shutil.which("parec") and shutil.which("pacat"):
            loopback_ok, loopback_method = True, "pulseaudio"
            mic_ok, mic_method = True, "pulseaudio"
        else:
            loopback_ok = bool(shutil.which("parec"))
            loopback_method = "pulseaudio" if loopback_ok else "none"
            mic_ok = bool(shutil.which("pacat") or shutil.which("aplay"))
            mic_method = "pulseaudio" if shutil.which("pacat") else ("alsa" if shutil.which("aplay") else "none")
    return {
        "ok": True,
        "loopback_available": loopback_ok,
        "loopback_method": loopback_method,
        "mic_playback_available": mic_ok,
        "mic_method": mic_method,
        "stream_sample_rate": 24000,
        "stream_channels": 1,
        "mic_sample_rate": 16000,
        "mic_channels": 1,
        "format": "s16le",
    }


def _convert_frames_to_s16le(
    raw_bytes: bytes,
    src_rate: int,
    src_ch: int,
    src_bits: int,
    is_float: bool,
    dst_rate: int,
    dst_ch: int,
) -> bytes:
    """Convert interleaved float32 or int16 PCM buffer to target sample rate / channels s16le."""
    if not raw_bytes or src_ch <= 0 or src_rate <= 0:
        return b""
    frame_bytes = src_ch * (src_bits // 8)
    if frame_bytes <= 0:
        return b""
    n_frames = len(raw_bytes) // frame_bytes
    if n_frames <= 0:
        return b""

    if is_float and src_bits == 32:
        f_arr = array.array("f")
        f_arr.frombytes(raw_bytes[: n_frames * frame_bytes])
        samples = f_arr
        scale = 32767.0
    elif src_bits == 16:
        i_arr = array.array("h")
        i_arr.frombytes(raw_bytes[: n_frames * frame_bytes])
        samples = i_arr
        scale = 1.0
    else:
        return b""

    out = array.array("h")
    ratio = src_rate / float(dst_rate)
    dst_frames = max(1, int(n_frames / ratio))
    for i in range(dst_frames):
        src_idx = min(n_frames - 1, int(i * ratio))
        base = src_idx * src_ch
        if dst_ch == 1:
            acc = 0.0
            for c in range(src_ch):
                acc += float(samples[base + c])
            v = int((acc / src_ch) * scale)
            if v > 32767:
                v = 32767
            elif v < -32768:
                v = -32768
            out.append(v)
        else:
            left = int(float(samples[base]) * scale)
            right = int(float(samples[base + (1 if src_ch > 1 else 0)]) * scale)
            out.append(32767 if left > 32767 else (-32768 if left < -32768 else left))
            out.append(32767 if right > 32767 else (-32768 if right < -32768 else right))
    return out.tobytes()


def _iter_wasapi_loopback(sample_rate: int, channels: int, chunk_ms: int, stop_event: threading.Event | None):
    clsid_enum = _GUID.from_str("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    iid_enum = _GUID.from_str("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    iid_client = _GUID.from_str("{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}")
    iid_capture = _GUID.from_str("{C8ADBD64-E71E-48A0-A4DE-185C395CD317}")
    subfmt_float = bytes(uuid.UUID("{00000003-0000-0010-8000-00AA00389B71}").bytes_le)

    ole32 = ctypes.windll.ole32
    ole32.CoInitializeEx(None, 0)
    ole32.CoTaskMemFree.argtypes = [ctypes.c_void_p]

    enum_ptr = ctypes.c_void_p()
    dev_ptr = ctypes.c_void_p()
    client_ptr = ctypes.c_void_p()
    cap_ptr = ctypes.c_void_p()
    mix_fmt_ptr = ctypes.c_void_p()
    started = False
    try:
        if ole32.CoCreateInstance(ctypes.byref(clsid_enum), None, 23, ctypes.byref(iid_enum), ctypes.byref(enum_ptr)) != 0:
            raise RuntimeError("WASAPI IMMDeviceEnumerator failed")
        get_ep = _vtable_func(enum_ptr, 4, ctypes.c_long, ctypes.c_uint, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p))
        if get_ep(enum_ptr, 0, 0, ctypes.byref(dev_ptr)) != 0 or not dev_ptr.value:
            raise RuntimeError("No default audio render endpoint")
        activate = _vtable_func(
            dev_ptr, 3, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.c_uint32, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)
        )
        if activate(dev_ptr, ctypes.byref(iid_client), 23, None, ctypes.byref(client_ptr)) != 0 or not client_ptr.value:
            raise RuntimeError("IAudioClient activation failed")
        get_mix = _vtable_func(client_ptr, 8, ctypes.c_long, ctypes.POINTER(ctypes.c_void_p))
        if get_mix(client_ptr, ctypes.byref(mix_fmt_ptr)) != 0 or not mix_fmt_ptr.value:
            raise RuntimeError("IAudioClient::GetMixFormat failed")

        fmt_raw = ctypes.string_at(mix_fmt_ptr.value, 40)
        wFormatTag, src_ch, src_rate, _avg_bytes, _block_align, src_bits, cb_size = struct.unpack_from("<HHIIHHH", fmt_raw, 0)
        is_float = (wFormatTag == 3)
        if wFormatTag == 0xFFFE and cb_size >= 22:
            subfmt = fmt_raw[24:40]
            is_float = (subfmt == subfmt_float)

        init_fn = _vtable_func(
            client_ptr, 3, ctypes.c_long,
            ctypes.c_int, ctypes.c_uint32, ctypes.c_int64, ctypes.c_int64, ctypes.c_void_p, ctypes.c_void_p
        )
        AUDCLNT_STREAMFLAGS_LOOPBACK = 0x00020000
        if init_fn(client_ptr, 0, AUDCLNT_STREAMFLAGS_LOOPBACK, 1_000_000, 0, mix_fmt_ptr.value, None) != 0:
            raise RuntimeError("IAudioClient::Initialize loopback failed")

        get_svc = _vtable_func(client_ptr, 14, ctypes.c_long, ctypes.POINTER(_GUID), ctypes.POINTER(ctypes.c_void_p))
        if get_svc(client_ptr, ctypes.byref(iid_capture), ctypes.byref(cap_ptr)) != 0 or not cap_ptr.value:
            raise RuntimeError("IAudioCaptureClient failed")

        start_fn = _vtable_func(client_ptr, 10, ctypes.c_long)
        if start_fn(client_ptr) != 0:
            raise RuntimeError("IAudioClient::Start failed")
        started = True

        get_next_pkt = _vtable_func(cap_ptr, 5, ctypes.c_long, ctypes.POINTER(ctypes.c_uint32))
        get_buf = _vtable_func(
            cap_ptr, 3, ctypes.c_long,
            ctypes.POINTER(ctypes.c_void_p), ctypes.POINTER(ctypes.c_uint32),
            ctypes.POINTER(ctypes.c_uint32), ctypes.POINTER(ctypes.c_uint64), ctypes.POINTER(ctypes.c_uint64),
        )
        rel_buf = _vtable_func(cap_ptr, 4, ctypes.c_long, ctypes.c_uint32)

        frame_bytes = src_ch * (src_bits // 8)
        sleep_sec = max(0.015, min(0.06, chunk_ms / 1000.0 / 2.0))
        silence_frames = max(1, int(sample_rate * chunk_ms / 1000))
        silence_chunk = b"\x00" * (silence_frames * channels * 2)
        last_emit = time.monotonic()

        while not (stop_event and stop_event.is_set()):
            pkt_len = ctypes.c_uint32(0)
            hr = get_next_pkt(cap_ptr, ctypes.byref(pkt_len))
            emitted = False
            while hr == 0 and pkt_len.value > 0:
                data_ptr = ctypes.c_void_p()
                n_frames = ctypes.c_uint32(0)
                flags = ctypes.c_uint32(0)
                dpos = ctypes.c_uint64(0)
                qpc = ctypes.c_uint64(0)
                hr_g = get_buf(cap_ptr, ctypes.byref(data_ptr), ctypes.byref(n_frames), ctypes.byref(flags), ctypes.byref(dpos), ctypes.byref(qpc))
                if hr_g != 0:
                    break
                try:
                    if n_frames.value > 0:
                        if flags.value & 0x2 or not data_ptr.value:
                            out_frames = max(1, int(n_frames.value * sample_rate / max(1, src_rate)))
                            chunk = b"\x00" * (out_frames * channels * 2)
                        else:
                            raw = ctypes.string_at(data_ptr.value, n_frames.value * frame_bytes)
                            chunk = _convert_frames_to_s16le(raw, src_rate, src_ch, src_bits, is_float, sample_rate, channels)
                        if chunk:
                            last_emit = time.monotonic()
                            emitted = True
                            yield chunk
                finally:
                    rel_buf(cap_ptr, n_frames.value)
                hr = get_next_pkt(cap_ptr, ctypes.byref(pkt_len))
            if not emitted:
                if time.monotonic() - last_emit >= (chunk_ms / 1000.0):
                    last_emit = time.monotonic()
                    yield silence_chunk
                time.sleep(sleep_sec)
    finally:
        if started and client_ptr.value:
            try:
                stop_fn = _vtable_func(client_ptr, 11, ctypes.c_long)
                stop_fn(client_ptr)
            except Exception:
                pass
        if mix_fmt_ptr.value:
            try:
                ole32.CoTaskMemFree(mix_fmt_ptr)
            except Exception:
                pass
        for ptr in (cap_ptr, client_ptr, dev_ptr, enum_ptr):
            if ptr and ptr.value:
                try:
                    rel = _vtable_func(ptr, 2, ctypes.c_ulong)
                    rel(ptr)
                except Exception:
                    pass
        try:
            ole32.CoUninitialize()
        except Exception:
            pass


def _iter_linux_loopback(sample_rate: int, channels: int, chunk_ms: int, stop_event: threading.Event | None):
    chunk_bytes = max(512, int(sample_rate * channels * 2 * chunk_ms / 1000))
    if shutil.which("pw-cat"):
        cmd = ["pw-cat", "--record", "--raw", "--rate", str(sample_rate), "--channels", str(channels), "--format", "s16", "-"]
    elif shutil.which("parec"):
        cmd = ["parec", "--raw", f"--rate={sample_rate}", f"--channels={channels}", "--format=s16le", "-d", "@DEFAULT_MONITOR@"]
    else:
        raise RuntimeError("Install pipewire (pw-cat) or pulseaudio-utils (parec) for Linux audio streaming")
    proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    try:
        assert proc.stdout is not None
        while not (stop_event and stop_event.is_set()):
            data = proc.stdout.read(chunk_bytes)
            if not data:
                break
            yield data
    finally:
        try:
            proc.terminate()
            proc.wait(timeout=1.5)
        except Exception:
            try:
                proc.kill()
            except Exception:
                pass


def iter_pc_audio_pcm_chunks(
    sample_rate: int = 24000,
    channels: int = 1,
    chunk_ms: int = 60,
    stop_event: threading.Event | None = None,
):
    """Yield live s16le PCM chunks from the PC's default audio output loopback."""
    sr = max(8000, min(48000, int(sample_rate)))
    ch = max(1, min(2, int(channels)))
    if _PCM_SOURCE_OVERRIDE is not None:
        yield from _PCM_SOURCE_OVERRIDE(sr, ch, chunk_ms, stop_event)
        return
    if os.name == "nt":
        yield from _iter_wasapi_loopback(sr, ch, chunk_ms, stop_event)
    else:
        yield from _iter_linux_loopback(sr, ch, chunk_ms, stop_event)


class _WAVEFORMATEX(ctypes.Structure):
    _fields_ = [
        ("wFormatTag", wintypes.WORD),
        ("nChannels", wintypes.WORD),
        ("nSamplesPerSec", wintypes.DWORD),
        ("nAvgBytesPerSec", wintypes.DWORD),
        ("nBlockAlign", wintypes.WORD),
        ("wBitsPerSample", wintypes.WORD),
        ("cbSize", wintypes.WORD),
    ]


class _WAVEHDR(ctypes.Structure):
    _fields_ = [
        ("lpData", ctypes.c_void_p),
        ("dwBufferLength", wintypes.DWORD),
        ("dwBytesRecorded", wintypes.DWORD),
        ("dwUser", ctypes.c_size_t),
        ("dwFlags", wintypes.DWORD),
        ("dwLoops", wintypes.DWORD),
        ("lpNext", ctypes.c_void_p),
        ("reserved", ctypes.c_size_t),
    ]


class _MicPlaybackSink:
    """Plays incoming phone-microphone PCM16LE chunks on PC speakers with reusable ring buffers."""

    RING_SIZE = 16

    def __init__(self) -> None:
        self._lock = threading.RLock()
        self._hwo = ctypes.c_void_p()
        self._win_cfg: tuple[int, int] | None = None
        self._slots: list[tuple[ctypes.Array, _WAVEHDR] | None] = [None] * self.RING_SIZE
        self._cursor = 0
        self._linux_proc: subprocess.Popen | None = None
        self._linux_cfg: tuple[int, int] | None = None

    def write_pcm_chunk(self, pcm_bytes: bytes, sample_rate: int = 16000, channels: int = 1) -> dict:
        if not isinstance(pcm_bytes, (bytes, bytearray)) or not pcm_bytes:
            raise ValueError("Empty PCM chunk")
        if len(pcm_bytes) > MAX_MIC_CHUNK_BYTES:
            raise ValueError("Audio chunk exceeds 256 KiB limit")
        raw = bytes(pcm_bytes)
        if len(raw) % 2 != 0:
            raw = raw[:-1]
        sr = max(8000, min(48000, int(sample_rate)))
        ch = max(1, min(2, int(channels)))

        if _MIC_WRITE_OVERRIDE is not None:
            return _MIC_WRITE_OVERRIDE(raw, sr, ch)

        if os.name == "nt":
            return self._write_winmm(raw, sr, ch)
        return self._write_linux(raw, sr, ch)

    def _write_winmm(self, raw: bytes, sr: int, ch: int) -> dict:
        winmm = ctypes.windll.winmm
        with self._lock:
            if not self._hwo.value or self._win_cfg != (sr, ch):
                self._stop_locked()
                wfx = _WAVEFORMATEX()
                wfx.wFormatTag = 1  # WAVE_FORMAT_PCM
                wfx.nChannels = ch
                wfx.nSamplesPerSec = sr
                wfx.wBitsPerSample = 16
                wfx.nBlockAlign = ch * 2
                wfx.nAvgBytesPerSec = sr * wfx.nBlockAlign
                wfx.cbSize = 0
                hwo = ctypes.c_void_p()
                rc = winmm.waveOutOpen(ctypes.byref(hwo), 0xFFFFFFFF, ctypes.byref(wfx), 0, 0, 0)
                if rc != 0 or not hwo.value:
                    raise RuntimeError(f"waveOutOpen failed ({rc})")
                self._hwo = hwo
                self._win_cfg = (sr, ch)
                self._slots = [None] * self.RING_SIZE
                self._cursor = 0

            idx = self._cursor % self.RING_SIZE
            self._cursor += 1
            prev = self._slots[idx]
            if prev is not None:
                _prev_buf, prev_hdr = prev
                try:
                    winmm.waveOutUnprepareHeader(self._hwo, ctypes.byref(prev_hdr), ctypes.sizeof(_WAVEHDR))
                except Exception:
                    pass
                self._slots[idx] = None

            buf = ctypes.create_string_buffer(raw, len(raw))
            hdr = _WAVEHDR()
            hdr.lpData = ctypes.cast(buf, ctypes.c_void_p)
            hdr.dwBufferLength = len(raw)
            rc_prep = winmm.waveOutPrepareHeader(self._hwo, ctypes.byref(hdr), ctypes.sizeof(_WAVEHDR))
            if rc_prep != 0:
                raise RuntimeError(f"waveOutPrepareHeader failed ({rc_prep})")
            rc_w = winmm.waveOutWrite(self._hwo, ctypes.byref(hdr), ctypes.sizeof(_WAVEHDR))
            if rc_w != 0:
                winmm.waveOutUnprepareHeader(self._hwo, ctypes.byref(hdr), ctypes.sizeof(_WAVEHDR))
                raise RuntimeError(f"waveOutWrite failed ({rc_w})")
            self._slots[idx] = (buf, hdr)
        return {"ok": True, "bytes": len(raw), "rate": sr, "channels": ch}

    def _write_linux(self, raw: bytes, sr: int, ch: int) -> dict:
        with self._lock:
            if self._linux_proc is None or self._linux_proc.poll() is not None or self._linux_cfg != (sr, ch):
                self._stop_locked()
                if shutil.which("pw-cat"):
                    cmd = ["pw-cat", "--playback", "--raw", "--rate", str(sr), "--channels", str(ch), "--format", "s16", "-"]
                elif shutil.which("pacat"):
                    cmd = ["pacat", "--raw", f"--rate={sr}", f"--channels={ch}", "--format=s16le"]
                elif shutil.which("aplay"):
                    cmd = ["aplay", "-q", "-t", "raw", "-f", "S16_LE", "-r", str(sr), "-c", str(ch)]
                else:
                    raise RuntimeError("Install pipewire (pw-cat), pacat, or aplay for Linux microphone playback")
                self._linux_proc = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                self._linux_cfg = (sr, ch)
            assert self._linux_proc.stdin is not None
            self._linux_proc.stdin.write(raw)
            self._linux_proc.stdin.flush()
        return {"ok": True, "bytes": len(raw), "rate": sr, "channels": ch}

    def _stop_locked(self) -> None:
        if os.name == "nt" and self._hwo.value:
            winmm = ctypes.windll.winmm
            try:
                winmm.waveOutReset(self._hwo)
            except Exception:
                pass
            for slot in self._slots:
                if slot is not None:
                    try:
                        winmm.waveOutUnprepareHeader(self._hwo, ctypes.byref(slot[1]), ctypes.sizeof(_WAVEHDR))
                    except Exception:
                        pass
            try:
                winmm.waveOutClose(self._hwo)
            except Exception:
                pass
            self._hwo = ctypes.c_void_p()
            self._slots = [None] * self.RING_SIZE
            self._win_cfg = None
        if self._linux_proc is not None:
            try:
                if self._linux_proc.stdin:
                    self._linux_proc.stdin.close()
                self._linux_proc.terminate()
                self._linux_proc.wait(timeout=1.0)
            except Exception:
                pass
            self._linux_proc = None
            self._linux_cfg = None

    def stop(self) -> dict:
        with self._lock:
            self._stop_locked()
        return {"ok": True, "stopped": True}


MIC_PLAYBACK = _MicPlaybackSink()
