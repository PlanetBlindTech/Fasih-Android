#!/usr/bin/env python3
"""ONNX voice (MixerTTS, FastPitch, Vocos by nipponjo's export) -> a Fasih Neural voice file.

convert.py <in.onnx> <out.fnv> [--q8] [--f32] [--name TEXT] [--symbols FILE.json] [--frontend chars|arabic|ipa]
  --q8   the big matrices in 8 bits (small and fast); the rest stays in 16-bit floats
  --f32  everything in 32-bit floats (to compare with the original)
Every tensor of the model must be used exactly once, so a model of another shape is refused rather than half read."""
import argparse, json, re, struct, sys, zlib
import numpy as np, onnx
from onnx import numpy_helper as nh

ap = argparse.ArgumentParser()
ap.add_argument("src"); ap.add_argument("dst")
ap.add_argument("--q8", action="store_true"); ap.add_argument("--f32", action="store_true")
ap.add_argument("--fake", action="store_true", help="tests: float weights rounded as --q8 does")
ap.add_argument("--calib", help="npz of real inputs (0_<input>, 1_<input>...): evens out the channels before rounding")
ap.add_argument("--alpha", type=float, default=0.5)
ap.add_argument("--speakers", type=int, help="only the first N speakers (the rest of the table was never trained)")
ap.add_argument("--keep", default="", help="matrices left in 16-bit floats: a regular expression")
ap.add_argument("--rate", type=int, help="sample rate of a vocoder (found from its hop when left out)")
ap.add_argument("--set", action="append", default=[], metavar="KEY=VALUE", help="anything else the voice file should say: lang, speaker_names, gain_db, pace_scale, final_sukun...")
ap.add_argument("--name", default=""); ap.add_argument("--symbols"); ap.add_argument("--frontend", default="")
ap.add_argument("--rules", help="reading rules put into the voice (rules/arabic.rules for the arabic front end)")
ap.add_argument("--espeak", metavar="FOLDER", help="data of the English reader, made by espeak/reduce.py, put into the voice")
a = ap.parse_args()

g = onnx.load(a.src).graph
W = {i.name: nh.to_array(i).astype(np.float32) for i in g.initializer}
const = {n.output[0]: nh.to_array(n.attribute[0].t) for n in g.node if n.op_type == "Constant"}
used = set()
def take(n):
    if n in used: raise SystemExit("used twice: " + n)
    used.add(n)
    return W[n]
# torch's export gives a linear layer's weight a number for a name; its bias, added next, tells which layer it is
lin = {}
adds = {i: n for n in g.node if n.op_type == "Add" for i in n.input}
for n in g.node:
    if n.op_type == "MatMul" and n.input[1] in W:
        ad = adds.get(n.output[0])
        b = [i for i in ad.input if i in W] if ad is not None else []
        lin[b[0] if b else n.name] = n.input[1]

meta, T, big, origin = {}, {}, [], {}
def linear(dst, w, b, q=True):
    T[dst + ".w"], T[dst + ".b"] = w, b
    if q: big.append(dst)
def linear_of(dst, base, q=True):
    origin[dst] = lin[base + ".bias"]
    linear(dst, take(lin[base + ".bias"]), take(base + ".bias"), q)
def conv(dst, base, q=True):                       # [out, in, k] over frames -> one row of k frames in, out
    w = take(base + ".weight"); o, i, k = w.shape
    origin[dst] = base + ".weight"
    linear(dst, w.transpose(2, 1, 0).reshape(k * i, o), take(base + ".bias"), q)
def dw(dst, base):                                 # [c, 1, k] -> [k, c]
    w = take(base + ".weight"); assert w.shape[1] == 1
    T[dst + ".w"], T[dst + ".b"] = w[:, 0, :].T, take(base + ".bias")
def norm(dst, base):
    T[dst + ".g"], T[dst + ".b"] = take(base + ".weight"), take(base + ".bias")
def predictor(dst, base):
    n = count(re.escape(base) + r"\.layers\.(\d+)\."); k = W[base + ".layers.0.conv.weight"].shape[2]
    for i in range(n):
        assert W["%s.layers.%d.conv.weight" % (base, i)].shape[2] == k
        conv("%s.c%d" % (dst, i + 1), "%s.layers.%d.conv" % (base, i), False)
        norm("%s.n%d" % (dst, i + 1), "%s.layers.%d.norm" % (base, i))
    linear_of(dst + ".fc", base + ".fc", False)
    meta["predictor_hidden"] = T[dst + ".n1.g"].shape[0]; meta["predictor_layers"] = n; meta["predictor_kernel"] = k
