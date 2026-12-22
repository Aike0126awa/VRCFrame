#!/usr/bin/env python3
"""
Reproducible builder for VRCFrame's zero-hardcoding global two-layer trilingual
offline reverse-geocoding assets:
  1. app/src/main/assets/geo_borders.bin.gz  (Natural Earth 1:10m Admin-0 polygons)
  2. app/src/main/assets/geo_places.tsv.gz   (GeoNames cities15000 + admin1/2 + alternateNamesV2)

All raw downloads are staged in /tmp/vrcframe_geo_build and deleted upon completion.
Requires only Python 3 standard library + curl.
"""

import gzip
import io
import math
import os
import re
import shutil
import struct
import subprocess
import sys
import zipfile
from collections import defaultdict

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS_DIR = os.path.join(REPO_ROOT, "app", "src", "main", "assets")
WORK_DIR = "/tmp/vrcframe_geo_build"

NE_COUNTRIES_URL = "https://naciscdn.org/naturalearth/10m/cultural/ne_10m_admin_0_countries.zip"
GN_CITIES_URL = "https://download.geonames.org/export/dump/cities15000.zip"
GN_ADMIN1_URL = "https://download.geonames.org/export/dump/admin1CodesASCII.txt"
GN_ADMIN2_URL = "https://download.geonames.org/export/dump/admin2Codes.txt"
GN_ALTNAMES_URL = "https://download.geonames.org/export/dump/alternateNamesV2.zip"

ADM0_A3_TO_ISO2 = {
    "FRA": "FR",
    "NOR": "NO",
    "HKG": "HK",
    "MAC": "MO",
    "TWN": "TW",
    "CHN": "CN",
    "SGP": "SG",
    "MYS": "MY",
    "JPN": "JP",
    "KOR": "KR",
    "USA": "US",
    "CAN": "CA",
    "GBR": "GB",
    "KOS": "XK",
    "SOL": "SO",
    "CYN": "CY",
    "SAH": "EH",
}

# Small/high-density territories keep finer border resolution (~50m)
FINE_BORDER_ISOS = {"MO", "HK", "SG", "MC", "VA", "SM", "LI", "GI", "MT", "BH", "AD"}

# Single-tier city-states / SARs where city == territory (avoid "Macau · Macau")
SINGLE_TIER_ISOS = {"MO", "HK", "SG", "MC", "VA", "SM", "GI"}

# Direct-controlled municipalities / metro admin1s where admin1 is the city & cities15000 are districts
METRO_ADMIN1_CODES = {
    "CN.22",  # Beijing
    "CN.23",  # Shanghai
    "CN.28",  # Tianjin
    "CN.33",  # Chongqing
    "JP.40",  # Tokyo
    "JP.32",  # Osaka
    "KR.11",  # Seoul
    "KR.10",  # Busan
}


def download(url: str, dest: str) -> None:
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        print(f"  [cached] {os.path.basename(dest)}")
        return
    print(f"  [downloading] {url}")
    subprocess.run(["curl", "-fSL", "--retry", "3", "-o", dest, url], check=True)


def perp_dist(pt, a, b) -> float:
    x, y = pt
    x1, y1 = a
    x2, y2 = b
    dx, dy = x2 - x1, y2 - y1
    if dx == 0.0 and dy == 0.0:
        return math.hypot(x - x1, y - y1)
    t = max(0.0, min(1.0, ((x - x1) * dx + (y - y1) * dy) / (dx * dx + dy * dy)))
    return math.hypot(x - (x1 + t * dx), y - (y1 + t * dy))


def douglas_peucker(points, eps: float):
    if len(points) <= 4:
        return points
    # Iterative DP to avoid recursion depth issues on huge coastlines
    keep = [False] * len(points)
    keep[0] = True
    keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        s, e = stack.pop()
        max_d = -1.0
        idx = -1
        a, b = points[s], points[e]
        for i in range(s + 1, e):
            d = perp_dist(points[i], a, b)
            if d > max_d:
                max_d = d
                idx = i
        if max_d > eps and idx != -1:
            keep[idx] = True
            stack.append((s, idx))
            stack.append((idx, e))
    return [pt for pt, k in zip(points, keep) if k]


def encode_varint(n: int, out: bytearray) -> None:
    # ZigZag encode signed 32-bit int -> unsigned varint
    u = (n << 1) ^ (n >> 31)
    u &= 0xFFFFFFFF
    while u >= 0x80:
        out.append((u & 0x7F) | 0x80)
        u >>= 7
    out.append(u)


