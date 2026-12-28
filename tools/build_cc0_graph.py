#!/usr/bin/env python3
"""
Build Stet's 100% CC0 1.0 on-device collaborative book taste graph (stet_taste_graph.fcfg).

Data sources (100% CC0 1.0 / Public Domain):
  1. Open Library public dumps: lists, ratings, reading-log (CC0)
  2. Open Library Search/Works metadata API (CC0)
  3. Wikimedia Wikipedia Clickstream (4 latest months of enwiki + itwiki, CC0)
  4. Wikidata SPARQL (series, awards, adaptations, country, Wikipedia sitelinks, prestige authors, CC0)

Algorithm (P2b paper-backed pipeline):
  - Creator-damped Open Library Lists EDLAE:
      weight = |list|^(-0.50) * creator_lists^(-0.45), dropout p = 0.35, Woodbury truncated SVD
  - 4-month En/It Wikipedia Clickstream (direct book-to-book + IDF 2-hop co-click, author-verified)
  - BSPM / Turbo-CF blur-sharpen polynomial:
      1.0 * S + 0.58 * P^2 - 0.16 * P^3 with asymmetric normalization D_out^(-0.25) S D_in^(-0.45)
  - GF-CF / SVD-AE ideal low-pass spectral filter:
      +0.20 * V_256 Sigma^(0.5) V_256^T on symmetrically normalized OL bipartite matrix
  - Calibrated MacroGenre imputer + PrestigeAuthorWork author-award propagation
  - Deterministic gzip (mtime=0) + strict binary v2 bounds assertions
"""

from __future__ import annotations

import argparse
import concurrent.futures
import gzip
import hashlib
import json
import math
import os
import re
import struct
import sys
import time
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import numpy as np
import requests
from scipy import sparse
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.utils.extmath import randomized_svd

USER_AGENT = "StetTasteGraphBuilder/1.0 (+https://github.com/rfmariano/stet; CC0 open-source book graph)"

OL_LISTS_URL = "https://openlibrary.org/data/ol_dump_lists_latest.txt.gz"
OL_RATINGS_URL = "https://openlibrary.org/data/ol_dump_ratings_latest.txt.gz"
OL_READING_LOG_URL = "https://openlibrary.org/data/ol_dump_reading-log_latest.txt.gz"
OL_SEARCH_URL = "https://openlibrary.org/search.json"
WIKIMEDIA_CLICKSTREAM_INDEX = "https://dumps.wikimedia.org/other/clickstream/"
WIKIDATA_SPARQL_URL = "https://query.wikidata.org/sparql"

# Binary v2 flags
FLAG_NON_FICTION = 0x01
FLAG_CHILDRENS_OR_MG = 0x02
FLAG_AWARD_WINNER = 0x04
FLAG_HAS_ADAPTATION = 0x08
FLAG_BOX_SET_OR_NOISE = 0x10
FLAG_PRESTIGE_AUTHOR = 0x20

# Regexes for metadata cleaning (fixing all 4 CC0 audit bugs)
BOX_SET_OR_NOISE_RE = re.compile(
    r"(?i)\b("
    r"box\s*set|boxed\s*set|complete\s+(?:series|trilogy|collection|works|novels|stories)|"
    r"omnibus|collector'?s\s+edition|books?\s+\d+\s*[-–—to]+\s*\d+|"
    r"volumes?\s+\d+\s*[-–—to]+\s*\d+|trilogy\s+bundle|3-in-1|2-in-1|4-in-1|"
    r"study\s+guide|sparknotes|cliffsnotes|cliff'?s\s+notes|york\s+notes|coles\s+notes|"
    r"macat\s+analysis|litcharts|supersummary|bookcaps|bright\s+summaries|"
    r"summary\s+(?:of|&|and)\s+analysis|workbook\s+for|coloring\s+book|colouring\s+book|"
    r"activity\s+book|sticker\s+book|trivia\s+book|quiz\s+book|journal\s+for|"
    r"teacher'?s\s+(?:guide|edition)|instructor'?s\s+manual|test\s+prep|exam\s+prep|"
    r"barron'?s|kaplan|princeton\s+review|for\s+dummies\b"
    r")\b"
)

# Catch slash-omnibuses like "Animal Farm / Nineteen Eighty-Four" (Bug #3 fix)
SLASH_OMNIBUS_RE = re.compile(r"^[^/]{4,}\s+/\s+[^/]{4,}$")

# Textbook/study subject check — ONLY applied to non-fiction-dominated works (Bug #1 fix)
TEXTBOOK_SUBJ_RE = re.compile(
    r"(?i)\b(study\s+guides?|examinations|questions\s+and\s+answers|textbooks?|"
    r"problems,?\s+exercises|workbooks?|juvenile\s+study)\b"
)

# Canonical tag mapping from Open Library subjects / Wikidata genres
TAG_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    ("hard-sci-fi", re.compile(r"(?i)\b(hard\s+sci(?:ence)?[\s-]?fi(?:ction)?)\b")),
    ("science-fiction", re.compile(r"(?i)\b(science\s+fiction|sci[\s-]?fi|speculative\s+fiction|cyberpunk|space\s+opera|time\s+travel)\b")),
    ("cyberpunk", re.compile(r"(?i)\b(cyberpunk|post-cyberpunk)\b")),
    ("space-opera", re.compile(r"(?i)\b(space\s+opera|interstellar|galactic\s+empire)\b")),
    ("dystopia", re.compile(r"(?i)\b(dystopi\w+|totalitarian\w*|post-apocalyptic|apocalyptic)\b")),
    ("fantasy", re.compile(r"(?i)\b(fantasy|high\s+fantasy|epic\s+fantasy|urban\s+fantasy|dark\s+fantasy|sword\s+and\s+sorcery|magic(?:al)?)\b")),
    ("magical-realism", re.compile(r"(?i)\b(magic(?:al)?\s+realism)\b")),
    ("horror", re.compile(r"(?i)\b(horror|ghost\s+stories|vampires?|supernatural|macabre|occult\s+fiction)\b")),
    ("gothic", re.compile(r"(?i)\b(gothic)\b")),
    ("mystery", re.compile(r"(?i)\b(mystery|detective|whodunit|crime\s+fiction|noir|sleuth)\b")),
    ("thriller", re.compile(r"(?i)\b(thriller|suspense|espionage|spy\s+stories|psychological\s+suspense)\b")),
    ("historical-fiction", re.compile(r"(?i)\b(historical\s+fiction|historical\s+novel)\b")),
    ("literary-fiction", re.compile(r"(?i)\b(literary\s+fiction|bildungsroman|modernism|postmodernism|psychological\s+fiction|domestic\s+fiction|social\s+fiction)\b")),
    ("classics", re.compile(r"(?i)\b(classic\w*|19th\s+century\s+literature|18th\s+century\s+literature|ancient\s+literature|world\s+literature|russian\s+literature|french\s+literature|italian\s+literature)\b")),
    ("romance", re.compile(r"(?i)\b(romance|love\s+stories|romantic\s+fiction)\b")),
    ("adventure", re.compile(r"(?i)\b(adventure|sea\s+stories|picaresque|survival)\b")),
    ("humor", re.compile(r"(?i)\b(humor|humorous|satire|comedy|comic\s+fiction|wit)\b")),
    ("short-stories", re.compile(r"(?i)\b(short\s+stories|antholog\w+)\b")),
    ("poetry", re.compile(r"(?i)\b(poetry|poems|verse)\b")),
    ("drama", re.compile(r"(?i)\b(drama|plays|tragedy|theater|theatre)\b")),
    ("young-adult", re.compile(r"(?i)\b(young\s+adult|coming[\s-]of[\s-]age|teen\s+fiction)\b")),
    ("graphic-novels", re.compile(r"(?i)\b(graphic\s+novels?|comics?|manga)\b")),
    ("mythology", re.compile(r"(?i)\b(mythology|folklore|fairy\s+tales?|legends?)\b")),
    ("war", re.compile(r"(?i)\b(war\s+stories|world\s+war|military\s+history|military\s+fiction)\b")),
    ("philosophy", re.compile(r"(?i)\b(philosophy|ethics|stoicism|existentialism|metaphysics|epistemology|logic)\b")),
    ("history", re.compile(r"(?i)\b(history|civilization|archaeology|antiquity|medieval|renaissance|holocaust)\b")),
    ("biography", re.compile(r"(?i)\b(biography|biographies|autobiography)\b")),
    ("memoir", re.compile(r"(?i)\b(memoir|memoirs|diaries|diary|personal\s+narratives|letters)\b")),
    ("popular-science", re.compile(r"(?i)\b(popular\s+science|evolution|biology|genetics|physics|astronomy|cosmology|neuroscience|mathematics|chemistry|medicine|natural\s+history)\b")),
    ("psychology", re.compile(r"(?i)\b(psychology|behavioral|cognitive|psychoanalysis|mental\s+health|decision\s+making)\b")),
    ("economics", re.compile(r"(?i)\b(economics|capitalism|finance|economic\s+history|markets|business)\b")),
    ("politics", re.compile(r"(?i)\b(politics|political\s+science|government|democracy|geopolitics|public\s+policy|law|human\s+rights)\b")),
    ("sociology", re.compile(r"(?i)\b(sociology|anthropology|culture|social\s+sciences|feminism|race\s+relations|urbanism)\b")),
    ("technology", re.compile(r"(?i)\b(technology|computer\s+science|artificial\s+intelligence|computing|programming|engineering|internet)\b")),
    ("essays", re.compile(r"(?i)\b(essays|literary\s+criticism|journalism|reportage)\b")),
    ("true-crime", re.compile(r"(?i)\b(true\s+crime|murder\s+investigation)\b")),
    ("nature", re.compile(r"(?i)\b(nature|ecology|environment|climate|botany|wildlife|botanical)\b")),
    ("travel", re.compile(r"(?i)\b(travel|voyages|expeditions|description\s+and\s+travel)\b")),
    ("art", re.compile(r"(?i)\b(art\s+history|architecture|painting|photography|design|aesthetics)\b")),
    ("music", re.compile(r"(?i)\b(music|composers|jazz|opera|musicians)\b")),
    ("religion", re.compile(r"(?i)\b(religion|theology|spirituality|buddhism|christianity|islam|judaism|comparative\s+religion)\b")),
    ("self-help", re.compile(r"(?i)\b(self[\s-]help|productivity|personal\s+development|habits|mindfulness)\b")),
    ("food", re.compile(r"(?i)\b(cooking|gastronomy|food\s+writing|culinary)\b")),
]