def curve(dst, base): dw(dst + ".emb", base)
def count(pat):
    n = {int(m.group(1)) for k in W for m in [re.match(pat, k)] if m}
    assert n == set(range(len(n))) and n
    return len(n)
def eps_all(want):
    e = {round(at.f, 9) for n in g.node if n.op_type == "LayerNormalization" for at in n.attribute if at.name == "epsilon"}
    if not e:                                  # written out as single steps by older exports: the number added under the root
        by = {n.output[0]: n for n in g.node}
        roots = [by[n.input[0]] for n in g.node if n.op_type == "Sqrt"]
        assert len(roots) == sum(k.endswith("norm.weight") for k in W)
        e = {round(float(const[i]), 9) for n in roots for i in n.input if i in const}
    assert e == {want}, e

if "vocos.backbone.embed.weight" in W:
    meta["arch"] = "vocos"; eps_all(1e-6)
    B = "vocos.backbone."
    meta["embed_kernel"] = W[B + "embed.weight"].shape[2]
    conv("embed", B + "embed", False); norm("norm0", B + "norm")
    n = count(r"vocos\.backbone\.convnext\.(\d+)\.")
    for i in range(n):
        s, d = B + "convnext.%d." % i, "b%d" % i
        dw(d + ".dw", s + "dwconv"); norm(d + ".n", s + "norm")
        linear_of(d + ".f1", s + "pwconv1"); linear_of(d + ".f2", s + "pwconv2")
        T[d + ".gamma"] = take(s + "gamma")
    norm("norm1", B + "final_layer_norm"); linear_of("head", "vocos.head.out", False)
    T["noise"] = take("bias_vec").reshape(-1)
    ist = take([k for k in W if "istft" in k][0])[:, 0, :].astype(np.float64)
    N = ist.shape[1]; F = N // 2 + 1; t = np.arange(N)
    ct = [x for x in g.node if x.op_type == "ConvTranspose"][0]
    hop = [x.ints[0] for x in ct.attribute if x.name == "strides"][0]
    # the last layer must be the inverse Fourier transform with a Hann window that the engine computes itself
    hann = 0.5 - 0.5 * np.cos(2 * np.pi * t / N)
    last = [x for x in g.node if "wave" in x.output][0]
    scale = [float(const[i]) for i in last.input if i in const][0]
    want_win = hann * hop / (hann ** 2).sum()
    k = np.arange(F)[:, None]; c = np.where((k == 0) | (k == F - 1), 1.0, 2.0) / N
    ref = np.concatenate([c * np.cos(2 * np.pi * k * t / N), -c * np.sin(2 * np.pi * k * t / N)]) * want_win
    err = abs(ist * scale - ref).max() / abs(ref).max()
    assert err < 1e-5, "not a plain inverse transform (%g)" % err
    meta.update(rate=a.rate or int(round(hop * 22050 / 256)), hop=hop, nfft=N, mels=W[B + "embed.weight"].shape[1], channels=T["norm0.g"].shape[0], blocks=n, hidden=T["b0.f1.b"].shape[0])
