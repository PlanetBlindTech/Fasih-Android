#!/usr/bin/env python3
"""A Phonon model (Gradium: config.json, tokenizer.json, model.safetensors and voice files) -> one Fasih Neural voice file.

convert_phonon.py <folder> <out.fnv> [--voices A.safetensors B.safetensors ...] [--f32] [--set KEY=VALUE ...]
  --f32     every number in 32 bits, also those the model was published with in 16
No number is rounded: what was published in 16 bits stays in 16, the rest stays in 32. The weights are stored in the very
order the kernels read, so a phone uses the file's own pages and copies nothing.
Every tensor the speaking part needs must be used exactly once; anything unknown is refused."""
import argparse, json, os, re, struct, sys, zlib
import numpy as np

ap = argparse.ArgumentParser()
ap.add_argument("src"); ap.add_argument("dst")
ap.add_argument("--voices", nargs="*", default=[]); ap.add_argument("--names", nargs="*", default=[])
ap.add_argument("--f32", action="store_true")
ap.add_argument("--set", action="append", default=[], metavar="KEY=VALUE")
a = ap.parse_args()

def tensors(path):
    b = np.memmap(path, np.uint8, "r")
    n = struct.unpack("<Q", b[:8].tobytes())[0]
    h = json.loads(b[8:8 + n].tobytes()); h.pop("__metadata__", None)
    out = {}
    for k, v in h.items():
        s, e = v["data_offsets"]; raw = b[8 + n + s:8 + n + e]
        if v["dtype"] == "BF16": x = (raw.view("<u2").astype(np.uint32) << 16).view(np.float32)
        elif v["dtype"] == "F16": x = raw.view("<f2").astype(np.float32)
        elif v["dtype"] == "F32": x = np.array(raw.view("<f4"))
        else: raise SystemExit("unknown type " + v["dtype"])
        out[k] = x.reshape(v["shape"])
    return out

W = tensors(os.path.join(a.src, "model.safetensors"))
cfg = json.load(open(os.path.join(a.src, "config.json")))
used = set()
def take(n):
    if n in used: raise SystemExit("used twice: " + n)
    used.add(n); return W[n].astype(np.float32)

lm, mi = cfg["flow_lm"], cfg["mimi"]
def need(c, why):
    if not c: raise SystemExit("this engine does not have: " + why)
need(lm.get("gelu", "erf") == "erf" and mi.get("gelu", "erf") == "erf", "another gelu")
need(lm.get("time_rms_norm") == "rms", "another time norm")
need(lm.get("flow_type", "lsd") == "lsd" and cfg["lsd_decode_steps"] == 1, "another flow")
need(not lm.get("z_dim") and not lm.get("num_kv_heads") and not lm.get("attn_dim"), "grouped attention")
need(mi["n_residual_layers"] == 1 and mi["channels"] == 1 and not mi.get("decoder_dimension"), "another decoder")
need(not cfg.get("prefix_sinks") and not cfg.get("audio_delay"), "prefix sinks")

