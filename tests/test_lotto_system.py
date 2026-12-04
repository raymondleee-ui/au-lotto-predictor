"""Automated verification tests for regimes, combinatorics, causal non-leakage, and outputs."""

from __future__ import annotations

import json
import math
from pathlib import Path

import numpy as np
import pandas as pd

from au_lotto.config import (
    ALL_GAMES,
    OUTPUT_DIR,
    OZ_LOTTO_SPEC,
    POWERBALL_SPEC,
    SATURDAY_LOTTO_SPEC,
    SET_FOR_LIFE_SPEC,
    WEEKDAY_WINDFALL_SPEC,
)
from au_lotto.data import load_or_fetch_game_data, next_scheduled_date
from au_lotto.features import build_causal_dataset
from au_lotto.models import renormalize_draw_probs
from au_lotto.stats_research import exact_sum_pmf


def test_regime_filtering_invariants() -> None:
    """Verify exact modern regime bounds and ball invariants across all 5 AU lotteries."""
    expected_min_counts = {
        "powerball": 450,
        "oz_lotto": 237,
        "saturday_lotto": 400,
        "weekday_windfall": 390,
        "set_for_life": 500,
    }
    for gkey, spec in ALL_GAMES.items():
        _, mod_df, audit = load_or_fetch_game_data(spec, refresh=False)
        assert len(mod_df) >= expected_min_counts[gkey]
        assert audit["malformed_modern_draws"] == []
        for _, row in mod_df.iterrows():
            m = set(row["main_numbers"])
            s = set(row["supp_numbers"])
            assert len(m) == spec.main_count
            assert 1 <= min(m) and max(m) <= spec.main_max
            if spec.pb_max is not None:
                assert 1 <= int(row["powerball"]) <= spec.pb_max
            if spec.supp_count > 0:
                assert len(s) == spec.supp_count
                assert m.isdisjoint(s)
                assert 1 <= min(m | s) and max(m | s) <= spec.main_max


def test_draw_schedule_progression_and_saturday_step() -> None:
    """Verify +2 draw numbering on Saturday Lotto and multi-day progression on Windfall & SetForLife."""
    assert SATURDAY_LOTTO_SPEC.draw_number_step == 2
    assert next_scheduled_date("2026-11-28", SATURDAY_LOTTO_SPEC.draw_weekdays) == "2026-12-05"
    assert next_scheduled_date("2026-11-27", WEEKDAY_WINDFALL_SPEC.draw_weekdays) == "2026-11-30"
    assert next_scheduled_date("2026-11-30", WEEKDAY_WINDFALL_SPEC.draw_weekdays) == "2026-12-02"
    assert next_scheduled_date("2026-11-29", SET_FOR_LIFE_SPEC.draw_weekdays) == "2026-11-30"


def test_exact_dp_sum_convolution() -> None:
    """Verify exact DP sum PMF sums to 1.0 and recovers analytical expectation k*(M+1)/2."""
    for pool_max, draw_k, expected_mean in [
        (35, 7, 126.0),
        (47, 7, 168.0),
        (45, 6, 138.0),
        (44, 7, 157.5),
    ]:
        sums, pmf = exact_sum_pmf(pool_max, draw_k)
        assert math.isclose(float(pmf.sum()), 1.0, rel_tol=1e-9, abs_tol=1e-9)
        mean = float(np.sum(sums * pmf))
        assert math.isclose(mean, expected_mean, rel_tol=1e-9, abs_tol=1e-9)