else:
    fast = "encoder.word_emb.weight" in W
    meta["arch"] = "fastpitch" if fast else "mixer"; eps_all(1e-5)
    emb = take("encoder.word_emb.weight" if fast else "encoder.to_embed.weight")
    inputs = {i.name for i in g.input}
    spk = take("speaker_emb.weight")
    if "emotion_emb.weight" in W: spk = spk + take("emotion_emb.weight")[0]
    if "speaker" not in inputs: spk = spk[:1]
    if a.speakers: spk = spk[:a.speakers]
    T["emb"], T["spk"] = emb, spk
    meta.update(tokens=emb.shape[0], speakers=spk.shape[0], channels=emb.shape[1], mels=W["proj.bias"].shape[0])
    if fast:
        for side, d in (("encoder", "enc"), ("decoder", "dec")):
            n = count(side + r"\.layers\.(\d+)\."); meta[side + "_blocks"] = n
            onet = {re.search(r"/%s/layers\.(\d+)/.*o_net/MatMul" % side, x.name).group(1): x.input[1] for x in g.node
                    if x.op_type == "MatMul" and re.search(r"/%s/layers\.(\d+)/.*o_net/MatMul" % side, x.name)}
            for i in range(n):
                s, p = "%s.layers.%d." % (side, i), "%s%d" % (d, i)
                linear_of(p + ".qkv", s + "dec_attn.qkv_net", False)
                o = take(onet[str(i)]); linear(p + ".o", o, np.zeros(o.shape[1], np.float32), False)
                norm(p + ".an", s + "dec_attn.layer_norm")
                conv(p + ".f1", s + "pos_ff.CoreNet.0"); conv(p + ".f2", s + "pos_ff.CoreNet.2")
                norm(p + ".fn", s + "pos_ff.layer_norm")
        f = [x.input[1] for x in g.node if x.op_type == "MatMul" and "encoder/pos_emb" in x.name][0]
        T["freq"] = take(f).reshape(-1)
        scales = {round(const[i].item(), 7) for x in g.node if x.op_type == "Mul" and "attn" in x.name for i in x.input if i in const and const[i].size == 1 and 0 < const[i].item() < 1}
        meta["head"] = T["enc0.o.w"].shape[0]
        if len(scales) == 1: meta["head"] = int(round(1 / scales.pop() ** 2))          # scores are divided by its root
        meta["heads"] = T["enc0.o.w"].shape[0] // meta["head"]; meta["ff_kernel"] = W["encoder.layers.0.pos_ff.CoreNet.0.weight"].shape[2]
        meta["hidden"] = T["enc0.f1.b"].shape[0]; meta["max_frames"] = 75
    else:
        for side, d in (("encoder", "enc"), ("decoder", "dec")):
            n = count(side + r"\.mixer_blocks\.(\d+)\."); meta[side + "_blocks"] = n
            for i in range(n):
                s, p = "%s.mixer_blocks.%d." % (side, i), "%s%d" % (d, i)
                norm(p + ".tn", s + "time_mix.norm")
                dw(p + ".c1", s + "time_mix.fn.first_mix_layer.conv"); dw(p + ".c2", s + "time_mix.fn.second_mix_layer.conv")
                norm(p + ".cn", s + "channel_mix.norm")
                linear_of(p + ".f1", s + "channel_mix.fn.first_mix_layer.linear"); linear_of(p + ".f2", s + "channel_mix.fn.second_mix_layer.linear")
            norm(d + ".norm", side + ".norm")
    predictor("dur", "duration_predictor"); predictor("pitch", "pitch_predictor"); curve("pitch", "pitch_emb")
    if "energy_emb.weight" in W: predictor("energy", "energy_predictor"); curve("energy", "energy_emb")
    linear_of("proj", "proj", False)
left = set(W) - used
assert not left, "not used: %s" % sorted(left)[:5]

for kv in a.set: k, v = kv.split("=", 1); meta[k] = v
if a.name: meta["name"] = a.name
if a.frontend: meta["frontend"] = a.frontend
if a.rules: meta["rules"] = open(a.rules, encoding="utf-8").read()
if a.symbols:
    d = json.load(open(a.symbols, encoding="utf-8")); d = d.get("phoneme_id_map", d)
    meta["symbols"] = "\n".join("%d %s" % (v[0] if isinstance(v, list) else v, k) for k, v in d.items())

