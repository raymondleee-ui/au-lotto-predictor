"""Five-model ML/PyTorch benchmark suite plus calibrated convex stacking ensemble."""

from __future__ import annotations

import math
from dataclasses import dataclass
from typing import Any

import numpy as np
import torch
import torch.nn as nn
from scipy.optimize import minimize
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.linear_model import LogisticRegression

from .config import RANDOM_SEED
from .features import CausalDataset, scale_split_features


def set_reproducible_seeds(seed: int = RANDOM_SEED) -> None:
    """Fix NumPy and PyTorch seeds for deterministic benchmarking."""
    np.random.seed(seed)
    torch.manual_seed(seed)
    if torch.cuda.is_available():
        torch.cuda.manual_seed_all(seed)


def get_compute_device() -> torch.device:
    """Select CUDA GPU if available, otherwise CPU."""
    return torch.device("cuda" if torch.cuda.is_available() else "cpu")


def renormalize_draw_probs(probs: np.ndarray, draw_k: int, eps: float = 1e-6) -> np.ndarray:
    """Project per-draw ball probabilities onto valid (0,1) bounds with row sum == draw_k."""
    p = np.clip(np.asarray(probs, dtype=np.float64), eps, 1.0 - eps)
    if draw_k == 1:
        row_sums = np.sum(p, axis=1, keepdims=True)
        return np.clip(p / np.maximum(row_sums, eps), eps, 1.0 - eps)

    for _ in range(4):
        row_sums = np.sum(p, axis=1, keepdims=True)
        p = p * (float(draw_k) / np.maximum(row_sums, eps))
        p = np.clip(p, eps, 1.0 - eps)
    # Final exact normalization if any tiny drift remains
    row_sums = np.sum(p, axis=1, keepdims=True)
    return np.clip(p * (float(draw_k) / np.maximum(row_sums, eps)), eps, 1.0 - eps)


def compute_loss_for_probs(probs: np.ndarray, y_true: np.ndarray, draw_k: int) -> float:
    """Compute per-ball BCE Log-Loss (main) or per-draw categorical Cross-Entropy (PB)."""
    eps = 1e-12
    p = np.clip(probs, eps, 1.0 - eps)
    if draw_k == 1:
        # Categorical cross-entropy over the 20-ball Powerball barrel
        p_norm = p / np.sum(p, axis=1, keepdims=True)
        return float(-np.mean(np.sum(y_true * np.log(np.clip(p_norm, eps, 1.0)), axis=1)))
    return float(-np.mean(y_true * np.log(p) + (1.0 - y_true) * np.log(1.0 - p)))


def _probs_to_logits(probs: np.ndarray) -> np.ndarray:
    """Numerically stable logit transform."""
    p = np.clip(probs, 1e-6, 1.0 - 1e-6)
    return np.log(p / (1.0 - p))


def _logits_to_probs(logits: np.ndarray, draw_k: int) -> np.ndarray:
    """Convert raw logits to normalized draw probabilities."""
    if draw_k == 1:
        shifted = logits - np.max(logits, axis=1, keepdims=True)
        exps = np.exp(shifted)
        return np.clip(exps / np.sum(exps, axis=1, keepdims=True), 1e-6, 1.0 - 1e-6)
    sig = 1.0 / (1.0 + np.exp(-np.clip(logits, -20.0, 20.0)))
    return renormalize_draw_probs(sig, draw_k)