def read_dbf_records(dbf_bytes: bytes):
    num_records, header_len, record_len = struct.unpack("<IHH", dbf_bytes[4:12])
    fields = []
    pos = 32
    while pos < header_len - 1 and dbf_bytes[pos] != 0x0D:
        name = dbf_bytes[pos : pos + 11].split(b"\x00", 1)[0].decode("ascii", errors="ignore")
        ftype = chr(dbf_bytes[pos + 11])
        flen = dbf_bytes[pos + 16]
        fields.append((name, ftype, flen))
        pos += 32

    records = []
    offset = header_len
    for _ in range(num_records):
        rec_bytes = dbf_bytes[offset : offset + record_len]
        offset += record_len
        if not rec_bytes or rec_bytes[0:1] == b"*":
            records.append({})
            continue
        p = 1
        rec = {}
        for name, _, flen in fields:
            val = rec_bytes[p : p + flen].decode("utf-8", errors="ignore").strip(" \x00")
            rec[name] = val
            p += flen
        records.append(rec)
    return records


def build_borders_asset(ne_zip_path: str, out_path: str) -> tuple[int, int]:
    print("Building Layer 1: geo_borders.bin.gz ...")
    with zipfile.ZipFile(ne_zip_path, "r") as zf:
        shp_name = next(n for n in zf.namelist() if n.endswith(".shp"))
        dbf_name = next(n for n in zf.namelist() if n.endswith(".dbf"))
        shp_bytes = zf.read(shp_name)
        dbf_bytes = zf.read(dbf_name)

    dbf_records = read_dbf_records(dbf_bytes)
    polygons = []  # list of (iso2, min_lat_e5, max_lat_e5, min_lon_e5, max_lon_e5, pts_e5)
    seen_isos = set()

    pos = 100  # skip 100-byte shapefile header
    rec_idx = 0
    while pos + 8 <= len(shp_bytes) and rec_idx < len(dbf_records):
        _, content_words = struct.unpack(">II", shp_bytes[pos : pos + 8])
        pos += 8
        content_len = content_words * 2
        rec_end = pos + content_len
        meta = dbf_records[rec_idx]
        rec_idx += 1

        iso2 = meta.get("ISO_A2_EH", "").strip().upper()
        if len(iso2) != 2 or iso2 == "-9" or not iso2.isalpha():
            adm0_a3 = meta.get("ADM0_A3", "").strip().upper()
            iso2 = ADM0_A3_TO_ISO2.get(adm0_a3, "")
        if len(iso2) != 2 or not iso2.isalpha():
            pos = rec_end
            continue

        shape_type = struct.unpack("<I", shp_bytes[pos : pos + 4])[0]
        if shape_type != 5:  # Polygon
            pos = rec_end
            continue

        num_parts, num_points = struct.unpack("<II", shp_bytes[pos + 36 : pos + 44])
        parts = list(struct.unpack(f"<{num_parts}I", shp_bytes[pos + 44 : pos + 44 + 4 * num_parts]))
        parts.append(num_points)
        pts_offset = pos + 44 + 4 * num_parts

        eps = 0.0005 if iso2 in FINE_BORDER_ISOS else 0.0045
        seen_isos.add(iso2)

        for p_i in range(num_parts):
            start_pt = parts[p_i]
            end_pt = parts[p_i + 1]
            if end_pt - start_pt < 4:
                continue
            ring = []
            for k in range(start_pt, end_pt):
                lon, lat = struct.unpack("<dd", shp_bytes[pts_offset + k * 16 : pts_offset + (k + 1) * 16])
                ring.append((lon, lat))

            # Skip tiny uninhabited islets unless fine-border territory
            lons = [p[0] for p in ring]
            lats = [p[1] for p in ring]
            bbox_span = max(max(lons) - min(lons), max(lats) - min(lats))
            if iso2 not in FINE_BORDER_ISOS and bbox_span < 0.03:
                continue

            simp = douglas_peucker(ring, eps)
            if len(simp) < 4:
                continue

            pts_e5 = [(int(round(lat * 1e5)), int(round(lon * 1e5))) for lon, lat in simp]
            # Remove consecutive duplicates
            dedup = [pts_e5[0]]
            for pt in pts_e5[1:]:
                if pt != dedup[-1]:
                    dedup.append(pt)
            if len(dedup) < 3:
                continue

            min_lat = min(p[0] for p in dedup)
            max_lat = max(p[0] for p in dedup)
            min_lon = min(p[1] for p in dedup)
            max_lon = max(p[1] for p in dedup)
            polygons.append((iso2, min_lat, max_lat, min_lon, max_lon, dedup))

        pos = rec_end

    buf = bytearray()
    buf.extend(b"VGEO")
    buf.append(1)  # version
    buf.extend(struct.pack(">H", len(polygons)))
    for iso2, min_lat, max_lat, min_lon, max_lon, pts in polygons:
        buf.extend(iso2.encode("ascii"))
        buf.extend(struct.pack(">iiiiH", min_lat, max_lat, min_lon, max_lon, len(pts)))
        lat0, lon0 = pts[0]
        buf.extend(struct.pack(">ii", lat0, lon0))
        prev_lat, prev_lon = lat0, lon0
        for lat, lon in pts[1:]:
            encode_varint(lat - prev_lat, buf)
            encode_varint(lon - prev_lon, buf)
            prev_lat, prev_lon = lat, lon

    with gzip.open(out_path, "wb", compresslevel=9) as gz:
        gz.write(buf)

    print(
        f"  -> {len(seen_isos)} countries/territories, {len(polygons)} polygons, "
        f"{os.path.getsize(out_path) / 1024:.1f} KB gzipped"
    )
    fine_polys = [p for p in polygons if p[0] in FINE_BORDER_ISOS]
    return len(seen_isos), len(polygons), fine_polys


