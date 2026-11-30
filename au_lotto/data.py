"""Live historical data acquisition, HTML caching, CSV persistence, and data auditing."""

from __future__ import annotations

import datetime as dt
import html as html_lib
import re
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any
from zoneinfo import ZoneInfo

import numpy as np
import pandas as pd

from .config import CACHE_DIR, PROCESSED_DIR, RAW_DIR, GameSpec


LOTTOLYZER_URL_TMPL = "https://en.lottolyzer.com/history/australia/{slug}/page/{page}/per-page/50/summary-view"
POWERBALL_NET_URL_TMPL = "https://www.powerball.net/australia/archive/{year}"
DEFAULT_HEADERS = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"}


def _parse_int_list(raw: str) -> tuple[int, ...]:
    """Extract sorted integers from a comma-separated cell string."""
    nums = [int(tok) for tok in re.findall(r"\d+", raw)]
    return tuple(sorted(nums))


def _classify_regime(game_key: str, draw_number: int) -> str:
    """Assign historical rule regime label by draw number."""
    if game_key == "powerball":
        if draw_number >= 1144:
            return "7_35_pb20"
        if draw_number >= 877:
            return "6_40_pb20"
        return "legacy_pb"
    if game_key == "oz_lotto":
        if draw_number >= 1474:
            return "7_47_supp3"
        return "7_45_supp2"
    if game_key in ("saturday_lotto", "weekday_windfall"):
        return "6_45_supp2"
    if game_key == "set_for_life":
        return "7_44_supp2"
    raise ValueError(f"Unsupported game_key: {game_key}")


def _fetch_html_with_cache(url: str, cache_path: Path, refresh: bool = False) -> str:
    """Fetch HTML page from disk cache or live URL."""
    if cache_path.exists() and not refresh:
        return cache_path.read_text(encoding="utf-8", errors="ignore")

    req = urllib.request.Request(url, headers=DEFAULT_HEADERS)
    with urllib.request.urlopen(req, timeout=20) as resp:
        text = resp.read().decode("utf-8", errors="ignore")
    cache_path.parent.mkdir(parents=True, exist_ok=True)
    cache_path.write_text(text, encoding="utf-8")
    time.sleep(0.15)
    return text


def _parse_lottolyzer_page(html_text: str, spec: GameSpec) -> list[dict[str, Any]]:
    """Parse draw rows from one Lottolyzer summary-view HTML page."""
    rows = re.findall(r"<tr[^>]*>(.*?)</tr>", html_text, re.S)
    parsed: list[dict[str, Any]] = []
    for row_html in rows:
        raw_cells = re.findall(r"<td[^>]*>(.*?)</td>", row_html, re.S)
        if len(raw_cells) < 4:
            continue
        cells = [html_lib.unescape(re.sub(r"<[^>]+>", "", c)).strip() for c in raw_cells]
        if not cells[0].isdigit():
            continue
        draw_num = int(cells[0])
        draw_date = cells[1].strip()
        if not re.match(r"^\d{4}-\d{2}-\d{2}$", draw_date):
            continue
        main_nums = _parse_int_list(cells[2])
        if not main_nums:
            continue

        if spec.key == "powerball":
            pb_vals = re.findall(r"\d+", cells[3])
            powerball = int(pb_vals[0]) if pb_vals else None
            supp_nums: tuple[int, ...] = ()
        else:
            powerball = None
            supp_nums = _parse_int_list(cells[3])

        parsed.append(
            {
                "draw_number": draw_num,
                "draw_date": draw_date,
                "main_numbers": main_nums,
                "supp_numbers": supp_nums,
                "powerball": powerball,
                "regime": _classify_regime(spec.key, draw_num),
            }
        )
    return parsed


SYDNEY_TZ = ZoneInfo("Australia/Sydney")


def _sydney_today() -> dt.date:
    """Return today's calendar date in Australia/Sydney (AEDT/AEST)."""
    return dt.datetime.now(SYDNEY_TZ).date()


