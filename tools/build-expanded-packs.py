#!/usr/bin/env python3
"""Build and validate expanded core, daily, and exam MixRead schema v2 English wordpacks.

Reads the 4 expanded TSV sources under tools/wordpack-sources/:
  - exam_01_cet4_cet6_kaoyan.tsv + exam_02_ielts_toefl_gre.tsv
      -> exam-practice-ext.json.gz   (packId: "exam-practice",  bundle: "optional", >= 1,000 entries, tier 4..6)
  - daily_01_modern_life_dialogue.tsv
      -> novel-daily-ext.json.gz     (packId: "novel-daily",    bundle: "optional", >=   500 entries, tier 2..5)
  - core_12_advanced_literary.tsv
      -> novel-core-ext-3.json.gz    (packId: "novel-core-ext", bundle: "base",     >=   700 entries, tier 5..6)

Validates:
  - Strict JSON v2 schema compliance matching MixReadLexicon.decode
  - Zero single-character Chinese triggers (len(source) >= 2)
  - Real US IPA wrapped in /.../ for every entry
  - Accurate POS in ALLOWED_POS, tier in 1..6 (and within shard tier range), context == "word-boundary"
  - Zero full-ID collisions across ALL existing .json/.json.gz packs & CuratedWords.kt
  - Zero intra-pack duplicate Chinese sources (including against existing shards of the same packId)
  - Zero duplicate Chinese sources across the 3 new shards
  - Minimum entry counts (1,000 / 500 / 700, total >= 2,200) and global G5 >= 1,800, G6 >= 1,100
  - Deterministic gzip -9 (filename="", mtime=0) bit-reproducibility & magic header (1f 8b)
  - Lean shard budgets (< 400 KB raw JSON, < 80 KB gz9, well within MixReadGzipUtils 2 MiB / 1 MiB limits)
  - manifest.json integrity (all 10 existing resources preserved + 3 new resources registered)
"""

from __future__ import annotations

import collections
import gzip
import hashlib
import io
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC_DIR = ROOT / "tools" / "wordpack-sources"
OUT_DIR = ROOT / "core-mixread" / "src" / "main" / "resources" / "mixread"
CURATED_KT = (
    ROOT
    / "core-mixread"
    / "src"
    / "main"
    / "kotlin"
    / "io"
    / "mixread"
    / "core"
    / "lexicon"
    / "CuratedWords.kt"
)

ID_PATTERN = re.compile(r"^[a-z0-9][a-z0-9-]{0,47}$")
BCP47_PATTERN = re.compile(r"^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$")
CJK_RE = re.compile(r"[\u4e00-\u9fff]")
ENGLISH_RE = re.compile(r"^[A-Za-z][A-Za-z0-9 '\-.,/]*$")
IPA_ALLOWED_RE = re.compile(r"^/[A-Za-zɑæɒɔəɛɜɝɪʊʌðθŋʃʒʧʤɾɹɫɡˈˌː.\s\-()]+/$")

ALLOWED_POS = {
    "n.", "v.", "adj.", "adv.", "短语", "名词短语",
    "prep.", "conj.", "pron.", "interj.", "num.", "句子",
}
ALLOWED_CONTEXTS = {"word-boundary", "anchored", "completed-action"}

MAX_COMPRESSED_BYTES = 1_048_576
MAX_UNCOMPRESSED_BYTES = 2_097_152
TARGET_MAX_RAW_BYTES = 400 * 1024
TARGET_MAX_GZ_BYTES = 80 * 1024

MIN_TOTAL_NEW_ENTRIES = 2_200
MIN_GLOBAL_UNIQUE_IDS = 8_777
MIN_GLOBAL_G5 = 1_800
MIN_GLOBAL_G6 = 1_100

EXISTING_MANIFEST_FILES = [
    "wordpacks.json",
    "novel-core-ext.json.gz",
    "novel-core-ext-2.json.gz",
    "novel-daily.json",
    "exam-practice.json",
    "office-tech.json.gz",
    "novel-genre-ext.json.gz",
    "domain-tech.json.gz",
    "domain-ecommerce.json.gz",
    "domain-academic.json.gz",
]

