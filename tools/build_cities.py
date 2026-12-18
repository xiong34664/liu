#!/usr/bin/env python3
"""Rebuild the offline city dataset (app/src/main/assets/cities15000.tsv) from GeoNames.

Data sources (GeoNames, CC BY 4.0):
  - https://download.geonames.org/export/dump/cities15000.zip
  - https://download.geonames.org/export/dump/alternateNamesV2.zip
  - https://download.geonames.org/export/dump/admin1CodesASCII.txt
  Downloaded/extracted 2026-12-18 from the official dump server.

Reproduce:
  python3 tools/build_cities.py --src-dir /tmp/geonames --out app/src/main/assets/cities15000.tsv

The script downloads the two ZIPs into --src-dir if the raw files are missing, then streams
the GeoNames dumps (no 2GB extraction needed) and writes a compact 6-column TSV:
  lat<TAB>lng<TAB>chinese_name<TAB>country<TAB>admin1<TAB>population

Selection rules:
  China (CN): feature codes PPLC/PPLA/PPLA2 (municipalities, provincial capitals and
    prefecture-level seats; district/township/neighbourhood codes PPL/PPLA3/PPLA4/PPLX dropped).
  HK/MO: PPLC only (Hong Kong / Macau; district seats such as Sha Tin / Mong Kok dropped).
  TW: PPLC/PPLA/PPLA2 (capital, municipalities and county seats).
  Rest of world: PPLC (capital), PPLA (first-order admin seat), and PPL/PPLA2 with
    population >= 500000 (major cities; all PPLX neighbourhoods dropped).
  Every kept entry must have a Chinese name from alternateNamesV2: language priority
    zh-Hans > zh-CN/zh-SG > zh > zh-Hant/zh-TW/zh-HK, then isPreferredName, then
    isShortName, excluding historic names. Entries without a Chinese name are dropped.
    Names are converted to Simplified Chinese using the vendored OpenCC dictionaries
    (tools/data/TSCharacters.txt + TSPhrases.txt, Apache-2.0), then normalized
    (drop administrative suffix 市/特别市; keep short names like 津市/堺市/荣市).
    A small documented alias table fixes known preferred-name issues (e.g. 杜拜 -> 迪拜).
"""
import argparse
import io
import os
import re
import sys
import urllib.request
import zipfile

CITIES_ZIP = "cities15000.zip"
ALTS_ZIP = "alternateNamesV2.zip"
ADMIN1_TXT = "admin1CodesASCII.txt"
CITIES_URL = "https://download.geonames.org/export/dump/" + CITIES_ZIP
ALTS_URL = "https://download.geonames.org/export/dump/" + ALTS_ZIP
ADMIN1_URL = "https://download.geonames.org/export/dump/" + ADMIN1_TXT
DATASET_VERSION = 2

MAJOR_CITY_POP = 500_000
TIE_RADIUS_KM = 5.0
MAX_RADIUS_KM = 60.0
EARTH_RADIUS_KM = 6371.0

# Simplified Chinese preferred; zh/zh-Hant only as fallback when no simplified name exists.
LANG_RANK = {
    "zh-hans": 0,
    "zh-cn": 1,
    "zh-sg": 1,
    "zh": 2,
    "zh-hant": 3,
    "zh-tw": 3,
    "zh-hk": 3,
}
CJK_RE = re.compile(r"[\u4e00-\u9fff]")
# Explicit, documented fixes after name selection (GeoNames zh-Hans sometimes uses a
# regional transcription that differs from the standard Mainland Chinese name).
ALIASES = {
    "杜拜": "迪拜",
}
TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
OPENCC_DIR = os.path.join(TOOLS_DIR, "data")


def load_opencc():
    """Load OpenCC traditional->simplified phrase and character tables (first candidate)."""
    phrases = {}
    chars = {}
    for filename, table in (("TSPhrases.txt", phrases), ("TSCharacters.txt", chars)):
        path = os.path.join(OPENCC_DIR, filename)
        if not os.path.exists(path):
            raise SystemExit(f"missing OpenCC dictionary: {path}")
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.rstrip("\n")
                if not line or line.startswith("#"):
                    continue
                parts = line.split("\t")
                if len(parts) < 2:
                    continue
                table[parts[0]] = parts[1].split(" ")[0]
    return phrases, chars


OPENCC_PHRASES, OPENCC_CHARS = load_opencc()
OPENCC_PHRASE_MAX = max(len(k) for k in OPENCC_PHRASES) if OPENCC_PHRASES else 0