def test_causal_feature_non_leakage() -> None:
    """Mutating draws >= t must leave the causal feature matrix at step t bit-for-bit identical."""
    _, pb_mod, _ = load_or_fetch_game_data(POWERBALL_SPEC, refresh=False)
    ds_orig = build_causal_dataset(pb_mod, POWERBALL_SPEC, target_mode="main")

    check_pos = 40  # corresponds to raw index warmup + 40 = 65
    raw_t = 25 + check_pos

    mutated = pb_mod.copy()
    for idx in range(raw_t, len(mutated)):
        mutated.at[idx, "main_numbers"] = (1, 2, 3, 4, 5, 6, 7)
        mutated.at[idx, "powerball"] = 1

    ds_mut = build_causal_dataset(mutated, POWERBALL_SPEC, target_mode="main")
    assert np.array_equal(ds_orig.x_raw[check_pos], ds_mut.x_raw[check_pos])
    assert np.array_equal(ds_orig.seq_windows[check_pos], ds_mut.seq_windows[check_pos])
    assert ds_orig.null_count == 0


def test_probability_simplex_and_sum_k_normalization() -> None:
    """Verify renormalize_draw_probs enforces (0,1) bounds and exact sum == draw_k."""
    rng = np.random.default_rng(7)
    raw = rng.uniform(0.01, 0.99, size=(20, 35))
    norm_main = renormalize_draw_probs(raw, draw_k=7)
    assert np.all(norm_main > 0.0) and np.all(norm_main < 1.0)
    assert np.allclose(norm_main.sum(axis=1), 7.0, atol=1e-5)

    raw_pb = rng.uniform(0.01, 0.99, size=(20, 20))
    norm_pb = renormalize_draw_probs(raw_pb, draw_k=1)
    assert np.all(norm_pb > 0.0) and np.all(norm_pb < 1.0)
    assert np.allclose(norm_pb.sum(axis=1), 1.0, atol=1e-5)


def test_saved_predictions_and_targets() -> None:
    """Verify generated upcoming draw predictions satisfy game rules and target Draw 1711 / Draw 1594."""
    pred_path = OUTPUT_DIR / "predictions_upcoming.json"
    assert pred_path.exists(), "Run `python -m au_lotto run-all` before running tests."
    payload = json.loads(pred_path.read_text(encoding="utf-8"))

    oz = payload["oz_lotto"]
    assert oz["upcoming_target"]["draw_number"] >= 1711
    for tickets in oz["portfolios"].values():
        for t in tickets:
            nums = t["main_numbers"]
            assert len(nums) == 7 and nums == sorted(set(nums))
            assert 1 <= nums[0] and nums[-1] <= 47
            assert t["powerball"] is None

    pb = payload["powerball"]
    assert pb["upcoming_target"]["draw_number"] >= 1594
    for tickets in pb["portfolios"].values():
        for t in tickets:
            nums = t["main_numbers"]
            assert len(nums) == 7 and nums == sorted(set(nums))
            assert 1 <= nums[0] and nums[-1] <= 35
            assert 1 <= int(t["powerball"]) <= 20


def test_g4_gpu_exhaustive_results() -> None:
    """Verify archived Colab G4 GPU results cover 100% of combinatorial state spaces and valid portfolios."""
    g4_path = OUTPUT_DIR / "g4_gpu_results.json"
    assert g4_path.exists()
    g4 = json.loads(g4_path.read_text(encoding="utf-8"))

    hw = g4["hardware"]
    assert hw["gpuType"] == "G4"
    assert "NVIDIA RTX PRO 6000 Blackwell" in hw["gpu_name"]

    oz = g4["exhaustive_sweeps"]["oz_lotto"]
    assert oz["total_combinations_evaluated"] == 62_891_499
    assert oz["target_draw"] >= 1711
    for pf in oz["portfolios"].values():
        assert len(pf) == 5
        for i, t in enumerate(pf):
            nums = t["main_numbers"]
            assert len(nums) == 7 and nums == sorted(set(nums))
            assert 1 <= nums[0] and nums[-1] <= 47
            assert 133 <= t["sum"] <= 203
            assert t["powerball"] is None
            for j in range(i + 1, len(pf)):
                assert len(set(nums) & set(pf[j]["main_numbers"])) <= 3

    pb = g4["exhaustive_sweeps"]["powerball"]
    assert pb["total_combinations_evaluated"] == 6_724_520
    assert pb["full_tickets_evaluated"] == 134_490_400
    assert pb["target_draw"] >= 1594
    for pf in pb["portfolios"].values():
        assert len(pf) == 5
        for i, t in enumerate(pf):
            nums = t["main_numbers"]
            assert len(nums) == 7 and nums == sorted(set(nums))
            assert 1 <= nums[0] and nums[-1] <= 35
            assert 100 <= t["sum"] <= 152
            assert 1 <= int(t["powerball"]) <= 20
            for j in range(i + 1, len(pf)):
                assert len(set(nums) & set(pf[j]["main_numbers"])) <= 3