EXPANDED_SPECS = [
    {
        "id": "exam-practice",
        "out_file": "exam-practice-ext.json.gz",
        "bundle": "optional",
        "sources": [
            "exam_01_cet4_cet6_kaoyan.tsv",
            "exam_02_ielts_toefl_gre.tsv",
        ],
        "min_entries": 1_000,
        "allowed_tiers": {4, 5, 6},
        "domain": "general",
        "displayName": "四六级 · 考研 · 雅思托福GRE 扩展",
        "description": "四六级、考研、雅思、托福与GRE高频核心进阶词汇扩展包。",
        "tags": ["exam", "cet4", "cet6", "kaoyan", "ielts", "toefl", "gre"],
    },
    {
        "id": "novel-daily",
        "out_file": "novel-daily-ext.json.gz",
        "bundle": "optional",
        "sources": [
            "daily_01_modern_life_dialogue.tsv",
        ],
        "min_entries": 500,
        "allowed_tiers": {2, 3, 4, 5},
        "domain": "general",
        "displayName": "现代都市日常与对话扩展",
        "description": "现代都市小说、职场交流、生活日常、情感互动、出行美食与习惯用语扩展包。",
        "tags": ["daily", "novel", "dialogue", "modern"],
    },
    {
        "id": "novel-core-ext",
        "out_file": "novel-core-ext-3.json.gz",
        "bundle": "base",
        "sources": [
            "core_12_advanced_literary.tsv",
        ],
        "min_entries": 700,
        "allowed_tiers": {5, 6},
        "domain": "general",
        "displayName": "小说核心扩展（三）",
        "description": "高阶文学修辞、心理描写、谋略博弈、哲学思辨与G5–G6叙事进阶词汇。",
        "tags": ["general", "novel", "core", "literary"],
    },
]


def has_iso_control(text: str) -> bool:
    return any(ord(ch) < 32 or 0x7F <= ord(ch) <= 0x9F for ch in text)


def load_tier_map() -> dict[str, int]:
    path = OUT_DIR / "tier-map.json"
    if not path.exists():
        return {}
    return json.loads(path.read_text(encoding="utf-8"))


def load_curated_ids() -> set[str]:
    if not CURATED_KT.exists():
        raise FileNotFoundError(f"Missing CuratedWords.kt: {CURATED_KT}")
    src = CURATED_KT.read_text(encoding="utf-8")
    q = r'"((?:[^"\\]|\\.)*)"'

    def unq(s: str) -> str:
        return json.loads('"' + s + '"')

    ids: set[str] = set()
    for m in re.finditer(
        r"(?m)^\s*(noun|item|modifier|quality|manner|past)\(\s*" + q,
        src,
    ):
        ids.add(unq(m.group(2)))
    for pattern in (
        r"(?m)^\s*entry\(\s*" + q,
        r"Word\(\s*" + q,
    ):
        for m in re.finditer(pattern, src):
            ids.add(unq(m.group(1)))
    if len(ids) != 153:
        raise ValueError(f"Expected 153 CuratedWords IDs, found {len(ids)}")
    return ids


def load_existing_inventory(
    exclude_files: set[str],
    tier_map: dict[str, int],
) -> tuple[set[str], dict[str, set[str]], collections.Counter, int]:
    """Load existing full entry IDs, per-pack Chinese sources, tier histogram, and existing .gz bytes."""
    entry_ids: set[str] = set()
    pack_sources: dict[str, set[str]] = collections.defaultdict(set)
    tier_counts: collections.Counter = collections.Counter()
    existing_gz_bytes = 0

    for path in sorted(OUT_DIR.glob("*.json*")):
        if path.name in ("manifest.json", "tier-map.json") or path.name in exclude_files:
            continue
        raw_file = path.read_bytes()
        if path.name.endswith(".gz"):
            existing_gz_bytes += len(raw_file)
            payload = gzip.decompress(raw_file)
        else:
            payload = raw_file
        packs = json.loads(payload.decode("utf-8"))
        for pk in packs:
            pid = pk["id"]
            for item in pk.get("entries", []) + pk.get("rules", []):
                full_id = f"{pid}:{item['id']}"
                entry_ids.add(full_id)
                pack_sources[pid].add(item["source"])
                t = item.get("tier") or tier_map.get(full_id) or tier_map.get(item["id"])
                if t is None:
                    lv = int(item.get("level", 1))
                    t = min(max(lv, 1), 4)
                tier_counts[int(t)] += 1

    return entry_ids, pack_sources, tier_counts, existing_gz_bytes