class DeepSetTransformerNet(nn.Module):
    """Sequence Transformer predicting next-draw ball logits from prior multi-hot windows."""

    def __init__(self, pool_max: int, seq_len: int = 16, d_model: int = 48, nhead: int = 4) -> None:
        super().__init__()
        self.input_proj = nn.Sequential(
            nn.Linear(pool_max, d_model),
            nn.LayerNorm(d_model),
            nn.GELU(),
        )
        self.pos_emb = nn.Parameter(torch.randn(1, seq_len, d_model) * 0.02)
        encoder_layer = nn.TransformerEncoderLayer(
            d_model=d_model,
            nhead=nhead,
            dim_feedforward=d_model * 2,
            dropout=0.30,
            activation="gelu",
            batch_first=True,
        )
        self.encoder = nn.TransformerEncoder(encoder_layer, num_layers=2)
        self.cal_proj = nn.Linear(2, 16)
        self.head = nn.Sequential(
            nn.Dropout(0.30),
            nn.Linear(d_model + 16, d_model),
            nn.GELU(),
            nn.Dropout(0.20),
            nn.Linear(d_model, pool_max),
        )

    def forward(self, seq_x: torch.Tensor, cal_x: torch.Tensor) -> torch.Tensor:
        h = self.input_proj(seq_x) + self.pos_emb[:, : seq_x.size(1), :]
        h = self.encoder(h)
        pooled = h[:, -1, :]
        cal_feat = torch.relu(self.cal_proj(cal_x))
        return self.head(torch.cat([pooled, cal_feat], dim=-1))


@dataclass
class ModelBenchmarkArtifacts:
    """Outputs of chronological training, validation tuning, and test benchmarking."""

    model_names: list[str]
    val_probs: dict[str, np.ndarray]
    test_probs: dict[str, np.ndarray]
    upcoming_probs: dict[str, np.ndarray]
    ensemble_weights: dict[str, float]
    selected_hyperparams: dict[str, Any]
    device_used: str


def _fit_dirichlet_model(
    dataset: CausalDataset,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, dict[str, Any]]:
    """Tune Dirichlet-Multinomial concentration alpha_0 (and barrel10 prior if Oz Lotto) on val."""
    p_prior = dataset.draw_k / float(dataset.pool_max)
    alphas = [10.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1000.0, 5000.0]

    candidate_sources: list[tuple[str, np.ndarray, np.ndarray, np.ndarray]] = [
        ("main_counts", dataset.counts_prior, dataset.prior_draws_seen, dataset.next_counts_prior)
    ]
    if dataset.barrel10_prior.sum() > 0:
        # Scale full barrel counts (main + supp) to match main-draw expected rate
        b_scale = dataset.draw_k / float(dataset.draw_k + max(dataset.supp_k, 1))
        candidate_sources.append(
            (
                "barrel10_counts",
                dataset.barrel10_prior * b_scale,
                dataset.prior_draws_seen,
                dataset.next_barrel10_prior * b_scale,
            )
        )

    best_loss = float("inf")
    best_cfg: dict[str, Any] = {"alpha_0": 500.0, "source": "main_counts"}
    best_arrays = (None, None, None)

    for src_name, counts_all, seen_all, next_counts in candidate_sources:
        for alpha_0 in alphas:
            def _eval_split(idx: np.ndarray) -> np.ndarray:
                c = counts_all[idx]
                n = seen_all[idx, None]
                raw = (c + alpha_0 * p_prior) / np.maximum(n + alpha_0, 1.0)
                return renormalize_draw_probs(raw, dataset.draw_k)

            val_p = _eval_split(dataset.val_idx)
            loss = compute_loss_for_probs(val_p, dataset.y[dataset.val_idx], dataset.draw_k)
            if loss < best_loss:
                best_loss = loss
                best_cfg = {"alpha_0": alpha_0, "source": src_name, "val_loss": round(loss, 6)}
                test_p = _eval_split(dataset.test_idx)
                next_raw = (next_counts[None, :] + alpha_0 * p_prior) / float(dataset.next_prior_draws_seen + alpha_0)
                next_p = renormalize_draw_probs(next_raw, dataset.draw_k)
                best_arrays = (val_p, test_p, next_p)

    return best_arrays[0], best_arrays[1], best_arrays[2], best_cfg