def clean_en_name(name: str) -> str:
    s = name.strip()
    s = re.sub(r"\s*\(.*?\)\s*$", "", s).strip()
    for suffix in (
        " Special Administrative Region",
        " Autonomous Region",
        " Municipality",
        " Prefecture",
        " Province",
        " Shi",
        " Qu",
        " Xian",
        " City",
        "-shi",
        "-ku",
        "-to",
        "-fu",
        " Ward",
    ):
        if len(s) > len(suffix) + 2 and s.endswith(suffix):
            s = s[: -len(suffix)].strip()
    return s


def clean_zh_name(name: str) -> str:
    s = name.strip()
    s = re.sub(r"\s*[（(].*?[）)]\s*$", "", s).strip()
    for suffix in ("特别行政区", "特別行政區", "自治区", "自治區", "直辖市", "直轄市", "市", "都", "府", "省"):
        if len(s) > len(suffix) + 1 and s.endswith(suffix):
            s = s[: -len(suffix)].strip()
    return s


def point_in_poly_e5(lat_e5: int, lon_e5: int, pts_e5) -> bool:
    inside = False
    n = len(pts_e5)
    j = n - 1
    for i in range(n):
        yi, xi = pts_e5[i]
        yj, xj = pts_e5[j]
        if ((yi > lat_e5) != (yj > lat_e5)) and (lon_e5 < (xj - xi) * (lat_e5 - yi) / (yj - yi) + xi):
            inside = not inside
        j = i
    return inside