def parse_args_field(args: str, context: str, where: str) -> dict[str, list[str]]:
    if not args.strip():
        return {}
    result: dict[str, list[str]] = {}
    for segment in args.split("|"):
        segment = segment.strip()
        if not segment:
            continue
        if "=" not in segment:
            raise ValueError(f"{where}: invalid args segment {segment!r}")
        key, raw_vals = segment.split("=", 1)
        key = key.strip()
        vals = [v.strip() for v in raw_vals.split(",") if v.strip()]
        mapped = {"bb": "blockBefore", "ba": "blockAfter", "b": "before", "a": "after"}.get(key)
        if not mapped:
            raise ValueError(f"{where}: unknown args key {key!r}")
        if not vals:
            continue
        if any(len(v) > 20 or has_iso_control(v) for v in vals):
            raise ValueError(f"{where}: invalid anchor value in {vals!r}")
        result[mapped] = vals

    if context == "word-boundary":
        if any(k in result for k in ("before", "after")):
            raise ValueError(f"{where}: word-boundary cannot use before/after")
    elif context == "anchored":
        if any(k in result for k in ("blockBefore", "blockAfter")):
            raise ValueError(f"{where}: anchored cannot use blockBefore/blockAfter")
        for req in ("before", "after"):
            if not (1 <= len(result.get(req, [])) <= 16):
                raise ValueError(f"{where}: anchored requires 1..16 {req} anchors")
    elif context == "completed-action":
        if result:
            raise ValueError(f"{where}: completed-action cannot carry args")
    return result


def parse_expanded_tsv(
    path: Path,
    pack_id: str,
    allowed_tiers: set[int],
    seen_ids_in_shard: set[str],
    seen_sources_in_pack: set[str],
) -> list[dict]:
    if not path.exists():
        raise FileNotFoundError(f"Missing expanded source TSV: {path}")

    entries: list[dict] = []

    for lineno, raw_line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
        line = raw_line.strip("\r\n")
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        cols = line.split("\t")
        if not (8 <= len(cols) <= 10):
            raise ValueError(
                f"{path.name}:{lineno}: expected 8..10 tab-separated columns "
                f"(id, source, target, level, tier, pos, meaning, phonetic[, context[, args]]), "
                f"got {len(cols)}: {line!r}"
            )
        while len(cols) < 10:
            cols.append("")
        eid, source, target, lv_str, tier_str, pos, meaning, phonetic, context, args = [
            c.strip() for c in cols
        ]
        meaning = meaning or source
        context = context or "word-boundary"
        where = f"{path.name}:{lineno} ({eid})"

        if not ID_PATTERN.match(eid):
            raise ValueError(f"{where}: invalid entry ID {eid!r}")
        if eid in seen_ids_in_shard:
            raise ValueError(f"{where}: duplicate entry ID inside {pack_id}")
        if len(source) < 2:
            raise ValueError(f"{where}: single-char Chinese trigger forbidden: {source!r}")
        if not CJK_RE.search(source):
            raise ValueError(f"{where}: source must contain Chinese characters: {source!r}")
        if source in seen_sources_in_pack:
            raise ValueError(f"{where}: duplicate Chinese source {source!r} inside pack {pack_id}")
        if not ENGLISH_RE.match(target):
            raise ValueError(f"{where}: invalid English target {target!r}")

        level = int(lv_str)
        if level not in (1, 2, 3, 4):
            raise ValueError(f"{where}: level {level} out of 1..4")
        tier = int(tier_str)
        if tier not in (1, 2, 3, 4, 5, 6):
            raise ValueError(f"{where}: tier {tier} out of 1..6")
        if tier not in allowed_tiers:
            raise ValueError(
                f"{where}: tier {tier} outside allowed set {sorted(allowed_tiers)} for {pack_id}"
            )
        if pos not in ALLOWED_POS:
            raise ValueError(f"{where}: unexpected POS {pos!r}")
        if context != "word-boundary":
            raise ValueError(f"{where}: expected context 'word-boundary', got {context!r}")

        for field_name, value, max_len in [
            ("source", source, 80),
            ("target", target, 120),
            ("meaning", meaning, 120),
            ("pos", pos, 80),
        ]:
            if not (1 <= len(value) <= max_len) or value != value.strip() or has_iso_control(value):
                raise ValueError(f"{where}: invalid {field_name}={value!r}")

        if not phonetic or len(phonetic) > 80 or has_iso_control(phonetic):
            raise ValueError(f"{where}: phonetic must be non-blank <=80 chars, got {phonetic!r}")
        if not (phonetic.startswith("/") and phonetic.endswith("/") and len(phonetic) >= 3):
            raise ValueError(f"{where}: US IPA phonetic must be wrapped in /.../, got {phonetic!r}")
        if not IPA_ALLOWED_RE.match(phonetic):
            raise ValueError(f"{where}: invalid US IPA characters in {phonetic!r}")

        obj: dict = {
            "id": eid,
            "source": source,
            "target": target,
            "level": level,
            "tier": tier,
            "partOfSpeech": pos,
            "phonetic": phonetic,
        }
        # Compact schema v2 JSON: omit redundant meaning==source and default context=="word-boundary"
        if meaning != source:
            obj["meaning"] = meaning
        if context != "word-boundary":
            obj["context"] = context
        obj.update(parse_args_field(args, context, where))

        seen_ids_in_shard.add(eid)
        seen_sources_in_pack.add(source)
        entries.append(obj)

    return entries