def _fit_logistic_model(
    dataset: CausalDataset,
    x_tr: np.ndarray,
    x_va: np.ndarray,
    x_te: np.ndarray,
    x_full: np.ndarray,
    x_next_full: np.ndarray,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, dict[str, Any]]:
    """Tune L2-regularized LogisticRegression C on val, then refit full history for upcoming draw."""
    y_tr = dataset.y[dataset.train_idx].reshape(-1)
    y_va = dataset.y[dataset.val_idx]
    y_te = dataset.y[dataset.test_idx]
    n_feat = dataset.x_raw.shape[-1]

    c_grid = [1e-4, 1e-3, 1e-2, 0.1, 1.0]
    best_loss = float("inf")
    best_c = 1e-3
    best_val_p = None
    best_test_p = None

    for c_val in c_grid:
        clf = LogisticRegression(C=c_val, solver="lbfgs", max_iter=1000, random_state=RANDOM_SEED)
        clf.fit(x_tr.reshape(-1, n_feat), y_tr)
        val_raw = clf.predict_proba(x_va.reshape(-1, n_feat))[:, 1].reshape(len(dataset.val_idx), dataset.pool_max)
        val_p = renormalize_draw_probs(val_raw, dataset.draw_k)
        loss = compute_loss_for_probs(val_p, y_va, dataset.draw_k)
        if loss < best_loss:
            best_loss = loss
            best_c = c_val
            best_val_p = val_p
            test_raw = clf.predict_proba(x_te.reshape(-1, n_feat))[:, 1].reshape(len(dataset.test_idx), dataset.pool_max)
            best_test_p = renormalize_draw_probs(test_raw, dataset.draw_k)

    # Refit on full history (all eval draws) using scaler fit on full eval draws
    y_full = dataset.y.reshape(-1)
    clf_full = LogisticRegression(C=best_c, solver="lbfgs", max_iter=1000, random_state=RANDOM_SEED)
    clf_full.fit(x_full.reshape(-1, n_feat), y_full)
    next_raw = clf_full.predict_proba(x_next_full.reshape(-1, n_feat))[:, 1].reshape(1, dataset.pool_max)
    next_p = renormalize_draw_probs(next_raw, dataset.draw_k)

    return best_val_p, best_test_p, next_p, {"C": best_c, "val_loss": round(best_loss, 6)}


def _calibrate_probs_on_val(
    val_logits: np.ndarray,
    test_logits: np.ndarray,
    next_logits: np.ndarray,
    y_val: np.ndarray,
    draw_k: int,
    pool_max: int,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, dict[str, float]]:
    """Tune logit temperature tau and uniform shrinkage lambda on validation set."""
    p_unif = draw_k / float(pool_max)
    best_loss = float("inf")
    best_tau = 1.0
    best_lam = 0.0
    best_val_p = None
    best_test_p = None
    best_next_p = None

    for tau in [1.0, 2.0, 4.0, 8.0, 16.0]:
        p_va_base = _logits_to_probs(val_logits / tau, draw_k)
        for lam in [0.0, 0.25, 0.50, 0.75, 0.90, 0.98]:
            p_va = renormalize_draw_probs((1.0 - lam) * p_va_base + lam * p_unif, draw_k)
            loss = compute_loss_for_probs(p_va, y_val, draw_k)
            if loss < best_loss:
                best_loss = loss
                best_tau = tau
                best_lam = lam
                best_val_p = p_va
                p_te_base = _logits_to_probs(test_logits / tau, draw_k)
                best_test_p = renormalize_draw_probs((1.0 - lam) * p_te_base + lam * p_unif, draw_k)
                p_nx_base = _logits_to_probs(next_logits / tau, draw_k)
                best_next_p = renormalize_draw_probs((1.0 - lam) * p_nx_base + lam * p_unif, draw_k)

    return best_val_p, best_test_p, best_next_p, {
        "temperature": best_tau,
        "uniform_shrink": best_lam,
        "val_loss": round(best_loss, 6),
    }