def fetch_powerball_net_fallback(years: list[int] | None = None) -> pd.DataFrame:
    """Secondary Powerball archive parser from powerball.net/australia/archive/{year}."""
    if years is None:
        current_year = _sydney_today().year
        years = list(range(2018, current_year + 1))

    records: list[dict[str, Any]] = []
    for yr in years:
        url = POWERBALL_NET_URL_TMPL.format(year=yr)
        try:
            req = urllib.request.Request(url, headers=DEFAULT_HEADERS)
            text = urllib.request.urlopen(req, timeout=20).read().decode("utf-8", errors="ignore")
        except (urllib.error.URLError, TimeoutError):
            continue

        blocks = re.findall(r"<a[^>]+href=[\"'][^\"']*results/(\d{4}-\d{2}-\d{2})[^\"']*[\"'][^>]*>(.*?)</a>", text, re.S)
        for date_str, inner in blocks:
            nums = [int(x) for x in re.findall(r">(\d{1,2})<", inner)]
            if len(nums) >= 8:
                records.append(
                    {
                        "draw_number": len(records) + 1,
                        "draw_date": date_str,
                        "main_numbers": tuple(sorted(nums[:7])),
                        "supp_numbers": (),
                        "powerball": nums[7],
                        "regime": "7_35_pb20",
                    }
                )
    df = pd.DataFrame(records)
    if df.empty:
        return df
    return df.drop_duplicates(subset=["draw_date"]).sort_values("draw_date").reset_index(drop=True)


def fetch_lottolyzer_history(
    spec: GameSpec,
    cache_dir: Path = CACHE_DIR,
    refresh: bool = False,
    max_pages: int = 25,
) -> pd.DataFrame:
    """Fetch, parse, deduplicate, and chronologically sort full historical draw records."""
    all_rows: list[dict[str, Any]] = []
    for page in range(1, max_pages + 1):
        url = LOTTOLYZER_URL_TMPL.format(slug=spec.slug, page=page)
        cache_path = cache_dir / f"{spec.key}_page_{page}.html"
        page_refresh = refresh and page <= 3
        try:
            html_text = _fetch_html_with_cache(url, cache_path, refresh=page_refresh)
        except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError):
            break

        page_rows = _parse_lottolyzer_page(html_text, spec)
        if not page_rows:
            break
        all_rows.extend(page_rows)

    if not all_rows:
        if spec.key == "powerball":
            fallback_df = fetch_powerball_net_fallback()
            if not fallback_df.empty:
                return fallback_df
        raise RuntimeError(f"Failed to acquire historical draw records for {spec.name}.")

    df = pd.DataFrame(all_rows)
    df = df.drop_duplicates(subset=["draw_number"]).sort_values("draw_number").reset_index(drop=True)
    return df


def _serialize_df_for_csv(df: pd.DataFrame) -> pd.DataFrame:
    """Convert tuple columns to deterministic comma-separated strings for CSV export."""
    out = df.copy()
    out["main_numbers"] = out["main_numbers"].apply(lambda t: ",".join(map(str, t)))
    out["supp_numbers"] = out["supp_numbers"].apply(lambda t: ",".join(map(str, t)) if t else "")
    return out


def deserialize_df_from_csv(path: Path) -> pd.DataFrame:
    """Reload saved CSV dataset and restore tuple representations."""
    df = pd.read_csv(path, dtype={"main_numbers": str, "supp_numbers": str})
    df["main_numbers"] = df["main_numbers"].apply(_parse_int_list)
    if "supp_numbers" in df.columns:
        df["supp_numbers"] = df["supp_numbers"].fillna("").apply(lambda s: _parse_int_list(str(s)) if str(s).strip() else ())
    else:
        df["supp_numbers"] = [() for _ in range(len(df))]
    if "powerball" in df.columns:
        df["powerball"] = df["powerball"].apply(lambda x: int(x) if pd.notna(x) else None)
    return df.sort_values("draw_number").reset_index(drop=True)


def next_scheduled_date(last_date_str: str, target_weekdays: tuple[int, ...]) -> str:
    """Compute the strictly next calendar date matching any weekday in target_weekdays (0=Mon..6=Sun)."""
    d = dt.date.fromisoformat(last_date_str)
    allowed = set(target_weekdays)
    for delta in range(1, 8):
        cand = d + dt.timedelta(days=delta)
        if cand.weekday() in allowed:
            return cand.isoformat()
    return (d + dt.timedelta(days=7)).isoformat()


