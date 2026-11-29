"""Strict causal feature engineering and chronological splitting for lottery modeling."""

from __future__ import annotations

import datetime as dt
import math
from dataclasses import dataclass
from typing import Any

import numpy as np
import pandas as pd
from sklearn.preprocessing import StandardScaler

from .config import WARMUP_DRAWS, GameSpec

FEATURE_NAMES: tuple[str, ...] = (
    "cum_freq",
    "roll_10",
    "roll_25",
    "roll_50",
    "ewma_fast",
    "ewma_slow",
    "momentum",
    "gap",
    "survival_prob",
    "lag_1",
    "lag_2",
    "pair_context",
    "barrel10_roll_25",
    "sin_woy",
    "cos_woy",
)


@dataclass
class CausalDataset:
    """Container holding strictly causal per-ball features, targets, and chronological splits."""

    game_key: str
    pool_max: int
    draw_k: int
    feature_names: tuple[str, ...]
    draw_numbers: np.ndarray  # (T_eval,)
    draw_dates: list[str]
    x_raw: np.ndarray  # (T_eval, pool_max, n_features)
    y: np.ndarray  # (T_eval, pool_max)
    counts_prior: np.ndarray  # (T_eval, pool_max) cumulative counts before t
    barrel10_prior: np.ndarray  # (T_eval, pool_max) cumulative 10-ball barrel counts before t
    prior_draws_seen: np.ndarray  # (T_eval,)
    seq_windows: np.ndarray  # (T_eval, seq_len, pool_max)
    seq_calendar: np.ndarray  # (T_eval, 2)
    train_idx: np.ndarray
    val_idx: np.ndarray
    test_idx: np.ndarray
    next_draw_x_raw: np.ndarray  # (1, pool_max, n_features)
    next_counts_prior: np.ndarray  # (pool_max,)
    next_barrel10_prior: np.ndarray  # (pool_max,)
    next_prior_draws_seen: int
    next_seq_window: np.ndarray  # (1, seq_len, pool_max)
    next_seq_calendar: np.ndarray  # (1, 2)
    null_count: int
    supp_k: int = 0


def _calendar_sin_cos(date_str: str) -> tuple[float, float]:
    """Compute cyclical week-of-year sin/cos encodings from ISO date."""
    d = dt.date.fromisoformat(date_str)
    woy = d.isocalendar().week
    angle = 2.0 * math.pi * (woy / 52.0)
    return math.sin(angle), math.cos(angle)


def _compute_feature_row_at_step(
    t: int,
    main_mat: np.ndarray,
    barrel10_mat: np.ndarray | None,
    cum_counts: np.ndarray,
    ewma_fast: np.ndarray,
    ewma_slow: np.ndarray,
    last_seen: np.ndarray,
    co_mat: np.ndarray,
    date_str: str,
    pool_max: int,
    draw_k: int,
    p_prior: float,
    extra_prior_counts: np.ndarray | None = None,
    extra_prior_draws: int = 0,
) -> np.ndarray:
    """Compute strictly causal (pool_max, n_features) matrix using ONLY history < t."""
    eff_draws = t + extra_prior_draws
    eff_counts = cum_counts + (extra_prior_counts if extra_prior_counts is not None else 0.0)
    cum_freq = (eff_counts + 2.0 * p_prior) / float(eff_draws + 2.0)

    roll_10 = main_mat[max(0, t - 10) : t].mean(axis=0) if t > 0 else np.full(pool_max, p_prior)
    roll_25 = main_mat[max(0, t - 25) : t].mean(axis=0) if t > 0 else np.full(pool_max, p_prior)
    roll_50 = main_mat[max(0, t - 50) : t].mean(axis=0) if t > 0 else np.full(pool_max, p_prior)

    momentum = ewma_fast - ewma_slow
    gap = np.where(last_seen >= 0, t - last_seen, t + 1).astype(float)
    survival_prob = 1.0 - np.power(1.0 - p_prior, gap)

    lag_1 = main_mat[t - 1] if t >= 1 else np.zeros(pool_max, dtype=float)
    lag_2 = main_mat[t - 2] if t >= 2 else np.zeros(pool_max, dtype=float)

    if t >= 5 and lag_1.sum() > 0:
        # Causal pair lift with balls drawn at t-1
        p_pair = (draw_k * (draw_k - 1)) / float(pool_max * (pool_max - 1)) if draw_k > 1 else 0.0
        if p_pair > 0:
            exp_pair = max(1.0, t * p_pair)
            active_prev = np.where(lag_1 > 0.5)[0]
            pair_context = np.mean((co_mat[:, active_prev] - exp_pair) / math.sqrt(exp_pair), axis=1)
        else:
            pair_context = np.zeros(pool_max, dtype=float)
    else:
        pair_context = np.zeros(pool_max, dtype=float)

    if barrel10_mat is not None and t > 0:
        b10_roll_25 = barrel10_mat[max(0, t - 25) : t].mean(axis=0)
    else:
        b10_roll_25 = np.zeros(pool_max, dtype=float)

    sin_w, cos_w = _calendar_sin_cos(date_str)
    sin_col = np.full(pool_max, sin_w, dtype=float)
    cos_col = np.full(pool_max, cos_w, dtype=float)

    return np.column_stack(
        [
            cum_freq,
            roll_10,
            roll_25,
            roll_50,
            ewma_fast.copy(),
            ewma_slow.copy(),
            momentum,
            gap,
            survival_prob,
            lag_1,
            lag_2,
            pair_context,
            b10_roll_25,
            sin_col,
            cos_col,
        ]
    )


