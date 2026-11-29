"""Command-line orchestration for fetching, auditing, researching, modeling, and predicting."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any

import numpy as np

from .backtest import evaluate_models
from .config import GAMES, OUTPUT_DIR, POWERBALL_SPEC, OZ_LOTTO_SPEC
from .data import load_or_fetch_game_data
from .features import build_causal_dataset
from .models import run_model_suite
from .plots import generate_all_figures
from .predictor import generate_upcoming_predictions
from .stats_research import run_statistical_research


def run_full_pipeline(refresh: bool = False, mc_candidates: int | None = None) -> dict[str, Any]:
    """Execute end-to-end research, modeling, evaluation, plots, and JSON artifact export."""
    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)

    # 1. Fetch & Audit
    pb_full, pb_mod, pb_audit = load_or_fetch_game_data(POWERBALL_SPEC, refresh=refresh)
    oz_full, oz_mod, oz_audit = load_or_fetch_game_data(OZ_LOTTO_SPEC, refresh=refresh)

    # 2. Statistical & Combinatorial Research
    pb_stats = run_statistical_research(pb_mod, pb_full, POWERBALL_SPEC)
    oz_stats = run_statistical_research(oz_mod, oz_full, OZ_LOTTO_SPEC)

    # 3. Causal Datasets
    pb_main_ds = build_causal_dataset(
        pb_mod,
        POWERBALL_SPEC,
        target_mode="main",
        next_draw_date=pb_audit["upcoming_target"]["draw_date"],
    )

    # Check if PB bonus barrel (1..20) passes regime homogeneity (draws 877..1143 vs 1144+)
    legacy_pb = pb_full[
        (pb_full["draw_number"] >= POWERBALL_SPEC.pb_barrel_min_draw)
        & (pb_full["draw_number"] < POWERBALL_SPEC.current_regime_min_draw)
    ]
    pb_hom_p = pb_stats["uniformity"]["pb_regime_homogeneity"]["p_value"]
    if pb_hom_p >= 0.05 and len(legacy_pb) > 0:
        extra_pb_counts = np.bincount(legacy_pb["powerball"].astype(int).to_numpy(), minlength=21)[1:].astype(float)
        extra_pb_draws = int(len(legacy_pb))
    else:
        extra_pb_counts = None
        extra_pb_draws = 0

    pb_bonus_ds = build_causal_dataset(
        pb_mod,
        POWERBALL_SPEC,
        target_mode="powerball",
        next_draw_date=pb_audit["upcoming_target"]["draw_date"],
        extra_prior_counts=extra_pb_counts,
        extra_prior_draws=extra_pb_draws,
    )
    oz_main_ds = build_causal_dataset(
        oz_mod,
        OZ_LOTTO_SPEC,
        target_mode="main",
        next_draw_date=oz_audit["upcoming_target"]["draw_date"],
    )

    # 4. Model Training & Chronological Evaluation
    pb_main_art = run_model_suite(pb_main_ds)
    pb_bonus_art = run_model_suite(pb_bonus_ds)
    oz_main_art = run_model_suite(oz_main_ds)

    pb_main_eval = evaluate_models(pb_main_ds, pb_main_art)
    pb_bonus_eval = evaluate_models(pb_bonus_ds, pb_bonus_art)
    oz_main_eval = evaluate_models(oz_main_ds, oz_main_art)

    # 5. Upcoming Draw Predictions & Ticket Portfolios
    pb_q15, pb_q85 = pb_stats["structure"]["sum_distribution"]["theoretical_q15_q85"]
    oz_q15, oz_q85 = oz_stats["structure"]["sum_distribution"]["theoretical_q15_q85"]

    pb_pred = generate_upcoming_predictions(
        spec=POWERBALL_SPEC,
        latest_draw=pb_audit["latest_draw"],
        upcoming_target=pb_audit["upcoming_target"],
        main_probs=pb_main_art.upcoming_probs["CalibratedStackingEnsemble"][0],
        pb_probs=pb_bonus_art.upcoming_probs["CalibratedStackingEnsemble"][0],
        sum_q15_q85=(pb_q15, pb_q85),
        n_candidates=mc_candidates,
    )
    oz_pred = generate_upcoming_predictions(
        spec=OZ_LOTTO_SPEC,
        latest_draw=oz_audit["latest_draw"],
        upcoming_target=oz_audit["upcoming_target"],
        main_probs=oz_main_art.upcoming_probs["CalibratedStackingEnsemble"][0],
        pb_probs=None,
        sum_q15_q85=(oz_q15, oz_q85),
        n_candidates=mc_candidates,
    )

    # 6. Figures
    fig_paths = generate_all_figures(pb_stats, oz_stats, pb_main_eval, oz_main_eval, pb_pred, oz_pred)

    # 7. Persist compact JSON summaries (trim huge arrays from summary if needed)
    def _compact_stats(st: dict[str, Any]) -> dict[str, Any]:
        out = json.loads(json.dumps(st))
        out["pairs"].pop("z_matrix", None)
        out["pairs"].pop("null_max_abs_z", None)
        out["structure"]["sum_distribution"].pop("dp_sums", None)
        out["structure"]["sum_distribution"].pop("dp_pmf", None)
        out["structure"]["sum_distribution"].pop("empirical_sums", None)
        out["structure"]["clustering"].pop("pca_x", None)
        out["structure"]["clustering"].pop("pca_y", None)
        out["structure"]["clustering"].pop("cluster_labels", None)
        out["structure"]["clustering"].pop("odd_counts", None)
        return out

    research_summary = {
        "audits": {"powerball": pb_audit, "oz_lotto": oz_audit},
        "statistics": {
            "powerball": _compact_stats(pb_stats),
            "oz_lotto": _compact_stats(oz_stats),
        },
        "model_benchmarks": {
            "powerball_main": pb_main_eval,
            "powerball_bonus": pb_bonus_eval,
            "oz_lotto_main": oz_main_eval,
        },
        "figures": [str(p) for p in fig_paths],
    }

    predictions_payload = {
        "powerball": pb_pred,
        "oz_lotto": oz_pred,
    }

    (OUTPUT_DIR / "research_summary.json").write_text(json.dumps(research_summary, indent=2), encoding="utf-8")
    (OUTPUT_DIR / "predictions_upcoming.json").write_text(json.dumps(predictions_payload, indent=2), encoding="utf-8")

    return {"research": research_summary, "predictions": predictions_payload}


def main() -> None:
    """CLI entrypoint supporting fetch, audit, predict, and run-all subcommands."""
    parser = argparse.ArgumentParser(description="Australian Powerball & Oz Lotto Research and Prediction CLI")
    parser.add_argument("command", choices=["fetch", "audit", "predict", "run-all"], help="Action to run")
    parser.add_argument("--refresh", action="store_true", help="Force refresh HTML cache from live archive")
    parser.add_argument("--mc-candidates", type=int, default=None, help="Override Monte Carlo candidate count")
    args = parser.parse_args()

    if args.command == "fetch":
        for spec in GAMES.values():
            _, _, audit = load_or_fetch_game_data(spec, refresh=args.refresh)
            print(f"[{spec.key}] rows={audit['total_rows_fetched']} modern={audit['modern_rows']} latest={audit['latest_draw']['draw_number']} ({audit['latest_draw']['draw_date']})")
    elif args.command == "audit":
        for spec in GAMES.values():
            _, _, audit = load_or_fetch_game_data(spec, refresh=args.refresh)
            print(json.dumps(audit, indent=2))
    elif args.command in ("predict", "run-all"):
        res = run_full_pipeline(refresh=args.refresh, mc_candidates=args.mc_candidates)
        for gkey in ("oz_lotto", "powerball"):
            p = res["predictions"][gkey]
            tgt = p["upcoming_target"]
            print(f"\n=== {p['game_name']} | Next Target: Draw {tgt['draw_number']} ({tgt['draw_date']}) ===")
            for pname, tickets in p["portfolios"].items():
                print(f"  Portfolio: {pname}")
                for idx, t in enumerate(tickets, start=1):
                    pb_str = f" + PB {t['powerball']}" if t["powerball"] is not None else ""
                    print(f"    Game {idx}: {t['main_numbers']}{pb_str} | sum={t['sum']} ev_idx={t['unshared_ev_index']}")
