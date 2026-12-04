"""Full-universe 100% exhaustive combinatorial cloud sweep and multi-game JSON exporter."""

from __future__ import annotations

import datetime as dt
import itertools
import json
import math
import time
from pathlib import Path
from typing import Any
from zoneinfo import ZoneInfo

import numpy as np
import pandas as pd

from .config import ALL_GAMES, OUTPUT_DIR, POWERBALL_SPEC, RANDOM_SEED, GameSpec
from .data import audit_dataset, load_or_fetch_game_data
from .features import build_causal_dataset
from .models import run_model_suite
from .predictor import (
    _greedy_diverse_select,
    _submodular_coverage_wheel,
    crowd_ball_weights,
    poisson_unshared_ev_index,
)
from .stats_research import exact_sum_pmf


def _cap_expectation(lam_arr: np.ndarray, cap: int) -> np.ndarray:
    """Compute exact Poisson E[min(1, cap / (W + 1))] for W ~ Poisson(lam)."""
    lam_c = np.maximum(np.asarray(lam_arr, dtype=np.float64), 1e-6)
    prob = np.exp(-lam_c)
    acc = prob.copy()
    for k in range(1, 36):
        prob = prob * (lam_c / float(k))
        acc += prob * min(1.0, float(cap) / float(k + 1))
    return acc


def payout_ev_multiplier(
    rel_crowd: np.ndarray,
    winner_cap: int | None = None,
    lambda0: float = 0.45,
) -> np.ndarray:
    """Relative Division-1 unshared/uncapped prize multiplier vs an average human ticket."""
    if winner_cap is None:
        return poisson_unshared_ev_index(rel_crowd, mean_ticket_density=lambda0)

    base = float(_cap_expectation(np.array([lambda0], dtype=np.float64), winner_cap)[0])
    cap_idx = _cap_expectation(lambda0 * rel_crowd, winner_cap) / max(base, 1e-9)
    pari_idx = poisson_unshared_ev_index(rel_crowd, mean_ticket_density=0.45)
    return 0.70 * cap_idx + 0.30 * pari_idx


def _estimate_human_baseline(
    pool_max: int,
    draw_k: int,
    crowd_w: np.ndarray,
    seed: int = RANDOM_SEED,
) -> float:
    """Estimate typical human-picked ticket crowd product via 50k biased samples."""
    rng = np.random.default_rng(seed)
    c_prob = crowd_w / np.sum(crowd_w)
    h_scores = np.log(c_prob)[None, :] - np.log(
        -np.log(np.clip(rng.random((50_000, pool_max)), 1e-9, 1.0 - 1e-9))
    )
    h_picks = np.argpartition(h_scores, -draw_k, axis=1)[:, -draw_k:]
    return float(np.median(np.prod(crowd_w[h_picks], axis=1)))