def gzip_deterministic(raw: bytes) -> bytes:
    buf = io.BytesIO()
    with gzip.GzipFile(filename="", mode="wb", fileobj=buf, compresslevel=9, mtime=0) as gz:
        gz.write(raw)
    return buf.getvalue()


def validate_manifest() -> None:
    manifest_path = OUT_DIR / "manifest.json"
    if not manifest_path.exists():
        raise FileNotFoundError(f"Missing manifest.json: {manifest_path}")
    doc = json.loads(manifest_path.read_text(encoding="utf-8"))
    resources = doc.get("resources", [])
    files = [r["file"] for r in resources]
    if len(files) != len(set(files)):
        raise ValueError("Duplicate file entries in manifest.json")
    for req_file in EXISTING_MANIFEST_FILES:
        if req_file not in files:
            raise ValueError(f"Existing manifest resource missing: {req_file}")
    by_file = {r["file"]: r for r in resources}
    for spec in EXPANDED_SPECS:
        entry = by_file.get(spec["out_file"])
        if entry is None:
            raise ValueError(f"Missing expanded shard in manifest.json: {spec['out_file']}")
        if entry.get("bundle") != spec["bundle"] or entry.get("packId") != spec["id"]:
            raise ValueError(
                f"manifest.json mismatch for {spec['out_file']}: "
                f"got {entry}, expected bundle={spec['bundle']!r}, packId={spec['id']!r}"
            )