def next_weekday_date(last_date_str: str, target_weekday: int) -> str:
    """Compute the strictly next calendar date matching target_weekday (0=Mon..6=Sun)."""
    return next_scheduled_date(last_date_str, (target_weekday,))


def audit_dataset(df: pd.DataFrame, spec: GameSpec) -> dict[str, Any]:
    """Verify schema, NULL counts, structural invariants, and latest/upcoming draw metadata."""
    null_counts = {col: int(df[col].isna().sum()) for col in df.columns}
    modern_df = df[df["draw_number"] >= spec.current_regime_min_draw].copy().reset_index(drop=True)

    malformed_rows: list[int] = []
    for _, row in modern_df.iterrows():
        main = row["main_numbers"]
        if len(main) != spec.main_count or len(set(main)) != spec.main_count:
            malformed_rows.append(int(row["draw_number"]))
            continue
        if min(main) < 1 or max(main) > spec.main_max:
            malformed_rows.append(int(row["draw_number"]))
            continue
        if spec.pb_max is not None:
            pb = row["powerball"]
            if pb is None or not (1 <= int(pb) <= spec.pb_max):
                malformed_rows.append(int(row["draw_number"]))
        if spec.supp_count > 0:
            supp = row["supp_numbers"]
            if len(supp) != spec.supp_count or len(set(supp)) != spec.supp_count:
                malformed_rows.append(int(row["draw_number"]))
            elif min(supp) < 1 or max(supp) > spec.main_max or not set(main).isdisjoint(set(supp)):
                malformed_rows.append(int(row["draw_number"]))

    draw_diffs = np.diff(modern_df["draw_number"].to_numpy()) if len(modern_df) > 1 else np.array([])
    gap_draws = int(np.sum(draw_diffs != spec.draw_number_step))

    latest_row = modern_df.iloc[-1]
    latest_draw = int(latest_row["draw_number"])
    latest_date = str(latest_row["draw_date"])
    weekdays = spec.draw_weekdays or (spec.next_weekday,)

    return {
        "game_key": spec.key,
        "game_name": spec.name,
        "total_rows_fetched": int(len(df)),
        "full_draw_range": [int(df["draw_number"].min()), int(df["draw_number"].max())],
        "full_date_range": [str(df["draw_date"].min()), str(df["draw_date"].max())],
        "modern_regime": spec.current_regime,
        "modern_rows": int(len(modern_df)),
        "modern_draw_range": [int(modern_df["draw_number"].min()), latest_draw],
        "modern_date_range": [str(modern_df["draw_date"].min()), latest_date],
        "null_counts_full": null_counts,
        "malformed_modern_draws": malformed_rows,
        "missing_draw_numbers_in_modern": gap_draws,
        "latest_draw": {
            "draw_number": latest_draw,
            "draw_date": latest_date,
            "main_numbers": list(latest_row["main_numbers"]),
            "supp_numbers": list(latest_row["supp_numbers"]),
            "powerball": int(latest_row["powerball"]) if pd.notna(latest_row["powerball"]) else None,
        },
        "upcoming_target": {
            "draw_number": latest_draw + spec.draw_number_step,
            "draw_date": next_scheduled_date(latest_date, weekdays),
        },
    }


def load_or_fetch_game_data(
    spec: GameSpec,
    refresh: bool = False,
) -> tuple[pd.DataFrame, pd.DataFrame, dict[str, Any]]:
    """Fetch history, persist raw and modern-regime CSVs, and return (full_df, modern_df, audit)."""
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    PROCESSED_DIR.mkdir(parents=True, exist_ok=True)

    raw_csv = RAW_DIR / f"{spec.key}_full_history.csv"
    modern_csv = PROCESSED_DIR / f"{spec.key}_modern_regime.csv"

    if raw_csv.exists() and not refresh:
        full_df = deserialize_df_from_csv(raw_csv)
    else:
        full_df = fetch_lottolyzer_history(spec, cache_dir=CACHE_DIR, refresh=refresh)
        _serialize_df_for_csv(full_df).to_csv(raw_csv, index=False)

    modern_df = full_df[full_df["draw_number"] >= spec.current_regime_min_draw].copy().reset_index(drop=True)
    _serialize_df_for_csv(modern_df).to_csv(modern_csv, index=False)

    audit = audit_dataset(full_df, spec)
    return full_df, modern_df, audit