T, meta = {}, {}
def linear(dst, w, b=None):                         # w: [out, in] -> panels of 8 outputs, in the order the kernels read
    out, inp = w.shape
    if b is not None and np.any(b): T[dst + ".b"] = ("f32", b)
    z = np.zeros(((out + 7) // 8 * 8, inp), np.float32); z[:out] = w
    T[dst + ".m"] = (kind(w), z.reshape(-1, 8, inp).transpose(0, 2, 1).copy())
def kind(w):                                        # 16 bits only where the model itself was published in 16 (its 8-bit
    if a.f32: return "f32"                          # fractions fit in them whole); everything else keeps its 32
    e = np.abs(w.astype(np.float16).astype(np.float32) - w).max()
    return "f16" if e <= 3.1e-8 else "f32"
def norm(dst, base):
    T[dst + ".g"], T[dst + ".b"] = ("f32", take(base + ".weight")), ("f32", take(base + ".bias"))
def stack(dst, base, n, scaled):
    for i in range(n):
        b, d = f"{base}.layers.{i}", f"{dst}{i}"
        s1 = take(b + ".layer_scale_1.scale")[:, None] if scaled else 1.0
        s2 = take(b + ".layer_scale_2.scale")[:, None] if scaled else 1.0
        norm(d + ".n1", b + ".norm1"); norm(d + ".n2", b + ".norm2")
        linear(d + ".qkv", take(b + ".self_attn.in_proj.weight"))
        linear(d + ".o", take(b + ".self_attn.out_proj.weight") * s1)
        linear(d + ".f1", take(b + ".linear1.weight"))
        linear(d + ".f2", take(b + ".linear2.weight") * s2)

F = "flow_lm."
C = F + "condition_provider.conditioners."
voices = a.voices or [os.path.join(a.src, "default-voice.safetensors")]
sp = take(C + "speaker_wavs.output_proj.weight")
names = a.names or [os.path.splitext(os.path.basename(v))[0] for v in voices]
for i, v in enumerate(voices):
    x = tensors(v)["speaker_wavs"]; need(x.ndim == 3 and x.shape[0] == 1 and x.shape[1] == lm["d_model"], "another voice file")
    x = x[0].T @ sp.T
    T[f"v{i}"] = ("f32", x.copy())
stack("t", F + "transformer", lm["num_layers"], False)
# conditions that never change here: one speaker, the model's own pace
cond = np.zeros(lm["d_model"], np.float32)
for c in cfg["conditioners"]:
    if c["name"] == "num_speakers":
        row = c["lut"]["possible_values"].index("1")
        cond = cond + take(C + "num_speakers.output_proj.weight") @ take(C + "num_speakers.embed.weight")[row]
    elif c["name"] == "duration_delta":
        half = c["continuous"]["dim"] // 2
        cond = cond + take(C + "duration_delta.output_proj.weight") @ np.r_[np.ones(half), np.zeros(half)].astype(np.float32)
    else: raise SystemExit("unknown condition " + c["name"])
linear("in", take(F + "input_linear.weight"), cond)
norm("on", F + "out_norm")
linear("eos", take(F + "out_eos.weight"), take(F + "out_eos.bias"))
T["bos"] = ("f32", take(F + "bos_emb"))
# the flow: its two times are always 0 and 1
N = F + "flow_net."
def time_of(i, t):
    x = t * take(N + f"time_embed.{i}.freqs"); x = np.r_[np.cos(x), np.sin(x)]
    m = N + f"time_embed.{i}.mlp."
    x = take(m + "0.weight") @ x + take(m + "0.bias"); x = x / (1 + np.exp(-x))
    x = take(m + "2.weight") @ x + take(m + "2.bias")
    return x * take(m + "3.alpha") / np.sqrt((x * x).mean() + 1e-5)
t_emb = (time_of(0, 0.0) + time_of(1, 1.0)) * 0.5
linear("fc", take(N + "cond_embed.weight"), take(N + "cond_embed.bias") + t_emb)
linear("fi", take(N + "input_proj.weight"), take(N + "input_proj.bias"))
for i in range(lm["flow_depth"]):
    b, d = N + f"res_blocks.{i}", f"f{i}"
    norm(d + ".n", b + ".in_ln")
    linear(d + ".a", take(b + ".adaLN_modulation.1.weight"), take(b + ".adaLN_modulation.1.bias"))
    linear(d + ".f1", take(b + ".mlp.0.weight"), take(b + ".mlp.0.bias"))
    linear(d + ".f2", take(b + ".mlp.2.weight"), take(b + ".mlp.2.bias"))
linear("fa", take(N + "final_layer.adaLN_modulation.1.weight"), take(N + "final_layer.adaLN_modulation.1.bias"))
linear("fo", take(N + "final_layer.linear.weight"), take(N + "final_layer.linear.bias"))

# the decoder
M = "mimi."
qw = take(M + "quantizer.output_proj.weight")[:, :, 0]
qb = take(M + "quantizer.output_proj.bias") if M + "quantizer.output_proj.bias" in W else 0
std, mean = take(F + "emb_std"), take(F + "emb_mean")
linear("dq", qw * std[None], qw @ mean + qb)
hop = int(np.prod(mi["ratios"])); up = round(mi["sample_rate"] / hop / mi["frame_rate"])
u = take(M + "upsample.convtr.convtr.weight")[:, 0].T; need(u.shape[0] == 2 * up, "another upsampling")
T["up"] = ("f32", u.copy())
stack("d", M + "decoder_transformer.transformer", mi["transformer_num_layers"], True)
def conv(dst, base):                        # [out, in, k] -> a row of k frames in, out
    w = take(base + ".weight"); o, i, k = w.shape
    linear(dst, w.transpose(0, 2, 1).reshape(o, k * i), take(base + ".bias"))
def tconv(dst, base, s):                    # [in, out, 2s] -> (the frame before, this frame) in, s frames out
    w = take(base + ".weight"); i, o, k = w.shape; need(k == 2 * s, "another kernel")
    w = np.concatenate([w[:, :, s:], w[:, :, :s]])  # [2 in, out, s]
    linear(dst, w.transpose(2, 1, 0).reshape(s * o, 2 * i), np.tile(take(base + ".bias"), s))
D = M + "decoder.model."
conv("c0", D + "0.conv")
j = 1
for i, s in enumerate(mi["ratios"]):
    tconv(f"u{i}", D + f"{j + 1}.convtr", s); conv(f"r{i}.a", D + f"{j + 2}.block.1.conv"); conv(f"r{i}.b", D + f"{j + 2}.block.3.conv")
    j += 3
conv("c1", D + f"{j + 1}.conv")

# the reader's pieces
tk = json.load(open(os.path.join(a.src, "tokenizer.json")))
need(tk["model"]["type"] == "Unigram" and tk["normalizer"] == {"type": "Prepend", "prepend": "\u2581"} and tk["model"]["byte_fallback"], "another tokenizer")
vocab = tk["model"]["vocab"]
control = [t["id"] for t in tk["added_tokens"]]
pieces = [p for p, _ in vocab]
for i in control: pieces[i] = ""
need(not any("\n" in p for p in pieces), "a line break in a piece")
meta["pieces"] = "\n".join(pieces)
T["piece_score"] = ("f32", np.array([s for _, s in vocab], np.float32))
e = take(C + "transcript_in_segment.embed.weight")[:len(vocab)]
if C + "transcript_in_segment.output_proj.weight" in W: e = e @ take(C + "transcript_in_segment.output_proj.weight").T
T["emb"] = (kind(e), e.copy())

skip = {n for n in W if "learnt_padding" in n or ".flow.w_s_t." in n or n.startswith("mimi_speaker.") or n.startswith("mimi.encoder") or n.startswith("mimi.downsample")}
left = set(W) - used - skip
need(not left, "tensors nobody knows: " + ", ".join(sorted(left)[:5]))

meta["temperature"] = 0.3                             # steadier than the 0.8 it came with on single letters and signs; the same on words
meta.update(arch="phonon", no_bias=1, dim=lm["d_model"], heads=lm["num_heads"], layers=lm["num_layers"], hidden=lm["dim_feedforward"], latent=lm["ldim"],
            flow=lm["flow_dim"], flow_blocks=lm["flow_depth"], d_dim=mi["dimension"], d_heads=mi["transformer_num_heads"],
            d_layers=mi["transformer_num_layers"], d_hidden=mi["transformer_dim_feedforward"], d_context=mi["transformer_context"],
            up=up, filters=mi["n_filters"], ratios=" ".join(map(str, mi["ratios"])), rate=mi["sample_rate"], kernel=mi["kernel_size"],
            last_kernel=mi["last_kernel_size"], res_kernel=mi["residual_kernel_size"], speakers=len(voices), speaker_names="\n".join(names),
            lang=" ".join(cfg.get("languages") or []), eos=str(cfg["eos_threshold"]))
need(lm["max_period"] == 10000 and mi["transformer_max_period"] == 10000, "another period")
if cfg.get("languages") == ["ja"]: meta["signs_apart"] = 1   # it was taught with a space between every two signs
for kv in a.set:
    k, v = kv.split("=", 1); meta[k] = v

def text(s):
    b = str(s).encode(); return struct.pack("<I", len(b)) + b
table = struct.pack("<I", len(meta)) + b"".join(text(k) + text(v) for k, v in meta.items()) + struct.pack("<I", len(T))
data, at = [], 0
for n, (t, x) in T.items():
    raw = np.ascontiguousarray(x, {"f32": "<f4", "f16": "<f2", "i8": "i1"}[t]).tobytes()
    d = list(x.shape) + [1] * (3 - x.ndim)
    table += text(n) + struct.pack("<IIIIIQQ", {"f32": 0, "f16": 1, "i8": 2}[t], x.ndim, *d, at, len(raw))
    pad = -len(raw) % 64; data += [raw, b"\0" * pad]; at += len(raw) + pad
start = (32 + len(table) + 63) // 64 * 64
body = struct.pack("<IQQ", 0, start + at, start) + table + b"\0" * (start - 32 - len(table)) + b"".join(data)
with open(a.dst, "wb") as f: f.write(b"FNRL" + struct.pack("<II", 1, zlib.crc32(body)) + body)
print(f"{a.dst}: {(start + at) / 1e6:.1f} MB, {len(T)} tensors, {len(voices)} voices")