def main() -> int:
    check_only = "--check-only" in sys.argv
    exclude_files = {spec["out_file"] for spec in EXPANDED_SPECS}

    tier_map = load_tier_map()
    curated_ids = load_curated_ids()
    existing_entry_ids, existing_pack_sources, global_tiers, existing_gz_bytes = load_existing_inventory(
        exclude_files, tier_map
    )

    for cid in curated_ids:
        t = tier_map.get(cid, 1)
        global_tiers[int(t)] += 1

    all_seen_ids = set(curated_ids) | set(existing_entry_ids)
    new_global_sources: dict[str, str] = {}

    if not (BCP47_PATTERN.match("zh") and BCP47_PATTERN.match("en")):
        raise ValueError("Invalid BCP-47 tags")

    total_new_raw = 0
    total_new_gz = 0
    total_new_entries = 0

    for spec in EXPANDED_SPECS:
        pack_id = spec["id"]
        if not ID_PATTERN.match(pack_id):
            raise ValueError(f"Invalid pack ID: {pack_id}")

        seen_ids_in_shard: set[str] = set()
        seen_sources_in_pack = set(existing_pack_sources.get(pack_id, set()))
        entries: list[dict] = []

        for src_name in spec["sources"]:
            src_entries = parse_expanded_tsv(
                SRC_DIR / src_name,
                pack_id,
                spec["allowed_tiers"],
                seen_ids_in_shard,
                seen_sources_in_pack,
            )
            entries.extend(src_entries)

        if len(entries) < spec["min_entries"]:
            raise ValueError(
                f"{spec['out_file']}: got {len(entries)} entries, expected >= {spec['min_entries']}"
            )

        for e in entries:
            full_id = f"{pack_id}:{e['id']}"
            if full_id in all_seen_ids:
                raise ValueError(f"Global ID collision detected: {full_id}")
            all_seen_ids.add(full_id)

            src = e["source"]
            if src in new_global_sources:
                raise ValueError(
                    f"Duplicate Chinese source across new shards: {src!r} "
                    f"({full_id} vs {new_global_sources[src]})"
                )
            new_global_sources[src] = full_id
            global_tiers[e["tier"]] += 1

        doc = [
            {
                "schemaVersion": 2,
                "id": pack_id,
                "version": 1,
                "displayName": spec["displayName"],
                "description": spec["description"],
                "sourceLanguage": "zh",
                "targetLanguage": "en",
                "domain": spec["domain"],
                "tags": spec["tags"],
                "entries": entries,
            }
        ]
        raw = json.dumps(doc, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        if len(raw) > MAX_UNCOMPRESSED_BYTES:
            raise ValueError(
                f"{spec['out_file']}: raw JSON {len(raw)} B exceeds bounded safety limit {MAX_UNCOMPRESSED_BYTES} B"
            )
        if len(raw) > TARGET_MAX_RAW_BYTES:
            raise ValueError(
                f"{spec['out_file']}: raw JSON {len(raw)} B exceeds lean shard target {TARGET_MAX_RAW_BYTES} B"
            )

        gz = gzip_deterministic(raw)
        if len(gz) > MAX_COMPRESSED_BYTES:
            raise ValueError(
                f"{spec['out_file']}: compressed gzip {len(gz)} B exceeds bounded safety limit {MAX_COMPRESSED_BYTES} B"
            )
        if len(gz) > TARGET_MAX_GZ_BYTES:
            raise ValueError(
                f"{spec['out_file']}: compressed gzip {len(gz)} B exceeds lean shard target {TARGET_MAX_GZ_BYTES} B"
            )
        if gz[:2] != b"\x1f\x8b":
            raise RuntimeError(f"{spec['out_file']}: missing gzip magic header 1f 8b")
        if gzip_deterministic(raw) != gz:
            raise RuntimeError(f"{spec['out_file']}: non-deterministic gzip output")
        if gzip.decompress(gz) != raw:
            raise RuntimeError(f"{spec['out_file']}: gzip round-trip mismatch")

        out_path = OUT_DIR / spec["out_file"]
        if check_only:
            if not out_path.exists():
                raise FileNotFoundError(f"Missing built resource for --check-only: {out_path}")
            on_disk = out_path.read_bytes()
            if on_disk[:2] != b"\x1f\x8b":
                raise RuntimeError(f"{spec['out_file']}: on-disk file lacks gzip magic header 1f 8b")
            if on_disk != gz:
                raise RuntimeError(
                    f"{spec['out_file']}: on-disk .json.gz is out of sync with TSV source; "
                    f"re-run build-expanded-packs.py"
                )
        else:
            out_path.write_bytes(gz)

        total_new_raw += len(raw)
        total_new_gz += len(gz)
        total_new_entries += len(entries)

        tier_dist = dict(sorted(collections.Counter(e["tier"] for e in entries).items()))
        sha12 = hashlib.sha256(gz).hexdigest()[:12]
        print(
            f"{spec['out_file']:26s} (packId={pack_id:14s}, {spec['bundle']:8s}): "
            f"{len(entries):4d} entries | raw={len(raw):7,} B | gz9={len(gz):6,} B "
            f"({len(gz)/len(entries):5.2f} B/e) | sha256={sha12} | tiers={tier_dist}"
        )

    if total_new_entries < MIN_TOTAL_NEW_ENTRIES:
        raise ValueError(
            f"Total new entries {total_new_entries} below minimum {MIN_TOTAL_NEW_ENTRIES}"
        )
    if len(all_seen_ids) < MIN_GLOBAL_UNIQUE_IDS:
        raise ValueError(
            f"Global unique IDs {len(all_seen_ids)} below minimum {MIN_GLOBAL_UNIQUE_IDS}"
        )
    if global_tiers[5] < MIN_GLOBAL_G5:
        raise ValueError(f"Global G5 count {global_tiers[5]} below minimum {MIN_GLOBAL_G5}")
    if global_tiers[6] < MIN_GLOBAL_G6:
        raise ValueError(f"Global G6 count {global_tiers[6]} below minimum {MIN_GLOBAL_G6}")

    validate_manifest()

    tier_hist = {f"G{t}": global_tiers[t] for t in range(1, 7)}
    combined_gz = existing_gz_bytes + total_new_gz
    print(
        f"\nExpanded total: {total_new_entries} entries | raw={total_new_raw:,} B "
        f"| gz9={total_new_gz:,} B ({total_new_gz/1024:.2f} KB)"
    )
    print(
        f"All manifest .json.gz total: existing={existing_gz_bytes:,} B + expanded={total_new_gz:,} B "
        f"= {combined_gz:,} B ({combined_gz/1024:.2f} KB)"
    )
    print(
        f"Global lexicon uniqueness verified: {len(curated_ids)} curated + "
        f"{len(existing_entry_ids)} existing + {total_new_entries} expanded "
        f"= {len(all_seen_ids)} unique IDs (0 collisions)"
    )
    print(f"Global tier histogram (G1..G6): {tier_hist}")
    print("OK: All expanded wordpack validations passed!")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