def _fit_gbdt_model(
    dataset: CausalDataset,
    x_tr: np.ndarray,
    x_va: np.ndarray,
    x_te: np.ndarray,
    x_full: np.ndarray,
    x_next_full: np.ndarray,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, dict[str, Any]]:
    """Train regularized HistGradientBoostingClassifier with validation logit calibration."""
    n_feat = dataset.x_raw.shape[-1]
    y_tr = dataset.y[dataset.train_idx].reshape(-1)
    y_va = dataset.y[dataset.val_idx]

    gbdt = HistGradientBoostingClassifier(
        max_depth=2,
        min_samples_leaf=40,
        l2_regularization=20.0,
        learning_rate=0.02,
        max_iter=150,
        early_stopping=True,
        random_state=RANDOM_SEED,
    )
    gbdt.fit(x_tr.reshape(-1, n_feat), y_tr)

    va_raw = gbdt.predict_proba(x_va.reshape(-1, n_feat))[:, 1].reshape(len(dataset.val_idx), dataset.pool_max)
    te_raw = gbdt.predict_proba(x_te.reshape(-1, n_feat))[:, 1].reshape(len(dataset.test_idx), dataset.pool_max)

    # Full-history refit for upcoming prediction
    gbdt_full = HistGradientBoostingClassifier(
        max_depth=2,
        min_samples_leaf=40,
        l2_regularization=20.0,
        learning_rate=0.02,
        max_iter=150,
        early_stopping=True,
        random_state=RANDOM_SEED,
    )
    gbdt_full.fit(x_full.reshape(-1, n_feat), dataset.y.reshape(-1))
    nx_raw = gbdt_full.predict_proba(x_next_full.reshape(-1, n_feat))[:, 1].reshape(1, dataset.pool_max)

    val_p, test_p, next_p, cal_cfg = _calibrate_probs_on_val(
        _probs_to_logits(va_raw),
        _probs_to_logits(te_raw),
        _probs_to_logits(nx_raw),
        y_va,
        dataset.draw_k,
        dataset.pool_max,
    )
    return val_p, test_p, next_p, cal_cfg


def _train_transformer_once(
    seq_tr: np.ndarray,
    cal_tr: np.ndarray,
    y_tr: np.ndarray,
    seq_val: np.ndarray | None,
    cal_val: np.ndarray | None,
    y_val: np.ndarray | None,
    pool_max: int,
    draw_k: int,
    device: torch.device,
    max_epochs: int = 35,
) -> tuple[DeepSetTransformerNet, int]:
    """Train DeepSetTransformer with AdamW and optional validation early stopping."""
    set_reproducible_seeds(RANDOM_SEED)
    model = DeepSetTransformerNet(pool_max=pool_max, seq_len=seq_tr.shape[1]).to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=1e-3, weight_decay=2e-2)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=max_epochs)
    criterion = nn.CrossEntropyLoss() if draw_k == 1 else nn.BCEWithLogitsLoss()

    x_t = torch.tensor(seq_tr, dtype=torch.float32, device=device)
    c_t = torch.tensor(cal_tr, dtype=torch.float32, device=device)
    if draw_k == 1:
        y_t = torch.tensor(np.argmax(y_tr, axis=1), dtype=torch.long, device=device)
    else:
        y_t = torch.tensor(y_tr, dtype=torch.float32, device=device)

    best_state = {k: v.detach().cpu().clone() for k, v in model.state_dict().items()}
    best_val_loss = float("inf")
    best_epoch = max_epochs

    batch_size = min(64, len(seq_tr))
    n_samples = len(seq_tr)

    for epoch in range(1, max_epochs + 1):
        model.train()
        perm = torch.randperm(n_samples, device=device)
        for start in range(0, n_samples, batch_size):
            idx = perm[start : start + batch_size]
            optimizer.zero_grad()
            logits = model(x_t[idx], c_t[idx])
            loss = criterion(logits, y_t[idx])
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
        scheduler.step()

        if seq_val is not None and cal_val is not None and y_val is not None:
            model.eval()
            with torch.no_grad():
                vx = torch.tensor(seq_val, dtype=torch.float32, device=device)
                vc = torch.tensor(cal_val, dtype=torch.float32, device=device)
                v_logits = model(vx, vc)
                if draw_k == 1:
                    vy = torch.tensor(np.argmax(y_val, axis=1), dtype=torch.long, device=device)
                else:
                    vy = torch.tensor(y_val, dtype=torch.float32, device=device)
                v_loss = float(criterion(v_logits, vy).item())
                if v_loss < best_val_loss:
                    best_val_loss = v_loss
                    best_epoch = epoch
                    best_state = {k: v.detach().cpu().clone() for k, v in model.state_dict().items()}

    if seq_val is not None:
        model.load_state_dict({k: v.to(device) for k, v in best_state.items()})
    return model, best_epoch


