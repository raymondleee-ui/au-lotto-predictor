"""Entrypoint for automated nightly cloud sweeps and Android asset generation."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent
if str(BASE_DIR) not in sys.path:
    sys.path.insert(0, str(BASE_DIR))

from au_lotto.cloud_sweep import run_all_games_cloud_sweep
from au_lotto.config import OUTPUT_DIR


def main() -> None:
    parser = argparse.ArgumentParser(description="Run 5-game 100% exhaustive AU Lotto cloud sweep.")
    parser.add_argument("--refresh", action="store_true", help="Refresh live draw archives before computing.")
    parser.add_argument(
        "--skip-android-assets",
        action="store_true",
        help="Skip copying cloud_predictions.json and seed_history.json into android_app assets.",
    )
    args = parser.parse_args()

    assets_dir = None if args.skip_android_assets else (BASE_DIR / "android_app" / "app" / "src" / "main" / "assets")
    payload = run_all_games_cloud_sweep(
        refresh=args.refresh,
        output_path=OUTPUT_DIR / "cloud_predictions.json",
        android_assets_dir=assets_dir,
    )
    print(
        f"Cloud sweep complete across {len(payload['games'])} games in "
        f"{payload['total_runtime_seconds']}s -> {OUTPUT_DIR / 'cloud_predictions.json'}"
    )


if __name__ == "__main__":
    main()
