"""
Builds every regional map and the catalogue the app reads.

    python tools/build_maps.py <output folder>

Files that already exist are kept, so an interrupted run continues where it stopped.
"""
import datetime
import hashlib
import json
import os
import subprocess
import sys

here = os.path.dirname(os.path.abspath(__file__))
out = sys.argv[1]
os.makedirs(out, exist_ok=True)
BUILD = "20261221"
version = int(BUILD)
regions = json.load(open(os.path.join(here, "regions.json"), encoding="utf-8"))


def extract(name, bbox, zmin, zmax):
    path = os.path.join(out, name)
    if not os.path.exists(path):
        subprocess.run([sys.executable, os.path.join(here, "extract_map.py"), path + ".part",
                        "--url", f"https://build.protomaps.com/{BUILD}.pmtiles",
                        "--bbox", ",".join(map(str, bbox)), "--min", str(zmin), "--max", str(zmax)], check=True)
        os.replace(path + ".part", path)
    return path


extract("greece.pmtiles", [19.2, 34.7, 29.8, 41.85], 0, 8)
catalogue = []
for r in regions:
    path = extract(f"{r['id']}-{version}.pmtiles", r["bbox"], 10, 14)
    data = open(path, "rb").read()
    catalogue.append({**r, "version": version, "file": os.path.basename(path), "size": len(data),
                      "sha256": hashlib.sha256(data).hexdigest()})
    print(r["id"], round(len(data) / 1e6, 1), "MB", flush=True)
with open(os.path.join(out, "catalogue.json"), "wb") as f:
    f.write(json.dumps({"format": 1, "built": str(datetime.date.today()),
                        "attribution": "© OpenStreetMap contributors, Protomaps", "regions": catalogue},
                       ensure_ascii=False, indent=1).encode())
print("total", round(sum(c["size"] for c in catalogue) / 1e6), "MB")
