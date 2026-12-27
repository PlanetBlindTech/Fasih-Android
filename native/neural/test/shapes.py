"""shapes.py <fnsay> <folder>: voices of the same families but of shapes nobody has made yet, with random weights, against
a plain numpy computation of the same models. It shows that a new voice needs a new file, not a new library."""
import math, struct, subprocess, sys, zlib
import numpy as np
exe, tmp = sys.argv[1:3]; R = np.random.default_rng(3); erf = np.vectorize(math.erf)
def write(path, meta, T):
    st = lambda s: struct.pack("<I", len(s.encode())) + s.encode()
    tab = struct.pack("<I", len(meta)) + b"".join(st(k) + st(str(v)) for k, v in meta.items()) + struct.pack("<I", len(T)); data = bytearray()
    for k, v in T.items():
        v = np.ascontiguousarray(v, np.float32); data += b"\0" * (-len(data) % 64)
        tab += st(k) + struct.pack("<II", 0, v.ndim) + struct.pack("<III", *(list(v.shape) + [1, 1])[:3]) + struct.pack("<QQ", len(data), v.nbytes); data += v.tobytes()
    tab += b"\0" * (-(32 + len(tab)) % 64); body = tab + bytes(data); rest = struct.pack("<IQQ", 0, 32 + len(body), 32 + len(tab))
    open(path, "wb").write(b"FNRL" + struct.pack("<II", 1, zlib.crc32(body, zlib.crc32(rest))) + rest + body)
w = lambda *s, g=1.0: (R.standard_normal(s) * g / math.sqrt(s[0])).astype(np.float64)
gelu = lambda x: 0.5 * x * (1 + erf(x / math.sqrt(2)))
def conv(x, W, b):                                      # [T, C] with [K*C, out]
    K = W.shape[0] // x.shape[1]; p = np.pad(x, ((K // 2, K // 2), (0, 0))); return np.stack([p[t:t + K].reshape(-1) for t in range(len(x))]) @ W + b