def to_simplified(text):
    out = []
    i = 0
    n = len(text)
    while i < n:
        matched = False
        for size in range(min(OPENCC_PHRASE_MAX, n - i), 1, -1):
            chunk = text[i:i + size]
            if chunk in OPENCC_PHRASES:
                out.append(OPENCC_PHRASES[chunk])
                i += size
                matched = True
                break
        if matched:
            continue
        ch = text[i]
        out.append(OPENCC_CHARS.get(ch, ch))
        i += 1
    return "".join(out)


def normalize_chinese_name(raw):
    """Convert to Simplified Chinese and drop the administrative 市 suffix for display."""
    name = to_simplified(raw.strip())
    if len(name) > 3 and name.endswith("特别市"):
        name = name[:-3]
    elif len(name) >= 3 and name.endswith("市"):
        name = name[:-1]
    return ALIASES.get(name, name)


def keep_city(country, feature_code, population):
    if country == "CN":
        return feature_code in ("PPLC", "PPLA", "PPLA2")
    if country in ("HK", "MO"):
        return feature_code == "PPLC"
    if country == "TW":
        return feature_code in ("PPLC", "PPLA", "PPLA2")
    if feature_code in ("PPLC", "PPLA"):
        return True
    if feature_code in ("PPL", "PPLA2") and population >= MAJOR_CITY_POP:
        return True
    return False


def select_chinese_name(entries):
    """Pick the best Chinese alternate name.

    entries: iterable of (language, name, is_preferred, is_short, is_historic, alt_id)
    Priority: simplified language tier, then preferred, then short, then alt_id.
    Returns the selected (possibly alias-corrected) name, or None.
    """
    best = None
    best_key = None
    for lang, name, preferred, short, historic, alt_id in entries:
        lang = (lang or "").strip().lower()
        if lang not in LANG_RANK:
            continue
        if historic:
            continue
        name = (name or "").strip()
        if not name or not CJK_RE.search(name):
            continue
        converted = normalize_chinese_name(name)
        key = (LANG_RANK[lang], 0 if preferred else 1, 0 if short else 1, len(converted), alt_id)
        if best_key is None or key < best_key:
            best_key = key
            best = converted
    return best


def open_dump(src_dir, txt_name, zip_name, url):
    txt_path = os.path.join(src_dir, txt_name)
    if os.path.exists(txt_path):
        return open(txt_path, "r", encoding="utf-8"), None
    zip_path = os.path.join(src_dir, zip_name)
    if not os.path.exists(zip_path):
        os.makedirs(src_dir, exist_ok=True)
        print("downloading", url, "->", zip_path, file=sys.stderr)
        urllib.request.urlretrieve(url, zip_path)
    zf = zipfile.ZipFile(zip_path)
    member = txt_name if txt_name in zf.namelist() else next(n for n in zf.namelist() if n.endswith(".txt"))
    return io.TextIOWrapper(zf.open(member), encoding="utf-8"), zf


def read_admin1_names(src_dir):
    path = os.path.join(src_dir, ADMIN1_TXT)
    if not os.path.exists(path):
        os.makedirs(src_dir, exist_ok=True)
        print("downloading", ADMIN1_URL, "->", path, file=sys.stderr)
        urllib.request.urlretrieve(ADMIN1_URL, path)
    names = {}
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 2:
                names[parts[0]] = parts[1].strip()
    return names


def read_cities(src_dir):
    stream, zf = open_dump(src_dir, "cities15000.txt", CITIES_ZIP, CITIES_URL)
    selected = []
    try:
        for line in stream:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 19:
                continue
            geonameid = int(parts[0])
            name = parts[1]
            lat = float(parts[4])
            lng = float(parts[5])
            feature_code = parts[7]
            country = parts[8]
            admin1 = parts[10]
            population = int(parts[14] or 0)
            if keep_city(country, feature_code, population):
                selected.append((geonameid, lat, lng, country, admin1, population, feature_code, name))
    finally:
        stream.close()
        if zf is not None:
            zf.close()
    return selected