def build_causal_dataset(
    df_modern: pd.DataFrame,
    spec: GameSpec,
    target_mode: str = "main",
    next_draw_date: str | None = None,
    warmup: int = WARMUP_DRAWS,
    seq_len: int = 16,
    extra_prior_counts: np.ndarray | None = None,
    extra_prior_draws: int = 0,
) -> CausalDataset:
    """Construct strictly causal feature tensors and chronological 70/15/15 splits."""
    if target_mode == "powerball":
        if spec.pb_max is None:
            raise ValueError("Powerball target_mode only valid for Powerball game.")
        pool_max = spec.pb_max
        draw_k = 1
        draws = [(int(pb),) for pb in df_modern["powerball"].tolist()]
        barrel10_mat = None
    elif target_mode == "main":
        pool_max = spec.main_max
        draw_k = spec.main_count
        draws = df_modern["main_numbers"].tolist()
        if spec.supp_count > 0:
            barrel10_draws = [tuple(sorted(m + s)) for m, s in zip(df_modern["main_numbers"], df_modern["supp_numbers"])]
            barrel10_mat = np.zeros((len(df_modern), pool_max), dtype=float)
            for idx, b_tuple in enumerate(barrel10_draws):
                for b in b_tuple:
                    barrel10_mat[idx, b - 1] = 1.0
        else:
            barrel10_mat = None
    else:
        raise ValueError(f"Unsupported target_mode: {target_mode}")

    n_total = len(df_modern)
    if n_total <= warmup + 15:
        raise ValueError(f"Insufficient draws ({n_total}) for warmup={warmup}.")

    mat = np.zeros((n_total, pool_max), dtype=float)
    for idx, b_tuple in enumerate(draws):
        for b in b_tuple:
            mat[idx, b - 1] = 1.0

    p_prior = draw_k / float(pool_max)
    cum_counts = np.zeros(pool_max, dtype=float)
    cum_b10_counts = np.zeros(pool_max, dtype=float)
    ewma_fast = np.full(pool_max, p_prior, dtype=float)
    ewma_slow = np.full(pool_max, p_prior, dtype=float)
    last_seen = np.full(pool_max, -1, dtype=int)
    co_mat = np.zeros((pool_max, pool_max), dtype=float)

    eval_x: list[np.ndarray] = []
    eval_y: list[np.ndarray] = []
    eval_counts_prior: list[np.ndarray] = []
    eval_b10_prior: list[np.ndarray] = []
    eval_draws_seen: list[int] = []
    eval_seq: list[np.ndarray] = []
    eval_cal: list[tuple[float, float]] = []
    eval_draw_nums: list[int] = []
    eval_dates: list[str] = []

    dates_list = df_modern["draw_date"].astype(str).tolist()
    draw_nums_list = df_modern["draw_number"].astype(int).tolist()

    for t in range(n_total):
        if t >= warmup:
            feat_t = _compute_feature_row_at_step(
                t=t,
                main_mat=mat,
                barrel10_mat=barrel10_mat,
                cum_counts=cum_counts,
                ewma_fast=ewma_fast,
                ewma_slow=ewma_slow,
                last_seen=last_seen,
                co_mat=co_mat,
                date_str=dates_list[t],
                pool_max=pool_max,
                draw_k=draw_k,
                p_prior=p_prior,
                extra_prior_counts=extra_prior_counts,
                extra_prior_draws=extra_prior_draws,
            )
            eval_x.append(feat_t)
            eval_y.append(mat[t].copy())
            eval_counts_prior.append(cum_counts.copy() + (extra_prior_counts if extra_prior_counts is not None else 0.0))
            eval_b10_prior.append(cum_b10_counts.copy())
            eval_draws_seen.append(t + extra_prior_draws)
            eval_seq.append(mat[t - seq_len : t].copy())
            eval_cal.append(_calendar_sin_cos(dates_list[t]))
            eval_draw_nums.append(draw_nums_list[t])
            eval_dates.append(dates_list[t])

        # Strictly update running state AFTER emitting causal features for t
        y_t = mat[t]
        cum_counts += y_t
        if barrel10_mat is not None:
            cum_b10_counts += barrel10_mat[t]
        ewma_fast = 0.12 * y_t + 0.88 * ewma_fast
        ewma_slow = 0.03 * y_t + 0.97 * ewma_slow
        seen_idx = np.where(y_t > 0.5)[0]
        last_seen[seen_idx] = t
        co_mat += np.outer(y_t, y_t)

    # Upcoming target draw feature vector strictly from 0..n_total-1
    upcoming_date = next_draw_date or dates_list[-1]
    next_x = _compute_feature_row_at_step(
        t=n_total,
        main_mat=mat,
        barrel10_mat=barrel10_mat,
        cum_counts=cum_counts,
        ewma_fast=ewma_fast,
        ewma_slow=ewma_slow,
        last_seen=last_seen,
        co_mat=co_mat,
        date_str=upcoming_date,
        pool_max=pool_max,
        draw_k=draw_k,
        p_prior=p_prior,
        extra_prior_counts=extra_prior_counts,
        extra_prior_draws=extra_prior_draws,
    )

    x_arr = np.stack(eval_x, axis=0)
    y_arr = np.stack(eval_y, axis=0)
    null_count = int(np.isnan(x_arr).sum() + np.isnan(next_x).sum())

    t_eval = len(eval_x)
    n_train = int(round(0.70 * t_eval))
    n_val = int(round(0.15 * t_eval))
    train_idx = np.arange(0, n_train, dtype=int)
    val_idx = np.arange(n_train, n_train + n_val, dtype=int)
    test_idx = np.arange(n_train + n_val, t_eval, dtype=int)

    return CausalDataset(
        game_key=spec.key if target_mode == "main" else f"{spec.key}_pb",
        pool_max=pool_max,
        draw_k=draw_k,
        feature_names=FEATURE_NAMES,
        draw_numbers=np.array(eval_draw_nums, dtype=int),
        draw_dates=eval_dates,
        x_raw=x_arr,
        y=y_arr,
        counts_prior=np.stack(eval_counts_prior, axis=0),
        barrel10_prior=np.stack(eval_b10_prior, axis=0),
        prior_draws_seen=np.array(eval_draws_seen, dtype=int),
        seq_windows=np.stack(eval_seq, axis=0),
        seq_calendar=np.array(eval_cal, dtype=float),
        train_idx=train_idx,
        val_idx=val_idx,
        test_idx=test_idx,
        next_draw_x_raw=next_x[None, :, :],
        next_counts_prior=cum_counts.copy() + (extra_prior_counts if extra_prior_counts is not None else 0.0),
        next_barrel10_prior=cum_b10_counts.copy(),
        next_prior_draws_seen=n_total + extra_prior_draws,
        next_seq_window=mat[-seq_len:][None, :, :],
        next_seq_calendar=np.array([_calendar_sin_cos(upcoming_date)], dtype=float),
        null_count=null_count,
        supp_k=spec.supp_count if target_mode == "main" else 0,
    )


def scale_split_features(dataset: CausalDataset, fit_indices: np.ndarray) -> tuple[StandardScaler, np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    """Fit StandardScaler ONLY on fit_indices (never val/test), then transform all splits."""
    n_feat = dataset.x_raw.shape[-1]
    scaler = StandardScaler()
    scaler.fit(dataset.x_raw[fit_indices].reshape(-1, n_feat))

    def _tx(arr: np.ndarray) -> np.ndarray:
        shape = arr.shape
        return scaler.transform(arr.reshape(-1, n_feat)).reshape(shape)

    return (
        scaler,
        _tx(dataset.x_raw[dataset.train_idx]),
        _tx(dataset.x_raw[dataset.val_idx]),
        _tx(dataset.x_raw[dataset.test_idx]),
        _tx(dataset.next_draw_x_raw),
    )