def _fit_transformer_model(
    dataset: CausalDataset,
    device: torch.device,
) -> tuple[np.ndarray, np.ndarray, np.ndarray, dict[str, Any]]:
    """Fit PyTorch DeepSetTransformer on train, calibrate on val, evaluate on test, and refit for next draw."""
    tr_idx, va_idx, te_idx = dataset.train_idx, dataset.val_idx, dataset.test_idx
    model, best_epoch = _train_transformer_once(
        dataset.seq_windows[tr_idx],
        dataset.seq_calendar[tr_idx],
        dataset.y[tr_idx],
        dataset.seq_windows[va_idx],
        dataset.seq_calendar[va_idx],
        dataset.y[va_idx],
        dataset.pool_max,
        dataset.draw_k,
        device=device,
        max_epochs=35,
    )

    model.eval()
    with torch.no_grad():
        va_logits = model(
            torch.tensor(dataset.seq_windows[va_idx], dtype=torch.float32, device=device),
            torch.tensor(dataset.seq_calendar[va_idx], dtype=torch.float32, device=device),
        ).cpu().numpy()
        te_logits = model(
            torch.tensor(dataset.seq_windows[te_idx], dtype=torch.float32, device=device),
            torch.tensor(dataset.seq_calendar[te_idx], dtype=torch.float32, device=device),
        ).cpu().numpy()

    # Refit on full evaluation dataset up to best_epoch found on validation
    full_model, _ = _train_transformer_once(
        dataset.seq_windows,
        dataset.seq_calendar,
        dataset.y,
        None,
        None,
        None,
        dataset.pool_max,
        dataset.draw_k,
        device=device,
        max_epochs=max(5, best_epoch),
    )
    full_model.eval()
    with torch.no_grad():
        nx_logits = full_model(
            torch.tensor(dataset.next_seq_window, dtype=torch.float32, device=device),
            torch.tensor(dataset.next_seq_calendar, dtype=torch.float32, device=device),
        ).cpu().numpy()

    val_p, test_p, next_p, cal_cfg = _calibrate_probs_on_val(
        va_logits,
        te_logits,
        nx_logits,
        dataset.y[va_idx],
        dataset.draw_k,
        dataset.pool_max,
    )
    cal_cfg["best_epoch"] = int(best_epoch)
    return val_p, test_p, next_p, cal_cfg


def _optimize_convex_stack(
    val_preds: list[np.ndarray],
    y_val: np.ndarray,
    draw_k: int,
) -> np.ndarray:
    """Solve convex simplex optimization on validation predictions minimizing exact Log-Loss."""
    m = len(val_preds)
    stack_arr = np.stack(val_preds, axis=0)  # (M, T_val, pool_max)

    def _obj(weights: np.ndarray) -> float:
        blended = np.tensordot(weights, stack_arr, axes=(0, 0))
        return compute_loss_for_probs(blended, y_val, draw_k)

    init_w = np.full(m, 1.0 / m, dtype=np.float64)
    bounds = [(0.0, 1.0)] * m
    constraints = {"type": "eq", "fun": lambda w: float(np.sum(w) - 1.0)}
    res = minimize(_obj, init_w, method="SLSQP", bounds=bounds, constraints=constraints)
    if not res.success:
        return init_w
    w = np.clip(res.x, 0.0, 1.0)
    return w / np.sum(w)