def read_chinese_names(src_dir, wanted_ids):
    stream, zf = open_dump(src_dir, "alternateNamesV2.txt", ALTS_ZIP, ALTS_URL)
    entries = {}
    try:
        first = True
        for line in stream:
            parts = line.rstrip("\n").split("\t")
            if first:
                first = False
                if parts and parts[0] == "alternateNameId":
                    continue
            if len(parts) < 8:
                continue
            lang = parts[2].lower()
            if not lang.startswith("zh"):
                continue
            try:
                geonameid = int(parts[1])
            except ValueError:
                continue
            if geonameid not in wanted_ids:
                continue
            try:
                alt_id = int(parts[0])
            except ValueError:
                alt_id = 0
            entries.setdefault(geonameid, []).append((
                lang,
                parts[3],
                parts[4] == "1",
                parts[5] == "1",
                parts[7] == "1",
                alt_id,
            ))
    finally:
        stream.close()
        if zf is not None:
            zf.close()
    return {gid: select_chinese_name(vals) for gid, vals in entries.items()}


def haversine_km(lat1, lng1, lat2, lng2):
    import math
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = p2 - p1
    dl = math.radians(lng2 - lng1)
    s = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * EARTH_RADIUS_KM * math.asin(min(1.0, math.sqrt(s)))


def nearest_city(rows, lat, lng):
    """Reference matcher mirroring CityIndex: 60km cap, nearest distance first, population breaks <=5km ties."""
    near = []
    best_km = float("inf")
    for name, clat, clng, pop in rows:
        d = haversine_km(lat, lng, clat, clng)
        if d > MAX_RADIUS_KM:
            continue
        if d < best_km:
            best_km = d
        if d <= best_km + TIE_RADIUS_KM:
            near.append((name, d, pop))
    candidates = [n for n in near if n[1] <= best_km + TIE_RADIUS_KM]
    if not candidates:
        return None
    return min(candidates, key=lambda n: (-n[2], n[1]))[0]


def build(src_dir, out_path):
    selected = read_cities(src_dir)
    wanted = {row[0] for row in selected}
    names = read_chinese_names(src_dir, wanted)
    admin1_names = read_admin1_names(src_dir)
    rows = []
    dropped = 0
    for geonameid, lat, lng, country, admin1, population, feature_code, name in selected:
        zh = names.get(geonameid)
        if not zh:
            dropped += 1
            continue
        # CN/TW 的区/堂区属于市辖区或教区（如澳门风顺堂区、新北板桥区），不作为独立城市节点。
        if country in ("CN", "TW") and zh.endswith("区"):
            dropped += 1
            continue
        admin1_name = admin1_names.get(f"{country}.{admin1}", "").replace("\t", " ") if admin1 else ""
        rows.append((zh, round(lat, 4), round(lng, 4), country, admin1_name, population, geonameid))
    # Deterministic order: country, population desc, geonameid.
    rows.sort(key=lambda r: (r[3], -r[5], r[6]))
    os.makedirs(os.path.dirname(out_path) or ".", exist_ok=True)
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        for zh, lat, lng, country, admin1, population, _ in rows:
            f.write(f"{lat:.4f}\t{lng:.4f}\t{zh}\t{country}\t{admin1}\t{population}\n")

    # Self-check: required sample queries resolve to the expected Chinese city name.
    matcher_rows = [(zh, lat, lng, population) for zh, lat, lng, _c, _a, population, _g in rows]
    samples = [
        ("厦门", 24.4798, 118.0819, "厦门"),
        ("上海浦东", 31.23995, 121.50094, "上海"),
        ("深圳南山", 22.53557, 113.91564, "深圳"),
        ("香港", 22.30, 114.1667, "香港"),
        ("迪拜", 25.2106, 55.27787, "迪拜"),
    ]
    for label, lat, lng, expected in samples:
        got = nearest_city(matcher_rows, lat, lng)
        if got != expected:
            raise SystemExit(f"sample check failed: {label} -> {got!r}, expected {expected!r}")

    size = os.path.getsize(out_path)
    print(f"dataset version {DATASET_VERSION}: selected={len(selected)} kept={len(rows)} dropped_no_zh={dropped} bytes={size}", file=sys.stderr)
    for label, lat, lng, expected in samples:
        print(f"  sample {label} ({lat},{lng}) -> {nearest_city(matcher_rows, lat, lng)}", file=sys.stderr)
    if size > 1_500_000:
        raise SystemExit(f"output too large: {size} bytes > 1.5MB")
    return rows


def main():
    parser = argparse.ArgumentParser(description="Rebuild GeoNames-based offline city dataset")
    parser.add_argument("--src-dir", default="/tmp/geonames", help="directory holding cities15000/alternateNamesV2 txt or zip dumps")
    parser.add_argument("--out", default="app/src/main/assets/cities15000.tsv", help="output TSV path")
    args = parser.parse_args()
    build(args.src_dir, args.out)


if __name__ == "__main__":
    main()
