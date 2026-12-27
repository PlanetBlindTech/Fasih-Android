# BARQ — High-Speed Hybrid Arabic Diacritization Engine
# Copyright (C) 2026 Planet BlindTech
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see <https://www.gnu.org/licenses/>.

import ctypes
import os
import sys
import threading
from concurrent.futures import ThreadPoolExecutor
from typing import List, Optional, Sequence


OPT_RESTORE_SPELLING = 1 << 0
OPT_PRESERVE_INPUT_DIAC = 1 << 1

STYLE_DEFAULT = 0
STYLE_LUNAR_SUKUN_FORCE = 1 << 0
STYLE_LUNAR_SUKUN_STRIP = 1 << 1
STYLE_HAMZA_I_KASRA = 1 << 2
STYLE_ILTIQA_MSA = 1 << 3
STYLE_ILTIQA_KEEP_SUKUN = 1 << 4


class BarqOptions(ctypes.Structure):
    _fields_ = [
        ("struct_size", ctypes.c_uint32),
        ("opt_flags", ctypes.c_uint32),
        ("style_flags", ctypes.c_uint32),
    ]


class TashkeelEngine:
    """Thin ctypes wrapper around libbarq.so / barq.dll for ultra-fast Arabic diacritization."""

    OPT_RESTORE_SPELLING = OPT_RESTORE_SPELLING
    OPT_PRESERVE_INPUT_DIAC = OPT_PRESERVE_INPUT_DIAC
    STYLE_DEFAULT = STYLE_DEFAULT
    STYLE_LUNAR_SUKUN_FORCE = STYLE_LUNAR_SUKUN_FORCE
    STYLE_LUNAR_SUKUN_STRIP = STYLE_LUNAR_SUKUN_STRIP
    STYLE_HAMZA_I_KASRA = STYLE_HAMZA_I_KASRA
    STYLE_ILTIQA_MSA = STYLE_ILTIQA_MSA
    STYLE_ILTIQA_KEEP_SUKUN = STYLE_ILTIQA_KEEP_SUKUN

    def __init__(self, model_path: str, lib_path: Optional[str] = None):
        if lib_path is None:
            here = os.path.dirname(os.path.abspath(__file__))
            root = os.path.normpath(os.path.join(here, ".."))
            candidates = (
                [os.path.join(root, "windows", "barq.dll"), os.path.join(root, "build", "windows", "barq.dll")]
                if sys.platform == "win32"
                else [
                    os.path.join(root, "linux", "libbarq.so"),
                    os.path.join(root, "build", "linux", "libbarq.so"),
                    os.path.join(root, "build_linux", "libbarq.so"),
                    os.path.join(root, "build", "libbarq.so"),
                ]
            )
            lib_path = next((p for p in candidates if os.path.exists(p)), candidates[0])
        self._lib = ctypes.CDLL(lib_path)

        self._lib.tashkeel_create.argtypes = [ctypes.c_char_p]
        self._lib.tashkeel_create.restype = ctypes.c_void_p

        self._lib.tashkeel_destroy.argtypes = [ctypes.c_void_p]
        self._lib.tashkeel_destroy.restype = None

        self._lib.tashkeel_diacritize.argtypes = [
            ctypes.c_void_p,
            ctypes.c_char_p,
            ctypes.c_size_t,
            ctypes.POINTER(ctypes.c_size_t),
        ]
        self._lib.tashkeel_diacritize.restype = ctypes.c_void_p

        self._has_into = hasattr(self._lib, "tashkeel_diacritize_into")
        if self._has_into:
            self._lib.tashkeel_diacritize_into.argtypes = [
                ctypes.c_void_p,
                ctypes.c_char_p,
                ctypes.c_size_t,
                ctypes.c_char_p,
                ctypes.c_size_t,
                ctypes.POINTER(ctypes.c_size_t),
            ]
            self._lib.tashkeel_diacritize_into.restype = ctypes.c_int

        self._has_batch = hasattr(self._lib, "tashkeel_diacritize_batch")
        if self._has_batch:
            self._lib.tashkeel_diacritize_batch.argtypes = [
                ctypes.c_void_p,
                ctypes.c_char_p,
                ctypes.c_size_t,
                ctypes.c_int,
                ctypes.POINTER(ctypes.c_size_t),
            ]
            self._lib.tashkeel_diacritize_batch.restype = ctypes.c_void_p

        self._lib.tashkeel_free_str.argtypes = [ctypes.c_void_p]
        self._lib.tashkeel_free_str.restype = None

        self._lib.tashkeel_vocab_size.argtypes = [ctypes.c_void_p]
        self._lib.tashkeel_vocab_size.restype = ctypes.c_uint32

        self._lib.tashkeel_get_weight.argtypes = [ctypes.c_void_p, ctypes.c_uint32]
        self._lib.tashkeel_get_weight.restype = ctypes.c_int32

        self._lib.tashkeel_set_weight.argtypes = [ctypes.c_void_p, ctypes.c_uint32, ctypes.c_int32]
        self._lib.tashkeel_set_weight.restype = ctypes.c_int

        self._lib.tashkeel_set_restore_spelling.argtypes = [ctypes.c_void_p, ctypes.c_int]
        self._lib.tashkeel_set_restore_spelling.restype = None

        self._has_preserve = hasattr(self._lib, "barq_set_preserve_input_diac")
        if self._has_preserve:
            self._lib.barq_set_preserve_input_diac.argtypes = [ctypes.c_void_p, ctypes.c_int]
            self._lib.barq_set_preserve_input_diac.restype = None

        self._has_style = hasattr(self._lib, "barq_set_style_flags") and hasattr(self._lib, "barq_get_style_flags")
        if self._has_style:
            self._lib.barq_set_style_flags.argtypes = [ctypes.c_void_p, ctypes.c_uint32]
            self._lib.barq_set_style_flags.restype = None
            self._lib.barq_get_style_flags.argtypes = [ctypes.c_void_p]
            self._lib.barq_get_style_flags.restype = ctypes.c_uint32

        self._has_ex = (
            hasattr(self._lib, "barq_diacritize_ex")
            and hasattr(self._lib, "barq_diacritize_into_ex")
            and hasattr(self._lib, "barq_diacritize_batch_ex")
        )
        if self._has_ex:
            self._lib.barq_diacritize_ex.argtypes = [
                ctypes.c_void_p,
                ctypes.c_char_p,
                ctypes.c_size_t,
                ctypes.POINTER(BarqOptions),
                ctypes.POINTER(ctypes.c_size_t),
            ]
            self._lib.barq_diacritize_ex.restype = ctypes.c_void_p
            self._lib.barq_diacritize_into_ex.argtypes = [
                ctypes.c_void_p,
                ctypes.c_char_p,
                ctypes.c_size_t,
                ctypes.POINTER(BarqOptions),
                ctypes.c_char_p,
                ctypes.c_size_t,
                ctypes.POINTER(ctypes.c_size_t),
            ]
            self._lib.barq_diacritize_into_ex.restype = ctypes.c_int
            self._lib.barq_diacritize_batch_ex.argtypes = [
                ctypes.c_void_p,
                ctypes.c_char_p,
                ctypes.c_size_t,
                ctypes.c_int,
                ctypes.POINTER(BarqOptions),
                ctypes.POINTER(ctypes.c_size_t),
            ]
            self._lib.barq_diacritize_batch_ex.restype = ctypes.c_void_p

        self._has_utf16 = hasattr(self._lib, "barq_diacritize_utf16") and hasattr(self._lib, "barq_free_utf16")
        if self._has_utf16:
            self._lib.barq_diacritize_utf16.argtypes = [
                ctypes.c_void_p,
                ctypes.c_void_p,
                ctypes.c_size_t,
                ctypes.POINTER(ctypes.c_size_t),
            ]
            self._lib.barq_diacritize_utf16.restype = ctypes.c_void_p
            self._lib.barq_free_utf16.argtypes = [ctypes.c_void_p]
            self._lib.barq_free_utf16.restype = None

        self._restore_default = True
        self._preserve_default = False
        self._style_default = STYLE_DEFAULT
        self._tls = threading.local()
        self._handle = self._lib.tashkeel_create(model_path.encode("utf-8"))
        if not self._handle:
            raise RuntimeError(f"Failed to load model: {model_path}")

    def _ensure_open(self) -> int:
        h = getattr(self, "_handle", None)
        if not h:
            raise RuntimeError("BARQ engine has been closed")
        return h

    def close(self) -> None:
        if getattr(self, "_handle", None):
            self._lib.tashkeel_destroy(self._handle)
            self._handle = None

    def __enter__(self) -> "TashkeelEngine":
        return self

    def __exit__(self, exc_type, exc_val, exc_tb) -> None:
        self.close()

    def __del__(self):
        self.close()

    @property
    def vocab_size(self) -> int:
        return int(self._lib.tashkeel_vocab_size(self._ensure_open()))

    def get_weight(self, weight_id: int) -> int:
        return int(self._lib.tashkeel_get_weight(self._ensure_open(), weight_id))

    def set_weight(self, weight_id: int, value: int) -> bool:
        return bool(self._lib.tashkeel_set_weight(self._ensure_open(), weight_id, value))

    def set_restore_spelling(self, enabled: bool) -> None:
        h = self._ensure_open()
        self._restore_default = bool(enabled)
        self._lib.tashkeel_set_restore_spelling(h, 1 if enabled else 0)

    def set_preserve_input_diac(self, enabled: bool) -> None:
        h = self._ensure_open()
        if not self._has_preserve:
            raise NotImplementedError("Loaded library does not export barq_set_preserve_input_diac")
        self._preserve_default = bool(enabled)
        self._lib.barq_set_preserve_input_diac(h, 1 if enabled else 0)

    def set_style_flags(self, style_flags: int) -> None:
        h = self._ensure_open()
        if not self._has_style:
            raise NotImplementedError("Loaded library does not export barq_set_style_flags")
        self._style_default = int(style_flags)
        self._lib.barq_set_style_flags(h, int(style_flags))

    def get_style_flags(self) -> int:
        h = self._ensure_open()
        if not self._has_style:
            return self._style_default
        return int(self._lib.barq_get_style_flags(h))

    def _build_opts(
        self,
        preserve_input_diac: Optional[bool],
        restore_spelling: Optional[bool],
        style_flags: Optional[int],
    ) -> Optional[BarqOptions]:
        if preserve_input_diac is None and restore_spelling is None and style_flags is None:
            return None
        rs = self._restore_default if restore_spelling is None else bool(restore_spelling)
        pr = self._preserve_default if preserve_input_diac is None else bool(preserve_input_diac)
        sf = self.get_style_flags() if style_flags is None else int(style_flags)
        opt_flags = (OPT_RESTORE_SPELLING if rs else 0) | (OPT_PRESERVE_INPUT_DIAC if pr else 0)
        return BarqOptions(ctypes.sizeof(BarqOptions), opt_flags, sf)

    def _get_tls_state(self):
        buf = getattr(self._tls, "buf", None)
        if buf is None:
            buf = ctypes.create_string_buffer(8192)
            self._tls.buf = buf
            self._tls.out_len = ctypes.c_size_t(0)
        return buf, self._tls.out_len

    def diacritize(
        self,
        text: str,
        *,
        preserve_input_diac: Optional[bool] = None,
        restore_spelling: Optional[bool] = None,
        style_flags: Optional[int] = None,
    ) -> str:
        h = self._ensure_open()
        raw = text.encode("utf-8")
        opts = self._build_opts(preserve_input_diac, restore_spelling, style_flags)
        if opts is not None and not self._has_ex:
            raise NotImplementedError("Loaded library does not export barq_diacritize_into_ex")
        opts_ptr = ctypes.byref(opts) if opts is not None else None

        if self._has_into:
            buf, out_len = self._get_tls_state()
            cap = len(buf)
            needed = len(raw) * 4 + 32
            if needed > cap:
                buf = ctypes.create_string_buffer(needed)
                self._tls.buf = buf
                cap = needed
            if opts_ptr is not None:
                ok = self._lib.barq_diacritize_into_ex(h, raw, len(raw), opts_ptr, buf, cap, ctypes.byref(out_len))
            else:
                ok = self._lib.tashkeel_diacritize_into(h, raw, len(raw), buf, cap, ctypes.byref(out_len))
            if ok:
                return buf.raw[: out_len.value].decode("utf-8")
            if out_len.value + 1 > cap:
                new_cap = out_len.value + 1024
                buf = ctypes.create_string_buffer(new_cap)
                self._tls.buf = buf
                if opts_ptr is not None:
                    ok = self._lib.barq_diacritize_into_ex(
                        h, raw, len(raw), opts_ptr, buf, new_cap, ctypes.byref(out_len)
                    )
                else:
                    ok = self._lib.tashkeel_diacritize_into(
                        h, raw, len(raw), buf, new_cap, ctypes.byref(out_len)
                    )
                if ok:
                    return buf.raw[: out_len.value].decode("utf-8")
        out_len = ctypes.c_size_t(0)
        ptr = (
            self._lib.barq_diacritize_ex(h, raw, len(raw), opts_ptr, ctypes.byref(out_len))
            if opts_ptr is not None
            else self._lib.tashkeel_diacritize(h, raw, len(raw), ctypes.byref(out_len))
        )
        if not ptr:
            return text
        try:
            res_bytes = ctypes.string_at(ptr, out_len.value)
            return res_bytes.decode("utf-8")
        finally:
            self._lib.tashkeel_free_str(ptr)

    def diacritize_utf16(self, text: str) -> str:
        h = self._ensure_open()
        if not self._has_utf16:
            raise NotImplementedError("Loaded library does not export barq_diacritize_utf16")
        if not text:
            return text
        raw_u16 = text.encode("utf-16-le")
        code_units = len(raw_u16) // 2
        in_buf = ctypes.create_string_buffer(raw_u16, len(raw_u16) + 2)
        out_units = ctypes.c_size_t(0)
        ptr = self._lib.barq_diacritize_utf16(h, in_buf, code_units, ctypes.byref(out_units))
        if not ptr:
            return text
        try:
            res_bytes = ctypes.string_at(ptr, out_units.value * 2)
            return res_bytes.decode("utf-16-le")
        finally:
            self._lib.barq_free_utf16(ptr)

    def diacritize_lines(
        self,
        lines: Sequence[str],
        threads: int = 1,
        *,
        preserve_input_diac: Optional[bool] = None,
        restore_spelling: Optional[bool] = None,
        style_flags: Optional[int] = None,
    ) -> List[str]:
        h = self._ensure_open()
        if not lines:
            return []
        opts = self._build_opts(preserve_input_diac, restore_spelling, style_flags)
        if opts is not None and not self._has_ex:
            raise NotImplementedError("Loaded library does not export barq_diacritize_batch_ex")
        opts_ptr = ctypes.byref(opts) if opts is not None else None

        if self._has_batch and all("\n" not in l and "\r" not in l for l in lines):
            joined = "\n".join(lines).encode("utf-8")
            out_len = ctypes.c_size_t(0)
            ptr = (
                self._lib.barq_diacritize_batch_ex(h, joined, len(joined), int(threads), opts_ptr, ctypes.byref(out_len))
                if opts_ptr is not None
                else self._lib.tashkeel_diacritize_batch(h, joined, len(joined), int(threads), ctypes.byref(out_len))
            )
            if ptr:
                try:
                    res = ctypes.string_at(ptr, out_len.value).decode("utf-8").split("\n")
                    if len(res) == len(lines):
                        return res
                finally:
                    self._lib.tashkeel_free_str(ptr)

        def _call(line: str) -> str:
            return self.diacritize(
                line,
                preserve_input_diac=preserve_input_diac,
                restore_spelling=restore_spelling,
                style_flags=style_flags,
            )

        if threads <= 1 or len(lines) < 8:
            return [_call(l) for l in lines]
        with ThreadPoolExecutor(max_workers=threads) as ex:
            return list(ex.map(_call, lines, chunksize=max(1, len(lines) // (threads * 4))))


BarqEngine = TashkeelEngine