def run_model_suite(dataset: CausalDataset) -> ModelBenchmarkArtifacts:
    """Train, tune, calibrate, and evaluate all 5 base models + CalibratedStackingEnsemble."""
    device = get_compute_device()
    set_reproducible_seeds(RANDOM_SEED)

    # Strict featurization ordering: scaler fit ONLY on train_idx
    _, x_tr, x_va, x_te, _ = scale_split_features(dataset, dataset.train_idx)

    # Separate scaler fit on full eval data exclusively for final post-test upcoming inference
    all_idx = np.arange(len(dataset.y), dtype=int)
    scaler_full, _, _, _, x_next_full = scale_split_features(dataset, all_idx)
    n_feat = dataset.x_raw.shape[-1]
    x_full = scaler_full.transform(dataset.x_raw.reshape(-1, n_feat)).reshape(dataset.x_raw.shape)

    p_unif = dataset.draw_k / float(dataset.pool_max)
    unif_va = np.full((len(dataset.val_idx), dataset.pool_max), p_unif, dtype=np.float64)
    unif_te = np.full((len(dataset.test_idx), dataset.pool_max), p_unif, dtype=np.float64)
    unif_nx = np.full((1, dataset.pool_max), p_unif, dtype=np.float64)

    dir_va, dir_te, dir_nx, dir_cfg = _fit_dirichlet_model(dataset)
    log_va, log_te, log_nx, log_cfg = _fit_logistic_model(dataset, x_tr, x_va, x_te, x_full, x_next_full)
    gb_va, gb_te, gb_nx, gb_cfg = _fit_gbdt_model(dataset, x_tr, x_va, x_te, x_full, x_next_full)
    trf_va, trf_te, trf_nx, trf_cfg = _fit_transformer_model(dataset, device=device)

    base_names = [
        "UniformBaseline",
        "EmpiricalBayesDirichlet",
        "RegularizedLogisticHazard",
        "GradientBoostedHazard",
        "DeepSetTransformer",
    ]
    val_map = {
        "UniformBaseline": unif_va,
        "EmpiricalBayesDirichlet": dir_va,
        "RegularizedLogisticHazard": log_va,
        "GradientBoostedHazard": gb_va,
        "DeepSetTransformer": trf_va,
    }
    test_map = {
        "UniformBaseline": unif_te,
        "EmpiricalBayesDirichlet": dir_te,
        "RegularizedLogisticHazard": log_te,
        "GradientBoostedHazard": gb_te,
        "DeepSetTransformer": trf_te,
    }
    next_map = {
        "UniformBaseline": unif_nx,
        "EmpiricalBayesDirichlet": dir_nx,
        "RegularizedLogisticHazard": log_nx,
        "GradientBoostedHazard": gb_nx,
        "DeepSetTransformer": trf_nx,
    }

    weights = _optimize_convex_stack(
        [val_map[name] for name in base_names],
        dataset.y[dataset.val_idx],
        dataset.draw_k,
    )
    ens_va = renormalize_draw_probs(sum(w * val_map[n] for w, n in zip(weights, base_names)), dataset.draw_k)
    ens_te = renormalize_draw_probs(sum(w * test_map[n] for w, n in zip(weights, base_names)), dataset.draw_k)
    ens_nx = renormalize_draw_probs(sum(w * next_map[n] for w, n in zip(weights, base_names)), dataset.draw_k)

    val_map["CalibratedStackingEnsemble"] = ens_va
    test_map["CalibratedStackingEnsemble"] = ens_te
    next_map["CalibratedStackingEnsemble"] = ens_nx

    return ModelBenchmarkArtifacts(
        model_names=base_names + ["CalibratedStackingEnsemble"],
        val_probs=val_map,
        test_probs=test_map,
        upcoming_probs=next_map,
        ensemble_weights={n: round(float(w), 4) for n, w in zip(base_names, weights)},
        selected_hyperparams={
            "EmpiricalBayesDirichlet": dir_cfg,
            "RegularizedLogisticHazard": log_cfg,
            "GradientBoostedHazard": gb_cfg,
            "DeepSetTransformer": trf_cfg,
        },
        device_used=str(device),
    )
