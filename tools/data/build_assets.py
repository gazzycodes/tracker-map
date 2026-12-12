#!/usr/bin/env python3
"""
Builds the offline intelligence files the app ships in app/src/main/assets/intel/.

Inputs (download them first, see tools/data/README.md):
  --adguard DIR    AdGuard companiesdb dist/trackers.json + dist/companies.json  (CC BY-SA 4.0)
  --stalker FILE   Echap stalkerware-indicators ioc.yaml                          (CC BY 4.0)
  --geo DIR        sapics ip-location-db server-country-ipv{4,6}-num.csv and
                   origin-asn-ipv{4,6}-num.csv                                     (PDDL, public domain)
  --ne DIR         Natural Earth ne_50m / ne_110m admin_0 countries geojson         (public domain)
  --out DIR        app/src/main/assets/intel

Outputs:
  trackers.tsv     companies, trackers and domain -> tracker rows
  geo4.bin geo6.bin    IP range -> country (sorted range starts, gaps marked "--")
  asn4.bin asn6.bin    IP range -> ASN number, asn_names.tsv  ASN -> owner name
  countries.tsv    ISO code, name, label latitude, label longitude
  land.bin         land dots on a 2-degree grid for drawing the globe
  stalkerware.tsv  package names, signing certificate hashes and network indicators
"""
import argparse
import csv
import json
import math
import os
import re
import struct

TRACKER_CATEGORIES = {
    "advertising", "site_analytics", "mobile_analytics", "telemetry", "pornvertising", "social_media",
}


def build_trackers(adg_dir, out):
    t = json.load(open(os.path.join(adg_dir, "trackers.json"), encoding="utf-8"))
    c = json.load(open(os.path.join(adg_dir, "companies.json"), encoding="utf-8"))
    cats = t["categories"]
    used_companies = set()
    lines = ["# Derived from AdGuard companiesdb (whotracks.me based), CC BY-SA 4.0. See NOTICE.md",
             "#updated\t" + t.get("timeUpdated", "")]
    tracker_rows = []
    for tid, tr in sorted(t["trackers"].items()):
        cat = cats.get(str(tr.get("categoryId")), "unknown")
        comp = tr.get("companyId") or tid
        used_companies.add(comp)
        tracker_rows.append(f"T\t{tid}\t{clean(tr.get('name', tid))}\t{cat}\t{comp}")
    company_rows = []
    for cid in sorted(used_companies):
        info = c["companies"].get(cid, {})
        company_rows.append(f"C\t{cid}\t{clean(info.get('name', cid))}\t{clean(info.get('websiteUrl', ''))}")
    domain_rows = [f"D\t{d.lower()}\t{tid}" for d, tid in sorted(t["trackerDomains"].items()) if tid in t["trackers"]]
    with open(os.path.join(out, "trackers.tsv"), "w", encoding="utf-8") as f:
        f.write("\n".join(lines + company_rows + tracker_rows + domain_rows) + "\n")
    n_track = sum(1 for r in tracker_rows if r.split("\t")[3] in TRACKER_CATEGORIES)
    print(f"trackers.tsv: {len(company_rows)} companies, {len(tracker_rows)} entries ({n_track} tracking), {len(domain_rows)} domains")


def clean(s):
    return re.sub(r"[\t\r\n]+", " ", str(s)).strip()


def read_ranges(path, value_col):
    with open(path, newline="", encoding="utf-8") as f:
        for row in csv.reader(f):
            if not row:
                continue
            yield int(row[0]), int(row[1]), row[value_col:]


def merged(ranges, gap_value):
    """Turns (start, end, value) rows into sorted (start, value) boundaries, filling holes with gap_value."""
    out = []
    expect = 0
    for start, end, value in ranges:
        if start > expect:
            if not out or out[-1][1] != gap_value:
                out.append((expect, gap_value))
        if not out or out[-1][1] != value:
            out.append((start, value))
        expect = end + 1
    out.append((expect, gap_value))
    return out


def build_geo(geo_dir, out):
    for fam, bits in (("4", 32), ("6", 128)):
        rows = ((s, e, v[0]) for s, e, v in read_ranges(os.path.join(geo_dir, f"server-country-ipv{fam}-num.csv"), 2))
        if fam == "6":
            rows = ((s >> 64, e >> 64, v) for s, e, v in rows)
        b = merged(rows, "--")
        with open(os.path.join(out, f"geo{fam}.bin"), "wb") as f:
            f.write(b"TMG" + fam.encode() + struct.pack(">I", len(b)))
            fmt = ">I" if fam == "4" else ">Q"
            for start, _ in b:
                f.write(struct.pack(fmt, start))
            for _, code in b:
                f.write(code.encode("ascii")[:2].ljust(2, b"-"))
        print(f"geo{fam}.bin: {len(b)} ranges")


def build_asn(geo_dir, out):
    names = {}
    for fam in ("4", "6"):
        def rows():
            for s, e, v in read_ranges(os.path.join(geo_dir, f"origin-asn-ipv{fam}-num.csv"), 2):
                asn = int(v[0])
                names.setdefault(asn, clean(v[1]) if len(v) > 1 else "")
                if fam == "6":
                    yield s >> 64, e >> 64, asn
                else:
                    yield s, e, asn
        b = merged(rows(), 0)
        with open(os.path.join(out, f"asn{fam}.bin"), "wb") as f:
            f.write(b"TMA" + fam.encode() + struct.pack(">I", len(b)))
            fmt = ">I" if fam == "4" else ">Q"
            for start, _ in b:
                f.write(struct.pack(fmt, start))
            for _, asn in b:
                f.write(struct.pack(">I", asn))
        print(f"asn{fam}.bin: {len(b)} ranges")
    with open(os.path.join(out, "asn_names.tsv"), "w", encoding="utf-8") as f:
        for asn in sorted(names):
            if names[asn]:
                f.write(f"{asn}\t{names[asn][:60]}\n")
    print(f"asn_names.tsv: {len(names)} networks")


