"""End-to-end decode validation of the patched Qwen3-1.7B pack vs upstream graph."""
import os
import sys

import numpy as np
import onnxruntime as ort

SRC = r"C:\Users\Grimm\AppData\Local\Temp\opencode\snaptask-qa\qwen3-1.7b-src\model.onnx"
PACK = r"C:\Users\Grimm\AppData\Local\Temp\opencode\snaptask-qa\qwen3-1.7b\qwen3-1.7b-1\model.onnx"

s0 = ort.InferenceSession(SRC, providers=["CPUExecutionProvider"])
s1 = ort.InferenceSession(PACK, providers=["CPUExecutionProvider"])
cache = [f"{i}.{k}" for i in range(28) for k in ("key", "value")]
empty = np.zeros((1, 8, 0, 128), dtype=np.float32)

# Step 1: prompt of 3 tokens with empty KV cache, as QwenDecoder.step does.
ids = np.array([[151644, 872, 198]], dtype=np.int64)  # <|im_start|>user\n
f0 = {"input_ids": ids, "attention_mask": np.ones((1, 3), dtype=np.int64)}
f1 = dict(f0)
f1["num_logits_to_keep"] = np.array(1, dtype=np.int64)
for k in cache:
    f0[f"past_key_values.{k}"] = empty
    f1[f"past_key_values.{k}"] = empty
r0 = dict(zip([o.name for o in s0.get_outputs()], s0.run(None, f0)))
r1 = dict(zip([o.name for o in s1.get_outputs()], s1.run(None, f1)))
assert r0["logits"].shape == (1, 3, 151936)
assert r1["logits"].shape == (1, 1, 151936)
diff = np.abs(r1["logits"] - r0["logits"][:, -1:, :]).max()
print("prompt step: original", r0["logits"].shape, "patched", r1["logits"].shape, "max_abs_diff", float(diff))
assert diff < 1e-5, diff
top = np.argsort(r1["logits"][0, 0])[-5:][::-1]
print("top5 tokens", top.tolist(), "logits", r1["logits"][0, 0, top].tolist())
assert np.isfinite(r1["logits"]).all() and np.std(r1["logits"]) > 0.01

# Step 2: decode 1 token with returned present KV cache, single-token input.
next_id = np.array([[int(top[0])]], dtype=np.int64)
f2 = {
    "input_ids": next_id,
    "attention_mask": np.ones((1, 4), dtype=np.int64),
    "num_logits_to_keep": np.array(1, dtype=np.int64),
}
for k in cache:
    f2[f"past_key_values.{k}"] = r1[f"present.{k}"]
r2 = dict(zip([o.name for o in s1.get_outputs()], s1.run(None, f2)))
assert r2["logits"].shape == (1, 1, 151936)
assert all(r2[f"present.{k}"].shape == (1, 8, 4, 128) for k in cache)
print("decode step: logits", r2["logits"].shape, "kv_len", r2["present.0.key"].shape[2],
      "finite", bool(np.isfinite(r2["logits"]).all()), "top1", int(np.argmax(r2["logits"][0, 0])))
print("DECODE VALIDATION PASSED")