def test_five_game_cloud_predictions_exhaustive() -> None:
    """Verify cloud_predictions.json covers all 5 games with exact 100% exhaustive combinatorial sweeps."""
    cloud_path = OUTPUT_DIR / "cloud_predictions.json"
    assert cloud_path.exists(), "Run `python scripts/run_nightly_cloud_sweep.py` first."
    doc = json.loads(cloud_path.read_text(encoding="utf-8"))
    assert doc["schema_version"] == 2
    syd_ts = doc.get("generated_at_sydney", "")
    assert syd_ts.endswith("+11:00") or syd_ts.endswith("+10:00"), f"Unexpected generated_at_sydney: {syd_ts}"
    games = doc["games"]
    assert set(games.keys()) == set(ALL_GAMES.keys())

    for gkey, spec in ALL_GAMES.items():
        g = games[gkey]
        expected_combos = math.comb(spec.main_max, spec.main_count)
        assert g["total_combinations_evaluated"] == expected_combos
        assert g["full_tickets_evaluated"] == expected_combos * (spec.pb_max or 1)
        q15, q85 = g["sum_gate_q15_q85"]
        pf = g["portfolios"]
        assert len(pf["smart_jackpot_top5"]) == 5
        assert len(pf["balanced_posterior_top5"]) == 5
        assert len(pf["wide_wheel_8"]) == 8
        assert len(pf["smart_pool_60"]) >= 40
        assert len(pf["classic_pool_60"]) >= 40
        if gkey == "set_for_life":
            assert pf["system_pools"] == {}
            assert pf["system_pool_candidates"] == {}
            assert pf["system_pool_a"] == []
            assert pf["system_pool_b"] == []
        else:
            expected_sizes = {str(sz) for sz in range(spec.main_count + 1, 13)}
            assert set(pf["system_pools"].keys()) == expected_sizes
            assert set(pf["system_pool_candidates"].keys()) == expected_sizes
            assert len(pf["system_pool_a"]) == spec.main_count + 1
            assert len(pf["system_pool_b"]) == spec.main_count + 2
            for sz_int in range(spec.main_count + 2, 13):
                prev_sp = set(pf["system_pools"][str(sz_int - 1)])
                cur_sp = set(pf["system_pools"][str(sz_int)])
                assert not prev_sp.issubset(cur_sp), f"{gkey}.system_{sz_int} should vary from {sz_int - 1}"
            union_balls = set().union(*(pf["system_pools"].values()))
            assert len(union_balls) >= 16, f"{gkey} system pools only covered {len(union_balls)} distinct balls"
            for sz_str, sp in pf["system_pools"].items():
                assert len(pf["system_pool_candidates"][sz_str]) >= 4
                sz_int = int(sz_str)
                assert len(sp) == sz_int
                assert sp == sorted(set(sp))
                diffs = [sp[k + 1] - sp[k] for k in range(len(sp) - 1)]
                has_run3 = any(diffs[k] == 1 and diffs[k + 1] == 1 for k in range(len(diffs) - 1))
                assert not has_run3, f"{gkey}.system_{sz_str} contains 3-in-a-row run: {sp}"
                assert sum(1 for x in sp if x <= 12) >= 1
                assert sum(1 for x in sp if 13 <= x <= 31) >= 2
                max_sys_high = (2 if sz_int <= 9 else 3) if spec.main_max <= 35 else min(6, sz_int // 2)
                assert sum(1 for x in sp if x >= 32) <= max_sys_high, f"{gkey}.system_{sz_str} high overload: {sp}"
        if gkey == "powerball":
            assert len(pf["powerhit_top5"]) == 5
            assert all(t["powerball"] == 0 for t in pf["powerhit_top5"])
        else:
            assert pf["powerhit_top5"] == []
        max_ov = 3 if spec.main_count >= 7 else 2
        max_line_high = 2 if spec.main_max <= 35 else 4
        for pname in ("smart_jackpot_top5", "balanced_posterior_top5", "wide_wheel_8"):
            for t in pf[pname]:
                nums = t["main_numbers"]
                low_c = sum(1 for x in nums if x <= 12)
                mid_c = sum(1 for x in nums if 13 <= x <= 31)
                high_c = sum(1 for x in nums if x >= 32)
                assert high_c <= max_line_high, f"{gkey}.{pname} high overload: {nums}"
                if spec.main_max <= 35:
                    assert 1 <= low_c <= 4 and mid_c >= 2, f"{gkey}.{pname} PB zone bad: {nums}"
                elif high_c == 4:
                    assert 0 <= low_c <= (spec.main_count - 5) and mid_c >= 1, f"{gkey}.{pname} 4-high zone bad: {nums}"
                else:
                    assert 1 <= low_c <= 3 and mid_c >= 2, f"{gkey}.{pname} zone bad: {nums}"
        if spec.main_max >= 44:
            for pname in ("smart_jackpot_top5", "wide_wheel_8"):
                high_counts = {sum(1 for x in t["main_numbers"] if x >= 32) for t in pf[pname]}
                assert 4 in high_counts, f"{gkey}.{pname} should include at least one 4-high line: {high_counts}"
                assert 1 in high_counts, f"{gkey}.{pname} should include at least one 1-high line: {high_counts}"
        for pname in ("smart_jackpot_top5", "balanced_posterior_top5"):
            tickets = pf[pname]
            for i, t in enumerate(tickets):
                nums = t["main_numbers"]
                assert len(nums) == spec.main_count and nums == sorted(set(nums))
                assert 1 <= nums[0] and nums[-1] <= spec.main_max
                assert q15 <= t["sum"] <= q85
                if spec.pb_max is not None:
                    assert 1 <= int(t["powerball"]) <= spec.pb_max
                else:
                    assert t["powerball"] is None
                for j in range(i + 1, len(tickets)):
                    assert len(set(nums) & set(tickets[j]["main_numbers"])) <= max_ov


def test_fast_draw_checker_parses_existing_cloud_json() -> None:
    """Verify fast pre-pip draw checker parses Lottolyzer HTML and compares against cloud JSON."""
    from scripts.check_live_draws_fast import detect_unswept_games, parse_latest_draw_number

    sample_html = """
    <table>
      <tr><th>Draw</th><th>Date</th><th>Winning No.</th></tr>
      <tr><td>4789</td><td>2026-12-02</td><td>1,2,3,4,5,6</td></tr>
    </table>
    """
    assert parse_latest_draw_number(sample_html) == 4789

    cloud_path = OUTPUT_DIR / "cloud_predictions.json"
    doc = json.loads(cloud_path.read_text(encoding="utf-8"))
    stale_live = {k: int(v["target_draw"]) - 1 for k, v in doc["games"].items()}
    assert detect_unswept_games(cloud_path, stale_live) == []

    ww_target = int(doc["games"]["weekday_windfall"]["target_draw"])
    advanced_live = dict(stale_live)
    advanced_live["weekday_windfall"] = ww_target
    assert detect_unswept_games(cloud_path, advanced_live) == ["weekday_windfall"]
