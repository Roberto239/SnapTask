"""Summarize SnapTask QA metrics without depending on the logcat buffer."""
import argparse
import csv
from pathlib import Path
from statistics import median

CORPUS = Path(__file__).resolve().parents[1] / "app/src/androidTest/assets/real_photos"
BUNDLED = "qwen3-0.6b-q4-acc4-v1"


def summarize(path, compare):
    names = sorted(p.name for p in CORPUS.glob("*.jpg"))
    if len(names) != 36:
        raise ValueError(f"Expected 36 photos, found {len(names)}")
    with path.open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream, delimiter="\t"))
    modes = list(dict.fromkeys(r["mode"] for r in rows))
    if modes[:2] != ["rules", BUNDLED] or len(modes) != (3 if compare else 2):
        raise ValueError(f"Unexpected or missing modes: {modes}")
    if compare and not modes[2].startswith("qwen3-1.7b/"):
        raise ValueError("Missing Qwen3-1.7B results")
    results = []
    baseline = None
    for mode in modes:
        group = [r for r in rows if r["mode"] == mode]
        if [r["file"] for r in group] != names:
            raise ValueError(f"Incomplete, duplicated or out-of-order results for {mode}")
        ocr = [int(r["ocrMs"]) for r in group]
        if baseline is not None and baseline != ocr:
            raise ValueError("Modes must use the same OCR pass")
        baseline = ocr
        elapsed = [int(r["ms"]) for r in group]
        total = [a + b for a, b in zip(ocr, elapsed)]
        if mode != "rules" and any(int(r["events"]) and not int(r["tokens"]) for r in group):
            raise ValueError(f"Missing decoder output for {mode}")

        def score(key, count):
            values = [r[key] for r in group if r[key] != ""]
            if len(values) != count or any(v not in ("0", "1") for v in values):
                raise ValueError(f"Invalid {key} results for {mode}")
            return f"{sum(map(int, values))}/{count}"

        results.append([
            mode, len(group), ocr[0], median(ocr[1:]), elapsed[0], median(elapsed[1:]),
            median(total[1:]), sum(n > 10000 for n in total[1:]),
            round(max(int(r["pssKiB"]) for r in group) / 1024),
            sum(int(r["events"]) for r in group), sum(int(r["details"]) for r in group),
            score("titleHit", 4), score("detailHit", 4), score("dateHit", 4),
            score("timeHit", 3), score("falseSchedule", 5),
        ])
    print("mode photos firstOCR warmOCR firstParse warmParse warmSum over10s maxPssMiB "
          "events details titles places dates times falseSchedules")
    for result in results:
        print(*result)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("report", type=Path)
    parser.add_argument("--compare", action="store_true", help="Require results for both Qwen models")
    args = parser.parse_args()
    summarize(args.report, args.compare)