def dw(x, W, b): K = len(W); p = np.pad(x, ((K // 2, K // 2), (0, 0))); return np.stack([(p[t:t + K] * W).sum(0) for t in range(len(x))]) + b
def ln(x, g, b, e): m = x.mean(1, keepdims=True); return (x - m) / np.sqrt(((x - m) ** 2).mean(1, keepdims=True) + e) * g + b
class Net:
    def __init__(s): s.T = {}
    def lin(s, n, i, o, g=1.0): s.T[n + ".w"] = w(i, o, g=g); s.T[n + ".b"] = R.standard_normal(o) * 0.1
    def nrm(s, n, c): s.T[n + ".g"] = 1 + R.standard_normal(c) * 0.1; s.T[n + ".b"] = R.standard_normal(c) * 0.1
    def dwc(s, n, K, c): s.T[n + ".w"] = w(K, c); s.T[n + ".b"] = R.standard_normal(c) * 0.1
    def L(s, n, x): return x @ s.T[n + ".w"] + s.T[n + ".b"]
    def C(s, n, x): return conv(x, s.T[n + ".w"], s.T[n + ".b"])
    def D(s, n, x): return dw(x, s.T[n + ".w"], s.T[n + ".b"])
    def N(s, n, x, e=1e-5): return ln(x, s.T[n + ".g"], s.T[n + ".b"], e)
def voice(kind, c, mels, toks, spk, ne, nd, ph, pl, pk, ek, energy, hid, heads=1, head=8, ff=3):
    n = Net(); T = n.T; T["emb"] = w(toks, c, g=8); T["spk"] = w(spk, c); m = dict(arch=kind, tokens=toks, speakers=spk, channels=c, mels=mels, encoder_blocks=ne, decoder_blocks=nd, predictor_hidden=ph, predictor_layers=pl, predictor_kernel=pk)
    for side, k in (("enc", ne), ("dec", nd)):
        for i in range(k):
            p = side + str(i)
            if kind == "mixer": n.nrm(p + ".tn", c); n.dwc(p + ".c1", 5 + 2 * i, c); n.dwc(p + ".c2", 3 + 4 * i, c); n.nrm(p + ".cn", c); n.lin(p + ".f1", c, hid); n.lin(p + ".f2", hid, c)
            else: n.lin(p + ".qkv", c, 3 * heads * head); n.lin(p + ".o", heads * head, c); n.nrm(p + ".an", c); n.lin(p + ".f1", ff * c, hid); n.lin(p + ".f2", ff * hid, c); n.nrm(p + ".fn", c)
        if kind == "mixer": n.nrm(side + ".norm", c)
    if kind != "mixer": T["freq"] = 1 / 10000 ** (np.arange(0, c, 2) / c); m.update(hidden=hid, heads=heads, head=head, ff_kernel=ff, max_frames=75)
    for p in ["dur", "pitch"] + ["energy"] * energy:
        for i in range(pl): n.lin("%s.c%d" % (p, i + 1), pk * (ph if i else c), ph); n.nrm("%s.n%d" % (p, i + 1), ph)
        n.lin(p + ".fc", ph, 1)
        if p != "dur": n.dwc(p + ".emb", ek, c)
    T["dur.fc.b"] = np.array([math.log(5.0)]); n.lin("proj", c, mels)
    def run(ids, speaker, pace):
        mask = np.array([i != 0 for i in ids], float)[:, None]; x = T["emb"][ids]
        def pos(x, k): t = np.arange(len(x))[:, None] * T["freq"]; return x + np.concatenate([np.sin(t), np.cos(t)], 1) * k
        def pred(p, x):
            y = x * mask
            for i in range(pl): y = n.N("%s.n%d" % (p, i + 1), np.maximum(0, n.C("%s.c%d" % (p, i + 1), y)))
            return n.L(p + ".fc", y) * mask
        def block(p, x, k):
            if kind == "mixer":
                y = gelu(n.D(p + ".c1", n.N(p + ".tn", x)) * k); x = x + n.D(p + ".c2", y) * k
                return x + n.L(p + ".f2", gelu(n.L(p + ".f1", n.N(p + ".cn", x)))) * k
            q = n.L(p + ".qkv", x).reshape(len(x), 3, heads, head); s = np.einsum("ihd,jhd->hij", q[:, 0], q[:, 1]) / math.sqrt(head); s = np.where(k[None, :, :].transpose(0, 2, 1) > 0, s, -np.inf)
            s = np.exp(s - s.max(2, keepdims=True)); s /= s.sum(2, keepdims=True); y = np.einsum("hij,jhd->ihd", s, q[:, 2]).reshape(len(x), -1)
            y = n.N(p + ".an", x + n.L(p + ".o", y)) * k; return n.N(p + ".fn", y + n.C(p + ".f2", np.maximum(0, n.C(p + ".f1", y)))) * k
        x = (x + T["spk"][speaker]) * mask if kind == "mixer" else pos(x, mask) + T["spk"][speaker]
        for i in range(ne): x = block("enc%d" % i, x, mask)
        if kind == "mixer": x = n.N("enc.norm", x)
        d = np.maximum(0, np.exp(pred("dur", x)[:, 0]) - 1); e0 = x
        x = x + dw(pred("pitch", e0) @ np.ones((1, c)), T["pitch.emb.w"], T["pitch.emb.b"])
        if energy: x = x + dw(pred("energy", x) @ np.ones((1, c)), T["energy.emb.w"], T["energy.emb.b"])
        d = (np.floor(np.minimum(d, 75) / pace + 0.5) * mask[:, 0]).astype(int); x = np.repeat(x, d, 0); one = np.ones((len(x), 1))
        if kind != "mixer": x = pos(x, 1)
        for i in range(nd): x = block("dec%d" % i, x, one)
        return n.L("proj", n.N("dec.norm", x) if kind == "mixer" else x)
    return m, T, run
def vocoder(mels, c, hid, blocks, ek, nfft, hop, rate):
    n = Net(); T = n.T; F = nfft // 2 + 1; n.lin("embed", ek * mels, c); n.nrm("norm0", c); n.nrm("norm1", c); n.lin("head", c, 2 * F, g=0.5); T["head.b"][:F] -= 3; T["noise"] = R.random(F) * 0.1
    for i in range(blocks): p = "b%d" % i; n.dwc(p + ".dw", 3 + 2 * i, c); n.nrm(p + ".n", c); n.lin(p + ".f1", c, hid); n.lin(p + ".f2", hid, c); T[p + ".gamma"] = R.random(c)
    m = dict(arch="vocos", rate=rate, hop=hop, nfft=nfft, mels=mels, channels=c, hidden=hid, blocks=blocks, embed_kernel=ek)
    def run(x, den):
        x = n.N("norm0", n.C("embed", x), 1e-6)
        for i in range(blocks): p = "b%d" % i; x = x + T[p + ".gamma"] * n.L(p + ".f2", gelu(n.L(p + ".f1", n.N(p + ".n", n.D(p + ".dw", x), 1e-6))))
        y = n.L("head", n.N("norm1", x, 1e-6)); win = 0.5 - 0.5 * np.cos(2 * np.pi * np.arange(nfft) / nfft); g = hop / (win ** 2).sum()
        S = np.clip(np.exp(y[:, :F]) - den * T["noise"], 0, 100) * np.exp(1j * y[:, F:]); S[:, 0] = S[:, 0].real; S[:, -1] = S[:, -1].real
        o = np.zeros(hop * (len(x) - 1) + nfft)
        for t, f in enumerate(np.fft.irfft(S, nfft)): o[t * hop:t * hop + nfft] += f * win * g
        return o[nfft // 2:]
    return m, T, run
bad = 0
cases = [("mixer, small and odd", voice("mixer", 37, 40, 23, 3, 2, 3, 19, 1, 5, 5, True, 71), vocoder(40, 29, 45, 3, 5, 256, 64, 16000)),
         ("mixer, no energy, 100 mels, 24 kHz", voice("mixer", 64, 100, 60, 1, 1, 5, 32, 3, 3, 3, False, 200), vocoder(100, 48, 100, 5, 9, 1024, 256, 24000)),
         ("fastpitch, 2 heads, wide", voice("fastpitch", 42, 80, 30, 5, 2, 2, 24, 2, 5, 1, True, 50, 2, 9, 5), vocoder(80, 33, 64, 2, 7, 512, 128, 22050)),
         ("fastpitch, 4 heads, narrow", voice("fastpitch", 48, 64, 90, 2, 1, 3, 40, 3, 1, 7, False, 96, 4, 12, 1), vocoder(64, 40, 80, 1, 1, 2048, 512, 44100))]
for name, (vm, vT, vr), (om, oT, orun) in cases:
    write(tmp + "/v.fnv", vm, vT); write(tmp + "/o.fnv", om, oT); ids = R.integers(1, vm["tokens"], 21); ids[7] = 0; ids[20] = 0; spk = vm["speakers"] - 1
    open(tmp + "/i", "w").write(" ".join(map(str, ids)) + "\n"); ref = orun(vr(ids, spk, 1.3), 0.25)
    for th in "13":
        p = subprocess.run([exe, tmp + "/v.fnv", tmp + "/o.fnv", tmp + "/i", tmp + "/s", th, "-", str(spk), "1.3", "0", "0.25"], capture_output=True, text=True)
        x = np.fromfile(tmp + "/s1.f32", np.float32) if p.returncode == 0 else np.zeros(0); ok = len(x) == len(ref) and len(ref) > 0
        snr = 10 * np.log10((ref ** 2).mean() / ((x - ref) ** 2).mean()) if ok else -99; bad += snr < 60
        print("%-38s %s threads: %d samples (%d), %.0f dB %s" % (name, th, len(x), len(ref), snr, p.stderr.strip()))
print("FAILED" if bad else "all right"); sys.exit(bool(bad))