FICTION_TAGS = {
    "science-fiction", "hard-sci-fi", "cyberpunk", "space-opera", "dystopia",
    "fantasy", "magical-realism", "horror", "gothic", "mystery", "thriller",
    "historical-fiction", "literary-fiction", "romance", "adventure", "short-stories",
    "young-adult", "poetry", "drama", "mythology",
}
NON_FICTION_TAGS = {
    "philosophy", "history", "biography", "memoir", "popular-science",
    "psychology", "economics", "politics", "sociology", "technology",
    "essays", "true-crime", "nature", "travel", "art", "music",
    "religion", "self-help", "food",
}

CHILDRENS_STRICT_RE = re.compile(
    r"(?i)\b(picture\s+books?|board\s+books?|bedtime\s+stories|early\s+readers?|"
    r"easy\s+readers?|beginning\s+readers?|nursery\s+rhymes?|alphabet\s+books?|"
    r"counting\s+books?|stories\s+in\s+rhyme|preschool|kindergarten|"
    r"juvenile\s+picture|children'?s\s+picture)\b"
)
CHILDRENS_SOFT_RE = re.compile(
    r"(?i)\b(juvenile\s+fiction|children'?s\s+fiction|children'?s\s+stories|"
    r"juvenile\s+literature|middle\s+grade)\b"
)
ADULT_CROSSOVER_RE = re.compile(
    r"(?i)\b(young\s+adult|horror|gothic|dystopi\w+|science\s+fiction|classic\w*|"
    r"literary\s+fiction|satire|philosophy|historical\s+fiction|thriller|mystery|"
    r"adult|new\s+adult|dark\s+fantasy|epic\s+fantasy|high\s+fantasy|mythology|romance)\b"
)

NON_ASCII_STRIP_RE = re.compile(r"[^a-z0-9\s]")
WHITESPACE_RE = re.compile(r"\s+")
SUBTITLE_RE = re.compile(r"\s*[:(\[].*$")
KOTLIN_PAREN_SERIES_RE = re.compile(
    r"\s*\([^)]*(?:#\d+|book\s+\d+|vol\.?\s+\d+|trilogy|series|saga|chronicles)[^)]*\)",
    re.IGNORECASE,
)
KOTLIN_EDITION_SUFFIX_RE = re.compile(
    r"\s*(?:adapted\s+for\s+young\s+(?:adults|readers)|young\s+readers'?\s+edition|"
    r"anniversary\s+edition|illustrated\s+edition|graphic\s+novel\s+adaptation).*$",
    re.IGNORECASE,
)
KOTLIN_SUBTITLE_SPLIT_RE = re.compile(r"(?:\s*[:(\[—–]\s*|(?<=[^\s.]{4})\.\s+).*$")
KOTLIN_LEADING_ARTICLE_RE = re.compile(
    r"^(?:the|a|an|il|lo|la|i|gli|le|un|uno|una|el|los|las|der|die|das|les)\s+"
)


def normalize_key(text: str) -> str:
    s = unicodedata.normalize("NFKD", text).encode("ascii", "ignore").decode("ascii").lower()
    s = NON_ASCII_STRIP_RE.sub(" ", s)
    return WHITESPACE_RE.sub(" ", s).strip()


def normalize_title_key_compact(title: str) -> str:
    """Matches Kotlin BookTextMatcher.normalizeTitleKey for zero-allocation alias lookup."""
    if not title or not title.strip():
        return ""
    s = KOTLIN_PAREN_SERIES_RE.sub("", title)
    s = KOTLIN_EDITION_SUFFIX_RE.sub("", s)
    s = KOTLIN_SUBTITLE_SPLIT_RE.sub("", s)
    s = normalize_key(s)
    s = KOTLIN_LEADING_ARTICLE_RE.sub("", s, count=1)
    return s.replace(" ", "")


def normalize_title_short(title: str) -> str:
    return normalize_key(SUBTITLE_RE.sub("", title))


def author_surname(author: str) -> str:
    clean = normalize_key(author)
    if not clean:
        return ""
    parts = clean.split()
    return parts[-1]


def pick_best_isbn(isbns: list[str] | None) -> str:
    if not isbns:
        return ""
    clean13: list[str] = []
    clean10: list[str] = []
    for raw in isbns:
        s = re.sub(r"[^0-9Xx]", "", str(raw)).upper()
        if len(s) == 13 and (s.startswith("978") or s.startswith("979")) and s.isdigit():
            clean13.append(s)
        elif len(s) == 10 and s[:9].isdigit() and (s[9].isdigit() or s[9] == "X"):
            clean10.append(s)
    if clean13:
        # Prefer English/Italian 9780/9781/97888/97912 when available
        for p in ("9780", "9781", "97888", "97912"):
            for c in clean13:
                if c.startswith(p):
                    return c
        return clean13[0]
    if clean10:
        return clean10[0]
    return ""


@dataclass
class WorkRecord:
    work_key: str
    title: str
    author: str
    ol_title: str = ""
    isbn: str = ""
    first_publish_year: int = 0
    avg_rating: float = 0.0
    ratings_count: int = 0
    readinglog_count: int = 0
    subjects: list[str] = field(default_factory=list)
    wd_genres: list[str] = field(default_factory=list)
    aliases: list[str] = field(default_factory=list)
    tags: list[str] = field(default_factory=list)
    country: str = ""
    series: str = ""
    series_pos: float = 0.0
    is_non_fiction: bool = False
    is_childrens_or_mg: bool = False
    is_award_winner: bool = False
    has_adaptation: bool = False
    is_box_set_or_noise: bool = False
    is_prestige_author: bool = False
    enwiki_title: str = ""
    itwiki_title: str = ""


def download_file(url: str, dest: Path, session: requests.Session) -> Path:
    if dest.exists() and dest.stat().st_size > 1024:
        print(f"  [cache] {dest.name} ({dest.stat().st_size / 1e6:.1f} MB)")
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    print(f"  [download] {url} -> {dest.name}")
    with session.get(url, stream=True, timeout=(15, 120)) as r:
        r.raise_for_status()
        total = int(r.headers.get("content-length", "0"))
        downloaded = 0
        t0 = time.time()
        with open(tmp, "wb") as f:
            for chunk in r.iter_content(chunk_size=1 << 20):
                if chunk:
                    f.write(chunk)
                    downloaded += len(chunk)
        elapsed = max(time.time() - t0, 0.01)
        print(f"  [done] {dest.name}: {downloaded / 1e6:.1f} MB in {elapsed:.1f}s ({downloaded / 1e6 / elapsed:.1f} MB/s)")
    os.replace(tmp, dest)
    return dest


