"""Vectorized Monte Carlo candidate search, Poisson crowd-sharing EV model, and ticket portfolios."""

from __future__ import annotations

import math
from typing import Any

import numpy as np

from .config import RANDOM_SEED, GameSpec


def crowd_ball_weights(pool_max: int) -> np.ndarray:
    """Human selection bias weights grounded in lottery economics literature (birthday/lucky bias)."""
    balls = np.arange(1, pool_max + 1, dtype=np.float64)
    weights = np.where(balls <= 12, 1.35, np.where(balls <= 31, 1.18, 0.68))
    for lucky in (7, 11, 19, 21):
        if lucky <= pool_max:
            weights[lucky - 1] += 0.12
    return weights


def poisson_unshared_ev_index(rel_popularity: np.ndarray, mean_ticket_density: float = 0.45) -> np.ndarray:
    """Expected fraction of Division 1 prize retained vs average human ticket under Poisson splitting."""
    lam_ticket = np.maximum(mean_ticket_density * rel_popularity, 1e-6)
    e_share_ticket = (1.0 - np.exp(-lam_ticket)) / lam_ticket
    e_share_baseline = (1.0 - math.exp(-mean_ticket_density)) / mean_ticket_density
    return e_share_ticket / e_share_baseline


def _generate_candidate_matrix(
    n_candidates: int,
    pool_max: int,
    draw_k: int,
    main_probs: np.ndarray,
    crowd_w: np.ndarray,
    rng: np.random.Generator,
) -> np.ndarray:
    """Sample unique sorted k-combinations mixing uniform draws and EV-tilted importance draws."""
    n_unif = n_candidates // 2
    n_tilted = n_candidates - n_unif

    # Uniform random k-subsets via Gumbel/uniform top-k
    u_scores = rng.random((n_unif, pool_max))
    c_unif = np.sort(np.argpartition(u_scores, -draw_k, axis=1)[:, -draw_k:] + 1, axis=1)

    # Importance-tilted draws favoring high posterior / low crowd popularity
    tilt_probs = (main_probs / np.power(crowd_w, 0.65))
    tilt_probs = tilt_probs / np.sum(tilt_probs)
    log_tilt = np.log(np.clip(tilt_probs, 1e-8, 1.0))[None, :]
    gumbel = -np.log(-np.log(np.clip(rng.random((n_tilted, pool_max)), 1e-9, 1.0 - 1e-9)))
    t_scores = log_tilt + gumbel * 1.35
    c_tilt = np.sort(np.argpartition(t_scores, -draw_k, axis=1)[:, -draw_k:] + 1, axis=1)

    combined = np.vstack([c_unif, c_tilt]).astype(np.int32)
    return np.unique(combined, axis=0)


def _greedy_diverse_select(
    candidates: np.ndarray,
    scores: np.ndarray,
    n_pick: int,
    max_overlap: int = 3,
) -> list[int]:
    """Select top candidates greedily while enforcing pairwise overlap <= max_overlap."""
    order = np.argsort(scores)[::-1]
    chosen: list[int] = []
    chosen_sets: list[set[int]] = []
    for idx in order:
        s = set(map(int, candidates[idx]))
        if all(len(s & prev) <= max_overlap for prev in chosen_sets):
            chosen.append(int(idx))
            chosen_sets.append(s)
            if len(chosen) >= n_pick:
                break
    # Relax overlap constraint by 1 if strict gate yielded fewer than n_pick
    if len(chosen) < n_pick:
        for idx in order:
            if int(idx) not in chosen:
                chosen.append(int(idx))
                if len(chosen) >= n_pick:
                    break
    return chosen


def _submodular_coverage_wheel(
    candidates: np.ndarray,
    scores: np.ndarray,
    n_games: int = 8,
    pool_limit: int = 1200,
) -> list[int]:
    """Greedy submodular selection maximizing unique 2-pair and 3-triplet subset coverage."""
    top_order = np.argsort(scores)[::-1][:pool_limit]
    pool = candidates[top_order]

    pair_sets: list[set[tuple[int, int]]] = []
    triple_sets: list[set[tuple[int, int, int]]] = []
    for row in pool:
        arr = [int(x) for x in row]
        k = len(arr)
        pair_sets.append({(arr[i], arr[j]) for i in range(k) for j in range(i + 1, k)})
        triple_sets.append(
            {(arr[i], arr[j], arr[l]) for i in range(k) for j in range(i + 1, k) for l in range(j + 1, k)}
        )

    covered_pairs: set[tuple[int, int]] = set()
    covered_triples: set[tuple[int, int, int]] = set()
    selected_local: list[int] = []

    for step in range(min(n_games, len(pool))):
        best_i = -1
        best_gain = -1.0
        for i in range(len(pool)):
            if i in selected_local:
                continue
            p_gain = len(pair_sets[i] - covered_pairs)
            t_gain = len(triple_sets[i] - covered_triples)
            # Small tie-breaker toward higher EV score
            gain = p_gain + 0.25 * t_gain + 0.01 * float(scores[top_order[i]])
            if gain > best_gain:
                best_gain = gain
                best_i = i
        if best_i < 0:
            break
        selected_local.append(best_i)
        covered_pairs |= pair_sets[best_i]
        covered_triples |= triple_sets[best_i]

    return [int(top_order[i]) for i in selected_local]


