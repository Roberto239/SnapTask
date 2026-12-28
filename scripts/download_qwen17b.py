"""Parallel range downloader for the Qwen3-1.7B int4 ONNX source from HuggingFace."""
import concurrent.futures
import hashlib
import json
import os
import sys
import time
import urllib.request

REPO = "onnx-community/Qwen3-1.7B-ONNX"
PATH = "onnxruntime/cpu_and_mobile/cpu-int4-kld-block-128/model.onnx"
SIZE = 1408943689
CHUNK = 4 * 1024 * 1024
WORKERS = 6
OUT = r"C:\Users\Grimm\AppData\Local\Temp\opencode\snaptask-qa\qwen3-1.7b-src\model.onnx"
URL = f"https://huggingface.co/{REPO}/resolve/main/{PATH}"


def resolve_cdn():
    for attempt in range(12):
        try:
            req = urllib.request.Request(URL, headers={"Range": "bytes=0-1023", "User-Agent": "python"})
            with urllib.request.urlopen(req, timeout=40) as r:
                return r.geturl()
        except Exception as e:
            print(f"resolve attempt {attempt + 1}: {e}", flush=True)
            time.sleep(2 + attempt)
    raise RuntimeError("cannot resolve CDN URL")


def fetch(args):
    index, cdn = args
    start = index * CHUNK
    end = min(SIZE - 1, start + CHUNK - 1)
    expected = end - start + 1
    for attempt in range(20):
        try:
            if attempt and attempt % 5 == 0:
                cdn = resolve_cdn()
            req = urllib.request.Request(cdn, headers={"Range": f"bytes={start}-{end}", "User-Agent": "python"})
            with urllib.request.urlopen(req, timeout=90) as r:
                data = r.read()
            if len(data) != expected:
                raise IOError(f"short read {len(data)} != {expected}")
            with open(OUT, "r+b") as f:
                f.seek(start)
                f.write(data)
            return expected
        except Exception as e:
            if attempt == 19:
                raise
            print(f"chunk {index} attempt {attempt + 1}: {type(e).__name__}", flush=True)
            time.sleep(min(10, 1 + attempt))
    return 0


def missing_chunks():
    parts = (SIZE + CHUNK - 1) // CHUNK
    if not os.path.isfile(OUT) or os.path.getsize(OUT) != SIZE:
        with open(OUT, "wb") as f:
            f.truncate(SIZE)
        return list(range(parts))
    missing = []
    with open(OUT, "rb") as f:
        for i in range(parts):
            data = f.read(CHUNK)
            if not any(data):
                missing.append(i)
    return missing


def main():
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    cdn = resolve_cdn()
    pending = missing_chunks()
    print(f"resume: {len(pending)} chunks missing", flush=True)
    done = 0
    t0 = time.time()
    with concurrent.futures.ThreadPoolExecutor(WORKERS) as ex:
        for n in ex.map(fetch, [(i, cdn) for i in pending]):
            done += n
            if done // (32 * 1024 * 1024) != (done - n) // (32 * 1024 * 1024):
                dt = time.time() - t0
                print(f"resumed {done}/{len(pending) * CHUNK} bytes {dt:.0f}s {done / 1e6 / max(dt, 1):.2f} MB/s", flush=True)
    h = hashlib.sha256()
    with open(OUT, "rb") as f:
        for block in iter(lambda: f.read(16 * 1024 * 1024), b""):
            h.update(block)
    result = {"path": OUT, "size": os.path.getsize(OUT), "sha256": h.hexdigest(), "seconds": round(time.time() - t0, 1)}
    print(json.dumps(result), flush=True)
    with open(os.path.join(os.path.dirname(OUT), "download_result.json"), "w", encoding="utf-8") as f:
        json.dump(result, f, indent=2)


if __name__ == "__main__":
    sys.exit(main())