def parse_ol_dumps(cache_dir: Path, session: requests.Session, target_works: int):
    lists_path = download_file(OL_LISTS_URL, cache_dir / "ol_dump_lists.txt.gz", session)
    ratings_path = download_file(OL_RATINGS_URL, cache_dir / "ol_dump_ratings.txt.gz", session)
    rlog_path = download_file(OL_READING_LOG_URL, cache_dir / "ol_dump_reading-log.txt.gz", session)

    print("[stage 1] Parsing Open Library ratings...")
    rating_sum: dict[str, float] = defaultdict(float)
    rating_cnt: dict[str, int] = defaultdict(int)
    edition_to_work: dict[str, str] = {}
    with gzip.open(ratings_path, "rt", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            wk = parts[0].strip()
            if not wk.startswith("/works/OL"):
                continue
            wk_short = wk[7:]
            ed = parts[1].strip()
            if ed.startswith("/books/OL"):
                edition_to_work[ed] = wk_short
            try:
                val = float(parts[2])
            except ValueError:
                continue
            if 1.0 <= val <= 5.0:
                rating_sum[wk_short] += val
                rating_cnt[wk_short] += 1
    print(f"  ratings works: {len(rating_cnt):,}")

    print("[stage 1] Parsing Open Library reading-log...")
    rlog_cnt: dict[str, int] = defaultdict(int)
    with gzip.open(rlog_path, "rt", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if not parts:
                continue
            wk = parts[0].strip()
            if wk.startswith("/works/OL"):
                wk_short = wk[7:]
                rlog_cnt[wk_short] += 1
                if len(parts) > 1:
                    ed = parts[1].strip()
                    if ed.startswith("/books/OL") and ed not in edition_to_work:
                        edition_to_work[ed] = wk_short
    print(f"  reading-log works: {len(rlog_cnt):,}, edition->work map: {len(edition_to_work):,}")

    print("[stage 1] Parsing Open Library lists...")
    raw_lists: list[tuple[str, list[str]]] = []
    creator_list_counts: Counter[str] = Counter()
    work_list_counts: Counter[str] = Counter()

    with gzip.open(lists_path, "rt", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 5:
                continue
            list_key = parts[1]
            m = re.match(r"^/people/([^/]+)/lists/", list_key)
            creator = m.group(1) if m else "anon"
            try:
                obj = json.loads(parts[4])
            except json.JSONDecodeError:
                continue
            seeds = obj.get("seeds")
            if not seeds or not isinstance(seeds, list):
                continue
            works_in_list: list[str] = []
            seen_local: set[str] = set()
            for seed in seeds:
                url = (seed.get("key") or seed.get("url") or "") if isinstance(seed, dict) else str(seed)
                wk = ""
                if url.startswith("/works/OL") and url.endswith("W"):
                    wk = url[7:]
                elif url.startswith("/books/OL"):
                    wk = edition_to_work.get(url, "")
                if wk and wk not in seen_local:
                    seen_local.add(wk)
                    works_in_list.append(wk)
            if 2 <= len(works_in_list) <= 500:
                raw_lists.append((creator, works_in_list))
                creator_list_counts[creator] += 1
                for wk in works_in_list:
                    work_list_counts[wk] += 1

    print(f"  valid lists: {len(raw_lists):,}, unique creators: {len(creator_list_counts):,}, works in lists: {len(work_list_counts):,}")

    # Score candidate works by composite signal (list co-occurrence + reading-log + ratings)
    all_candidates = set(work_list_counts.keys()) | {wk for wk, c in rlog_cnt.items() if c >= 25}
    scored: list[tuple[float, str]] = []
    for wk in all_candidates:
        lc = work_list_counts.get(wk, 0)
        rc = rating_cnt.get(wk, 0)
        rl = rlog_cnt.get(wk, 0)
        if lc < 2 and rl < 30 and rc < 10:
            continue
        score = math.log1p(lc) * 2.4 + math.log1p(rl) * 1.1 + math.log1p(rc) * 1.4
        scored.append((score, wk))
    scored.sort(reverse=True)

    # Oversample slightly to account for missing metadata / noise filtering
    fetch_count = int(target_works * 1.18)
    selected_wks = [wk for _, wk in scored[:fetch_count]]
    print(f"  selected {len(selected_wks):,} candidate works for metadata fetch")
    return selected_wks, raw_lists, creator_list_counts, rating_sum, rating_cnt, rlog_cnt


def fetch_ol_metadata(
    work_keys: list[str],
    cache_dir: Path,
    session: requests.Session,
) -> dict[str, dict[str, Any]]:
    meta_cache = cache_dir / "ol_works_meta.jsonl"
    meta: dict[str, dict[str, Any]] = {}
    if meta_cache.exists():
        with open(meta_cache, "r", encoding="utf-8") as f:
            for line in f:
                if line.strip():
                    rec = json.loads(line)
                    meta[rec["work_key"]] = rec
        print(f"  [cache] loaded {len(meta):,} OL work metadata records")

    missing = [wk for wk in work_keys if wk not in meta]
    if not missing:
        return meta

    print(f"[stage 2] Fetching Open Library batch metadata for {len(missing):,} works...")
    batch_size = 45
    batches = [missing[i : i + batch_size] for i in range(0, len(missing), batch_size)]

    def fetch_batch(batch: list[str]) -> list[dict[str, Any]]:
        q = "key:(" + " OR ".join(f"/works/{wk}" for wk in batch) + ")"
        params = {
            "q": q,
            "fields": "key,title,author_name,first_publish_year,isbn,subject,ratings_average,ratings_count,readinglog_count",
            "limit": str(len(batch) + 10),
        }
        for attempt in range(4):
            try:
                resp = session.get(OL_SEARCH_URL, params=params, timeout=30)
                if resp.status_code == 429 or resp.status_code >= 500:
                    time.sleep(1.5 * (attempt + 1))
                    continue
                resp.raise_for_status()
                docs = resp.json().get("docs", [])
                out = []
                found_keys = set()
                for d in docs:
                    k = str(d.get("key", ""))
                    if k.startswith("/works/"):
                        wk = k[7:]
                        found_keys.add(wk)
                        out.append(
                            {
                                "work_key": wk,
                                "title": str(d.get("title", "")).strip(),
                                "author": str((d.get("author_name") or [""])[0]).strip(),
                                "first_publish_year": int(d.get("first_publish_year") or 0),
                                "isbn": pick_best_isbn(d.get("isbn")),
                                "subjects": [str(s) for s in (d.get("subject") or [])[:40]],
                                "ratings_average": float(d.get("ratings_average") or 0.0),
                                "ratings_count": int(d.get("ratings_count") or 0),
                                "readinglog_count": int(d.get("readinglog_count") or 0),
                            }
                        )
                # Mark unfound keys so we don't re-fetch on resume
                for wk in batch:
                    if wk not in found_keys:
                        out.append({"work_key": wk, "title": "", "author": ""})
                return out
            except Exception:
                time.sleep(1.5 * (attempt + 1))
        return []

    done_batches = 0
    with open(meta_cache, "a", encoding="utf-8") as out_f:
        with concurrent.futures.ThreadPoolExecutor(max_workers=6) as ex:
            futures = [ex.submit(fetch_batch, b) for b in batches]
            for fut in concurrent.futures.as_completed(futures):
                recs = fut.result()
                for rec in recs:
                    meta[rec["work_key"]] = rec
                    out_f.write(json.dumps(rec, ensure_ascii=False) + "\n")
                done_batches += 1
                if done_batches % 25 == 0 or done_batches == len(batches):
                    out_f.flush()
                    print(f"  OL metadata batches: {done_batches}/{len(batches)} ({len(meta):,} cached)")
    return meta


def query_wikidata_enrichment(
    works: dict[str, WorkRecord],
    cache_dir: Path,
    session: requests.Session,
) -> tuple[dict[str, dict[str, Any]], set[str]]:
    wd_cache = cache_dir / "wikidata_enrichment.json"
    if wd_cache.exists():
        data = json.loads(wd_cache.read_text(encoding="utf-8"))
        changed = False
        headers = {"Accept": "application/sparql-results+json", "User-Agent": USER_AGENT}
        if data.get("by_ol") and not any("multilingual_labels" in v for v in data["by_ol"].values()):
            print("[stage 3b] Fetching Wikidata CC0 multilingual labels (en/it/es/fr/de/pt) for matched works...")
            matched_ols = sorted(data["by_ol"].keys())
            ml_chunk = 180
            for start in range(0, len(matched_ols), ml_chunk):
                chunk = matched_ols[start : start + ml_chunk]
                vals = " ".join(f'"{wk}"' for wk in chunk)
                q = f"""
                SELECT ?ol (GROUP_CONCAT(DISTINCT ?lbl; SEPARATOR="|") AS ?labels) WHERE {{
                  VALUES ?ol {{ {vals} }}
                  ?work wdt:P648 ?ol .
                  {{ ?work rdfs:label ?lbl . }} UNION {{ ?work skos:altLabel ?lbl . }}
                  FILTER(LANG(?lbl) IN ("en", "it", "es", "fr", "de", "pt"))
                }}
                GROUP BY ?ol
                """
                for attempt in range(4):
                    try:
                        resp = session.post(WIKIDATA_SPARQL_URL, data={"query": q}, headers=headers, timeout=60)
                        if resp.status_code in (429, 502, 503, 504):
                            time.sleep(3.0 * (attempt + 1))
                            continue
                        resp.raise_for_status()
                        rows = resp.json().get("results", {}).get("bindings", [])
                        for r in rows:
                            ol = r["ol"]["value"]
                            raw_lbls = r.get("labels", {}).get("value", "")
                            if raw_lbls and ol in data["by_ol"]:
                                data["by_ol"][ol]["multilingual_labels"] = [
                                    s.strip() for s in raw_lbls.split("|") if s.strip()
                                ]
                        print(f"  Wikidata [multilingual {start}..{start + len(chunk)}]: {len(rows):,} works")
                        break
                    except Exception as e:
                        print(f"  Wikidata [multilingual {start}..{start + len(chunk)}] attempt {attempt + 1} failed: {e}")
                        time.sleep(3.0 * (attempt + 1))
                time.sleep(0.25)
            changed = True
        if not data.get("by_title_author"):
            print("[stage 3c] Backfilling Wikidata by (title, author) for works without P648...")
            data["by_title_author"] = _fetch_wikidata_by_title_author(works, data.get("by_ol", {}), session, headers)
            changed = True
        if changed:
            wd_cache.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        print(f"  [cache] loaded Wikidata enrichment: {len(data['by_ol']):,} by OL, {len(data['by_title_author']):,} by title/author, {len(data['prestige_authors']):,} prestige authors")
        return data, set(data["prestige_authors"])

    print("[stage 3] Querying Wikidata CC0 SPARQL for literary metadata & prestige authors...")
    headers = {"Accept": "application/sparql-results+json", "User-Agent": USER_AGENT}

    def run_sparql(query: str, label: str) -> list[dict[str, Any]]:
        for attempt in range(4):
            try:
                resp = session.post(WIKIDATA_SPARQL_URL, data={"query": query}, headers=headers, timeout=60)
                if resp.status_code in (429, 502, 503, 504):
                    time.sleep(3.0 * (attempt + 1))
                    continue
                resp.raise_for_status()
                rows = resp.json().get("results", {}).get("bindings", [])
                print(f"  Wikidata [{label}]: {len(rows):,} rows")
                return rows
            except Exception as e:
                print(f"  Wikidata [{label}] attempt {attempt + 1} failed: {e}")
                time.sleep(3.0 * (attempt + 1))
        return []

    # 1. Prestige authors (Nobel, Booker, Pulitzer, Hugo, Nebula, Strega, Goncourt, National Book Award, Cervantes, Neustadt)
    prestige_query = """
    SELECT DISTINCT ?authorLabel WHERE {
      VALUES ?award {
        wd:Q37922 wd:Q160082 wd:Q833633 wd:Q188914 wd:Q266012
        wd:Q731542 wd:Q187300 wd:Q572316 wd:Q81466 wd:Q531523
      }
      ?author wdt:P166 ?award .
      ?author rdfs:label ?authorLabel .
      FILTER(LANG(?authorLabel) = "en")
    }
    """
    prestige_rows = run_sparql(prestige_query, "prestige_authors")
    prestige_authors: set[str] = set()
    for r in prestige_rows:
        name = normalize_key(r["authorLabel"]["value"])
        if name:
            prestige_authors.add(name)

    # 2. Batch query by Open Library Work ID (P648) in chunks of 180
    by_ol: dict[str, dict[str, Any]] = {}
    wk_list = sorted(works.keys())
    chunk_size = 180
    for start in range(0, len(wk_list), chunk_size):
        chunk = wk_list[start : start + chunk_size]
        vals = " ".join(f'"{wk}"' for wk in chunk)
        q = f"""
        SELECT ?ol ?workLabel ?seriesLabel ?ordinal ?countryLabel ?authorCountryLabel
               (COUNT(DISTINCT ?award) AS ?awardCount)
               (COUNT(DISTINCT ?adapt) AS ?adaptCount)
               (GROUP_CONCAT(DISTINCT ?genreLabel; SEPARATOR="|") AS ?genres)
               (SAMPLE(?enwiki) AS ?enArticle)
               (SAMPLE(?itwiki) AS ?itArticle)
        WHERE {{
          VALUES ?ol {{ {vals} }}
          ?work wdt:P648 ?ol .
          OPTIONAL {{
            ?work p:P179 ?seriesStmt .
            ?seriesStmt ps:P179 ?series .
            OPTIONAL {{ ?seriesStmt pq:P1545 ?ordinal . }}
            ?series rdfs:label ?seriesLabel . FILTER(LANG(?seriesLabel) = "en")
          }}
          OPTIONAL {{ ?work wdt:P495 ?country . ?country rdfs:label ?countryLabel . FILTER(LANG(?countryLabel) = "en") }}
          OPTIONAL {{ ?work wdt:P50/wdt:P27 ?ac . ?ac rdfs:label ?authorCountryLabel . FILTER(LANG(?authorCountryLabel) = "en") }}
          OPTIONAL {{ ?work wdt:P166 ?award . }}
          OPTIONAL {{ ?adapt wdt:P144 ?work . }}
          OPTIONAL {{ ?work wdt:P136 ?genre . ?genre rdfs:label ?genreLabel . FILTER(LANG(?genreLabel) = "en") }}
          OPTIONAL {{
            ?enwiki schema:about ?work ; schema:isPartOf <https://en.wikipedia.org/> .
          }}
          OPTIONAL {{
            ?itwiki schema:about ?work ; schema:isPartOf <https://it.wikipedia.org/> .
          }}
          OPTIONAL {{ ?work rdfs:label ?workLabel . FILTER(LANG(?workLabel) = "en") }}
        }}
        GROUP BY ?ol ?workLabel ?seriesLabel ?ordinal ?countryLabel ?authorCountryLabel
        """
        rows = run_sparql(q, f"P648 {start}..{start + len(chunk)}")
        for r in rows:
            ol = r["ol"]["value"]
            cur = by_ol.setdefault(ol, {})
            if "workLabel" in r and not cur.get("en_label"):
                cur["en_label"] = r["workLabel"]["value"]
            if "seriesLabel" in r and not cur.get("series"):
                cur["series"] = r["seriesLabel"]["value"]
            if "ordinal" in r and not cur.get("series_pos"):
                m = re.search(r"\d+(?:\.\d+)?", r["ordinal"]["value"])
                if m:
                    cur["series_pos"] = float(m.group(0))
            c_label = r.get("countryLabel", {}).get("value") or r.get("authorCountryLabel", {}).get("value")
            if c_label and not cur.get("country"):
                cur["country"] = c_label
            if int(r.get("awardCount", {}).get("value", "0")) > 0:
                cur["award"] = True
            if int(r.get("adaptCount", {}).get("value", "0")) > 0:
                cur["adapt"] = True
            genres_raw = r.get("genres", {}).get("value", "")
            if genres_raw:
                merged_g = set(cur.get("genres") or [])
                for g in genres_raw.split("|"):
                    g_clean = g.strip().lower()
                    if g_clean:
                        merged_g.add(g_clean)
                cur["genres"] = sorted(merged_g)
            if "enArticle" in r and not cur.get("enwiki"):
                cur["enwiki"] = r["enArticle"]["value"].rsplit("/wiki/", 1)[-1]
            if "itArticle" in r and not cur.get("itwiki"):
                cur["itwiki"] = r["itArticle"]["value"].rsplit("/wiki/", 1)[-1]
        time.sleep(0.25)

    # 2b. Multilingual labels & altLabels (en/it/es/fr/de/pt) for matched P648 works
    matched_ols = sorted(by_ol.keys())
    for start in range(0, len(matched_ols), chunk_size):
        chunk = matched_ols[start : start + chunk_size]
        vals = " ".join(f'"{wk}"' for wk in chunk)
        q_ml = f"""
        SELECT ?ol (GROUP_CONCAT(DISTINCT ?lbl; SEPARATOR="|") AS ?labels) WHERE {{
          VALUES ?ol {{ {vals} }}
          ?work wdt:P648 ?ol .
          {{ ?work rdfs:label ?lbl . }} UNION {{ ?work skos:altLabel ?lbl . }}
          FILTER(LANG(?lbl) IN ("en", "it", "es", "fr", "de", "pt"))
        }}
        GROUP BY ?ol
        """
        ml_rows = run_sparql(q_ml, f"multilingual {start}..{start + len(chunk)}")
        for r in ml_rows:
            ol = r["ol"]["value"]
            raw_lbls = r.get("labels", {}).get("value", "")
            if raw_lbls and ol in by_ol:
                by_ol[ol]["multilingual_labels"] = [s.strip() for s in raw_lbls.split("|") if s.strip()]
        time.sleep(0.25)

    # 3. Chunked Wikidata lookup by exact English title + author for works missing P648
    by_title_author = _fetch_wikidata_by_title_author(works, by_ol, session, headers)

    result = {
        "by_ol": by_ol,
        "by_title_author": by_title_author,
        "prestige_authors": sorted(prestige_authors),
    }
    wd_cache.write_text(json.dumps(result, ensure_ascii=False), encoding="utf-8")
    return result, prestige_authors


def _fetch_wikidata_by_title_author(
    works: dict[str, WorkRecord],
    by_ol: dict[str, dict[str, Any]],
    session: requests.Session,
    headers: dict[str, str],
) -> dict[str, dict[str, Any]]:
    """
    Fast chunked VALUES ?title lookup on Wikidata for works that do not carry a P648 link.
    Verified by author surname so homonymous titles by different authors never collide.
    """
    unmatched_titles: list[str] = []
    seen_titles: set[str] = set()
    wanted_pairs: set[str] = set()
    for wk, w in works.items():
        if wk in by_ol:
            continue
        clean_t = SUBTITLE_RE.sub("", w.title).strip()
        sur = author_surname(w.author)
        if not clean_t or not sur or len(clean_t) < 3 or len(clean_t) > 90:
            continue
        wanted_pairs.add(f"{normalize_title_short(clean_t)}|{sur}")
        if clean_t not in seen_titles:
            seen_titles.add(clean_t)
            unmatched_titles.append(clean_t)
    unmatched_titles.sort()

    by_title_author: dict[str, dict[str, Any]] = {}
    chunk_size = 100
    for start in range(0, len(unmatched_titles), chunk_size):
        chunk = unmatched_titles[start : start + chunk_size]
        vals = " ".join('"' + t.replace("\\", "\\\\").replace('"', '\\"').replace("\n", " ") + '"@en' for t in chunk)
        q = f"""
        SELECT ?title ?authorLabel ?seriesLabel ?ordinal ?countryLabel
               (COUNT(DISTINCT ?award) AS ?awardCount)
               (COUNT(DISTINCT ?adapt) AS ?adaptCount)
               (GROUP_CONCAT(DISTINCT ?genreLabel; SEPARATOR="|") AS ?genres)
               (GROUP_CONCAT(DISTINCT ?lbl; SEPARATOR="|") AS ?mlLabels)
               (SAMPLE(?enwiki) AS ?enArticle)
               (SAMPLE(?itwiki) AS ?itArticle)
        WHERE {{
          VALUES ?title {{ {vals} }}
          ?work rdfs:label ?title ;
                wdt:P50 ?author .
          ?author rdfs:label ?authorLabel . FILTER(LANG(?authorLabel) = "en")
          OPTIONAL {{
            ?work p:P179 ?seriesStmt .
            ?seriesStmt ps:P179 ?series .
            OPTIONAL {{ ?seriesStmt pq:P1545 ?ordinal . }}
            ?series rdfs:label ?seriesLabel . FILTER(LANG(?seriesLabel) = "en")
          }}
          OPTIONAL {{ ?work wdt:P495 ?country . ?country rdfs:label ?countryLabel . FILTER(LANG(?countryLabel) = "en") }}
          OPTIONAL {{ ?work wdt:P166 ?award . }}
          OPTIONAL {{ ?adapt wdt:P144 ?work . }}
          OPTIONAL {{ ?work wdt:P136 ?genre . ?genre rdfs:label ?genreLabel . FILTER(LANG(?genreLabel) = "en") }}
          OPTIONAL {{
            {{ ?work rdfs:label ?lbl . }} UNION {{ ?work skos:altLabel ?lbl . }}
            FILTER(LANG(?lbl) IN ("en", "it", "es", "fr", "de", "pt"))
          }}
          OPTIONAL {{ ?enwiki schema:about ?work ; schema:isPartOf <https://en.wikipedia.org/> . }}
          OPTIONAL {{ ?itwiki schema:about ?work ; schema:isPartOf <https://it.wikipedia.org/> . }}
        }}
        GROUP BY ?title ?authorLabel ?seriesLabel ?ordinal ?countryLabel
        """
        rows: list[dict[str, Any]] = []
        for attempt in range(3):
            try:
                resp = session.post(WIKIDATA_SPARQL_URL, data={"query": q}, headers=headers, timeout=45)
                if resp.status_code in (429, 502, 503, 504):
                    time.sleep(2.5 * (attempt + 1))
                    continue
                resp.raise_for_status()
                rows = resp.json().get("results", {}).get("bindings", [])
                break
            except Exception as e:
                print(f"  Wikidata [title_author {start}..{start + len(chunk)}] attempt {attempt + 1} failed: {e}")
                time.sleep(2.5 * (attempt + 1))

        matched_in_chunk = 0
        for r in rows:
            t_key = normalize_title_short(r["title"]["value"])
            a_sur = author_surname(r["authorLabel"]["value"])
            if not t_key or not a_sur:
                continue
            k = f"{t_key}|{a_sur}"
            if k not in wanted_pairs:
                continue
            if k not in by_title_author:
                matched_in_chunk += 1
            cur = by_title_author.setdefault(k, {})
            if not cur.get("en_label"):
                cur["en_label"] = r["title"]["value"]
            if "seriesLabel" in r and not cur.get("series"):
                cur["series"] = r["seriesLabel"]["value"]
            if "ordinal" in r and not cur.get("series_pos"):
                m = re.search(r"\d+(?:\.\d+)?", r["ordinal"]["value"])
                if m:
                    cur["series_pos"] = float(m.group(0))
            if "countryLabel" in r and not cur.get("country"):
                cur["country"] = r["countryLabel"]["value"]
            if int(r.get("awardCount", {}).get("value", "0")) > 0:
                cur["award"] = True
            if int(r.get("adaptCount", {}).get("value", "0")) > 0:
                cur["adapt"] = True
            genres_raw = r.get("genres", {}).get("value", "")
            if genres_raw:
                merged_g = set(cur.get("genres") or [])
                for g in genres_raw.split("|"):
                    g_clean = g.strip().lower()
                    if g_clean:
                        merged_g.add(g_clean)
                cur["genres"] = sorted(merged_g)
            ml_raw = r.get("mlLabels", {}).get("value", "")
            if ml_raw:
                merged_ml = set(cur.get("multilingual_labels") or [])
                for lbl in ml_raw.split("|"):
                    lbl_clean = lbl.strip()
                    if lbl_clean:
                        merged_ml.add(lbl_clean)
                cur["multilingual_labels"] = sorted(merged_ml)
            if "enArticle" in r and not cur.get("enwiki"):
                cur["enwiki"] = r["enArticle"]["value"].rsplit("/wiki/", 1)[-1]
            if "itArticle" in r and not cur.get("itwiki"):
                cur["itwiki"] = r["itArticle"]["value"].rsplit("/wiki/", 1)[-1]
        if (start // chunk_size) % 10 == 0 or start + chunk_size >= len(unmatched_titles):
            print(f"  Wikidata [title_author {start}..{start + len(chunk)} / {len(unmatched_titles)}]: +{matched_in_chunk} (total {len(by_title_author):,})")
        time.sleep(0.2)
    return by_title_author


def extract_tags(subjects: list[str], title: str) -> list[str]:
    joined = " | ".join(subjects)
    tags: list[str] = []
    for tag, pat in TAG_PATTERNS:
        if pat.search(joined):
            tags.append(tag)
            if len(tags) >= 8:
                break
    # Title cues for diary/memoir/biography/self-help if subjects sparse
    if len(tags) < 8:
        tl = title.lower()
        if "diary" in tl and "memoir" not in tags:
            tags.append("memoir")
        elif "biography" in tl and "biography" not in tags:
            tags.append("biography")
    return tags[:8]


def classify_childrens(title: str, subjects: list[str], tags: list[str], avg_rating: float, ratings_count: int) -> bool:
    """
    Bug #2 fix: calibrated for flat Open Library subject lists (each subject appears once).
    Adult/YA crossovers (Coraline, The Graveyard Book, The Princess Bride, The Hobbit)
    are NOT flagged when adult/YA/gothic/classic/horror/fantasy crossover cues are present.
    """
    joined = " | ".join(subjects)
    has_strict = bool(CHILDRENS_STRICT_RE.search(joined))
    has_soft = bool(CHILDRENS_SOFT_RE.search(joined))
    if not has_strict and not has_soft:
        return False

    # Count adult/YA crossover subjects and tags
    adult_hits = len(ADULT_CROSSOVER_RE.findall(joined))
    crossover_tags = {
        "young-adult", "horror", "gothic", "dystopia", "science-fiction",
        "classics", "literary-fiction", "thriller", "mystery", "philosophy",
        "historical-fiction", "romance", "humor", "war",
    }
    tag_crossover = any(t in crossover_tags for t in tags)

    if has_strict:
        # Even picture-book editions can be attached to classics; only flag if not clearly an adult classic
        if "classics" in tags and adult_hits >= 2:
            return False
        return True

    # Soft juvenile/children's tag only: require zero crossover tags and low adult_hits
    if tag_crossover or adult_hits >= 2:
        return False
    return True


def classify_box_set_or_noise(title: str, subjects: list[str], is_non_fiction: bool) -> bool:
    """
    Bug #1 & #3 fix:
    - Catch box sets, omnibuses, study guides, slash-omnibuses ("Animal Farm / Nineteen Eighty-Four"), Macat Analysis.
    - Restrict TEXTBOOK_SUBJ_RE ("study guides") to non-fiction-dominated works so fiction classics like Dracula aren't flagged!
    """
    if BOX_SET_OR_NOISE_RE.search(title):
        return True
    if SLASH_OMNIBUS_RE.match(title.strip()):
        return True
    if is_non_fiction:
        joined = " | ".join(subjects)
        if TEXTBOOK_SUBJ_RE.search(joined):
            return True
    return False


def impute_macro_genre(works: list[WorkRecord]) -> None:
    """
    Calibrated MacroGenre imputer (fiction vs non-fiction) combining:
      1. Explicit Open Library fiction vs non-fiction subject counts (without double-counting
         "non-fiction" as "fiction" and without treating topic tags like philosophy/history/
         psychology/politics/war as non-fiction overrides on fiction works).
      2. Structured Wikidata P136 genres (e.g. dystopian fiction, novella, essay, memoir).
      3. Calibrated TF-IDF LogisticRegression ONLY for genuinely unanchored works (threshold 0.62).
    """
    explicit_nf_subj_re = re.compile(r"(?i)\bnon[\s-]?fiction\b")
    explicit_fic_subj_re = re.compile(
        r"(?i)\b(fiction|novels?|short\s+stories|novellas?|fictional|poetry|poems?|plays?|drama|"
        r"science\s+fiction|fantasy\s+fiction|dystopian\s+fiction|historical\s+fiction|"
        r"mystery\s+fiction|horror\s+fiction|romans?\b|romanz[oi]\b|bildungsroman)\b"
    )
    strong_nf_subj_re = re.compile(
        r"(?i)\b(non[\s-]?fiction|biography|autobiography|memoirs?|diaries|"
        r"popular\s+science|self[\s-]help|true\s+crime|essays|journalism|cookbooks?|"
        r"personal\s+narratives|conduct\s+of\s+life|textbooks?)\b"
    )
    nf_title_re = re.compile(
        r"(?i)\b(diary\s+of|autobiography|memoir|biography|history\s+of|brief\s+history|"
        r"selfish\s+gene|origin\s+of\s+species|thinking,?\s+fast\s+and\s+slow|sapiens|"
        r"guns,?\s+germs|meditations|art\s+of\s+war|wealth\s+of\s+nations|freakonomics|"
        r"atomic\s+habits|principles\s+of|introduction\s+to|elements\s+of)\b"
    )

    strong_fic_tags = {
        "science-fiction", "hard-sci-fi", "cyberpunk", "space-opera", "dystopia",
        "fantasy", "magical-realism", "horror", "gothic", "mystery", "thriller",
        "historical-fiction", "literary-fiction", "romance", "short-stories",
        "poetry", "drama", "young-adult",
    }
    strong_nf_tags = {
        "biography", "memoir", "popular-science", "economics", "self-help",
        "true-crime", "essays", "food", "travel", "technology",
    }
    wd_nf_kw = (
        "non-fiction", "nonfiction", "biography", "autobiography", "memoir",
        "essay", "historiography", "popular science", "self-help", "journalism",
        "reportage", "diary", "travel literature", "textbook", "treatise",
        "monograph", "reference", "cookbook", "true crime", "manifesto", "lecture",
    )
    wd_fic_kw = (
        "fiction", "novel", "novella", "short story", "fantasy", "dystopia",
        "utopia", "horror", "thriller", "mystery", "detective", "romance",
        "fable", "satire", "play", "drama", "tragedy", "comedy", "poetry",
        "epic", "fairy tale", "comics", "manga", "graphic novel", "bildungsroman",
        "picaresque", "allegory", "crime", "adventure", "western",
    )

    y_anchor: list[int] = []
    all_texts: list[str] = []
    hard_labels: dict[int, int] = {}

    for idx, w in enumerate(works):
        wd_genres = [g.lower() for g in w.wd_genres]
        wd_is_nf = False
        wd_is_f = False
        for g in wd_genres:
            if any(k in g for k in wd_nf_kw):
                wd_is_nf = True
            elif any(k in g for k in wd_fic_kw):
                wd_is_f = True

        fic_subj_cnt = 0
        nf_subj_cnt = 0
        strong_nf_subj_cnt = 0
        for raw_s in w.subjects:
            if explicit_nf_subj_re.search(raw_s):
                nf_subj_cnt += 1
                strong_nf_subj_cnt += 1
            else:
                if explicit_fic_subj_re.search(raw_s):
                    fic_subj_cnt += 1
                if strong_nf_subj_re.search(raw_s):
                    strong_nf_subj_cnt += 1

        s_fic_tags = sum(1 for t in w.tags if t in strong_fic_tags)
        s_nf_tags = sum(1 for t in w.tags if t in strong_nf_tags)
        has_nf_title = bool(nf_title_re.search(w.title))

        doc = (
            f"{w.title} "
            + " ".join(w.subjects[:25])
            + " "
            + " ".join(f"wdg_{normalize_key(g).replace(' ', '_')}" for g in wd_genres)
        )
        all_texts.append(doc)

        # 1. Explicit subject or Wikidata genre anchors
        if wd_is_f and not wd_is_nf and nf_subj_cnt == 0 and not has_nf_title:
            hard_labels[idx] = 0
        elif wd_is_nf and not wd_is_f and fic_subj_cnt == 0 and s_fic_tags == 0:
            hard_labels[idx] = 1
        elif fic_subj_cnt >= 1 and nf_subj_cnt == 0 and not (wd_is_nf and not wd_is_f) and not has_nf_title:
            hard_labels[idx] = 0
        elif nf_subj_cnt >= 1 and fic_subj_cnt == 0 and not wd_is_f:
            hard_labels[idx] = 1
        elif nf_subj_cnt >= 1 and fic_subj_cnt >= 1:
            ratio = nf_subj_cnt / (nf_subj_cnt + fic_subj_cnt)
            if ratio >= 0.65 and not wd_is_f:
                hard_labels[idx] = 1
            elif ratio <= 0.35 and not wd_is_nf:
                hard_labels[idx] = 0
        elif has_nf_title and fic_subj_cnt == 0 and s_fic_tags == 0 and not wd_is_f:
            hard_labels[idx] = 1
        elif s_fic_tags >= 1 and nf_subj_cnt == 0 and strong_nf_subj_cnt == 0 and not wd_is_nf:
            hard_labels[idx] = 0
        elif fic_subj_cnt == 0 and s_fic_tags == 0 and (s_nf_tags >= 2 or strong_nf_subj_cnt >= 2) and not wd_is_f:
            hard_labels[idx] = 1

        if idx in hard_labels:
            y_anchor.append(hard_labels[idx])

    if len(set(y_anchor)) == 2 and len(y_anchor) >= 200:
        vec = TfidfVectorizer(max_features=12000, ngram_range=(1, 2), min_df=2, max_df=0.45, sublinear_tf=True)
        X_all = vec.fit_transform(all_texts)
        anchor_indices = [i for i in range(len(works)) if i in hard_labels]
        clf = LogisticRegression(C=1.5, max_iter=400, class_weight="balanced")
        clf.fit(X_all[anchor_indices], y_anchor)
        probs = clf.predict_proba(X_all)[:, 1]
        for idx, w in enumerate(works):
            if idx in hard_labels:
                w.is_non_fiction = bool(hard_labels[idx] == 1)
            else:
                w.is_non_fiction = bool(probs[idx] >= 0.62)
    else:
        for idx, w in enumerate(works):
            w.is_non_fiction = bool(hard_labels.get(idx, 0) == 1)


def discover_clickstream_months(session: requests.Session, count: int = 4) -> list[str]:
    try:
        resp = session.get(WIKIMEDIA_CLICKSTREAM_INDEX, timeout=20)
        resp.raise_for_status()
        months = sorted(set(re.findall(r'href="(20\d{2}-\d{2})/"', resp.text)))
        return months[-count:]
    except Exception as e:
        print(f"  [warn] could not list clickstream months: {e}")
        return []


def build_clickstream_matrix(
    works: list[WorkRecord],
    cache_dir: Path,
    session: requests.Session,
) -> sparse.csr_matrix:
    """
    4-month En/It Wikipedia Clickstream (direct + IDF 2-hop co-click) with author-verified linking.
    Streams each gzipped dump without storing huge intermediates on disk.
    """
    n = len(works)
    cs_cache = cache_dir / f"clickstream_matrix_{n}.npz"
    if cs_cache.exists():
        mat = sparse.load_npz(cs_cache)
        print(f"  [cache] loaded clickstream matrix: nnz={mat.nnz:,}")
        return mat

    # Build Wikipedia title -> work index maps
    en_title_to_idx: dict[str, int] = {}
    it_title_to_idx: dict[str, int] = {}
    # Fallback normalized title -> (idx, author_surname) for unambiguous disambiguated articles
    norm_title_candidates: dict[str, list[tuple[int, str]]] = defaultdict(list)

    for idx, w in enumerate(works):
        if w.enwiki_title:
            en_title_to_idx[w.enwiki_title.replace(" ", "_")] = idx
        if w.itwiki_title:
            it_title_to_idx[w.itwiki_title.replace(" ", "_")] = idx
        nt = normalize_title_short(w.title)
        sur = author_surname(w.author)
        if len(nt) >= 4 and sur:
            norm_title_candidates[nt].append((idx, sur))

    # Map unambiguous Wikipedia disambiguated titles like "Dune_(novel)" -> work idx
    def resolve_article(article: str, wiki_map: dict[str, int]) -> int:
        if article in wiki_map:
            return wiki_map[article]
        if article.endswith(("_novel)", "_(novel)", "_(book)", "_(memoir)", "_(romanzo)", "_(saggio)")):
            base = re.sub(r"_\([^)]+\)$", "", article).replace("_", " ")
            nt = normalize_title_short(base)
            cands = norm_title_candidates.get(nt)
            if cands and len(cands) == 1:
                return cands[0][0]
        return -1

    # Also map author surnames for author-verified hub pages
    surname_to_books: dict[str, set[int]] = defaultdict(set)
    for idx, w in enumerate(works):
        sur = author_surname(w.author)
        if len(sur) >= 3:
            surname_to_books[sur].add(idx)

    months = discover_clickstream_months(session, count=4)
    print(f"[stage 5] Streaming 4-month En/It Wikipedia Clickstream: {months}")

    direct_counts: dict[tuple[int, int], float] = defaultdict(float)
    hub_books: dict[str, dict[int, float]] = defaultdict(lambda: defaultdict(float))

    for wiki, wiki_map in (("enwiki", en_title_to_idx), ("itwiki", it_title_to_idx)):
        for month in months:
            url = f"{WIKIMEDIA_CLICKSTREAM_INDEX}{month}/clickstream-{wiki}-{month}.tsv.gz"
            local_gz = cache_dir / f"clickstream-{wiki}-{month}.tsv.gz"
            try:
                download_file(url, local_gz, session)
            except Exception as e:
                print(f"  [warn] skipping {url}: {e}")
                continue
            matched_direct = 0
            matched_hub = 0
            with gzip.open(local_gz, "rt", encoding="utf-8", errors="ignore") as f:
                for line in f:
                    parts = line.rstrip("\n").split("\t")
                    if len(parts) < 4:
                        continue
                    prev_art, curr_art, link_type, cnt_s = parts[0], parts[1], parts[2], parts[3]
                    if link_type != "link":
                        continue
                    try:
                        cnt = int(cnt_s)
                    except ValueError:
                        continue
                    if cnt < 10:
                        continue
                    i = resolve_article(prev_art, wiki_map)
                    j = resolve_article(curr_art, wiki_map)
                    if i >= 0 and j >= 0 and i != j:
                        w_val = math.log1p(cnt)
                        direct_counts[(i, j)] += w_val
                        direct_counts[(j, i)] += w_val
                        matched_direct += 1
                    elif i >= 0 and j < 0:
                        hub_books[f"{wiki}:{curr_art}"][i] += math.log1p(cnt)
                        matched_hub += 1
                    elif j >= 0 and i < 0:
                        hub_books[f"{wiki}:{prev_art}"][j] += math.log1p(cnt)
                        matched_hub += 1
            print(f"  {wiki} {month}: direct={matched_direct:,}, hub_links={matched_hub:,}")

    # Build direct + IDF 2-hop co-click sparse matrix
    edge_scores: dict[tuple[int, int], float] = defaultdict(float)
    for (i, j), v in direct_counts.items():
        edge_scores[(i, j)] += v * 1.0

    # 2-hop IDF co-click through moderate hubs (2 <= degree <= 80)
    for hub, bmap in hub_books.items():
        deg = len(bmap)
        if deg < 2 or deg > 80:
            continue
        idf = 1.0 / math.log(2.0 + deg)
        items = list(bmap.items())
        for a in range(len(items)):
            ia, wa = items[a]
            for b in range(a + 1, len(items)):
                ib, wb = items[b]
                co = 0.25 * idf * math.sqrt(wa * wb)
                edge_scores[(ia, ib)] += co
                edge_scores[(ib, ia)] += co

    if not edge_scores:
        mat = sparse.csr_matrix((n, n), dtype=np.float32)
    else:
        rows_i = np.fromiter((k[0] for k in edge_scores.keys()), dtype=np.int32)
        cols_j = np.fromiter((k[1] for k in edge_scores.keys()), dtype=np.int32)
        vals = np.fromiter(edge_scores.values(), dtype=np.float32)
        mat = sparse.csr_matrix((vals, (rows_i, cols_j)), shape=(n, n), dtype=np.float32)
        # Row-normalize so clickstream merges cleanly with EDLAE scale
        row_max = np.asarray(mat.max(axis=1).toarray()).ravel()
        row_max[row_max == 0] = 1.0
        mat = sparse.diags(1.0 / row_max).dot(mat).tocsr()

    sparse.save_npz(cs_cache, mat)
    print(f"  clickstream matrix built: nnz={mat.nnz:,}")
    return mat


def compute_p2b_graph(
    works: list[WorkRecord],
    raw_lists: list[tuple[str, list[str]]],
    creator_list_counts: Counter[str],
    clickstream_mat: sparse.csr_matrix,
    top_k: int = 45,
) -> tuple[list[list[tuple[int, float]]], int]:
    """
    Winning P2b algorithm:
      1. Creator-damped OL Lists EDLAE: |list|^(-0.50) * creator_lists^(-0.45), dropout p=0.35, Woodbury truncated SVD
      2. Merge 4-month En/It Wikipedia Clickstream
      3. BSPM / Turbo-CF blur-sharpen polynomial: 1.0*S + 0.58*P^2 - 0.16*P^3 with D_out^(-0.25) S D_in^(-0.45)
      4. GF-CF / SVD-AE ideal low-pass spectral filter: +0.20 * V_256 Sigma^(0.5) V_256^T
      5. Top-K sparsification + tag/author fallback for any 0-neighbor isolated nodes
    """
    n = len(works)
    wk_to_idx = {w.work_key: i for i, w in enumerate(works)}

    print(f"[stage 6] Building creator-damped OL bipartite matrix for {n:,} works...")
    rows: list[int] = []
    cols: list[int] = []
    vals: list[float] = []
    list_row = 0
    for creator, wlist in raw_lists:
        mapped = [wk_to_idx[wk] for wk in wlist if wk in wk_to_idx]
        if len(mapped) < 2:
            continue
        w_list = (len(mapped) ** -0.50) * (max(1, creator_list_counts[creator]) ** -0.45)
        for idx in mapped:
            rows.append(list_row)
            cols.append(idx)
            vals.append(w_list)
        list_row += 1

    X = sparse.csr_matrix(
        (np.array(vals, dtype=np.float32), (np.array(rows, dtype=np.int32), np.array(cols, dtype=np.int32))),
        shape=(max(list_row, 1), n),
        dtype=np.float32,
    )
    print(f"  OL bipartite matrix X: {X.shape[0]:,} lists x {X.shape[1]:,} works, nnz={X.nnz:,}")

    # 1. Creator-damped EDLAE via Woodbury truncated SVD (k=384, dropout p=0.35)
    print("  Computing Woodbury truncated-SVD EDLAE (k=384, p=0.35)...")
    k_edlae = min(384, min(X.shape) - 1)
    _, s_ed, Vt_ed = randomized_svd(X, n_components=k_edlae, n_iter=5, random_state=42)
    V = Vt_ed.T.astype(np.float64)  # (n, k)
    s2 = (s_ed.astype(np.float64) ** 2)
    diag_G = np.asarray(X.power(2).sum(axis=0)).ravel().astype(np.float64)
    p_drop = 0.35
    d_vec = (p_drop / (1.0 - p_drop)) * diag_G + 2.5
    d_inv = 1.0 / np.maximum(d_vec, 1e-8)

    # Woodbury: P = (D + V diag(s^2) V^T)^(-1) = D^-1 - (D^-1 V) M^-1 (D^-1 V)^T
    # where M = diag(1/s^2) + V^T D^-1 V
    DV = d_inv[:, None] * V  # (n, k)
    M = np.diag(1.0 / np.maximum(s2, 1e-12)) + V.T @ DV
    M_inv = np.linalg.inv(M)
    # Factor M_inv cleanly via symmetric eigendecomposition / solve: P_ij = -DV_i @ M_inv @ DV_j^T for i != j
    # Diagonal of P: P_jj = d_inv[j] - sum_r (DV[j] @ M_inv)_r * DV[j, r]
    DV_Minv = DV @ M_inv  # (n, k)
    P_diag = np.maximum(d_inv - np.sum(DV_Minv * DV, axis=1), 1e-12)
    # B_ij = -P_ij / P_jj = (DV_Minv[i] @ DV[j]^T) / P_diag[j] for i != j
    Q_left = DV_Minv.astype(np.float32)  # (n, k)
    Q_right = (DV / P_diag[:, None]).astype(np.float32)  # (n, k)

    # Sparsify EDLAE + Clickstream into top-80 base similarity S
    print("  Building sparse base similarity S (EDLAE + Clickstream)...")
    base_k = 80
    s_rows: list[np.ndarray] = []
    s_cols: list[np.ndarray] = []
    s_vals: list[np.ndarray] = []

    chunk = 512
    for start in range(0, n, chunk):
        end = min(start + chunk, n)
        block = Q_left[start:end] @ Q_right.T  # (chunk, n)
        # Zero diagonal
        for r_idx in range(end - start):
            block[r_idx, start + r_idx] = 0.0
        np.maximum(block, 0.0, out=block)
        # Normalize EDLAE row max to 1.0 before adding clickstream
        rmax = block.max(axis=1, keepdims=True)
        rmax[rmax == 0] = 1.0
        block /= rmax
        # Merge Clickstream (weight 0.32)
        cs_block = clickstream_mat[start:end].toarray()
        block += 0.32 * cs_block
        for r_idx in range(end - start):
            block[r_idx, start + r_idx] = 0.0
            row = block[r_idx]
            if np.count_nonzero(row > 1e-4) == 0:
                continue
            k_eff = min(base_k, n - 1)
            top_idx = np.argpartition(row, -k_eff)[-k_eff:]
            top_v = row[top_idx]
            mask = top_v > 1e-4
            if np.any(mask):
                s_rows.append(np.full(int(np.sum(mask)), start + r_idx, dtype=np.int32))
                s_cols.append(top_idx[mask].astype(np.int32))
                s_vals.append(top_v[mask].astype(np.float32))

    S = sparse.csr_matrix(
        (np.concatenate(s_vals), (np.concatenate(s_rows), np.concatenate(s_cols))),
        shape=(n, n),
        dtype=np.float32,
    )

    # 3. BSPM / Turbo-CF blur-sharpen polynomial: 1.0*S + 0.58*P^2 - 0.16*P^3
    # Asymmetric normalization: P = D_out^(-0.25) S D_in^(-0.45), then row-scale
    print("  Applying BSPM / Turbo-CF blur-sharpen polynomial...")
    d_out = np.asarray(S.sum(axis=1)).ravel().astype(np.float32)
    d_in = np.asarray(S.sum(axis=0)).ravel().astype(np.float32)
    d_out_inv = np.where(d_out > 0, np.power(d_out, -0.25), 0.0)
    d_in_inv = np.where(d_in > 0, np.power(d_in, -0.45), 0.0)
    P = sparse.diags(d_out_inv).dot(S).dot(sparse.diags(d_in_inv)).tocsr()
    # Normalize P spectral/row scale so P^2 and P^3 remain well-conditioned
    p_row_sum = np.asarray(P.sum(axis=1)).ravel()
    p_row_sum[p_row_sum == 0] = 1.0
    P = sparse.diags(1.0 / p_row_sum).dot(P).tocsr()

    P2 = P.dot(P).tocsr()
    # Prune tiny entries in P2 before computing P3 to keep memory/time tight
    P2.data[P2.data < 1e-4] = 0.0
    P2.eliminate_zeros()
    P3 = P2.dot(P).tocsr()
    P3.data[P3.data < 1e-4] = 0.0
    P3.eliminate_zeros()

    S_bspm = (1.0 * S + 0.58 * P2 - 0.16 * P3).tocsr()
    S_bspm.setdiag(0.0)
    S_bspm.data = np.maximum(S_bspm.data, 0.0)
    S_bspm.eliminate_zeros()

    # 4. GF-CF / SVD-AE ideal low-pass spectral filter: +0.20 * V_256 Sigma^(0.5) V_256^T
    print("  Computing GF-CF / SVD-AE ideal low-pass spectral filter (k=256)...")
    du = np.asarray(X.sum(axis=1)).ravel().astype(np.float32)
    di = np.asarray(X.sum(axis=0)).ravel().astype(np.float32)
    du_inv = np.where(du > 0, np.power(du, -0.5), 0.0)
    di_inv = np.where(di > 0, np.power(di, -0.5), 0.0)
    R_tilde = sparse.diags(du_inv).dot(X).dot(sparse.diags(di_inv)).tocsr()
    k_gf = min(256, min(R_tilde.shape) - 1)
    _, s_gf, Vt_gf = randomized_svd(R_tilde, n_components=k_gf, n_iter=5, random_state=42)
    # V_256 * Sigma^(0.25) so dot product gives V_256 Sigma^(0.5) V_256^T
    U_gf = (Vt_gf.T * np.power(np.maximum(s_gf, 0.0), 0.25)[None, :]).astype(np.float32)

    # 5. Combine S_bspm + 0.20 * GF-CF and extract top_k neighbors per book
    print(f"  Combining BSPM + GF-CF and extracting top-{top_k} neighbors...")
    neighbors: list[list[tuple[int, float]]] = [[] for _ in range(n)]
    for start in range(0, n, chunk):
        end = min(start + chunk, n)
        bspm_dense = S_bspm[start:end].toarray()
        # Row-normalize BSPM before adding GF-CF
        bmax = bspm_dense.max(axis=1, keepdims=True)
        bmax[bmax == 0] = 1.0
        bspm_dense /= bmax

        gf_block = U_gf[start:end] @ U_gf.T
        np.maximum(gf_block, 0.0, out=gf_block)
        for r_idx in range(end - start):
            gf_block[r_idx, start + r_idx] = 0.0
        gmax = gf_block.max(axis=1, keepdims=True)
        gmax[gmax == 0] = 1.0
        gf_block /= gmax

        combined = bspm_dense + 0.20 * gf_block
        for r_idx in range(end - start):
            i = start + r_idx
            combined[r_idx, i] = 0.0
            row = combined[r_idx]
            top_idx = np.argpartition(row, -top_k)[-top_k:]
            top_idx = top_idx[np.argsort(-row[top_idx])]
            max_v = float(row[top_idx[0]]) if len(top_idx) > 0 else 0.0
            if max_v <= 1e-5:
                continue
            out: list[tuple[int, float]] = []
            for j in top_idx:
                v = float(row[j])
                if v <= 1e-5:
                    break
                out.append((int(j), min(1.0, v / max_v)))
            neighbors[i] = out

    # Repair any isolated (0-neighbor) nodes using tag/author/era similarity (Bug #4 fix)
    isolated = [i for i, nb in enumerate(neighbors) if not nb]
    if isolated:
        print(f"  Linking {len(isolated):,} isolated nodes via tag/author/era similarity...")
        tag_to_books: dict[str, list[int]] = defaultdict(list)
        author_to_books: dict[str, list[int]] = defaultdict(list)
        for i, w in enumerate(works):
            if neighbors[i]:
                for t in w.tags:
                    tag_to_books[t].append(i)
                ak = normalize_key(w.author)
                if ak:
                    author_to_books[ak].append(i)
        popular_fallback = sorted(
            [i for i in range(n) if neighbors[i]],
            key=lambda i: (works[i].readinglog_count + works[i].ratings_count * 3),
            reverse=True,
        )[:20]
        for i in isolated:
            w = works[i]
            cand_scores: Counter[int] = Counter()
            ak = normalize_key(w.author)
            for j in author_to_books.get(ak, ()):
                if j != i:
                    cand_scores[j] += 3.0
            for t in w.tags:
                for j in tag_to_books.get(t, ())[:200]:
                    if j != i and works[j].is_non_fiction == w.is_non_fiction:
                        cand_scores[j] += 1.0
            if not cand_scores:
                for j in popular_fallback[:10]:
                    if j != i:
                        cand_scores[j] += 0.5
            top_cands = cand_scores.most_common(12)
            mval = top_cands[0][1] if top_cands else 1.0
            neighbors[i] = [(j, round(0.45 * (sc / mval), 4)) for j, sc in top_cands]

    total_edges = sum(len(nb) for nb in neighbors)
    print(f"  Final graph: {n:,} books, {total_edges:,} edges (avg degree {total_edges / max(n, 1):.1f})")
    return neighbors, total_edges


def write_fcfg_v2(
    output_path: Path,
    works: list[WorkRecord],
    neighbors: list[list[tuple[int, float]]],
) -> None:
    n = len(works)
    assert 0 < n <= 65535, f"Book count out of uint16 bounds: {n}"

    tag_vocab = sorted({t for w in works for t in w.tags})
    country_vocab = sorted({w.country for w in works if w.country})
    series_vocab = sorted({w.series for w in works if w.series})
    author_vocab = sorted({w.author for w in works})

    assert len(tag_vocab) <= 255, f"Tag vocab exceeds uint8: {len(tag_vocab)}"
    assert len(country_vocab) <= 254, f"Country vocab exceeds 254: {len(country_vocab)}"
    assert len(series_vocab) <= 65534, f"Series vocab exceeds 65534: {len(series_vocab)}"
    assert len(author_vocab) <= 65535, f"Author vocab exceeds uint16: {len(author_vocab)}"

    tag_id = {t: i for i, t in enumerate(tag_vocab)}
    country_id = {c: i for i, c in enumerate(country_vocab)}
    series_id = {s: i for i, s in enumerate(series_vocab)}
    author_id = {a: i for i, a in enumerate(author_vocab)}

    total_edges = sum(len(nb) for nb in neighbors)
    zero_deg = sum(1 for nb in neighbors if not nb)
    assert zero_deg == 0, f"Found {zero_deg} isolated nodes!"

    buf = bytearray()

    def pack_str_u16(s: str) -> None:
        b = s.encode("utf-8")
        assert len(b) <= 65535
        buf.extend(struct.pack(">H", len(b)))
        buf.extend(b)

    def pack_str_u8(s: str) -> None:
        b = s.encode("utf-8")[:255]
        buf.extend(struct.pack(">B", len(b)))
        buf.extend(b)

    # Header (version 3 adds trailing CC0 multilingual title-alias CSR table)
    buf.extend(b"FCFG")
    buf.extend(
        struct.pack(
            ">BHB BHI".replace(" ", ""),
            3,
            n,
            len(tag_vocab),
            len(country_vocab),
            len(series_vocab),
            total_edges,
        )
    )

    # Vocabs
    for s in tag_vocab:
        pack_str_u16(s)
    for s in country_vocab:
        pack_str_u16(s)
    for s in series_vocab:
        pack_str_u16(s)

    # Interned author vocab
    buf.extend(struct.pack(">H", len(author_vocab)))
    for s in author_vocab:
        pack_str_u16(s)

    # Books
    for w in works:
        pack_str_u16(w.title)
        buf.extend(struct.pack(">H", author_id[w.author]))
        pack_str_u8(w.isbn)
        pack_str_u8(w.work_key)

        year_clamped = max(-32768, min(32767, int(w.first_publish_year)))
        avg_x100 = max(0, min(500, int(round(w.avg_rating * 100.0)))) if w.avg_rating > 0.0 else 0
        rc = max(0, min(0x7FFFFFFF, int(w.ratings_count)))
        cid = country_id[w.country] if w.country else 255
        sid = series_id[w.series] if w.series else 65535
        spos = max(0, min(255, int(round(w.series_pos * 10.0)))) if w.series and w.series_pos > 0 else 0

        flags = 0
        if w.is_non_fiction:
            flags |= FLAG_NON_FICTION
        if w.is_childrens_or_mg:
            flags |= FLAG_CHILDRENS_OR_MG
        if w.is_award_winner:
            flags |= FLAG_AWARD_WINNER
        if w.has_adaptation:
            flags |= FLAG_HAS_ADAPTATION
        if w.is_box_set_or_noise:
            flags |= FLAG_BOX_SET_OR_NOISE
        if w.is_prestige_author:
            flags |= FLAG_PRESTIGE_AUTHOR

        buf.extend(struct.pack(">hHiBHB B".replace(" ", ""), year_clamped, avg_x100, rc, cid, sid, spos, flags))

        w_tags = [tag_id[t] for t in w.tags[:8]]
        buf.extend(struct.pack(">B", len(w_tags)))
        for tid in w_tags:
            buf.extend(struct.pack(">B", tid))

    # CSR Edges
    for i in range(n):
        nb = neighbors[i][:255]
        buf.extend(struct.pack(">B", len(nb)))
        for j, weight in nb:
            assert 0 <= j < n
            w_u16 = max(1, min(65535, int(round(weight * 65535.0))))
            buf.extend(struct.pack(">HH", j, w_u16))

    # Version 3: CSR compact multilingual title aliases (zero-allocation offline cross-language matching)
    total_aliases = sum(len(w.aliases[:255]) for w in works)
    buf.extend(struct.pack(">I", total_aliases))
    for w in works:
        als = w.aliases[:255]
        buf.extend(struct.pack(">B", len(als)))
        for a in als:
            pack_str_u8(a)

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with open(output_path, "wb") as raw_f:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw_f, mtime=0, compresslevel=9) as gz:
            gz.write(buf)

    gz_bytes = output_path.read_bytes()
    sha = hashlib.sha256(gz_bytes).hexdigest()[:16]
    print(
        f"[stage 7] Wrote {output_path}: {len(gz_bytes):,} B gz / {len(buf):,} B raw "
        f"({n:,} books, {len(author_vocab):,} authors, {len(tag_vocab)} tags, "
        f"{len(country_vocab)} countries, {len(series_vocab):,} series, {total_edges:,} edges, "
        f"{total_aliases:,} multilingual aliases, sha256={sha}...)"
    )


def main() -> None:
    parser = argparse.ArgumentParser(description="Build Stet's 100% CC0 taste graph (.fcfg v2)")
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("app/src/main/assets/stet_taste_graph.fcfg"),
        help="Output .fcfg file path",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=Path("tools/.cache"),
        help="Cache directory for downloaded CC0 dumps and API responses",
    )
    parser.add_argument(
        "--target-works",
        type=int,
        default=11200,
        help="Target number of works in final graph",
    )
    args = parser.parse_args()

    session = requests.Session()
    session.headers.update({"User-Agent": USER_AGENT})

    selected_wks, raw_lists, creator_list_counts, rating_sum, rating_cnt, rlog_cnt = parse_ol_dumps(
        args.cache_dir, session, args.target_works
    )
    ol_meta = fetch_ol_metadata(selected_wks, args.cache_dir, session)

    # Deduplicate by normalized (title, author_surname) keeping highest-signal OL work
    works_by_wk: dict[str, WorkRecord] = {}
    seen_ta: set[str] = set()
    for wk in selected_wks:
        m = ol_meta.get(wk)
        if not m or not m.get("title") or not m.get("author"):
            continue
        title = m["title"].strip()
        author = m["author"].strip()
        if len(title) < 2 or len(author) < 2:
            continue
        ta_key = f"{normalize_title_short(title)}|{author_surname(author)}"
        if ta_key in seen_ta:
            continue
        seen_ta.add(ta_key)

        dump_cnt = rating_cnt.get(wk, 0)
        api_cnt = int(m.get("ratings_count", 0))
        if dump_cnt > 0:
            avg_r = rating_sum[wk] / dump_cnt
            rc = max(dump_cnt, api_cnt)
        elif api_cnt > 0 and float(m.get("ratings_average", 0.0)) > 0.0:
            avg_r = float(m["ratings_average"])
            rc = api_cnt
        else:
            avg_r = 0.0
            rc = max(dump_cnt, api_cnt)

        rl = max(rlog_cnt.get(wk, 0), int(m.get("readinglog_count", 0)))
        subjects = m.get("subjects") or []
        tags = extract_tags(subjects, title)
        works_by_wk[wk] = WorkRecord(
            work_key=wk,
            title=title,
            ol_title=title,
            author=author,
            isbn=m.get("isbn", ""),
            first_publish_year=int(m.get("first_publish_year", 0)),
            avg_rating=avg_r,
            ratings_count=rc,
            readinglog_count=rl,
            subjects=subjects,
            tags=tags,
        )
        if len(works_by_wk) >= args.target_works:
            break

    print(f"  Deduplicated clean works: {len(works_by_wk):,}")

    # Stage 3: Wikidata enrichment + English title rescue + PrestigeAuthorWork propagation
    wd_data, prestige_authors = query_wikidata_enrichment(works_by_wk, args.cache_dir, session)
    by_ol = wd_data.get("by_ol", {})
    by_ta = wd_data.get("by_title_author", {})

    works_list = list(works_by_wk.values())
    # Deterministic ordering by work_key so binary output is reproducible
    works_list.sort(key=lambda w: w.work_key)

    wd_matched = 0
    rescued_titles = 0
    for w in works_list:
        info = by_ol.get(w.work_key)
        if not info:
            ta_k = f"{normalize_title_short(w.title)}|{author_surname(w.author)}"
            info = by_ta.get(ta_k)
        if info:
            wd_matched += 1
            wd_en = str(info.get("en_label", "")).strip()
            if wd_en and not re.match(r"^Q\d+$", wd_en):
                ol_latin = sum(1 for c in w.title if ord(c) < 0x0250) / max(len(w.title), 1)
                clean_wd = len(wd_en) <= 90 and " / " not in wd_en and not re.search(r"\((?:novel|book|film|play)\)$", wd_en, re.I)
                if ol_latin < 0.7 or (clean_wd and normalize_key(wd_en) != normalize_key(w.title)):
                    w.title = wd_en
                    rescued_titles += 1
            w.series = str(info.get("series", "")).strip()
            w.series_pos = float(info.get("series_pos", 0.0) or 0.0)
            w.country = str(info.get("country", "")).strip()
            w.is_award_winner = bool(info.get("award", False))
            w.has_adaptation = bool(info.get("adapt", False))
            w.wd_genres = [str(g).strip().lower() for g in (info.get("genres") or []) if str(g).strip()]
            w.enwiki_title = str(info.get("enwiki", "")).strip()
            w.itwiki_title = str(info.get("itwiki", "")).strip()

            # Build normalized compact multilingual aliases from OL original title + Wikidata labels
            primary_key = normalize_title_key_compact(w.title)
            alias_set: list[str] = []
            seen_a = {primary_key} if primary_key else set()
            candidates = [w.ol_title] + list(info.get("multilingual_labels") or [])
            for raw_lbl in candidates:
                if not raw_lbl or len(raw_lbl) > 90 or re.match(r"^Q\d+$", raw_lbl):
                    continue
                k = normalize_title_key_compact(raw_lbl)
                if len(k) >= 3 and k not in seen_a:
                    seen_a.add(k)
                    alias_set.append(k)
                    if len(alias_set) >= 12:
                        break
            w.aliases = alias_set
        if normalize_key(w.author) in prestige_authors:
            w.is_prestige_author = True
            w.is_award_winner = True

    total_aliases = sum(len(w.aliases) for w in works_list)
    print(
        f"  Wikidata matched: {wd_matched:,}/{len(works_list):,} "
        f"({100.0 * wd_matched / max(len(works_list), 1):.1f}%), "
        f"rescued English titles: {rescued_titles:,}, multilingual aliases: {total_aliases:,}"
    )

    # Stage 4: Calibrated MacroGenre imputer + clean metadata flags
    print("[stage 4] Running calibrated MacroGenre imputer & metadata flags...")
    impute_macro_genre(works_list)
    for w in works_list:
        w.is_childrens_or_mg = classify_childrens(w.title, w.subjects, w.tags, w.avg_rating, w.ratings_count)
        w.is_box_set_or_noise = classify_box_set_or_noise(w.title, w.subjects, w.is_non_fiction)

    nf_cnt = sum(1 for w in works_list if w.is_non_fiction)
    ch_cnt = sum(1 for w in works_list if w.is_childrens_or_mg)
    box_cnt = sum(1 for w in works_list if w.is_box_set_or_noise)
    ser_cnt = sum(1 for w in works_list if w.series)
    print(f"  Flags: nf={nf_cnt:,} ({100.0 * nf_cnt / max(len(works_list), 1):.1f}%), children/mg={ch_cnt:,}, box/noise={box_cnt:,}, series={ser_cnt:,}")

    # Sanity audit on canonical public-domain / Blueprint works
    for check_title in (
        "dracula",
        "coraline",
        "dune",
        "the diary of a young girl",
        "the selfish gene",
        "the princess bride",
    ):
        matches = [w for w in works_list if normalize_title_short(w.title) == check_title]
        for mw in matches[:2]:
            print(
                f"  [audit] {mw.title} ({mw.author}): nf={mw.is_non_fiction}, ch={mw.is_childrens_or_mg}, "
                f"box={mw.is_box_set_or_noise}, series={mw.series!r}#{mw.series_pos}, country={mw.country!r}, "
                f"award={mw.is_award_winner}, adapt={mw.has_adaptation}, wd_genres={mw.wd_genres[:4]}, tags={mw.tags}"
            )

    # Stage 5: 4-month En/It Wikipedia Clickstream
    cs_mat = build_clickstream_matrix(works_list, args.cache_dir, session)

    # Stage 6: P2b Factorization (EDLAE + Clickstream + BSPM + GF-CF)
    neighbors, _ = compute_p2b_graph(works_list, raw_lists, creator_list_counts, cs_mat, top_k=45)

    # Stage 7: Write deterministic .fcfg v2
    write_fcfg_v2(args.output, works_list, neighbors)


if __name__ == "__main__":
    main()
