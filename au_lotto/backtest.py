"""Rigorous chronological out-of-sample evaluation, bootstrap 95% CIs, confusion matrices, and slice analysis."""

from __future__ import annotations

from typing import Any

import numpy as np
from sklearn.metrics import average_precision_score, brier_score_loss, confusion_matrix, roc_auc_score

from .config import RANDOM_SEED
from .features import CausalDataset
from .models import ModelBenchmarkArtifacts, compute_loss_for_probs


def _draw_wise_loss_vector(probs: np.ndarray, y_true: np.ndarray, draw_k: int) -> np.ndarray:
    """Compute per-draw Log-Loss vector for paired bootstrap resampling."""
    eps = 1e-12
    p = np.clip(probs, eps, 1.0 - eps)
    if draw_k == 1:
        p_norm = p / np.sum(p, axis=1, keepdims=True)
        return -np.sum(y_true * np.log(np.clip(p_norm, eps, 1.0)), axis=1)
    return -np.mean(y_true * np.log(p) + (1.0 - y_true) * np.log(1.0 - p), axis=1)


def _mean_top_k_hits(probs: np.ndarray, y_true: np.ndarray, draw_k: int) -> float:
    """Average hits achieved when picking the top draw_k highest-probability balls per draw."""
    top_idx = np.argsort(probs, axis=1)[:, -draw_k:]
    rows = np.arange(len(probs))[:, None]
    return float(np.mean(np.sum(y_true[rows, top_idx], axis=1)))


def _top_k_confusion(probs: np.ndarray, y_true: np.ndarray, draw_k: int) -> dict[str, int]:
    """Binary confusion matrix treating top draw_k ranked balls per draw as predicted positives."""
    preds = np.zeros_like(y_true, dtype=int)
    top_idx = np.argsort(probs, axis=1)[:, -draw_k:]
    rows = np.arange(len(probs))[:, None]
    preds[rows, top_idx] = 1
    tn, fp, fn, tp = confusion_matrix(y_true.reshape(-1), preds.reshape(-1), labels=[0, 1]).ravel()
    return {"tn": int(tn), "fp": int(fp), "fn": int(fn), "tp": int(tp)}


def _calibration_bins(probs: np.ndarray, y_true: np.ndarray, n_bins: int = 8) -> list[dict[str, Any]]:
    """Compute quantile-spaced calibration curve bins for reliability plotting."""
    p_flat = probs.reshape(-1)
    y_flat = y_true.reshape(-1)
    quantiles = np.linspace(0.0, 1.0, n_bins + 1)
    edges = np.quantile(p_flat, quantiles)
    bins: list[dict[str, Any]] = []
    for i in range(n_bins):
        lo, hi = edges[i], edges[i + 1]
        if i == n_bins - 1:
            mask = (p_flat >= lo) & (p_flat <= hi)
        else:
            mask = (p_flat >= lo) & (p_flat < hi)
        if np.sum(mask) > 0:
            bins.append(
                {
                    "mean_pred": round(float(np.mean(p_flat[mask])), 5),
                    "mean_obs": round(float(np.mean(y_flat[mask])), 5),
                    "count": int(np.sum(mask)),
                }
            )
    return bins


def _bootstrap_loss_diff_ci(
    model_losses: np.ndarray,
    base_losses: np.ndarray,
    n_boot: int = 1000,
) -> tuple[float, float, float]:
    """Paired bootstrap 95% CI for mean(model_loss - uniform_baseline_loss)."""
    rng = np.random.default_rng(RANDOM_SEED)
    diff = model_losses - base_losses
    n = len(diff)
    idx = rng.integers(0, n, size=(n_boot, n))
    boot_means = diff[idx].mean(axis=1)
    return (
        round(float(diff.mean()), 6),
        round(float(np.quantile(boot_means, 0.025)), 6),
        round(float(np.quantile(boot_means, 0.975)), 6),
    )


