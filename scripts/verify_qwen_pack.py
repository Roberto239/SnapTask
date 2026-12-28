"""Verify a Qwen ONNX pack against QwenDecoder.kt / QwenPacks.kt requirements."""
import hashlib
import json
import os
import sys

import numpy as np
import onnx
import onnxruntime as ort

BUNDLED = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "qwen")
FLOAT_TYPES = {onnx.TensorProto.FLOAT, onnx.TensorProto.FLOAT16}


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(16 * 1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def main(path):
    model_path = os.path.join(path, "model.onnx")
    data_path = os.path.join(path, "model.onnx_data")
    m = onnx.load(model_path, load_external_data=False)
    ins = list(m.graph.input)
    outs = list(m.graph.output)
    in_names = [i.name for i in ins]
    out_names = [o.name for o in outs]
    import re
    layers = sorted(int(x) for x in (re.fullmatch(r"past_key_values\.(\d+)\.key", n).group(1)
                                     for n in in_names if re.fullmatch(r"past_key_values\.(\d+)\.key", n)))
    assert 28 <= len(layers) <= 40 and layers == list(range(len(layers))), f"layers: {layers}"
    cache = [f"{i}.{k}" for i in layers for k in ("key", "value")]
    positions = "position_ids" in in_names
    required = {"input_ids", "attention_mask", "num_logits_to_keep"} | {f"past_key_values.{k}" for k in cache}
    if positions:
        required.add("position_ids")
    assert set(in_names) == required, ("extra/missing inputs",
                                       sorted(set(in_names) - required), sorted(required - set(in_names)))
    assert set(out_names) == {"logits"} | {f"present.{k}" for k in cache}, ("outputs mismatch",
                                                                           sorted(set(out_names) ^ ({f"present.{k}" for k in cache} | {"logits"})))
    by_in = {i.name: i for i in ins}
    by_out = {o.name: o for o in outs}
    for name in ["input_ids", "attention_mask"] + (["position_ids"] if positions else []):
        t = by_in[name].type.tensor_type
        shape = [d.dim_value if d.dim_value else (-1 if d.HasField("dim_param") else 0) for d in t.shape.dim]
        assert t.elem_type == onnx.TensorProto.INT64 and len(shape) == 2 and shape[1] == -1, (name, shape, t.elem_type)
    keep = by_in["num_logits_to_keep"].type.tensor_type
    assert keep.elem_type == onnx.TensorProto.INT64 and len(keep.shape.dim) == 0, keep
    logits = by_out["logits"].type.tensor_type
    logits_shape = [d.dim_value or d.dim_param for d in logits.shape.dim]
    assert logits.elem_type in FLOAT_TYPES and len(logits_shape) == 3 and 151669 <= logits_shape[-1] <= 152064, (logits_shape, logits.elem_type)
    kv_type = by_in[f"past_key_values.{cache[0]}"].type.tensor_type.elem_type
    assert kv_type in FLOAT_TYPES, kv_type
    for key in cache:
        for info in (by_in[f"past_key_values.{key}"].type.tensor_type, by_out[f"present.{key}"].type.tensor_type):
            # ORT Java TensorInfo reports symbolic dim_param as -1, same as bundled 0.6B.
            dims = [d.dim_value if d.dim_value else (-1 if d.HasField("dim_param") else 0) for d in info.shape.dim]
            assert info.elem_type == kv_type and len(dims) == 4 and dims[1] == 8 and dims[2] == -1 and dims[3] == 128, (key, dims)
    print("ONNX graph check: OK", "layers", len(layers), "positions", positions,
          "logits", logits_shape, "logits_type", onnx.TensorProto.DataType.Name(logits.elem_type),
          "kv_type", onnx.TensorProto.DataType.Name(kv_type))

    np_dtype = np.float16 if kv_type == onnx.TensorProto.FLOAT16 else np.float32
    sess = ort.InferenceSession(model_path, providers=["CPUExecutionProvider"])
    feeds = {
        "input_ids": np.array([[151644]], dtype=np.int64),
        "attention_mask": np.array([[1]], dtype=np.int64),
        "num_logits_to_keep": np.array(1, dtype=np.int64),
    }
    if positions:
        feeds["position_ids"] = np.array([[0]], dtype=np.int64)
    empty = np.zeros((1, 8, 0, 128), dtype=np_dtype)
    for key in cache:
        feeds[f"past_key_values.{key}"] = empty
    res = sess.run(None, feeds)
    out = {n.name: v for n, v in zip(sess.get_outputs(), res)}
    lg = out["logits"]
    print("ORT step: logits shape", lg.shape, "dtype", lg.dtype, "finite", bool(np.isfinite(lg).all()))
    assert lg.shape == (1, 1, logits_shape[-1]), lg.shape
    for key in cache:
        assert out[f"present.{key}"].shape == (1, 8, 1, 128), (key, out[f"present.{key}"].shape)

    total = 0
    for f in sorted(os.listdir(path)):
        p = os.path.join(path, f)
        if os.path.isfile(p):
            total += os.path.getsize(p)
            print("file", f, os.path.getsize(p))
    weights = os.path.getsize(model_path) + (os.path.getsize(data_path) if os.path.exists(data_path) else 0)
    print(json.dumps({
        "weights": weights,
        "unpackedSize": total,
        "model_sha256": sha256(model_path),
    }, indent=2))
    assert 700_000_000 <= weights <= 1_600_000_000, weights
    assert open(os.path.join(path, "tokens.txt"), "rb").read() == open(os.path.join(BUNDLED, "tokens.txt"), "rb").read()
    assert open(os.path.join(path, "merges.txt"), "rb").read() == open(os.path.join(BUNDLED, "merges.txt"), "rb").read()
    print("ALL CHECKS PASSED")


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
