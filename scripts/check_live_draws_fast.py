"""Zero-dependency fast checker for newly published AU lotto results before full sweep setup."""

from __future__ import annotations

import json
import os
import re
import urllib.error
import urllib.request
from pathlib import Path

GAME_SLUGS: dict[str, str] = {
    "powerball": "powerball",
    "oz_lotto": "oz-lotto",
    "saturday_lotto": "tattslotto",
    "weekday_windfall": "weekday-windfall",
    "set_for_life": "set-for-life",
}
URL_TMPL = "https://en.lottolyzer.com/history/australia/{slug}/page/1/per-page/50/summary-view"
HEADERS = {"User-Agent": "Mozilla/5.0 (X11; Linux x86_64)"}
BASE_DIR = Path(__file__).resolve().parent.parent
DEFAULT_CLOUD_JSON = BASE_DIR / "outputs" / "cloud_predictions.json"


def parse_latest_draw_number(html_text: str) -> int | None:
    """Extract the most recent draw number from page 1 of a Lottolyzer history table."""
    for row in re.findall(r"<tr[^>]*>(.*?)</tr>", html_text, re.S):
        cells = re.findall(r"<td[^>]*>(.*?)</td>", row, re.S)
        if len(cells) < 3:
            continue
        draw_txt = re.sub(r"<[^>]+>", "", cells[0]).strip()
        date_txt = re.sub(r"<[^>]+>", "", cells[1]).strip()
        if re.fullmatch(r"\d+", draw_txt) and re.fullmatch(r"\d{4}-\d{2}-\d{2}", date_txt):
            return int(draw_txt)
    return None


def detect_unswept_games(cloud_json_path: Path, live_draws: dict[str, int]) -> list[str]:
    """Return game keys whose latest published draw >= the currently swept target_draw."""
    if not cloud_json_path.exists():
        return list(GAME_SLUGS.keys())
    try:
        doc = json.loads(cloud_json_path.read_text(encoding="utf-8"))
        games = doc.get("games", {})
    except (OSError, json.JSONDecodeError):
        return list(GAME_SLUGS.keys())

    changed: list[str] = []
    for gkey in GAME_SLUGS:
        live_num = live_draws.get(gkey)
        swept_target = int(games.get(gkey, {}).get("target_draw", 0))
        if live_num is not None and live_num >= swept_target:
            changed.append(gkey)
    return changed


def fetch_live_latest_draws() -> dict[str, int]:
    """Fetch page 1 for each AU lottery and return {game_key: latest_draw_number}."""
    out: dict[str, int] = {}
    for gkey, slug in GAME_SLUGS.items():
        url = URL_TMPL.format(slug=slug)
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            html_text = urllib.request.urlopen(req, timeout=15).read().decode("utf-8", errors="ignore")
            num = parse_latest_draw_number(html_text)
            if num is not None:
                out[gkey] = num
        except (urllib.error.URLError, TimeoutError, OSError):
            continue
    return out


def main() -> None:
    live_draws = fetch_live_latest_draws()
    changed = detect_unswept_games(DEFAULT_CLOUD_JSON, live_draws)
    needs = "true" if changed else "false"
    print(f"Live draws: {live_draws} | Needs sweep ({needs}): {changed}")
    gh_out = os.environ.get("GITHUB_OUTPUT")
    if gh_out:
        with open(gh_out, "a", encoding="utf-8") as fh:
            fh.write(f"needs_sweep={needs}\n")


if __name__ == "__main__":
    main()
