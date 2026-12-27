#!/usr/bin/env python3
"""Changes the settings of a voice file and nothing else: fnv_set.py <in.fnv> <out.fnv> KEY=VALUE ..."""
import struct, sys, zlib
b = open(sys.argv[1], "rb").read(); size, start = struct.unpack("<QQ", b[16:32]); at = 32
if b[:4] != b"FNRL" or size != len(b) or zlib.crc32(b[12:]) != struct.unpack("<I", b[8:12])[0]: raise SystemExit("not a whole voice file")
def u():
    global at; v = struct.unpack_from("<I", b, at)[0]; at += 4; return v
def s():
    global at; n = u(); at += n; return b[at - n:at].decode()
meta = [[s(), s()] for _ in range(u())]
tensors = at
for _ in range(u()): n = u(); at += n + 8 + 12 + 16
end = at; meta = dict(meta)
for kv in sys.argv[3:]: k, v = kv.split("=", 1); meta[k] = v
text = lambda t: struct.pack("<I", len(t.encode())) + t.encode()
table = struct.pack("<I", len(meta)) + b"".join(text(k) + text(v) for k, v in meta.items()) + b[tensors:end]
to = (32 + len(table) + 63) // 64 * 64
body = struct.pack("<IQQ", 0, to + size - start, to) + table + b"\0" * (to - 32 - len(table)) + b[start:]
open(sys.argv[2], "wb").write(b[:8] + struct.pack("<I", zlib.crc32(body)) + body)