def _sample_ranked_system_pools(
    k_pool: int,
    pool_max: int,
    p_main: np.ndarray,
    crowd_w: np.ndarray,
    seed: int,
    draw_k: int = 7,
    q15: int | None = None,
    q85: int | None = None,
    usage_counts: np.ndarray | None = None,
) -> list[list[int]]:
    """Sample and rank structurally balanced anti-crowd System pools for size k_pool."""
    rng = np.random.default_rng(seed)
    sums_grid, sum_pmf = exact_sum_pmf(pool_max, draw_k)
    cdf = np.cumsum(sum_pmf)
    if q15 is None:
        q15 = int(sums_grid[np.searchsorted(cdf, 0.15)])
    if q85 is None:
        q85 = int(sums_grid[np.searchsorted(cdf, 0.85)])
    mean_sum = float(draw_k * (pool_max + 1) / 2.0)
    std_sum = max(float(np.sqrt(np.sum(sum_pmf * (sums_grid - mean_sum) ** 2))), 1.0)

    usage_arr = np.zeros(pool_max, dtype=np.float64) if usage_counts is None else usage_counts
    tilt = p_main / (np.power(crowd_w, 0.38) * np.exp(0.14 * usage_arr))
    tilt /= np.sum(tilt)
    log_tilt = np.log(np.clip(tilt, 1e-8, 1.0))[None, :]
    n_trials = 25_000
    gumbel = -np.log(-np.log(np.clip(rng.random((n_trials, pool_max)), 1e-9, 1.0 - 1e-9)))
    cands = np.sort(np.argpartition(log_tilt + gumbel * 1.15, -k_pool, axis=1)[:, -k_pool:] + 1, axis=1)
    cands = np.unique(cands, axis=0)

    diffs = np.diff(cands, axis=1)
    has_run3 = ((diffs[:, :-1] == 1) & (diffs[:, 1:] == 1)).any(axis=1)
    consec_pairs = (diffs == 1).sum(axis=1)
    odds = (cands % 2 == 1).sum(axis=1)
    spans = cands[:, -1] - cands[:, 0]
    min_span = int(0.50 * pool_max)

    lows = (cands <= 12).sum(axis=1)
    mids = ((cands >= 13) & (cands <= 31)).sum(axis=1)
    highs = (cands >= 32).sum(axis=1)
    mean_sub_sum = cands.mean(axis=1) * float(draw_k)

    max_consec = 2 if k_pool <= 9 else (3 if k_pool <= 11 else 4)
    min_odd = max(2, k_pool // 3)
    max_odd = k_pool - min_odd
    if pool_max <= 35:
        min_sys_high = 1
        max_sys_high = 2 if k_pool <= 9 else 3
        min_sys_low = 1 if k_pool <= 9 else 2
        max_sys_low = min(6, k_pool // 2 + 1)
        min_sys_mid = 3 if k_pool <= 9 else 4
    else:
        min_sys_high = 2 if k_pool <= 9 else 3
        max_sys_high = min(6, k_pool // 2)
        min_sys_low = 1 if k_pool <= 9 else 2
        max_sys_low = max(3, k_pool // 2)
        min_sys_mid = 2 if k_pool <= 7 else (3 if k_pool <= 9 else 4)

    valid_mask = (
        (~has_run3)
        & (consec_pairs <= max_consec)
        & (odds >= min_odd)
        & (odds <= max_odd)
        & (spans >= min_span)
        & (lows >= min_sys_low)
        & (lows <= max_sys_low)
        & (mids >= min_sys_mid)
        & (highs >= min_sys_high)
        & (highs <= max_sys_high)
        & (mean_sub_sum >= q15 + 4)
        & (mean_sub_sum <= q85 - 4)
    )
    pool = cands[valid_mask]
    pool_consec = consec_pairs[valid_mask]
    pool_sub_sum = mean_sub_sum[valid_mask]
    if len(pool) == 0:
        fallback_mask = (~has_run3) & (highs <= max_sys_high) & (mids >= 2) & (lows >= 1)
        if not np.any(fallback_mask):
            fallback_mask = ~has_run3 if np.any(~has_run3) else np.ones(len(cands), dtype=bool)
        pool = cands[fallback_mask]
        pool_consec = consec_pairs[fallback_mask]
        pool_sub_sum = mean_sub_sum[fallback_mask]

    log_p = np.log(np.clip(p_main, 1e-7, 1.0 - 1e-7))
    log_cw = np.log(np.maximum(crowd_w, 1e-3))
    jitter = rng.normal(0.0, 0.005, size=len(pool))
    sum_pen = 0.35 * np.square((pool_sub_sum - mean_sum) / std_sum)
    usage_pen = np.sum(usage_arr[pool - 1], axis=1)
    scores = (
        np.sum(log_p[pool - 1], axis=1)
        - 0.35 * np.sum(log_cw[pool - 1], axis=1)
        - 0.15 * pool_consec
        - sum_pen
        - 0.22 * usage_pen
        + jitter
    )
    order = np.argsort(scores)[::-1]
    return [[int(x) for x in pool[idx]] for idx in order[:400]]


def _select_balanced_system_pool(
    k_pool: int,
    pool_max: int,
    p_main: np.ndarray,
    crowd_w: np.ndarray,
    target_draw: int,
    draw_k: int = 7,
    q15: int | None = None,
    q85: int | None = None,
) -> list[int]:
    """Select the highest-rated realistic anti-crowd System pool up to System 12."""
    ranked = _sample_ranked_system_pools(
        k_pool, pool_max, p_main, crowd_w, RANDOM_SEED + target_draw * 37 + k_pool * 997, draw_k, q15, q85
    )
    return ranked[0]


def _build_varied_system_pools(
    pool_max: int,
    p_main: np.ndarray,
    crowd_w: np.ndarray,
    target_draw: int,
    draw_k: int = 7,
    q15: int | None = None,
    q85: int | None = None,
) -> tuple[dict[str, list[int]], dict[str, list[list[int]]]]:
    """Build varied top-rated System pools (draw_k+1 .. 12) + per-size candidate lists."""
    pools: dict[str, list[int]] = {}
    candidates_by_size: dict[str, list[list[int]]] = {}
    usage_counts = np.zeros(pool_max, dtype=np.float64)
    prev_set: set[int] | None = None

    for sz in range(draw_k + 1, 13):
        ranked = _sample_ranked_system_pools(
            k_pool=sz,
            pool_max=pool_max,
            p_main=p_main,
            crowd_w=crowd_w,
            seed=RANDOM_SEED + target_draw * 37 + sz * 997,
            draw_k=draw_k,
            q15=q15,
            q85=q85,
            usage_counts=usage_counts,
        )
        chosen: list[int] | None = None
        if prev_set is not None:
            max_ov = math.ceil(0.60 * len(prev_set))
            for cand in ranked:
                cset = set(cand)
                if not prev_set.issubset(cset) and len(cset & prev_set) <= max_ov:
                    chosen = cand
                    break
            if chosen is None:
                for cand in ranked:
                    if not prev_set.issubset(set(cand)):
                        chosen = cand
                        break
        if chosen is None:
            chosen = ranked[0]

        for b in chosen:
            usage_counts[b - 1] += 1.0
        pools[str(sz)] = chosen
        prev_set = set(chosen)

        # Pick up to 12 diverse top candidates of size sz for device-level rotation
        div_cands: list[list[int]] = [chosen]
        div_sets: list[set[int]] = [set(chosen)]
        max_self_ov = max(sz - 2, draw_k)
        for cand in ranked:
            cset = set(cand)
            if cand == chosen:
                continue
            if all(len(cset & s) <= max_self_ov for s in div_sets):
                div_cands.append(cand)
                div_sets.append(cset)
                if len(div_cands) >= 12:
                    break
        if len(div_cands) < 6:
            for cand in ranked:
                if cand not in div_cands:
                    div_cands.append(cand)
                    if len(div_cands) >= 6:
                        break
        candidates_by_size[str(sz)] = div_cands

    return pools, candidates_by_size


def _select_elite_pool(
    all_c: np.ndarray,
    scores: np.ndarray,
    all_high: np.ndarray,
    max_high: int,
    n_pool: int = 60,
    max_overlap: int = 4,
) -> list[int]:
    """Select an elite pool of top diverse lines for anti-self-crowding device rotation."""
    order = np.argsort(scores)[::-1]
    selected: list[int] = []
    selected_set: set[int] = set()
    selected_sets: list[set[int]] = []
    bucket_counts = {h: 0 for h in range(max_high + 1)}
    per_bucket_cap = 18

    for ci in order:
        idx = int(ci)
        h = int(all_high[idx])
        if bucket_counts.get(h, 0) >= per_bucket_cap:
            continue
        cset = set(int(x) for x in all_c[idx])
        if all(len(cset & s) <= max_overlap for s in selected_sets):
            selected.append(idx)
            selected_set.add(idx)
            selected_sets.append(cset)
            bucket_counts[h] = bucket_counts.get(h, 0) + 1
            if len(selected) >= n_pool:
                return selected

    for ci in order:
        idx = int(ci)
        if idx in selected_set:
            continue
        cset = set(int(x) for x in all_c[idx])
        if all(len(cset & s) <= max_overlap + 1 for s in selected_sets):
            selected.append(idx)
            selected_set.add(idx)
            selected_sets.append(cset)
            if len(selected) >= n_pool:
                return selected
    return selected


def _game_high_quotas(game_key: str) -> tuple[dict[int, int], dict[int, int], dict[int, int]]:
    """Return empirical (smart_top5, classic_top5, wheel_8) quotas over 32+ high ball counts."""
    if game_key == "powerball":
        return ({0: 1, 1: 2, 2: 2}, {0: 2, 1: 2, 2: 1}, {0: 3, 1: 4, 2: 1})
    if game_key == "oz_lotto":
        return ({1: 1, 2: 1, 3: 2, 4: 1}, {1: 1, 2: 1, 3: 2, 4: 1}, {1: 2, 2: 2, 3: 2, 4: 2})
    if game_key == "set_for_life":
        return ({1: 1, 2: 2, 3: 1, 4: 1}, {1: 1, 2: 2, 3: 1, 4: 1}, {1: 2, 2: 3, 3: 2, 4: 1})
    # 6/45 games (saturday_lotto, weekday_windfall)
    return ({1: 1, 2: 2, 3: 1, 4: 1}, {1: 2, 2: 2, 3: 1}, {0: 1, 1: 2, 2: 3, 3: 1, 4: 1})


def _select_stratified_portfolio(
    all_c: np.ndarray,
    scores: np.ndarray,
    all_high: np.ndarray,
    high_quotas: dict[int, int],
    n_pick: int = 5,
    max_overlap: int = 3,
) -> list[int]:
    """Select top N diverse lines matching empirical high-zone (32+) quotas."""
    order = np.argsort(scores)[::-1]
    remaining = dict(high_quotas)
    selected: list[int] = []
    selected_sets: list[set[int]] = []

    def _fits_overlap(cand_row: np.ndarray) -> bool:
        cset = set(int(x) for x in cand_row)
        return all(len(cset & s) <= max_overlap for s in selected_sets)

    for ci in order:
        h = int(all_high[ci])
        if remaining.get(h, 0) <= 0:
            continue
        if _fits_overlap(all_c[ci]):
            selected.append(int(ci))
            selected_sets.append(set(int(x) for x in all_c[ci]))
            remaining[h] -= 1
            if len(selected) == n_pick:
                return selected

    for ci in order:
        idx = int(ci)
        if idx in selected:
            continue
        if _fits_overlap(all_c[idx]):
            selected.append(idx)
            selected_sets.append(set(int(x) for x in all_c[idx]))
            if len(selected) == n_pick:
                return selected

    for ci in order:
        idx = int(ci)
        if idx not in selected:
            selected.append(idx)
            if len(selected) == n_pick:
                break
    return selected


def _select_stratified_wheel(
    all_c: np.ndarray,
    scores: np.ndarray,
    all_high: np.ndarray,
    high_quotas: dict[int, int],
    n_games: int = 8,
    per_bucket_limit: int = 200,
) -> list[int]:
    """Select an 8-line submodular pair-covering wheel stratified across empirical high-ball quotas."""
    order = np.argsort(scores)[::-1]
    bucket_indices: list[int] = []
    seen_bucket: dict[int, int] = {h: 0 for h in high_quotas}
    for ci in order:
        h = int(all_high[ci])
        if h in seen_bucket and seen_bucket[h] < per_bucket_limit:
            bucket_indices.append(int(ci))
            seen_bucket[h] += 1
        if all(cnt >= per_bucket_limit for cnt in seen_bucket.values()):
            break

    if len(bucket_indices) < n_games:
        bucket_set = set(bucket_indices)
        for ci in order:
            idx = int(ci)
            if idx not in bucket_set:
                bucket_indices.append(idx)
                bucket_set.add(idx)
                if len(bucket_indices) >= max(n_games, 300):
                    break

    pair_sets = [set(itertools.combinations(map(int, all_c[idx]), 2)) for idx in bucket_indices]
    covered_pairs: set[tuple[int, int]] = set()
    used = [False] * len(bucket_indices)
    remaining = dict(high_quotas)
    chosen: list[int] = []

    for _ in range(min(n_games, len(bucket_indices))):
        has_open_quota = any(v > 0 for v in remaining.values())
        best_pos = -1
        best_gain = -1e18
        for pos, global_idx in enumerate(bucket_indices):
            if used[pos]:
                continue
            h = int(all_high[global_idx])
            if has_open_quota and remaining.get(h, 0) <= 0:
                continue
            gain = len(pair_sets[pos] - covered_pairs) + 0.02 * float(scores[global_idx])
            if gain > best_gain:
                best_gain = gain
                best_pos = pos
        if best_pos < 0 and has_open_quota:
            for pos, global_idx in enumerate(bucket_indices):
                if used[pos]:
                    continue
                gain = len(pair_sets[pos] - covered_pairs) + 0.02 * float(scores[global_idx])
                if gain > best_gain:
                    best_gain = gain
                    best_pos = pos
        if best_pos < 0:
            break
        used[best_pos] = True
        sel_idx = bucket_indices[best_pos]
        chosen.append(sel_idx)
        covered_pairs.update(pair_sets[best_pos])
        h_sel = int(all_high[sel_idx])
        if remaining.get(h_sel, 0) > 0:
            remaining[h_sel] -= 1
    return chosen


def exhaustive_game_sweep(
    spec: GameSpec,
    modern_df: pd.DataFrame,
    main_probs: np.ndarray,
    pb_probs: np.ndarray | None,
    audit: dict[str, Any],
) -> dict[str, Any]:
    """Evaluate 100.0% of all C(M, dk) main combinations via Vandermonde median split."""
    t0 = time.perf_counter()
    pool_max = spec.main_max
    draw_k = spec.main_count
    if draw_k not in (6, 7):
        raise ValueError(f"Unsupported draw_k={draw_k} for exhaustive sweep")

    left_k = 3 if draw_k == 7 else 2
    right_k = 3

    sums_grid, sum_pmf = exact_sum_pmf(pool_max, draw_k)
    cdf = np.cumsum(sum_pmf)
    q15 = int(sums_grid[np.searchsorted(cdf, 0.15)])
    q85 = int(sums_grid[np.searchsorted(cdf, 0.85)])
    q_lo = int(sums_grid[np.searchsorted(cdf, 0.08)])
    q_hi = int(sums_grid[np.searchsorted(cdf, 0.92)])
    mean_sum = float(draw_k * (pool_max + 1) / 2.0)
    std_sum = max(float(np.sqrt(np.sum(sum_pmf * (sums_grid - mean_sum) ** 2))), 1.0)
    max_high = 2 if pool_max <= 35 else 4
    avg_high_ball = (32.0 + pool_max) / 2.0
    min_span = int(0.45 * pool_max)
    min_odd, max_odd = 2, draw_k - 2

    p_main = np.clip(np.asarray(main_probs, dtype=np.float64), 1e-7, 1.0 - 1e-7)
    log_p = np.log(p_main)
    crowd_w = crowd_ball_weights(pool_max)
    human_baseline = _estimate_human_baseline(pool_max, draw_k, crowd_w, RANDOM_SEED + pool_max)

    latest_main = tuple(int(x) for x in audit["latest_draw"]["main_numbers"])
    latest_main_arr = np.array(latest_main, dtype=np.int16)
    latest_main_set = set(latest_main)

    rights = np.array(list(itertools.combinations(range(1, pool_max + 1), right_k)), dtype=np.int16)
    lefts = (
        rights
        if left_k == right_k
        else np.array(list(itertools.combinations(range(1, pool_max + 1), left_k)), dtype=np.int16)
    )

    def _precompute_side(tuples: np.ndarray) -> dict[str, np.ndarray]:
        diffs = np.diff(tuples, axis=1)
        int_run3 = (
            ((diffs[:, :-1] == 1) & (diffs[:, 1:] == 1)).any(axis=1)
            if tuples.shape[1] >= 3
            else np.zeros(len(tuples), dtype=bool)
        )
        return {
            "arr": tuples,
            "sum": tuples.sum(axis=1, dtype=np.int16),
            "odd": (tuples & 1).sum(axis=1, dtype=np.int8),
            "low": (tuples <= 12).sum(axis=1, dtype=np.int8),
            "mid": ((tuples >= 13) & (tuples <= 31)).sum(axis=1, dtype=np.int8),
            "high": (tuples >= 32).sum(axis=1, dtype=np.int8),
            "first": tuples[:, 0],
            "second": tuples[:, 1],
            "penult": tuples[:, -2],
            "last": tuples[:, -1],
            "int_run3": int_run3,
            "int_consec": (diffs == 1).sum(axis=1, dtype=np.int8),
            "rep": np.isin(tuples, latest_main_arr).sum(axis=1, dtype=np.int8),
            "lp": log_p[tuples - 1].sum(axis=1),
            "cw": np.prod(crowd_w[tuples - 1], axis=1),
        }

    ls = _precompute_side(lefts)
    rs = ls if lefts is rights else _precompute_side(rights)

    total_eval = 0
    total_valid = 0
    pool_cands: list[np.ndarray] = []
    pool_lp: list[np.ndarray] = []
    pool_rc: list[np.ndarray] = []
    pool_ev: list[np.ndarray] = []

    for m_val in range(left_k + 1, pool_max - right_k + 1):
        lm_base = ls["last"] < m_val
        rm_base = rs["first"] > m_val
        if not np.any(lm_base) or not np.any(rm_base):
            continue

        total_eval += int(np.sum(lm_base)) * int(np.sum(rm_base))

        m_odd = m_val & 1
        m_low = 1 if m_val <= 12 else 0
        m_mid = 1 if 13 <= m_val <= 31 else 0
        m_high = 1 if m_val >= 32 else 0
        m_rep = 1 if m_val in latest_main_set else 0

        adj_lm_full = (m_val - ls["last"]) == 1
        adj_mr_full = (rs["first"] - m_val) == 1
        l_run3_pivot = ((ls["last"] - ls["penult"]) == 1) & adj_lm_full
        r_run3_pivot = adj_mr_full & ((rs["second"] - rs["first"]) == 1)

        lm = lm_base & (~ls["int_run3"]) & (~l_run3_pivot) & ((ls["rep"] + m_rep) <= 2)
        rm = rm_base & (~rs["int_run3"]) & (~r_run3_pivot) & ((rs["rep"] + m_rep) <= 2)
        if not np.any(lm) or not np.any(rm):
            continue

        tot_s = ls["sum"][lm][:, None] + rs["sum"][rm][None, :] + m_val
        tot_o = ls["odd"][lm][:, None] + rs["odd"][rm][None, :] + m_odd
        tot_low = ls["low"][lm][:, None] + rs["low"][rm][None, :] + m_low
        tot_mid = ls["mid"][lm][:, None] + rs["mid"][rm][None, :] + m_mid
        tot_high = ls["high"][lm][:, None] + rs["high"][rm][None, :] + m_high
        spans = rs["last"][rm][None, :] - ls["first"][lm][:, None]
        adj_lm = adj_lm_full[lm]
        adj_mr = adj_mr_full[rm]
        cross_run3 = adj_lm[:, None] & adj_mr[None, :]
        tot_rep = ls["rep"][lm][:, None] + m_rep + rs["rep"][rm][None, :]

        if pool_max <= 35:
            zone_ok = (tot_high <= 2) & (tot_low >= 1) & (tot_low <= 4) & (tot_mid >= 2)
        else:
            zone_ok = (
                ((tot_high <= 3) & (tot_low >= 1) & (tot_low <= 3) & (tot_mid >= 2))
                | ((tot_high == 4) & (tot_low <= (draw_k - 5)) & (tot_mid >= 1))
            )

        ok = (
            (tot_s >= q_lo)
            & (tot_s <= q_hi)
            & (tot_o >= min_odd)
            & (tot_o <= max_odd)
            & zone_ok
            & (spans >= min_span)
            & (~cross_run3)
            & (tot_rep <= 2)
        )
        li, ri = np.nonzero(ok)
        n_v = len(li)
        if n_v == 0:
            continue

        l_arr = ls["arr"][lm]
        r_arr = rs["arr"][rm]
        l_lp = ls["lp"][lm]
        r_lp = rs["lp"][rm]
        l_cw = ls["cw"][lm]
        r_cw = rs["cw"][rm]
        l_con = ls["int_consec"][lm]
        r_con = rs["int_consec"][rm]
        m_lp = float(log_p[m_val - 1])
        m_cw = float(crowd_w[m_val - 1])

        total_valid += n_v

        lp_v = l_lp[li] + m_lp + r_lp[ri]
        consec_v = l_con[li] + r_con[ri] + adj_lm[li].astype(np.int8) + adj_mr[ri].astype(np.int8)
        rc_v = (l_cw[li] * m_cw * r_cw[ri] * (1.0 + 0.12 * consec_v)) / human_baseline
        ev_v = payout_ev_multiplier(rc_v, spec.winner_cap, spec.crowd_density_lambda)
        tot_s_v = ls["sum"][lm][li].astype(np.float64) + m_val + rs["sum"][rm][ri].astype(np.float64)
        tot_low_v = tot_low[li, ri].astype(np.float64)
        tot_mid_v = tot_mid[li, ri].astype(np.float64)
        tot_high_v = tot_high[li, ri]
        exp_s_v = 6.5 * tot_low_v + 22.0 * tot_mid_v + avg_high_ball * tot_high_v.astype(np.float64)
        z_sum_v = (tot_s_v - exp_s_v) / (0.75 * std_sum)
        realism_pen = 0.45 * np.square(z_sum_v)
        lp_adj_v = lp_v - 0.25 * np.square(z_sum_v)
        obj_v = lp_v + 1.15 * np.log(ev_v) - realism_pen

        sel_parts = [
            np.argpartition(lp_adj_v, -min(300, n_v))[-min(300, n_v):],
            np.argpartition(obj_v, -min(600, n_v))[-min(600, n_v):],
        ]
        for h_val in range(max_high + 1):
            h_idx = np.nonzero(tot_high_v == h_val)[0]
            if len(h_idx) > 0:
                kh_ev = min(150, len(h_idx))
                kh_lp = min(100, len(h_idx))
                sel_parts.append(h_idx[np.argpartition(obj_v[h_idx], -kh_ev)[-kh_ev:]])
                sel_parts.append(h_idx[np.argpartition(lp_adj_v[h_idx], -kh_lp)[-kh_lp:]])
        sel = np.unique(np.concatenate(sel_parts))

        s_li = li[sel]
        s_ri = ri[sel]
        chosen_block = np.empty((len(sel), draw_k), dtype=np.int16)
        chosen_block[:, :left_k] = l_arr[s_li]
        chosen_block[:, left_k] = m_val
        chosen_block[:, left_k + 1 :] = r_arr[s_ri]

        # Enforce strict non-arithmetic progression gate on kept top pool
        arith_ok = np.std(np.diff(chosen_block, axis=1), axis=1) >= 1.0
        if not np.any(arith_ok):
            continue

        pool_cands.append(chosen_block[arith_ok].astype(np.int32))
        pool_lp.append(lp_v[sel][arith_ok])
        pool_rc.append(rc_v[sel][arith_ok])
        pool_ev.append(ev_v[sel][arith_ok])

    elapsed = time.perf_counter() - t0
    all_c = np.vstack(pool_cands)
    all_lp = np.concatenate(pool_lp)
    all_rc = np.concatenate(pool_rc)
    all_ev = np.concatenate(pool_ev)
    all_sums = all_c.sum(axis=1, dtype=np.float64)
    all_low = (all_c <= 12).sum(axis=1, dtype=np.float64)
    all_mid = ((all_c >= 13) & (all_c <= 31)).sum(axis=1, dtype=np.float64)
    all_high = (all_c >= 32).sum(axis=1)
    all_exp_s = 6.5 * all_low + 22.0 * all_mid + avg_high_ball * all_high.astype(np.float64)
    all_z_s = (all_sums - all_exp_s) / (0.75 * std_sum)
    all_obj = all_lp + 1.15 * np.log(all_ev) - 0.45 * np.square(all_z_s)
    all_post_obj = all_lp - 0.25 * np.square(all_z_s)

    max_ov = 3 if draw_k >= 7 else 2
    smart_q, classic_q, wheel_q = _game_high_quotas(spec.key)
    idx_ev = _select_stratified_portfolio(all_c, all_obj, all_high, smart_q, n_pick=5, max_overlap=max_ov)
    idx_post = _select_stratified_portfolio(all_c, all_post_obj, all_high, classic_q, n_pick=5, max_overlap=max_ov)
    idx_wheel = _select_stratified_wheel(all_c, all_obj, all_high, wheel_q, n_games=8)
    idx_smart_60 = _select_elite_pool(all_c, all_obj, all_high, max_high, n_pool=60, max_overlap=max(draw_k - 2, 1))
    idx_classic_60 = _select_elite_pool(all_c, all_post_obj, all_high, max_high, n_pool=60, max_overlap=max(draw_k - 2, 1))

    if spec.pb_max is not None and pb_probs is not None:
        pb_p = np.asarray(pb_probs, dtype=np.float64)
        pb_cw = crowd_ball_weights(spec.pb_max)
        pb_post_ord = (np.argsort(pb_p)[::-1] + 1).tolist()
        pb_ev_ord = (np.argsort(pb_p / np.power(pb_cw, 0.45))[::-1] + 1).tolist()
    else:
        pb_post_ord = []
        pb_ev_ord = []

    def _fmt_list(indices: list[int], pb_ord: list[int], pb_override: int | None = None) -> list[dict[str, Any]]:
        out: list[dict[str, Any]] = []
        for pos, ci in enumerate(indices):
            arr = [int(x) for x in all_c[ci]]
            pb_val = pb_override if pb_override is not None else (int(pb_ord[pos % len(pb_ord)]) if pb_ord else None)
            out.append(
                {
                    "main_numbers": arr,
                    "powerball": pb_val,
                    "sum": int(sum(arr)),
                    "span": int(arr[-1] - arr[0]),
                    "odd_count": int(sum(x & 1 for x in arr)),
                    "crowd_relative_popularity": round(float(all_rc[ci]), 3),
                    "unshared_ev_index": round(float(all_ev[ci]), 3),
                }
            )
        return out

    target_draw_num = int(audit["upcoming_target"]["draw_number"])
    if spec.key == "set_for_life":
        system_pools: dict[str, list[int]] = {}
        system_pool_candidates: dict[str, list[list[int]]] = {}
        sys_pool_a: list[int] = []
        sys_pool_b: list[int] = []
    else:
        system_pools, system_pool_candidates = _build_varied_system_pools(
            pool_max, p_main, crowd_w, target_draw_num, draw_k=draw_k, q15=q15, q85=q85
        )
        sys_pool_a = system_pools[str(draw_k + 1)]
        sys_pool_b = system_pools[str(draw_k + 2)]

    powerhit_list = _fmt_list(idx_ev, pb_ev_ord, pb_override=0) if spec.key == "powerball" else []

    return {
        "game_key": spec.key,
        "game_name": spec.name,
        "target_draw": target_draw_num,
        "target_date": str(audit["upcoming_target"]["draw_date"]),
        "latest_draw": audit["latest_draw"],
        "recent_draws": [
            {
                "draw_number": int(r["draw_number"]),
                "draw_date": str(r["draw_date"]),
                "main_numbers": [int(x) for x in r["main_numbers"]],
                "supp_numbers": [int(x) for x in r["supp_numbers"]],
                "powerball": int(r["powerball"]) if pd.notna(r["powerball"]) else None,
            }
            for _, r in modern_df.tail(30).iterrows()
        ],
        "total_combinations_evaluated": int(total_eval),
        "full_tickets_evaluated": int(total_eval * spec.pb_max) if spec.pb_max else int(total_eval),
        "structurally_valid_combinations": int(total_valid),
        "sweep_seconds": round(float(elapsed), 2),
        "sum_gate_q15_q85": [q_lo, q_hi],
        "main_posteriors": [round(float(x), 6) for x in p_main],
        "pb_posteriors": [round(float(x), 6) for x in pb_probs] if pb_probs is not None else [],
        "portfolios": {
            "smart_jackpot_top5": _fmt_list(idx_ev, pb_ev_ord),
            "balanced_posterior_top5": _fmt_list(idx_post, pb_post_ord),
            "wide_wheel_8": _fmt_list(idx_wheel, pb_ev_ord),
            "smart_pool_60": _fmt_list(idx_smart_60, pb_ev_ord),
            "classic_pool_60": _fmt_list(idx_classic_60, pb_post_ord),
            "powerhit_top5": powerhit_list,
            "system_pool_a": sys_pool_a,
            "system_pool_b": sys_pool_b,
            "system_pools": system_pools,
            "system_pool_candidates": system_pool_candidates,
        },
    }


def _export_seed_history(
    modern_by_game: dict[str, pd.DataFrame],
    legacy_counts: np.ndarray,
    legacy_draws: int,
    dest_path: Path,
) -> None:
    """Write bundled seed_history.json for all 5 games for Android offline fallback."""
    payload: dict[str, Any] = {
        "powerball_legacy_pb_draws": int(legacy_draws),
        "powerball_legacy_pb_counts": [int(x) for x in legacy_counts],
    }
    for gkey, df_m in modern_by_game.items():
        payload[gkey] = [
            {
                "draw_number": int(r["draw_number"]),
                "draw_date": str(r["draw_date"]),
                "main_numbers": [int(x) for x in r["main_numbers"]],
                "supp_numbers": [int(x) for x in r["supp_numbers"]],
                "powerball": int(r["powerball"]) if pd.notna(r["powerball"]) else None,
            }
            for _, r in df_m.iterrows()
        ]
    dest_path.parent.mkdir(parents=True, exist_ok=True)
    dest_path.write_text(json.dumps(payload, separators=(",", ":")), encoding="utf-8")


def has_unswept_live_draws(output_path: Path = OUTPUT_DIR / "cloud_predictions.json") -> bool:
    """Return True if any of the 5 AU games has a newly published draw not yet swept."""
    if not output_path.exists():
        return True
    try:
        existing = json.loads(output_path.read_text(encoding="utf-8"))
        existing_games = existing.get("games", {})
    except (OSError, json.JSONDecodeError):
        return True

    advanced: list[str] = []
    for gkey, spec in ALL_GAMES.items():
        _, _, audit = load_or_fetch_game_data(spec, refresh=True)
        live_target = int(audit["upcoming_target"]["draw_number"])
        swept_target = int(existing_games.get(gkey, {}).get("target_draw", 0))
        if live_target > swept_target:
            advanced.append(f"{gkey} (#{swept_target} -> #{live_target})")

    if advanced:
        print("New draws available for cloud sweep: " + ", ".join(advanced))
        return True
    print("No new draws since last cloud sweep.")
    return False


def run_all_games_cloud_sweep(
    refresh: bool = False,
    output_path: Path = OUTPUT_DIR / "cloud_predictions.json",
    android_assets_dir: Path | None = None,
    incremental: bool = False,
) -> dict[str, Any]:
    """Fetch live archives, train 5-model ensembles, run 100% exhaustive sweeps for all 5 games."""
    t_start = time.perf_counter()
    modern_by_game: dict[str, pd.DataFrame] = {}
    legacy_counts = np.zeros(20, dtype=float)
    legacy_draws = 0
    games_out: dict[str, Any] = {}

    existing_games: dict[str, Any] = {}
    if incremental and output_path.exists():
        try:
            existing_games = json.loads(output_path.read_text(encoding="utf-8")).get("games", {})
        except (OSError, json.JSONDecodeError):
            existing_games = {}

    for gkey, spec in ALL_GAMES.items():
        full_df, modern_df, audit = load_or_fetch_game_data(spec, refresh=refresh)
        modern_by_game[gkey] = modern_df
        next_draw_num = int(audit["upcoming_target"]["draw_number"])
        next_date = str(audit["upcoming_target"]["draw_date"])

        if incremental and existing_games.get(gkey, {}).get("target_draw") == next_draw_num:
            games_out[gkey] = existing_games[gkey]
            print(f"[{gkey}] Reusing up-to-date sweep for Target #{next_draw_num} ({next_date})")
            continue

        ds_main = build_causal_dataset(modern_df, spec, target_mode="main", next_draw_date=next_date)
        bm_main = run_model_suite(ds_main)
        main_probs = bm_main.upcoming_probs["CalibratedStackingEnsemble"][0]

        pb_probs: np.ndarray | None = None
        if spec.pb_max is not None and spec.pb_barrel_min_draw is not None:
            leg_df = full_df[
                (full_df["draw_number"] >= spec.pb_barrel_min_draw)
                & (full_df["draw_number"] < spec.current_regime_min_draw)
            ]
            legacy_draws = int(len(leg_df))
            for pb_val in leg_df["powerball"].dropna():
                iv = int(pb_val)
                if 1 <= iv <= spec.pb_max:
                    legacy_counts[iv - 1] += 1.0
            ds_pb = build_causal_dataset(
                modern_df,
                POWERBALL_SPEC,
                target_mode="powerball",
                next_draw_date=next_date,
                extra_prior_counts=legacy_counts,
                extra_prior_draws=legacy_draws,
            )
            bm_pb = run_model_suite(ds_pb)
            pb_probs = bm_pb.upcoming_probs["CalibratedStackingEnsemble"][0]

        sweep_res = exhaustive_game_sweep(spec, modern_df, main_probs, pb_probs, audit)
        games_out[gkey] = sweep_res
        print(
            f"[{gkey}] Target #{sweep_res['target_draw']} ({sweep_res['target_date']}) | "
            f"Scanned {sweep_res['total_combinations_evaluated']:,} combos in {sweep_res['sweep_seconds']:.2f}s | "
            f"Top EV={sweep_res['portfolios']['smart_jackpot_top5'][0]['unshared_ev_index']:.3f}x"
        )

    cloud_payload = {
        "schema_version": 2,
        "generated_at_utc": dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat(),
        "generated_at_sydney": dt.datetime.now(ZoneInfo("Australia/Sydney")).replace(microsecond=0).isoformat(),
        "engine_label": "Cloud Nightly 100% Exhaustive + 5-Model AI",
        "total_runtime_seconds": round(time.perf_counter() - t_start, 2),
        "games": games_out,
    }

    output_path.parent.mkdir(parents=True, exist_ok=True)
    rendered = json.dumps(cloud_payload, indent=2)
    output_path.write_text(rendered, encoding="utf-8")

    if android_assets_dir is not None:
        android_assets_dir.mkdir(parents=True, exist_ok=True)
        (android_assets_dir / "cloud_predictions.json").write_text(rendered, encoding="utf-8")
        _export_seed_history(
            modern_by_game,
            legacy_counts,
            legacy_draws,
            android_assets_dir / "seed_history.json",
        )

    return cloud_payload
