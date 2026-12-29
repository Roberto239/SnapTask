"""Validate and summarize RussianPhotoBenchmark reports. Standard library only."""
import argparse
import csv
import statistics
from pathlib import Path

CASES = Path(__file__).resolve().parents[1] / "app/src/androidTest/assets/russian_photos/cases.tsv"
LABELS = ("date", "time", "title", "detail")


def load(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream, delimiter="\t"))
    index = {row["sample"]: row for row in rows}
    if not rows or len(index) != len(rows):
        raise ValueError(f"{path}: empty or duplicate sample")
    return index


def report(path):
    cases = load(CASES)
    rows = load(path)
    if cases.keys() != rows.keys():
        raise ValueError(f"{path}: missing/extra samples {cases.keys() ^ rows.keys()}")
    for name, row in rows.items():
        for key in LABELS:
            if row[key] not in ({"-"} if cases[name][key] == "-" else {"0", "1"}):
                raise ValueError(f"{name}: invalid {key}")
        for key in ("ocrMs", "pssKiB"):
            if int(row[key]) <= 0:
                raise ValueError(f"{name}: invalid {key}")
        for key in ("word", "number"):
            if not 0 <= int(row[key + "Hits"]) <= int(row[key + "s"]):
                raise ValueError(f"{name}: invalid {key} count")
    print(path)
    for photos in [True, False]:
        keys = [name for name, sample in cases.items() if (sample["card"] == "-") == photos]
        group = [rows[name] for name in keys]
        metrics = {}
        for label in LABELS:
            graded = [row[label] for row in group if row[label] != "-"]
            metrics[label] = f"{graded.count('1')}/{len(graded)}"
        for label in ("word", "number"):
            hits = sum(int(row[label + "Hits"]) for row in group)
            total = sum(int(row[label + "s"]) for row in group)
            metrics[label] = f"{hits}/{total}"
        ms = [int(row["ocrMs"]) for row in group]
        pss = max(int(row["pssKiB"]) for row in group) / 1024
        negatives = [rows[k] for k in keys if cases[k]["date"] == cases[k]["time"] == "null"]
        false = sum(r["date"] != "1" or r["time"] != "1" for r in negatives)
        print("public" if photos else "cards", len(keys), metrics,
              f"falseSchedule={false}/{len(negatives)}", f"median={statistics.median(ms)}ms",
              f"total={sum(ms)}ms maxSamplePss={pss:.1f}MiB")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reports", type=Path, nargs="+")
    for filename in parser.parse_args().reports:
        report(filename)
