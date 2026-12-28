"""Assemble and verify the SnapTask Qwen3-1.7B int4 ONNX model pack.

Source: onnx-community/Qwen3-1.7B-ONNX
        onnxruntime/cpu_and_mobile/cpu-int4-kld-block-128/model.onnx (1,408,943,689 B)
Downloaded by scripts/download_qwen17b.py into the staging directory.
Tokenizer files are copied verbatim from app/src/main/assets/qwen.
"""
import hashlib
import json
import os
import shutil
import sys
import zipfile

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

sys.path.insert(0, os.path.dirname(__file__))
import verify_qwen_pack

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
STAGE = r"C:\Users\Grimm\AppData\Local\Temp\opencode\snaptask-qa"
SRC = os.path.join(STAGE, "qwen3-1.7b-src")
PACK = os.path.join(STAGE, "qwen3-1.7b", "qwen3-1.7b-1")
ZIP = os.path.join(STAGE, "qwen3-1.7b", "qwen3-1.7b-1.zip")
BUNDLED = os.path.join(ROOT, "app", "src", "main", "assets", "qwen")
ALLOWED = ("model.onnx", "model.onnx_data", "tokens.txt", "merges.txt", "config.json")


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(16 * 1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def patch_num_logits_to_keep(src_model, dst_model):
    """Add the INT64 scalar `num_logits_to_keep` input and slice logits to the last K rows.

    The upstream ORT GenAI export emits full-sequence logits [B, S, 151936] and has no
    `num_logits_to_keep` input; QwenDecoder.kt requires it and reads only the last token.
    """
    m = onnx.load(src_model, load_external_data=False)
    g = m.graph
    if "num_logits_to_keep" in [i.name for i in g.input]:
        shutil.copyfile(src_model, dst_model)
        return
    logits_out = next(o for o in g.output if o.name == "logits")
    producer = next(n for n in g.node if "logits" in n.output)
    producer.output[list(producer.output).index("logits")] = "logits_full"
    logits_out.name = "logits_full"
    logits_out.type.tensor_type.shape.dim[1].dim_param = "sequence_length"

    g.input.append(helper.make_tensor_value_info("num_logits_to_keep", TensorProto.INT64, []))
    consts = {
        "qwen17b_gather_idx": np.array([1], dtype=np.int64),
        "qwen17b_zero": np.array([0], dtype=np.int64),
        "qwen17b_slice_ends": np.array([np.iinfo(np.int64).max] * 3, dtype=np.int64),
        "qwen17b_slice_axes": np.array([0, 1, 2], dtype=np.int64),
        "qwen17b_slice_steps": np.array([1, 1, 1], dtype=np.int64),
    }
    for name, arr in consts.items():
        g.initializer.append(numpy_helper.from_array(arr, name=name))
    g.node.extend([
        helper.make_node("Shape", ["logits_full"], ["qwen17b_logits_shape"], name="qwen17b_shape"),
        helper.make_node("Gather", ["qwen17b_logits_shape", "qwen17b_gather_idx"], ["qwen17b_seq_len"],
                         axis=0, name="qwen17b_gather"),
        helper.make_node("Sub", ["qwen17b_seq_len", "num_logits_to_keep"], ["qwen17b_start_mid"], name="qwen17b_sub"),
        helper.make_node("Concat", ["qwen17b_zero", "qwen17b_start_mid", "qwen17b_zero"],
                         ["qwen17b_slice_starts"], axis=0, name="qwen17b_concat_start"),
        helper.make_node("Slice", ["logits_full", "qwen17b_slice_starts", "qwen17b_slice_ends",
                                   "qwen17b_slice_axes", "qwen17b_slice_steps"],
                         ["logits"], name="qwen17b_slice_logits"),
    ])
    logits_out.name = "logits"
    logits_out.type.tensor_type.shape.dim[1].dim_param = "num_logits_to_keep"
    onnx.save_model(m, dst_model)


def assemble():
    os.makedirs(PACK, exist_ok=True)
    src_model = os.path.join(SRC, "model.onnx")
    src_data = os.path.join(SRC, "model.onnx_data")
    assert os.path.isfile(src_model), src_model
    patched = os.path.join(SRC, "model.patched.onnx")
    if not os.path.isfile(patched):
        patch_num_logits_to_keep(src_model, patched)
    shutil.copyfile(patched, os.path.join(PACK, "model.onnx"))
    if os.path.isfile(src_data):
        shutil.copyfile(src_data, os.path.join(PACK, "model.onnx_data"))
    for name in ("tokens.txt", "merges.txt"):
        shutil.copyfile(os.path.join(BUNDLED, name), os.path.join(PACK, name))
    src_config = os.path.join(SRC, "config.json")
    if os.path.isfile(src_config) and os.path.getsize(src_config) <= 1024 * 1024:
        shutil.copyfile(src_config, os.path.join(PACK, "config.json"))
    assert set(os.listdir(PACK)) <= set(ALLOWED), os.listdir(PACK)

    verify_qwen_pack.main(PACK)

    entries = [f for f in ALLOWED if os.path.isfile(os.path.join(PACK, f))]
    with zipfile.ZipFile(ZIP, "w", compression=zipfile.ZIP_STORED) as z:
        for name in entries:
            z.write(os.path.join(PACK, name), arcname=name)
    with zipfile.ZipFile(ZIP) as z:
        assert set(z.namelist()) == set(entries), z.namelist()
        assert z.testzip() is None
    unpacked_size = sum(os.path.getsize(os.path.join(PACK, f)) for f in entries)
    result = {
        "zip": ZIP,
        "zipSize": os.path.getsize(ZIP),
        "zipSha256": sha256(ZIP),
        "unpackedDir": PACK,
        "unpackedSize": unpacked_size,
        "files": {f: os.path.getsize(os.path.join(PACK, f)) for f in entries},
        "modelSha256": sha256(os.path.join(PACK, "model.onnx")),
    }
    print(json.dumps(result, indent=2), flush=True)
    with open(os.path.join(STAGE, "qwen3-1.7b", "pack_result.json"), "w", encoding="utf-8") as f:
        json.dump(result, f, indent=2)


if __name__ == "__main__":
    sys.exit(assemble())