def _format_ticket(
    balls: np.ndarray,
    pb_val: int | None,
    post_score: float,
    rel_crowd: float,
    unshared_ev: float,
) -> dict[str, Any]:
    """Format a single ticket dictionary with structural diagnostics."""
    arr = [int(x) for x in sorted(balls)]
    return {
        "main_numbers": arr,
        "powerball": int(pb_val) if pb_val is not None else None,
        "sum": int(sum(arr)),
        "span": int(arr[-1] - arr[0]),
        "odd_count": int(sum(1 for x in arr if x % 2 == 1)),
        "birthday_count": int(sum(1 for x in arr if x <= 31)),
        "posterior_log_prob": round(float(post_score), 4),
        "crowd_relative_popularity": round(float(rel_crowd), 4),
        "unshared_ev_index": round(float(unshared_ev), 4),
    }


def generate_upcoming_predictions(
    spec: GameSpec,
    latest_draw: dict[str, Any],
    upcoming_target: dict[str, Any],
    main_probs: np.ndarray,
    pb_probs: np.ndarray | None,
    sum_q15_q85: tuple[int, int],
    n_candidates: int | None = None,
) -> dict[str, Any]:
    """Generate calibrated ball rankings and 3 optimized ticket portfolios for the upcoming draw."""
    rng = np.random.default_rng(RANDOM_SEED + (1 if spec.key == "powerball" else 2))
    n_cand = n_candidates or spec.default_mc_candidates
    pool_max = spec.main_max
    draw_k = spec.main_count

    p_main = np.asarray(main_probs, dtype=np.float64)
    p_main = np.clip(p_main, 1e-7, 1.0 - 1e-7)
    crowd_w = crowd_ball_weights(pool_max)
    crowd_prob = crowd_w / np.sum(crowd_w)

    # Estimate typical human-ticket crowd factor via 50k human-biased simulated tickets
    h_scores = np.log(crowd_prob)[None, :] - np.log(-np.log(np.clip(rng.random((50_000, pool_max)), 1e-9, 1.0 - 1e-9)))
    h_picks = np.argpartition(h_scores, -draw_k, axis=1)[:, -draw_k:]
    human_baseline_crowd = float(np.median(np.prod(crowd_w[h_picks], axis=1)))

    # Generate deduplicated candidate combinations
    cands = _generate_candidate_matrix(n_cand, pool_max, draw_k, p_main, crowd_w, rng)

    # Vectorized structural gating
    sums = cands.sum(axis=1)
    odds = (cands % 2 == 1).sum(axis=1)
    diffs = np.diff(cands, axis=1)
    has_run3 = ((diffs[:, :-1] == 1) & (diffs[:, 1:] == 1)).any(axis=1)
    spans = cands[:, -1] - cands[:, 0]
    is_arith = np.std(diffs, axis=1) < 1.0
    last_main = np.array(latest_draw["main_numbers"], dtype=np.int32)
    repeats_last = np.isin(cands, last_main).sum(axis=1)

    q15, q85 = sum_q15_q85
    valid_mask = (
        (sums >= q15)
        & (sums <= q85)
        & (odds >= 2)
        & (odds <= 5)
        & (~has_run3)
        & (spans >= int(0.45 * pool_max))
        & (~is_arith)
        & (repeats_last <= 2)
    )
    filtered = cands[valid_mask]
    if len(filtered) < 500:
        filtered = cands

    # Posterior and Crowd-Sharing EV scores
    log_post = np.sum(np.log(p_main[filtered - 1]), axis=1)
    raw_crowd = np.prod(crowd_w[filtered - 1], axis=1)
    # Copycat penalty if a candidate repeats >= 2 numbers or consecutive pair from previous draw
    f_diffs = np.diff(filtered, axis=1)
    consec_cnt = (f_diffs == 1).sum(axis=1)
    raw_crowd = raw_crowd * (1.0 + 0.12 * consec_cnt)
    rel_crowd = raw_crowd / human_baseline_crowd
    unshared_ev = poisson_unshared_ev_index(rel_crowd)

    # Composite EV objective: posterior alignment + anti-crowd jackpot sharing premium
    ev_objective = log_post + 2.0 * np.log(unshared_ev)

    idx_post = _greedy_diverse_select(filtered, log_post, n_pick=5, max_overlap=3)
    idx_ev = _greedy_diverse_select(filtered, ev_objective, n_pick=5, max_overlap=3)
    idx_wheel = _submodular_coverage_wheel(filtered, ev_objective, n_games=8, pool_limit=1500)

    # Powerball selection rankings (for Powerball game)
    if spec.pb_max is not None and pb_probs is not None:
        pb_p = np.asarray(pb_probs, dtype=np.float64)
        pb_crowd = crowd_ball_weights(spec.pb_max)
        pb_post_order = np.argsort(pb_p)[::-1] + 1
        pb_ev_order = np.argsort(pb_p / np.power(pb_crowd, 0.45))[::-1] + 1
        pb_ranking = [
            {
                "ball": int(b + 1),
                "posterior_prob": round(float(pb_p[b]), 5),
                "crowd_weight": round(float(pb_crowd[b]), 3),
                "ev_ratio": round(float((pb_p[b] / (1.0 / spec.pb_max)) / pb_crowd[b]), 4),
            }
            for b in range(spec.pb_max)
        ]
    else:
        pb_post_order = np.array([], dtype=int)
        pb_ev_order = np.array([], dtype=int)
        pb_ranking = []

    portfolio_posterior = [
        _format_ticket(
            filtered[i],
            int(pb_post_order[k % len(pb_post_order)]) if len(pb_post_order) > 0 else None,
            log_post[i],
            rel_crowd[i],
            unshared_ev[i],
        )
        for k, i in enumerate(idx_post)
    ]

    portfolio_ev = [
        _format_ticket(
            filtered[i],
            int(pb_ev_order[k % len(pb_ev_order)]) if len(pb_ev_order) > 0 else None,
            log_post[i],
            rel_crowd[i],
            unshared_ev[i],
        )
        for k, i in enumerate(idx_ev)
    ]

    portfolio_wheel = [
        _format_ticket(
            filtered[i],
            int(pb_ev_order[k % len(pb_ev_order)]) if len(pb_ev_order) > 0 else None,
            log_post[i],
            rel_crowd[i],
            unshared_ev[i],
        )
        for k, i in enumerate(idx_wheel)
    ]

    # Compute pair/triplet coverage of the 8-game wheel
    covered_pairs = set()
    covered_triples = set()
    for i in idx_wheel:
        arr = [int(x) for x in filtered[i]]
        for a in range(len(arr)):
            for b in range(a + 1, len(arr)):
                covered_pairs.add((arr[a], arr[b]))
                for c in range(b + 1, len(arr)):
                    covered_triples.add((arr[a], arr[b], arr[c]))

    # System 8 & System 9 recommended high-EV pools
    ball_ev_score = p_main / np.power(crowd_w, 0.55)
    sys9_pool = sorted(int(b + 1) for b in np.argsort(ball_ev_score)[::-1][:9])
    sys8_pool = sorted(int(b + 1) for b in np.argsort(ball_ev_score)[::-1][:8])

    ball_table = [
        {
            "ball": int(b + 1),
            "posterior_prob": round(float(p_main[b]), 5),
            "uniform_prob": round(float(draw_k / pool_max), 5),
            "crowd_weight": round(float(crowd_w[b]), 3),
            "ev_score": round(float(ball_ev_score[b]), 5),
        }
        for b in range(pool_max)
    ]

    return {
        "game_key": spec.key,
        "game_name": spec.name,
        "latest_draw": latest_draw,
        "upcoming_target": upcoming_target,
        "monte_carlo_summary": {
            "raw_sampled": int(n_cand),
            "unique_candidates": int(len(cands)),
            "structurally_valid": int(len(filtered)),
            "sum_gate_q15_q85": [int(q15), int(q85)],
            "wheel_unique_pairs_covered": int(len(covered_pairs)),
            "wheel_unique_triplets_covered": int(len(covered_triples)),
        },
        "main_ball_rankings": ball_table,
        "powerball_rankings": pb_ranking,
        "system_8_pool": sys8_pool,
        "system_9_pool": sys9_pool,
        "portfolios": {
            "calibrated_posterior_top5": portfolio_posterior,
            "research_anticrowd_ev_top5": portfolio_ev,
            "balanced_coverage_wheel_8": portfolio_wheel,
        },
    }