def evaluate_models(dataset: CausalDataset, artifacts: ModelBenchmarkArtifacts) -> dict[str, Any]:
    """Evaluate all benchmarked models on validation and untouched test splits."""
    y_val = dataset.y[dataset.val_idx]
    y_test = dataset.y[dataset.test_idx]
    uniform_test_losses = _draw_wise_loss_vector(
        artifacts.test_probs["UniformBaseline"], y_test, dataset.draw_k
    )
    uniform_hits_expected = (dataset.draw_k * dataset.draw_k) / float(dataset.pool_max)

    # Slice masks on test: Birthday balls (1..31) vs High Pool balls (32..M) if M > 31
    ball_ids = np.arange(1, dataset.pool_max + 1)
    birthday_mask = ball_ids <= 31
    high_mask = ball_ids > 31

    metrics_table: list[dict[str, Any]] = []
    calibration_curves: dict[str, list[dict[str, Any]]] = {}
    confusion_matrices: dict[str, dict[str, int]] = {}
    slice_analysis: dict[str, dict[str, float]] = {}

    for name in artifacts.model_names:
        p_val = artifacts.val_probs[name]
        p_test = artifacts.test_probs[name]

        val_loss = compute_loss_for_probs(p_val, y_val, dataset.draw_k)
        test_loss = compute_loss_for_probs(p_test, y_test, dataset.draw_k)
        brier_test = float(brier_score_loss(y_test.reshape(-1), p_test.reshape(-1)))

        if np.std(p_test) > 1e-12:
            roc_auc = float(roc_auc_score(y_test.reshape(-1), p_test.reshape(-1)))
            pr_auc = float(average_precision_score(y_test.reshape(-1), p_test.reshape(-1)))
        else:
            roc_auc = 0.5
            pr_auc = float(np.mean(y_test))

        hits_top_k = _mean_top_k_hits(p_test, y_test, dataset.draw_k)
        test_losses_vec = _draw_wise_loss_vector(p_test, y_test, dataset.draw_k)
        diff_mean, diff_lo, diff_hi = _bootstrap_loss_diff_ci(test_losses_vec, uniform_test_losses, n_boot=1000)

        metrics_table.append(
            {
                "model": name,
                "val_log_loss": round(val_loss, 6),
                "test_log_loss": round(test_loss, 6),
                "loss_diff_vs_uniform": diff_mean,
                "loss_diff_ci95": [diff_lo, diff_hi],
                "test_brier": round(brier_test, 6),
                "test_roc_auc": round(roc_auc, 4),
                "test_pr_auc": round(pr_auc, 4),
                "mean_top_k_hits": round(hits_top_k, 4),
                "expected_uniform_hits": round(uniform_hits_expected, 4),
            }
        )

        confusion_matrices[name] = _top_k_confusion(p_test, y_test, dataset.draw_k)
        calibration_curves[name] = _calibration_bins(p_test, y_test, n_bins=8)

        # Slice error analysis (mean Brier on Birthday balls 1..31 vs High balls 32..M)
        bday_brier = float(brier_score_loss(y_test[:, birthday_mask].reshape(-1), p_test[:, birthday_mask].reshape(-1)))
        slice_entry = {"birthday_1_31_brier": round(bday_brier, 6)}
        if np.any(high_mask):
            hi_brier = float(brier_score_loss(y_test[:, high_mask].reshape(-1), p_test[:, high_mask].reshape(-1)))
            slice_entry["high_pool_32plus_brier"] = round(hi_brier, 6)
        slice_analysis[name] = slice_entry

    return {
        "game_key": dataset.game_key,
        "pool_max": int(dataset.pool_max),
        "draw_k": int(dataset.draw_k),
        "split_sizes": {
            "train_draws": int(len(dataset.train_idx)),
            "val_draws": int(len(dataset.val_idx)),
            "test_draws": int(len(dataset.test_idx)),
            "train_ball_rows": int(len(dataset.train_idx) * dataset.pool_max),
            "val_ball_rows": int(len(dataset.val_idx) * dataset.pool_max),
            "test_ball_rows": int(len(dataset.test_idx) * dataset.pool_max),
            "feature_null_count": int(dataset.null_count),
        },
        "device_used": artifacts.device_used,
        "ensemble_weights": artifacts.ensemble_weights,
        "selected_hyperparams": artifacts.selected_hyperparams,
        "metrics_table": metrics_table,
        "confusion_matrices": confusion_matrices,
        "calibration_curves": calibration_curves,
        "slice_analysis": slice_analysis,
    }
