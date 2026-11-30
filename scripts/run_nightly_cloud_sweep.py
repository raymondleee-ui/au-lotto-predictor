"""Entrypoint for automated nightly cloud sweeps and Android asset generation."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent
if str(BASE_DIR) not in sys.path:
    sys.path.insert(0, str(BASE_DIR))

from au_lotto.cloud_sweep import has_unswept_live_draws, run_all_games_cloud_sweep
from au_lotto.config import OUTPUT_DIR


def main() -> None:
    parser = argparse.ArgumentParser(description="Run 5-game 100% exhaustive AU Lotto cloud sweep.")
    parser.add_argument("--refresh", action="store_true", help="Refresh live draw archives before computing.")
    parser.add_argument(
        "--check-only",
        action="store_true",
        help="Check whether any game has a new live draw compared to outputs/cloud_predictions.json and exit.",
    )
    parser.add_argument(
        "--incremental",
        action="store_true",
        help="Only retrain and re-sweep games whose target draw has advanced.",
    )
    parser.add_argument(
        "--skip-android-assets",
        action="store_true",
        help="Skip copying cloud_predictions.json and seed_history.json into android_app assets.",
    )
    args = parser.parse_args()

    out_path = OUTPUT_DIR / "cloud_predictions.json"
    if args.check_only:
        changed = has_unswept_live_draws(output_path=out_path)
        print(f"NEW_DRAWS_FOUND={1 if changed else 0}")
        return

    assets_dir = None if args.skip_android_assets else (BASE_DIR / "android_app" / "app" / "src" / "main" / "assets")
    payload = run_all_games_cloud_sweep(
        refresh=args.refresh,
        output_path=out_path,
        android_assets_dir=assets_dir,
        incremental=args.incremental,
    )
    print(
        f"Cloud sweep complete across {len(payload['games'])} games in "
        f"{payload['total_runtime_seconds']}s -> {OUTPUT_DIR / 'cloud_predictions.json'}"
    )


if __name__ == "__main__":
    main()