pre, avg = {}, {}
if a.keep: big = [k for k in big if not re.fullmatch(a.keep, k)]
if a.calib and big:
    # the largest value each input channel of each big matrix takes on real sentences; channels are scaled so that large
    # ones do not take the 8 bits from the small ones (after SmoothQuant); the weights get the inverse
    import onnxruntime as ort
    src = {}                                        # matrix (name in T) -> (tensor to watch, frames per row)
    for k in big:
        n = [x for x in g.node if x.op_type in ("MatMul", "Conv") and len(x.input) > 1 and origin.get(k) == x.input[1]][0]
        src[k] = (n.input[0], n.op_type)
    m = onnx.load(a.src); have = {o.name for o in m.graph.output}
    for t, _ in set(src.values()):
        if t not in have: m.graph.output.append(onnx.helper.make_empty_tensor_value_info(t))
    so = ort.SessionOptions(); so.graph_optimization_level = ort.GraphOptimizationLevel.ORT_DISABLE_ALL
    ses = ort.InferenceSession(m.SerializeToString(), so, providers=["CPUExecutionProvider"])
    names = sorted({t for t, _ in src.values()}); z = np.load(a.calib); top, mean = {}, {}
    for i in sorted({k.split("_", 1)[0] for k in z.files}, key=int):
        for n, v in zip(names, ses.run(names, {k.split("_", 1)[1]: z[k] for k in z.files if k.startswith(i + "_")})):
            conv_in = any(t == n and o == "Conv" for t, o in src.values())
            x = abs(v[0]).max(1 if conv_in else 0)
            top[n] = np.maximum(top.get(n, 0), x)
            y = v[0].astype(np.float64).sum(1 if conv_in else 0); cnt = v[0].shape[1 if conv_in else 0]
            o = mean.get(n, (0, 0)); mean[n] = (o[0] + y, o[1] + cnt)
    for k in big:
        t, op = src[k]; w = T[k + ".w"]; act = np.tile(top[t], w.shape[0] // len(top[t]))
        act = np.maximum(act, act.max() * 1e-3); wm = np.maximum(abs(w).max(1), abs(w).max() * 1e-3)
        s = act ** a.alpha / wm ** (1 - a.alpha); s /= np.exp(np.log(s).mean())
        pre[k] = (1 / s).astype(np.float32)
        T[k + ".w"] = w * s[:, None]
        avg[k] = np.tile(mean[t][0] / mean[t][1], w.shape[0] // len(top[t])) / s

def best_scale(v):
    # per output: the step that loses least, from the full range down to 0.7 of it
    top = abs(v).max(0); top[top == 0] = 127.0; s = top / 127; e = None
    for f in np.linspace(1, 0.7, 13):
        t = top * f / 127; d = ((np.clip(np.rint(v / t), -127, 127) * t - v) ** 2).sum(0)
        if e is None: e = d; s = t.copy()
        else: b = d < e; s[b] = t[b]; e = np.minimum(e, d)
    return s

out = {}
for k, v in T.items():
    if k in out: continue
    if a.q8 and k.endswith(".w") and k[:-2] in big:
        s = best_scale(v)
        if k[:-2] in pre: out[k[:-2] + ".p"] = (0, pre[k[:-2]])
        q = np.clip(np.rint(v / s), -127, 127)
        if k[:-2] in avg:                      # what rounding adds on average is taken out of the bias
            out[k[:-2] + ".b"] = (0, (T[k[:-2] + ".b"] - avg[k[:-2]] @ (q * s - v)).astype(np.float32))
        out[k] = (2, q.astype(np.int8)); out[k[:-2] + ".s"] = (0, s.astype(np.float32))
    elif a.fake and k.endswith(".w") and k[:-2] in big:
        s = abs(v).max(0) / 127.0; s[s == 0] = 1.0
        out[k] = (0, (np.clip(np.rint(v / s), -127, 127) * s).astype(np.float32))
    elif a.f32 or v.ndim == 1: out[k] = (0, v.astype(np.float32))
    else: out[k] = (1, v.astype(np.float16))
if a.espeak:
    for n, f in (("es.dict", "en_dict"), ("es.tables", "phontab"), ("es.programs", "phonindex")): out[n] = (2, np.fromfile(a.espeak + "/" + f, np.int8))
st = lambda s: struct.pack("<I", len(s.encode())) + s.encode()
tab = struct.pack("<I", len(meta)) + b"".join(st(k) + st(str(v)) for k, v in meta.items()) + struct.pack("<I", len(out))
data = bytearray()
for k, (ty, v) in out.items():
    data += b"\0" * (-len(data) % 64)
    b = np.ascontiguousarray(v).tobytes()
    tab += st(k) + struct.pack("<II", ty, v.ndim) + struct.pack("<III", *(list(v.shape) + [1, 1, 1])[:3]) + struct.pack("<QQ", len(data), len(b))
    data += b
tab += b"\0" * (-(32 + len(tab)) % 64)
body = tab + bytes(data)
rest = struct.pack("<IQQ", 0, 32 + len(body), 32 + len(tab))
head = b"FNRL" + struct.pack("<II", 1, zlib.crc32(body, zlib.crc32(rest))) + rest
open(a.dst, "wb").write(head + body)
print(a.dst, len(head) + len(body), {k: v for k, v in meta.items() if k not in ("symbols", "rules")})
