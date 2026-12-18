#!/usr/bin/env python3
"""Rebuild the offline city dataset (app/src/main/assets/cities15000.tsv) from GeoNames.

Data sources (GeoNames, CC BY 4.0):
  - https://download.geonames.org/export/dump/cities15000.zip
  - https://download.geonames.org/export/dump/alternateNamesV2.zip
  - https://download.geonames.org/export/dump/admin1CodesASCII.txt
  - https://download.geonames.org/export/dump/admin2Codes.txt
  - https://download.geonames.org/export/dump/CN.zip
  - https://download.geonames.org/export/dump/TW.zip
  Downloaded/extracted 2026-12-18 from the official dump server.

Reproduce:
  python3 tools/build_cities.py --src-dir /tmp/geonames --out app/src/main/assets/cities15000.tsv

The script downloads the source ZIPs/tables into --src-dir if missing, streams the
GeoNames dumps and writes a compact 6-column TSV:
  lat<TAB>lng<TAB>chinese_name<TAB>country<TAB>admin1<TAB>population

Selection rules:
  China mainland (CN): one administrative centre per prefecture-level division from
    GeoNames admin2Codes (all 333 four-digit admin2 codes: prefecture-level cities,
    autonomous prefectures, leagues and prefectures), plus municipalities/provincial
    capitals (PPLC/PPLA). For each division the centre is picked by: verified seat
    overrides for a few ambiguous names -> city name matching the division name ->
    PPLA/PPLA2 seat -> highest-population city; CN.zip supplements the three divisions
    whose seats are absent from cities15000 (海北/海西/三沙). District/township/
    neighbourhood rows (浦东, 南头, 尖沙咀, 市辖区, 堂区) are never selected.
  HK/MO: PPLC only (香港 / 澳门); district/neighbourhood rows dropped.
  TW: one seat per admin2 division (22 counties/cities from admin2Codes: 台北/新北/
    桃园/台中/台南/高雄/基隆/新竹/嘉义/...). TW.zip supplements 屏东/连江(南竿).
  Rest of world: PPLC (capital), PPLA (first-order admin seat), and PPL/PPLA2 with
    population >= 500000 (major cities; all PPLX neighbourhoods dropped).
  Every kept entry must have a Chinese name from alternateNamesV2: language priority
    zh-Hans > zh-CN/zh-SG > zh > zh-Hant/zh-TW/zh-HK > untagged Chinese, then
    isPreferredName, then isShortName, excluding historic names. For CN/TW division
    seats, a name matching the division's own Chinese name wins ties (e.g. 益阳/辽源
    instead of the district alt-name 赫山/龙山). Entries without a Chinese name are
    dropped. Names are converted to Simplified Chinese using the vendored OpenCC
    dictionaries (tools/data/TSCharacters.txt + TSPhrases.txt, Apache-2.0), then
    normalized (drop administrative suffix 市/特别市; keep short names like 津市/堺市/
    荣市/芒市). A small documented alias table fixes known issues (杜拜 -> 迪拜,
    桃园区 -> 桃园).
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
ADMIN2_TXT = "admin2Codes.txt"
CN_ZIP = "CN.zip"
TW_ZIP = "TW.zip"
BASE_URL = "https://download.geonames.org/export/dump/"
CITIES_URL = BASE_URL + CITIES_ZIP
ALTS_URL = BASE_URL + ALTS_ZIP
ADMIN1_URL = BASE_URL + ADMIN1_TXT
ADMIN2_URL = BASE_URL + ADMIN2_TXT
CN_URL = BASE_URL + CN_ZIP
TW_URL = BASE_URL + TW_ZIP
DATASET_VERSION = 3

MAJOR_CITY_POP = 500_000
TIE_RADIUS_KM = 5.0
MAX_RADIUS_KM = 60.0
EARTH_RADIUS_KM = 6371.0
P_CODES = ("PPLC", "PPLA", "PPLA2", "PPLA3", "PPLA4", "PPL")
FC_ORDER = {"PPLC": 0, "PPLA": 1, "PPLA2": 2, "ADM3": 3, "PPL": 4, "PPLA3": 5, "PPLA4": 6}

# Simplified Chinese preferred; zh/zh-Hant/untagged only as fallbacks.
LANG_RANK = {
    "zh-hans": 0,
    "zh-cn": 1,
    "zh-sg": 1,
    "zh": 2,
    "zh-hant": 3,
    "zh-tw": 3,
    "zh-hk": 3,
    "": 4,
    "yue": 5,
    "wuu": 5,
}
# Full administrative-region names (not city names) that should never be picked for a city.
ADMIN_REGION_SUFFIXES = ("自治区", "特别行政区", "自治州", "地区", "盟", "旗")
# Explicit city-name fixes where GeoNames seat alt-names are ambiguous or contain old names.
CN_CITY_NAME_OVERRIDES = {
    ("13", "6540"): "伊宁",     # Ghulja (伊犁州府); alt-names also contain the prefecture name 伊犁
    ("20", "1522"): "乌兰浩特", # Ulanhot (兴安盟府); alt-names also contain old name 王爷庙
}
CJK_RE = re.compile(r"[\u4e00-\u9fff]")
# Explicit, documented fixes after name selection (GeoNames sometimes uses a regional
# transcription or only the district alt-name).
ALIASES = {
    "杜拜": "迪拜",
    "桃园区": "桃园",
}
# Prefecture-level divisions whose GeoNames seat name is ambiguous/mislabelled.
# Keys are (admin1, admin2) from admin2Codes; values are normalized English city names.
CN_SEAT_OVERRIDES = {
    ("06", "6328"): "delingha",   # 海西州府 德令哈 (cities15000 only has 花土沟)
    ("18", "5202"): "liupanshui", # 六盘水 (admin2Codes spells it Lupanshui)
    ("29", "5331"): "menghuan",   # 德宏州府 芒市 (highest-pop entry is a county seat)
}
TOOLS_DIR = os.path.dirname(os.path.abspath(__file__))
OPENCC_DIR = os.path.join(TOOLS_DIR, "data")
CN_DIVISION_SUFFIXES = ["Zizhizhou", "Prefecture", "League", "Diqu", "Municipality", "City", "County", "Shi"]
CN_NAME_SUFFIXES = ["特别市", "自治州", "地区", "市", "县", "区", "盟"]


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
    """Convert to Simplified Chinese and drop administrative 市/镇 suffixes for display."""
    name = to_simplified(raw.strip())
    if len(name) > 3 and name.endswith("特别市"):
        name = name[:-3]
    elif len(name) >= 3 and name.endswith("市"):
        name = name[:-1]
    elif len(name) >= 4 and name.endswith("镇"):
        # e.g. 巴彦浩特镇 -> 巴彦浩特; short names such as 景德镇/西海镇 are kept.
        name = name[:-1]
    return ALIASES.get(name, name)


def cn_base(name):
    """Strip administrative suffixes for comparing city names against division names."""
    base = name
    for suffix in CN_NAME_SUFFIXES:
        if len(base) > len(suffix) and base.endswith(suffix):
            base = base[:-len(suffix)]
            break
    return base


def norm_text(text):
    return re.sub(r"[^a-z0-9]", "", (text or "").lower())


def strip_division_suffix(name):
    s = (name or "").strip()
    for suffix in CN_DIVISION_SUFFIXES:
        token = " " + suffix.lower()
        if s.lower().endswith(token):
            return s[: -len(token)].strip()
    return s


def is_name_match(row_name, division_name):
    rn = norm_text(row_name)
    rnb = norm_text(strip_division_suffix(row_name))
    dn = norm_text(division_name)
    db = norm_text(strip_division_suffix(division_name))
    return rn in (dn, db, db + "shi", db + "city") or rnb in (dn, db, db + "shi", db + "city")


def keep_foreign_city(country, feature_code, population):
    if country in ("CN", "HK", "MO", "TW"):
        return False
    if feature_code in ("PPLC", "PPLA"):
        return True
    if feature_code in ("PPL", "PPLA2") and population >= MAJOR_CITY_POP:
        return True
    return False


def chinese_entries(entries, preferred_names=None):
    """Yield (lang_rank, match_rank, converted_name, alt_id) for usable Chinese names."""
    preferred_bases = {cn_base(normalize_chinese_name(n)) for n in (preferred_names or ())}
    for lang, name, preferred, short, historic, alt_id in entries:
        lang = (lang or "").strip().lower()
        if lang and not lang.startswith("zh") and lang not in LANG_RANK:
            continue
        if historic:
            continue
        name = (name or "").strip()
        if not name or not CJK_RE.search(name):
            continue
        converted = normalize_chinese_name(name)
        if converted.endswith(ADMIN_REGION_SUFFIXES):
            continue
        lang_rank = LANG_RANK.get(lang, 3 if lang.startswith("zh") else 99)
        matches_division = 0 if (preferred_bases and cn_base(converted) in preferred_bases) else 1
        yield (lang_rank, 0 if preferred else 1, 0 if short else 1, matches_division, converted, alt_id)


def select_chinese_name(entries, preferred_names=None):
    """Pick the best Chinese alternate name.

    entries: iterable of (language, name, is_preferred, is_short, is_historic, alt_id)
    Priority: simplified language tier, then preferred, then short, then a name matching
    preferred_names (division's own Chinese name), then longer/more complete name, then alt_id.
    Returns the selected (possibly alias-corrected) name, or None.
    """
    best = None
    best_key = None
    for lang_rank, pref_rank, short_rank, match_rank, converted, alt_id in chinese_entries(entries, preferred_names):
        key = (lang_rank, pref_rank, short_rank, match_rank, -len(converted), alt_id)
        if best_key is None or key < best_key:
            best_key = key
            best = converted
    return best


def ensure_download(path, url):
    if os.path.exists(path):
        return
    os.makedirs(os.path.dirname(path), exist_ok=True)
    print("downloading", url, "->", path, file=sys.stderr)
    urllib.request.urlretrieve(url, path)


def open_dump(src_dir, txt_name, zip_name, url):
    txt_path = os.path.join(src_dir, txt_name)
    if os.path.exists(txt_path):
        return open(txt_path, "r", encoding="utf-8"), None
    zip_path = os.path.join(src_dir, zip_name)
    ensure_download(zip_path, url)
    zf = zipfile.ZipFile(zip_path)
    member = txt_name if txt_name in zf.namelist() else next(n for n in zf.namelist() if n.endswith(".txt"))
    return io.TextIOWrapper(zf.open(member), encoding="utf-8"), zf


def read_admin1_names(src_dir):
    path = os.path.join(src_dir, ADMIN1_TXT)
    ensure_download(path, ADMIN1_URL)
    names = {}
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 2:
                names[parts[0]] = parts[1].strip()
    return names


def read_admin2(src_dir):
    """Return CN 4-digit prefecture divisions, TW divisions, and all division geonameids."""
    path = os.path.join(src_dir, ADMIN2_TXT)
    ensure_download(path, ADMIN2_URL)
    cn = {}
    tw = {}
    gids = {}
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 4:
                continue
            code_parts = parts[0].split(".")
            if len(code_parts) != 3:
                continue
            country, admin1, admin2 = code_parts
            gid = int(parts[3]) if parts[3].isdigit() else 0
            if country == "CN" and re.fullmatch(r"\d{4}", admin2):
                cn[(admin1, admin2)] = (parts[1], gid)
                gids[gid] = (parts[1], gid)
            elif country == "TW":
                tw[(admin1, admin2)] = (parts[1], gid)
                gids[gid] = (parts[1], gid)
    return cn, tw, gids


def parse_city_row(line):
    parts = line.rstrip("\n").split("\t")
    if len(parts) < 19:
        return None
    try:
        geonameid = int(parts[0])
        lat = float(parts[4])
        lng = float(parts[5])
        population = int(parts[14] or 0)
    except ValueError:
        return None
    return {
        "id": geonameid, "name": parts[1], "lat": lat, "lng": lng,
        "fc": parts[7], "country": parts[8], "admin1": parts[10], "admin2": parts[11],
        "population": population,
    }


def read_cities15000(src_dir):
    stream, zf = open_dump(src_dir, "cities15000.txt", CITIES_ZIP, CITIES_URL)
    rows = []
    try:
        for line in stream:
            row = parse_city_row(line)
            if row is not None:
                rows.append(row)
    finally:
        stream.close()
        if zf is not None:
            zf.close()
    return rows


def read_country_pool(src_dir, country, allowed_admin2):
    """Stream CN.zip/TW.zip for rows in the requested admin2 divisions."""
    if country == "CN":
        stream, zf = open_dump(src_dir, "CN.txt", CN_ZIP, CN_URL)
    else:
        stream, zf = open_dump(src_dir, "TW.txt", TW_ZIP, TW_URL)
    rows = []
    try:
        for line in stream:
            row = parse_city_row(line)
            if row is None or row["country"] != country:
                continue
            if row["fc"] not in P_CODES:
                continue
            if (row["admin1"], row["admin2"]) not in allowed_admin2:
                continue
            rows.append(row)
    finally:
        stream.close()
        if zf is not None:
            zf.close()
    return rows


def choose_division(divkey, divname, pool, rows_by_a1, override=None):
    """Pick the administrative centre row for a prefecture/county-level division."""
    a1, a2 = divkey
    in_div = pool.get(divkey, [])
    same_a1 = rows_by_a1.get(a1, [])

    def best_by_feature(rows):
        return min(rows, key=lambda r: (FC_ORDER.get(r["fc"], 9), -r["population"], r["id"]))

    if override:
        matches = [r for r in in_div + same_a1 if norm_text(r["name"]) == override or norm_text(strip_division_suffix(r["name"])) == override]
        if matches:
            return best_by_feature(matches)
    name_in = [r for r in in_div if is_name_match(r["name"], divname)]
    if name_in:
        return best_by_feature(name_in)
    seats = [r for r in in_div if r["fc"] in ("PPLC", "PPLA", "PPLA2")]
    if seats:
        return best_by_feature(seats)
    name_out = [r for r in same_a1 if is_name_match(r["name"], divname)]
    if name_out:
        return best_by_feature(name_out)
    if in_div:
        return max(in_div, key=lambda r: (r["population"], -FC_ORDER.get(r["fc"], 9), -r["id"]))
    return None


def select_divisions(divisions, rows, overrides=None):
    pool = {}
    rows_by_a1 = {}
    for row in rows:
        pool.setdefault((row["admin1"], row["admin2"]), []).append(row)
        rows_by_a1.setdefault(row["admin1"], []).append(row)
    chosen = {}
    for key, (divname, gid) in sorted(divisions.items()):
        row = choose_division(key, divname, pool, rows_by_a1, (overrides or {}).get(key))
        if row is not None:
            chosen[key] = row
    return chosen


def needs_supplement(selected_row, division_name):
    """True when cities15000 has no clear seat for the division (fallback or missing)."""
    if selected_row is None:
        return True
    if selected_row["fc"] in ("PPLC", "PPLA", "PPLA2"):
        return False
    if is_name_match(selected_row["name"], division_name):
        return False
    return True


def read_chinese_entries(src_dir, wanted_ids):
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
            lang = (parts[2] or "").strip().lower()
            if lang and not lang.startswith("zh") and lang not in LANG_RANK:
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
                lang, parts[3], parts[4] == "1", parts[5] == "1", parts[7] == "1", alt_id,
            ))
    finally:
        stream.close()
        if zf is not None:
            zf.close()
    return entries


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
    all_cities = read_cities15000(src_dir)
    admin1_names = read_admin1_names(src_dir)
    cn_divisions, tw_divisions, division_gids = read_admin2(src_dir)

    # ---- CN: one seat per prefecture-level division + municipalities/provincial capitals ----
    cn_rows = [r for r in all_cities if r["country"] == "CN"]
    cn_chosen = select_divisions(cn_divisions, cn_rows, CN_SEAT_OVERRIDES)
    need_cn = {k for k, (divname, _gid) in cn_divisions.items() if needs_supplement(cn_chosen.get(k), divname)}
    if need_cn:
        extra = read_country_pool(src_dir, "CN", need_cn)
        merged = {r["id"]: r for r in cn_rows}
        merged.update({r["id"]: r for r in extra})
        cn_chosen = select_divisions(cn_divisions, list(merged.values()), CN_SEAT_OVERRIDES)
    cn_selected = {r["id"]: r for r in cn_chosen.values()}
    for r in cn_rows:
        if r["fc"] in ("PPLC", "PPLA"):
            cn_selected[r["id"]] = r

    # ---- TW: one seat per admin2 division (counties/cities) ----
    tw_rows = [r for r in all_cities if r["country"] == "TW"]
    tw_chosen = select_divisions(tw_divisions, tw_rows)
    need_tw = {k for k, (divname, _gid) in tw_divisions.items() if needs_supplement(tw_chosen.get(k), divname)}
    if need_tw:
        extra = read_country_pool(src_dir, "TW", need_tw)
        merged = {r["id"]: r for r in tw_rows}
        merged.update({r["id"]: r for r in extra})
        tw_chosen = select_divisions(tw_divisions, list(merged.values()))
    tw_selected = {r["id"]: r for r in tw_chosen.values()}

    # ---- HK/MO: capital city only ----
    hk_mo_selected = {
        r["id"]: r for r in all_cities
        if r["country"] in ("HK", "MO") and r["fc"] == "PPLC"
    }

    # ---- Rest of world ----
    foreign_rows = [r for r in all_cities if keep_foreign_city(r["country"], r["fc"], r["population"])]
    foreign_selected = {r["id"]: r for r in foreign_rows}

    selected_rows = {}
    selected_rows.update(foreign_selected)
    selected_rows.update(cn_selected)
    selected_rows.update(tw_selected)
    selected_rows.update(hk_mo_selected)

    # Division key per selected city (for Chinese name tie-break against division name).
    row_division = {}
    for key, row in cn_chosen.items():
        if row["id"] in selected_rows:
            row_division[row["id"]] = key
    for key, row in tw_chosen.items():
        if row["id"] in selected_rows:
            row_division[row["id"]] = key

    wanted = set(selected_rows) | set(division_gids)
    entries = read_chinese_entries(src_dir, wanted)

    division_preferred = {}
    for key, (divname, gid) in {**cn_divisions, **tw_divisions}.items():
        names = set()
        for lang, raw, preferred, short, historic, alt_id in entries.get(gid, []):
            if historic:
                continue
            if CJK_RE.search(raw or ""):
                names.add(normalize_chinese_name(raw))
        if names:
            division_preferred[key] = names

    rows = []
    dropped = 0
    for gid, row in selected_rows.items():
        divkey = row_division.get(gid, ())
        preferred = division_preferred.get(divkey)
        zh = select_chinese_name(entries.get(gid, []), preferred)
        forced = CN_CITY_NAME_OVERRIDES.get(divkey)
        if forced:
            available = {e[4] for e in chinese_entries(entries.get(gid, []), preferred)}
            if forced in available:
                zh = forced
        if not zh:
            dropped += 1
            continue
        country = row["country"]
        admin1 = row["admin1"]
        admin1_name = admin1_names.get(f"{country}.{admin1}", "").replace("\t", " ") if admin1 else ""
        rows.append((zh, round(row["lat"], 4), round(row["lng"], 4), country, admin1_name, row["population"], gid))
    rows.sort(key=lambda r: (r[3], -r[5], r[6]))
    os.makedirs(os.path.dirname(out_path) or ".", exist_ok=True)
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        for zh, lat, lng, country, admin1, population, _ in rows:
            f.write(f"{lat:.4f}\t{lng:.4f}\t{zh}\t{country}\t{admin1}\t{population}\n")

    # Self-check: required Chinese mainland prefecture cities and major HK/MO/TW nodes exist,
    # excluded districts/neighbourhoods are absent, and sample queries resolve correctly.
    names = {r[0] for r in rows}
    required = {
        "大连", "烟台", "青岛", "苏州", "佛山", "东莞", "无锡", "温州", "泉州",
        "厦门", "上海", "深圳", "香港", "澳门", "迪拜",
        "台北", "新北", "桃园", "台中", "台南", "高雄", "基隆", "新竹", "嘉义", "屏东",
    }
    missing_required = sorted(required - names)
    if missing_required:
        raise SystemExit(f"missing required cities: {missing_required}")
    forbidden = {"浦东", "南头", "尖沙咀", "板桥区", "桃园区", "凤山区", "风顺堂区", "望德堂区"}
    present_forbidden = sorted(forbidden & names)
    if present_forbidden:
        raise SystemExit(f"forbidden district/neighbourhood entries present: {present_forbidden}")

    matcher_rows = [(zh, lat, lng, population) for zh, lat, lng, _c, _a, population, _g in rows]
    samples = [
        ("厦门", 24.4798, 118.0819, "厦门"),
        ("上海浦东", 31.23995, 121.50094, "上海"),
        ("深圳南山", 22.53557, 113.91564, "深圳"),
        ("香港", 22.30, 114.1667, "香港"),
        ("迪拜", 25.2106, 55.27787, "迪拜"),
        ("大连", 38.91222, 121.60222, "大连"),
        ("烟台", 37.47649, 121.44081, "烟台"),
        ("青岛", 36.06488, 120.38042, "青岛"),
        ("苏州", 31.30408, 120.59538, "苏州"),
        ("佛山", 23.02677, 113.13148, "佛山"),
        ("东莞", 23.01797, 113.74866, "东莞"),
        ("无锡", 31.56887, 120.28857, "无锡"),
        ("温州", 27.99942, 120.66682, "温州"),
        ("泉州", 24.91389, 118.58583, "泉州"),
        ("台北", 25.0330, 121.5654, "台北"),
        ("新北", 25.06199, 121.45703, "新北"),
        ("桃园", 24.99368, 121.29696, "桃园"),
        ("基隆", 25.13089, 121.74094, "基隆"),
        ("屏东", 22.66484, 120.48, "屏东"),
    ]
    for label, lat, lng, expected in samples:
        got = nearest_city(matcher_rows, lat, lng)
        if got != expected:
            raise SystemExit(f"sample check failed: {label} -> {got!r}, expected {expected!r}")

    size = os.path.getsize(out_path)
    cn_names = {r[0] for r in rows if r[3] == "CN"}
    tw_names = {r[0] for r in rows if r[3] == "TW"}
    print(
        f"dataset version {DATASET_VERSION}: selected={len(selected_rows)} kept={len(rows)} dropped_no_zh={dropped} "
        f"CN={len(cn_names)} HK/MO={sum(1 for r in rows if r[3] in ('HK','MO'))} TW={len(tw_names)} foreign={sum(1 for r in rows if r[3] not in ('CN','HK','MO','TW'))} "
        f"bytes={size}",
        file=sys.stderr,
    )
    for label, lat, lng, expected in samples:
        print(f"  sample {label} ({lat},{lng}) -> {nearest_city(matcher_rows, lat, lng)}", file=sys.stderr)
    if size > 1_500_000:
        raise SystemExit(f"output too large: {size} bytes > 1.5MB")
    return rows


def main():
    parser = argparse.ArgumentParser(description="Rebuild GeoNames-based offline city dataset")
    parser.add_argument("--src-dir", default="/tmp/geonames", help="directory holding GeoNames txt/zip dumps")
    parser.add_argument("--out", default="app/src/main/assets/cities15000.tsv", help="output TSV path")
    args = parser.parse_args()
    build(args.src_dir, args.out)


if __name__ == "__main__":
    main()
