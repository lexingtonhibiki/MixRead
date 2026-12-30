#!/usr/bin/env python3
"""Build and validate vertical domain MixRead schema v2 English wordpacks.

Reads the 3 vertical TSV sources under tools/wordpack-sources/:
  - vertical_01_tech_docs.tsv       -> domain-tech.json.gz       (>= 240 entries)
  - vertical_02_crossborder_ecom.tsv -> domain-ecommerce.json.gz  (>= 200 entries)
  - vertical_03_academic_writing.tsv -> domain-academic.json.gz   (>= 200 entries)

Validates:
  - Strict JSON v2 schema compliance matching MixReadLexicon.decode
  - Non-empty US IPA wrapped in /.../ for every entry
  - Zero full-ID collisions against ALL existing .json/.json.gz packs & CuratedWords.kt
  - Zero intra-pack duplicate IDs or duplicate Chinese sources
  - Minimum entry counts (240 / 200 / 200)
  - Deterministic gzip -9 (filename="", mtime=0) bit-reproducibility & magic header (1f 8b)
  - Bounded decompression zip-bomb safety (no artificial KB cap on lexical data)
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
ALLOWED_POS = {
    "n.", "v.", "adj.", "adv.", "短语", "名词短语",
    "prep.", "conj.", "pron.", "interj.", "num.", "句子",
}
ALLOWED_CONTEXTS = {"word-boundary", "anchored", "completed-action"}

MAX_COMPRESSED_BYTES = 1_048_576
MAX_UNCOMPRESSED_BYTES = 2_097_152

VERTICAL_SPECS = [
    {
        "id": "domain-tech",
        "out_file": "domain-tech.json.gz",
        "source_tsv": "vertical_01_tech_docs.tsv",
        "min_entries": 240,
        "domain": "tech",
        "displayName": "程序员 · 技术文档",
        "description": "分布式系统、并发、架构、存储与可观测性高频技术文档词。",
        "tags": ["vertical", "tech", "engineering"],
    },
    {
        "id": "domain-ecommerce",
        "out_file": "domain-ecommerce.json.gz",
        "source_tsv": "vertical_02_crossborder_ecom.tsv",
        "min_entries": 200,
        "domain": "ecommerce",
        "displayName": "跨境电商 · 选品与运营",
        "description": "选品卖点、履约物流、转化留存、关税合规与售后运营词。",
        "tags": ["vertical", "ecommerce", "business"],
    },
    {
        "id": "domain-academic",
        "out_file": "domain-academic.json.gz",
        "source_tsv": "vertical_03_academic_writing.tsv",
        "min_entries": 200,
        "domain": "academic",
        "displayName": "留学 · 学术写作",
        "description": "论文论证、实证方法、文献综述与学术写作高频高分词汇。",
        "tags": ["vertical", "academic", "writing"],
    },
]

# Calibrated Krashen i+1 tier mapping for vertical packs (G3..G6)
LEVEL_TO_TIER = {
    1: 3,  # G3 Senior / accessible domain core
    2: 4,  # G4 CET-4 / working domain vocabulary
    3: 5,  # G5 CET-6 / Kaoyan / advanced domain vocabulary
    4: 6,  # G6 IELTS / Pro / specialist terminology
}


def has_iso_control(text: str) -> bool:
    return any(ord(ch) < 32 or 0x7F <= ord(ch) <= 0x9F for ch in text)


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


def load_existing_pack_ids(exclude_files: set[str]) -> tuple[set[str], set[str], int]:
    """Load all existing pack IDs, entry full IDs, and non-vertical .json.gz total bytes."""
    pack_ids: set[str] = set()
    entry_ids: set[str] = set()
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
            pack_ids.add(pid)
            for item in pk.get("entries", []) + pk.get("rules", []):
                entry_ids.add(f"{pid}:{item['id']}")
    return pack_ids, entry_ids, existing_gz_bytes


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


def parse_vertical_tsv(path: Path, pack_id: str) -> list[dict]:
    if not path.exists():
        raise FileNotFoundError(f"Missing vertical source TSV: {path}")

    entries: list[dict] = []
    seen_ids: set[str] = set()
    seen_sources: set[str] = set()

    for lineno, raw_line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
        line = raw_line.strip("\r\n")
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        cols = line.split("\t")
        if not (7 <= len(cols) <= 9):
            raise ValueError(
                f"{path.name}:{lineno}: expected 7..9 tab-separated columns, got {len(cols)}: {line!r}"
            )
        while len(cols) < 9:
            cols.append("")
        eid, source, target, lv_str, pos, meaning, phonetic, context, args = [
            c.strip() for c in cols
        ]
        meaning = meaning or source
        context = context or "word-boundary"
        where = f"{path.name}:{lineno} ({eid})"

        if not ID_PATTERN.match(eid):
            raise ValueError(f"{where}: invalid entry ID {eid!r}")
        if eid in seen_ids:
            raise ValueError(f"{where}: duplicate entry ID inside {pack_id}")
        if source in seen_sources:
            raise ValueError(f"{where}: duplicate Chinese source {source!r} inside {pack_id}")

        level = int(lv_str)
        if level not in (1, 2, 3, 4):
            raise ValueError(f"{where}: level {level} out of 1..4")
        if pos not in ALLOWED_POS:
            raise ValueError(f"{where}: unexpected POS {pos!r}")
        if context not in ALLOWED_CONTEXTS:
            raise ValueError(f"{where}: unsupported context {context!r}")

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

        tier = LEVEL_TO_TIER[level]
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

        seen_ids.add(eid)
        seen_sources.add(source)
        entries.append(obj)

    return entries


def gzip_deterministic(raw: bytes) -> bytes:
    buf = io.BytesIO()
    with gzip.GzipFile(filename="", mode="wb", fileobj=buf, compresslevel=9, mtime=0) as gz:
        gz.write(raw)
    return buf.getvalue()


def main() -> int:
    check_only = "--check-only" in sys.argv
    exclude_files = {spec["out_file"] for spec in VERTICAL_SPECS}

    curated_ids = load_curated_ids()
    existing_pack_ids, existing_entry_ids, existing_gz_bytes = load_existing_pack_ids(exclude_files)
    all_seen_ids = set(curated_ids) | set(existing_entry_ids)

    if not (BCP47_PATTERN.match("zh") and BCP47_PATTERN.match("en")):
        raise ValueError("Invalid BCP-47 tags")

    total_vertical_raw = 0
    total_vertical_gz = 0
    total_vertical_entries = 0

    for spec in VERTICAL_SPECS:
        pack_id = spec["id"]
        if not ID_PATTERN.match(pack_id):
            raise ValueError(f"Invalid pack ID: {pack_id}")
        if pack_id in existing_pack_ids:
            raise ValueError(f"Vertical pack ID collides with existing pack: {pack_id}")

        entries = parse_vertical_tsv(SRC_DIR / spec["source_tsv"], pack_id)
        if len(entries) < spec["min_entries"]:
            raise ValueError(
                f"{pack_id}: got {len(entries)} entries, expected >= {spec['min_entries']}"
            )

        for e in entries:
            full_id = f"{pack_id}:{e['id']}"
            if full_id in all_seen_ids:
                raise ValueError(f"ID collision detected: {full_id}")
            all_seen_ids.add(full_id)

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

        gz = gzip_deterministic(raw)
        if len(gz) > MAX_COMPRESSED_BYTES:
            raise ValueError(
                f"{spec['out_file']}: compressed gzip {len(gz)} B exceeds bounded safety limit {MAX_COMPRESSED_BYTES} B"
            )
        if gz[:2] != b"\x1f\x8b":
            raise RuntimeError(f"{spec['out_file']}: missing gzip magic header 1f 8b")
        # Verify determinism + lossless round-trip
        gz2 = gzip_deterministic(raw)
        if gz != gz2:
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
                    f"{spec['out_file']}: on-disk .json.gz is out of sync with TSV source; re-run build-vertical-packs.py"
                )
        else:
            out_path.write_bytes(gz)

        total_vertical_raw += len(raw)
        total_vertical_gz += len(gz)
        total_vertical_entries += len(entries)

        tier_dist = dict(sorted(collections.Counter(e["tier"] for e in entries).items()))
        sha12 = hashlib.sha256(gz).hexdigest()[:12]
        print(
            f"{spec['out_file']:26s} ({pack_id:16s}): "
            f"{len(entries):3d} entries | raw={len(raw):6,} B | gz9={len(gz):5,} B "
            f"({len(gz)/len(entries):5.2f} B/e) | sha256={sha12} | tiers={tier_dist}"
        )

    combined_manifest_gz = existing_gz_bytes + total_vertical_gz
    print(
        f"\nVertical total: {total_vertical_entries} entries | raw={total_vertical_raw:,} B "
        f"| gz9={total_vertical_gz:,} B ({total_vertical_gz/1024:.2f} KB)"
    )
    print(
        f"All manifest .json.gz total: existing={existing_gz_bytes:,} B + vertical={total_vertical_gz:,} B "
        f"= {combined_manifest_gz:,} B ({combined_manifest_gz/1024:.2f} KB)"
    )
    print(
        f"Global lexicon uniqueness verified: {len(curated_ids)} curated + "
        f"{len(existing_entry_ids)} existing + {total_vertical_entries} vertical "
        f"= {len(all_seen_ids)} unique IDs (0 collisions)"
    )

    print("OK: All vertical domain pack validations passed!")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
