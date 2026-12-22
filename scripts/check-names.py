#!/usr/bin/env python3
"""Checks the bundled name lists against iNaturalist's open data (a 40 MB download).

Reports names in app/src/main/assets/names that are no longer current, and names used by the on-phone
models or the pest list that are out of date but not in synonyms.csv. Run scripts/fetch-models.sh first.
It only reports: look each one up before adding it, because the same species name in the same family
is often a different plant.
"""
import csv
import gzip
import io
import urllib.request
import zipfile
from pathlib import Path

TAXA = "https://inaturalist-open-data.s3.amazonaws.com/taxa.csv.gz"
ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets"


def rows(path):
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.strip() and not line.startswith("#"):
            yield line.split(",")


def species(name):
    return " ".join(name.split()[:2])


def model_names():
    for model in ("birds", "plants", "insects"):
        path = ASSETS / f"models/{model}.tflite"
        if path.exists():
            with zipfile.ZipFile(path) as z:
                yield from z.read("probability-labels-en.txt").decode("utf-8").splitlines()
    labels = ASSETS / "models/birdnet_labels.txt"
    if labels.exists():
        yield from (line.split("_")[0] for line in labels.read_text(encoding="utf-8").splitlines())


def main():
    with urllib.request.urlopen(TAXA) as response:
        data = io.BytesIO(response.read())
    current, old = set(), set()
    with gzip.open(data, "rt", encoding="utf-8") as f:
        for row in csv.DictReader(f, delimiter="\t"):
            (current if row["active"] == "true" else old).add(row["name"])

    synonyms = {row[0]: row[1].split("/") for row in rows(ASSETS / "names/synonyms.csv")}
    maori = [row[0] for row in rows(ASSETS / "names/maori.csv")]
    pests = [row[0] for row in rows(ASSETS / "pests/nz.csv") if "*" not in row[0]]

    problems = [f"synonyms.csv: {a} is itself a current name" for a in synonyms if a in current]
    problems += [f"synonyms.csv: {b} isn't current" for names in synonyms.values() for b in names if b not in current]
    problems += [f"maori.csv: {name} isn't current" for name in maori if name not in current]
    used = {species(name) for name in [*model_names(), *pests]}
    missing = sorted(n for n in used if n in old and n not in current and n not in synonyms)

    print("\n".join(problems) or "Every name in the lists is current.")
    print(f"\nOut of date, and not in synonyms.csv ({len(missing)}): {', '.join(missing) or 'none'}")
    raise SystemExit(1 if problems else 0)


if __name__ == "__main__":
    main()