def point_in_ring(x, y, ring):
    inside = False
    j = len(ring) - 1
    for i in range(len(ring)):
        xi, yi = ring[i][0], ring[i][1]
        xj, yj = ring[j][0], ring[j][1]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi + 1e-12) + xi:
            inside = not inside
        j = i
    return inside


def build_countries(ne_dir, out):
    d = json.load(open(os.path.join(ne_dir, "countries50.geojson"), encoding="utf-8"))
    seen = {}
    for feat in d["features"]:
        p = feat["properties"]
        code = p.get("ISO_A2_EH") or p.get("ISO_A2")
        if not code or code == "-99" or len(code) != 2:
            continue
        if code in seen:
            continue
        seen[code] = (clean(p.get("NAME_EN") or p["NAME"]), float(p["LABEL_Y"]), float(p["LABEL_X"]))
    with open(os.path.join(out, "countries.tsv"), "w", encoding="utf-8") as f:
        f.write("# Natural Earth admin 0 countries (public domain): code, name, label lat, label lon\n")
        for code in sorted(seen):
            name, lat, lon = seen[code]
            f.write(f"{code}\t{name}\t{lat:.3f}\t{lon:.3f}\n")
    print(f"countries.tsv: {len(seen)} countries")

    # Land dots for the globe, from the coarser 110m shapes.
    land = json.load(open(os.path.join(ne_dir, "countries.geojson"), encoding="utf-8"))
    polys = []
    for feat in land["features"]:
        g = feat["geometry"]
        rings = [g["coordinates"][0]] if g["type"] == "Polygon" else [pp[0] for pp in g["coordinates"]]
        for r in rings:
            xs = [pt[0] for pt in r]
            ys = [pt[1] for pt in r]
            polys.append((min(xs), max(xs), min(ys), max(ys), r))
    dots = []
    step = 2.0
    lat = -58.0
    while lat <= 84.0:
        # Keep dots evenly spaced on the sphere: fewer per row near the poles.
        lon_step = step / max(0.25, math.cos(math.radians(lat)))
        lon = -180.0
        while lon < 180.0:
            for (x0, x1, y0, y1, r) in polys:
                if x0 <= lon <= x1 and y0 <= lat <= y1 and point_in_ring(lon, lat, r):
                    dots.append((lat, lon))
                    break
            lon += lon_step
        lat += step
    with open(os.path.join(out, "land.bin"), "wb") as f:
        f.write(b"TMLD" + struct.pack(">I", len(dots)))
        for la, lo in dots:
            f.write(struct.pack(">hh", int(round(la * 100)), int(round(lo * 100))))
    print(f"land.bin: {len(dots)} dots")


def build_stalkerware(path, out):
    # The file is a simple YAML list; parse just what we need without a YAML library.
    entries = []
    cur = None
    section = None
    for raw in open(path, encoding="utf-8"):
        line = raw.rstrip("\n")
        if line.startswith("- name:"):
            cur = {"name": line.split(":", 1)[1].strip(), "packages": [], "certificates": [], "websites": [],
                   "c2": [], "type": "stalkerware"}
            entries.append(cur)
            section = None
            continue
        if cur is None:
            continue
        m = re.match(r"^  (\w[\w-]*):\s*(.*)$", line)
        if m:
            key, val = m.group(1), m.group(2).strip()
            section = key
            if key == "type" and val:
                cur["type"] = val
            continue
        m = re.match(r"^  -\s+(.*)$", line) or re.match(r"^    -\s+(.*)$", line)
        if m and section:
            val = m.group(1).strip().strip("'\"")
            if section in ("packages", "certificates", "websites"):
                cur[section].append(val)
            elif section == "c2":
                cur["c2"].append(val)
    rows = ["# Derived from Echap stalkerware-indicators (CC BY 4.0). kind, value, app name, type"]
    for e in entries:
        for p in e["packages"]:
            rows.append(f"P\t{p}\t{clean(e['name'])}\t{e['type']}")
        for c in e["certificates"]:
            rows.append(f"S\t{c.upper()}\t{clean(e['name'])}\t{e['type']}")
        for w in e["websites"] + e["c2"]:
            host = w.split("//")[-1].split("/")[0].lower()
            if host and not re.match(r"^\d+\.\d+\.\d+\.\d+$", host) and ":" not in host:
                rows.append(f"H\t{host}\t{clean(e['name'])}\t{e['type']}")
            elif re.match(r"^\d+\.\d+\.\d+\.\d+$", host):
                rows.append(f"I\t{host}\t{clean(e['name'])}\t{e['type']}")
    with open(os.path.join(out, "stalkerware.tsv"), "w", encoding="utf-8") as f:
        f.write("\n".join(rows) + "\n")
    print(f"stalkerware.tsv: {len(entries)} apps, {len(rows) - 1} indicators")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--adguard", required=True)
    ap.add_argument("--stalker", required=True)
    ap.add_argument("--geo", required=True)
    ap.add_argument("--ne", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    build_trackers(a.adguard, a.out)
    build_geo(a.geo, a.out)
    build_asn(a.geo, a.out)
    build_countries(a.ne, a.out)
    build_stalkerware(a.stalker, a.out)


if __name__ == "__main__":
    main()