def build_places_asset(
    cities_zip: str,
    admin1_path: str,
    admin2_path: str,
    altnames_zip: str,
    out_path: str,
    fine_polys=None,
) -> int:
    print("Building Layer 2: geo_places.tsv.gz ...")

    # 1. Load admin1 and admin2 maps: code -> (geoname_id, ascii_name)
    admin1_map = {}
    with open(admin1_path, "r", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 4:
                admin1_map[parts[0]] = (int(parts[3]), parts[2] or parts[1])

    admin2_map = {}
    with open(admin2_path, "r", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 4:
                admin2_map[parts[0]] = (int(parts[3]), parts[2] or parts[1])

    # 2. Load cities15000
    cities = []
    needed_ids = set()
    with zipfile.ZipFile(cities_zip, "r") as zf:
        txt_name = next(n for n in zf.namelist() if n.endswith(".txt"))
        with zf.open(txt_name, "r") as raw:
            for line_b in raw:
                parts = line_b.decode("utf-8", errors="ignore").rstrip("\n").split("\t")
                if len(parts) < 15:
                    continue
                gid = int(parts[0])
                name = parts[1].strip()
                asciiname = parts[2].strip() or name
                lat = float(parts[4])
                lon = float(parts[5])
                fcode = parts[7].strip()
                iso = parts[8].strip().upper()
                a1 = parts[10].strip()
                a2 = parts[11].strip()
                pop = int(parts[14]) if parts[14].isdigit() else 0
                if len(iso) != 2:
                    continue

                a1_key = f"{iso}.{a1}" if a1 else ""
                a2_key = f"{iso}.{a1}.{a2}" if (a1 and a2) else ""
                a1_info = admin1_map.get(a1_key)
                a2_info = admin2_map.get(a2_key)

                needed_ids.add(gid)
                if a1_info:
                    needed_ids.add(a1_info[0])
                if a2_info:
                    needed_ids.add(a2_info[0])

                cities.append((gid, iso, lat, lon, asciiname, fcode, a1_key, a1_info, a2_info, pop))

    print(f"  Loaded {len(cities)} cities, streaming alternateNamesV2 for {len(needed_ids)} IDs...")

    # 3. Stream alternateNamesV2.zip without extracting to disk
    # Store best name per (gid, lang_bucket) with priority score (preferred > normal > short)
    best_names = {}  # (gid, bucket) -> (score, name)
    lang_map = {
        "zh-cn": "zh_cn",
        "zh-hans": "zh_cn",
        "zh": "zh",
        "zh-tw": "zh_tw",
        "zh-hant": "zh_tw",
        "zh-hk": "zh_hk",
        "en": "en",
    }

    with zipfile.ZipFile(altnames_zip, "r") as zf:
        txt_name = next(
            (n for n in zf.namelist() if os.path.basename(n).lower() == "alternatenamesv2.txt"),
            next(n for n in zf.namelist() if n.endswith(".txt") and "iso-" not in n.lower()),
        )
        print(f"  Streaming {txt_name} from {os.path.basename(altnames_zip)}...")
        with zf.open(txt_name, "r") as raw:
            for line_b in raw:
                parts = line_b.decode("utf-8", errors="ignore").rstrip("\n").split("\t")
                if len(parts) < 8:
                    continue
                gid_str = parts[1]
                if not gid_str.isdigit():
                    continue
                gid = int(gid_str)
                if gid not in needed_ids:
                    continue
                lang = parts[2].strip().lower()
                bucket = lang_map.get(lang)
                if not bucket:
                    continue
                alt_name = parts[3].strip()
                if not alt_name:
                    continue
                is_pref = parts[4] == "1"
                is_short = parts[5] == "1"
                is_colloq = parts[6] == "1"
                is_hist = parts[7] == "1"
                if is_hist:
                    continue
                score = (10 if is_pref else 0) + (5 if is_short else 0) - (3 if is_colloq else 0) - len(alt_name) * 0.01
                key = (gid, bucket)
                prev = best_names.get(key)
                if prev is None or score > prev[0]:
                    best_names[key] = (score, alt_name)

    def resolve_trilingual(gid: int, fallback_en: str, is_city: bool):
        en_raw = best_names.get((gid, "en"), (0, fallback_en))[1]
        en = clean_en_name(en_raw) or clean_en_name(fallback_en) or fallback_en
        zh_cn_raw = (
            best_names.get((gid, "zh_cn"), (0, ""))[1]
            or best_names.get((gid, "zh"), (0, ""))[1]
            or best_names.get((gid, "zh_tw"), (0, ""))[1]
            or best_names.get((gid, "zh_hk"), (0, ""))[1]
        )
        zh_tw_raw = (
            best_names.get((gid, "zh_tw"), (0, ""))[1]
            or best_names.get((gid, "zh_hk"), (0, ""))[1]
            or best_names.get((gid, "zh"), (0, ""))[1]
            or zh_cn_raw
        )
        zh_cn = (clean_zh_name(zh_cn_raw) if is_city else zh_cn_raw.strip()) if zh_cn_raw else en
        zh_tw = (clean_zh_name(zh_tw_raw) if is_city else zh_tw_raw.strip()) if zh_tw_raw else zh_cn
        return zh_cn, zh_tw, en

    # Identify primary territory city (PPLC / highest-pop) for single-tier city-states/SARs
    single_tier_primary = {}
    for gid, iso, lat, lon, asciiname, fcode, a1_key, a1_info, a2_info, pop in cities:
        if iso not in SINGLE_TIER_ISOS:
            continue
        score = (1_000_000_000 if fcode == "PPLC" else 0) + pop
        prev = single_tier_primary.get(iso)
        if prev is None or score > prev[0]:
            single_tier_primary[iso] = (score, resolve_trilingual(gid, asciiname, is_city=True))

    # 4. Normalize into unified two-level rows:
    # iso \t lat \t lon \t city_en \t city_cn \t city_tw \t dist_en \t dist_cn \t dist_tw
    lines = []
    for gid, iso, lat, lon, asciiname, fcode, a1_key, a1_info, a2_info, pop in cities:
        # Geometric sanity check: skip entries whose coordinates lie inside a fine-border territory
        # (e.g. Macau/HK/SG) when GeoNames tagged them under a different country code
        if fine_polys and iso not in FINE_BORDER_ISOS:
            lat_e5, lon_e5 = int(round(lat * 1e5)), int(round(lon * 1e5))
            in_other_fine = False
            for f_iso, min_la, max_la, min_lo, max_lo, pts_e5 in fine_polys:
                if f_iso != iso and min_la <= lat_e5 <= max_la and min_lo <= lon_e5 <= max_lo:
                    if point_in_poly_e5(lat_e5, lon_e5, pts_e5):
                        in_other_fine = True
                        break
            if in_other_fine:
                continue

        p_cn, p_tw, p_en = resolve_trilingual(gid, asciiname, is_city=False)
        p_city_cn, p_city_tw, p_city_en = resolve_trilingual(gid, asciiname, is_city=True)

        if iso in SINGLE_TIER_ISOS:
            city_cn, city_tw, city_en = single_tier_primary.get(iso, (0, (p_city_cn, p_city_tw, p_city_en)))[1]
            dist_cn = dist_tw = dist_en = ""
        elif a1_key in METRO_ADMIN1_CODES and a1_info is not None:
            m_cn, m_tw, m_en = resolve_trilingual(a1_info[0], a1_info[1], is_city=True)
            city_cn, city_tw, city_en = m_cn, m_tw, m_en
            if p_en.lower() != m_en.lower() and p_city_cn != m_cn:
                dist_cn, dist_tw, dist_en = p_cn, p_tw, p_en
            else:
                dist_cn = dist_tw = dist_en = ""
        elif a2_info is not None and iso in {"CN", "JP", "KR", "TW"}:
            # In East Asia, admin2 represents prefecture-level city / county; place is district/town
            c_cn, c_tw, c_en = resolve_trilingual(a2_info[0], a2_info[1], is_city=True)
            city_cn, city_tw, city_en = c_cn, c_tw, c_en
            if p_en.lower() != c_en.lower() and p_city_cn != c_cn:
                dist_cn, dist_tw, dist_en = p_cn, p_tw, p_en
            else:
                dist_cn = dist_tw = dist_en = ""
        else:
            city_cn, city_tw, city_en = p_city_cn, p_city_tw, p_city_en
            dist_cn = dist_tw = dist_en = ""

        # Deduplicate repeated fields for maximum Gzip compactness
        out_city_en = city_en
        out_city_cn = "" if city_cn == city_en else city_cn
        out_city_tw = "" if city_tw == city_cn else city_tw

        out_dist_en = dist_en
        out_dist_cn = "" if dist_cn == dist_en else dist_cn
        out_dist_tw = "" if dist_tw == dist_cn else dist_tw

        lines.append(
            f"{iso}\t{lat:.4f}\t{lon:.4f}\t{out_city_en}\t{out_city_cn}\t{out_city_tw}\t"
            f"{out_dist_en}\t{out_dist_cn}\t{out_dist_tw}\n"
        )

    with gzip.open(out_path, "wt", encoding="utf-8", compresslevel=9, newline="\n") as gz:
        gz.writelines(lines)

    print(f"  -> {len(lines)} places, {os.path.getsize(out_path) / 1024:.1f} KB gzipped")
    return len(lines)


def main():
    os.makedirs(WORK_DIR, exist_ok=True)
    os.makedirs(ASSETS_DIR, exist_ok=True)
    try:
        ne_zip = os.path.join(WORK_DIR, "ne_10m_admin_0_countries.zip")
        cities_zip = os.path.join(WORK_DIR, "cities15000.zip")
        admin1_txt = os.path.join(WORK_DIR, "admin1CodesASCII.txt")
        admin2_txt = os.path.join(WORK_DIR, "admin2Codes.txt")
        altnames_zip = os.path.join(WORK_DIR, "alternateNamesV2.zip")

        download(NE_COUNTRIES_URL, ne_zip)
        download(GN_CITIES_URL, cities_zip)
        download(GN_ADMIN1_URL, admin1_txt)
        download(GN_ADMIN2_URL, admin2_txt)
        download(GN_ALTNAMES_URL, altnames_zip)

        borders_out = os.path.join(ASSETS_DIR, "geo_borders.bin.gz")
        places_out = os.path.join(ASSETS_DIR, "geo_places.tsv.gz")

        _, _, fine_polys = build_borders_asset(ne_zip, borders_out)
        build_places_asset(cities_zip, admin1_txt, admin2_txt, altnames_zip, places_out, fine_polys=fine_polys)

        total_kb = (os.path.getsize(borders_out) + os.path.getsize(places_out)) / 1024.0
        print(f"Done! Total offline geo assets size: {total_kb:.1f} KB ({total_kb / 1024:.2f} MB)")
    finally:
        if os.path.exists(WORK_DIR):
            shutil.rmtree(WORK_DIR, ignore_errors=True)
            print(f"Cleaned temporary directory: {WORK_DIR}")


if __name__ == "__main__":
    main()
