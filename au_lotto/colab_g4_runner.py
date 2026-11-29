"""Self-contained Google Colab G4 GPU (RTX PRO 6000 96GB) exhaustive research & prediction runner."""

from __future__ import annotations

import datetime as dt
import html as html_lib
import itertools
import json
import math
import re
import time
import urllib.request
from dataclasses import dataclass
from typing import Any

import numpy as np
import pandas as pd
import torch
import torch.nn as nn
from scipy import stats
from scipy.optimize import minimize
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import brier_score_loss
from sklearn.preprocessing import StandardScaler


@dataclass(frozen=True)
class GameSpec:
    """Rules and historical regime metadata for an Australian lottery game."""

    key: str
    slug: str
    name: str
    main_count: int
    main_max: int
    pb_max: int | None
    supp_count: int
    current_regime_min_draw: int
    pb_barrel_min_draw: int | None
    next_weekday: int


SPECS: dict[str, GameSpec] = {
    "powerball": GameSpec("powerball", "powerball", "Australian Powerball", 7, 35, 20, 0, 1144, 877, 3),
    "oz_lotto": GameSpec("oz_lotto", "oz-lotto", "Oz Lotto", 7, 47, None, 3, 1474, None, 1),
}


def fetch_lottolyzer(spec: GameSpec, max_pages: int = 25) -> pd.DataFrame:
    """Fetch complete draw archive directly from Lottolyzer into memory."""
    rows_out: list[dict[str, Any]] = []
    for page in range(1, max_pages + 1):
        url = f"https://en.lottolyzer.com/history/australia/{spec.slug}/page/{page}/per-page/50/summary-view"
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            html_txt = urllib.request.urlopen(req, timeout=20).read().decode("utf-8", errors="ignore")
        except Exception:
            break
        trs = re.findall(r"<tr[^>]*>(.*?)</tr>", html_txt, re.S)
        page_rows: list[dict[str, Any]] = []
        for tr in trs:
            tds = re.findall(r"<td[^>]*>(.*?)</td>", tr, re.S)
            if len(tds) < 4:
                continue
            cells = [html_lib.unescape(re.sub(r"<[^>]+>", "", c)).strip() for c in tds]
            if not cells[0].isdigit() or not re.match(r"^\d{4}-\d{2}-\d{2}$", cells[1]):
                continue
            main = tuple(sorted(int(x) for x in re.findall(r"\d+", cells[2])))
            if not main:
                continue
            pb = int(re.findall(r"\d+", cells[3])[0]) if spec.key == "powerball" else None
            supp = tuple(sorted(int(x) for x in re.findall(r"\d+", cells[3]))) if spec.key == "oz_lotto" else ()
            page_rows.append(
                {
                    "draw_number": int(cells[0]),
                    "draw_date": cells[1],
                    "main_numbers": main,
                    "supp_numbers": supp,
                    "powerball": pb,
                }
            )
        if not page_rows:
            break
        rows_out.extend(page_rows)
        time.sleep(0.1)
    return pd.DataFrame(rows_out).drop_duplicates("draw_number").sort_values("draw_number").reset_index(drop=True)


def next_weekday(date_str: str, target_wd: int) -> str:
    """Compute strictly next target weekday ISO date."""
    d = dt.date.fromisoformat(date_str)
    delta = (target_wd - d.weekday()) % 7
    return (d + dt.timedelta(days=7 if delta == 0 else delta)).isoformat()


def exact_sum_pmf(pool_max: int, draw_k: int) -> tuple[np.ndarray, np.ndarray]:
    """Exact DP PMF of sum of draw_k distinct balls from 1..pool_max."""
    max_s = sum(range(pool_max - draw_k + 1, pool_max + 1))
    dp = np.zeros((draw_k + 1, max_s + 1), dtype=np.float64)
    dp[0, 0] = 1.0
    for val in range(1, pool_max + 1):
        for c in range(min(draw_k, val), 0, -1):
            dp[c, val:] += dp[c - 1, :-val]
    pmf = dp[draw_k] / float(math.comb(pool_max, draw_k))
    min_s = draw_k * (draw_k + 1) // 2
    return np.arange(min_s, max_s + 1), pmf[min_s:]


def build_causal_tensors(
    df_mod: pd.DataFrame,
    spec: GameSpec,
    next_date: str,
    target_mode: str = "main",
    warmup: int = 25,
    seq_len: int = 16,
    extra_prior_counts: np.ndarray | None = None,
    extra_prior_draws: int = 0,
) -> dict[str, Any]:
    """Build strictly causal features and chronological 70/15/15 splits."""
    if target_mode == "powerball":
        pool_max, draw_k = int(spec.pb_max or 20), 1
        draws = [(int(pb),) for pb in df_mod["powerball"]]
    else:
        pool_max, draw_k = spec.main_max, spec.main_count
        draws = df_mod["main_numbers"].tolist()

    n_total = len(df_mod)
    mat = np.zeros((n_total, pool_max), dtype=float)
    for t, bt in enumerate(draws):
        for b in bt:
            mat[t, b - 1] = 1.0

    b10_mat = None
    if target_mode == "main" and spec.supp_count > 0:
        b10_mat = np.zeros((n_total, pool_max), dtype=float)
        for t, (m, s) in enumerate(zip(df_mod["main_numbers"], df_mod["supp_numbers"])):
            for b in m + s:
                b10_mat[t, b - 1] = 1.0

    p0 = draw_k / float(pool_max)
    cum_c = np.zeros(pool_max)
    b10_c = np.zeros(pool_max)
    ew_f = np.full(pool_max, p0)
    ew_s = np.full(pool_max, p0)
    last_s = np.full(pool_max, -1, dtype=int)
    co_m = np.zeros((pool_max, pool_max))

    def step_feat(t: int, d_str: str) -> np.ndarray:
        eff_n = t + extra_prior_draws
        eff_c = cum_c + (extra_prior_counts if extra_prior_counts is not None else 0.0)
        cf = (eff_c + 2.0 * p0) / float(eff_n + 2.0)
        r10 = mat[max(0, t - 10) : t].mean(0) if t > 0 else np.full(pool_max, p0)
        r25 = mat[max(0, t - 25) : t].mean(0) if t > 0 else np.full(pool_max, p0)
        r50 = mat[max(0, t - 50) : t].mean(0) if t > 0 else np.full(pool_max, p0)
        gap = np.where(last_s >= 0, t - last_s, t + 1).astype(float)
        surv = 1.0 - np.power(1.0 - p0, gap)
        l1 = mat[t - 1] if t >= 1 else np.zeros(pool_max)
        l2 = mat[t - 2] if t >= 2 else np.zeros(pool_max)
        if t >= 5 and l1.sum() > 0 and draw_k > 1:
            p_pair = (draw_k * (draw_k - 1)) / float(pool_max * (pool_max - 1))
            exp_p = max(1.0, t * p_pair)
            act = np.where(l1 > 0.5)[0]
            pair_ctx = np.mean((co_m[:, act] - exp_p) / math.sqrt(exp_p), axis=1)
        else:
            pair_ctx = np.zeros(pool_max)
        b10_r = b10_mat[max(0, t - 25) : t].mean(0) if (b10_mat is not None and t > 0) else np.zeros(pool_max)
        ang = 2.0 * math.pi * (dt.date.fromisoformat(d_str).isocalendar().week / 52.0)
        return np.column_stack(
            [
                cf, r10, r25, r50, ew_f, ew_s, ew_f - ew_s, gap, surv, l1, l2,
                pair_ctx, b10_r, np.full(pool_max, math.sin(ang)), np.full(pool_max, math.cos(ang)),
            ]
        )

    xs, ys, cnts, b10s, seen, seqs, cals = [], [], [], [], [], [], []
    dates = df_mod["draw_date"].astype(str).tolist()
    for t in range(n_total):
        if t >= warmup:
            xs.append(step_feat(t, dates[t]))
            ys.append(mat[t].copy())
            cnts.append(cum_c.copy() + (extra_prior_counts if extra_prior_counts is not None else 0.0))
            b10s.append(b10_c.copy())
            seen.append(t + extra_prior_draws)
            seqs.append(mat[t - seq_len : t].copy())
            ang = 2.0 * math.pi * (dt.date.fromisoformat(dates[t]).isocalendar().week / 52.0)
            cals.append([math.sin(ang), math.cos(ang)])
        yt = mat[t]
        cum_c += yt
        if b10_mat is not None:
            b10_c += b10_mat[t]
        ew_f = 0.12 * yt + 0.88 * ew_f
        ew_s = 0.03 * yt + 0.97 * ew_s
        last_s[yt > 0.5] = t
        co_m += np.outer(yt, yt)

    next_x = step_feat(n_total, next_date)[None, :, :]
    next_ang = 2.0 * math.pi * (dt.date.fromisoformat(next_date).isocalendar().week / 52.0)
    t_eval = len(xs)
    n_tr, n_va = int(round(0.70 * t_eval)), int(round(0.15 * t_eval))
    return {
        "M": pool_max, "dk": draw_k, "x": np.stack(xs), "y": np.stack(ys),
        "cnts": np.stack(cnts), "b10s": np.stack(b10s), "seen": np.array(seen),
        "seq": np.stack(seqs), "cal": np.array(cals),
        "tr": np.arange(0, n_tr), "va": np.arange(n_tr, n_tr + n_va), "te": np.arange(n_tr + n_va, t_eval),
        "next_x": next_x,
        "next_cnt": cum_c.copy() + (extra_prior_counts if extra_prior_counts is not None else 0.0),
        "next_b10": b10_c.copy(),
        "next_seen": n_total + extra_prior_draws,
        "next_seq": mat[-seq_len:][None, :, :],
        "next_cal": np.array([[math.sin(next_ang), math.cos(next_ang)]]),
    }


def renormalize_probs(probs: np.ndarray, dk: int, eps: float = 1e-6) -> np.ndarray:
    """Normalize per-draw probabilities onto (0, 1) with row sum == dk."""
    p = np.clip(np.asarray(probs, dtype=np.float64), eps, 1.0 - eps)
    if dk == 1:
        return np.clip(p / np.sum(p, axis=1, keepdims=True), eps, 1.0 - eps)
    for _ in range(4):
        p = np.clip(p * (float(dk) / np.sum(p, axis=1, keepdims=True)), eps, 1.0 - eps)
    return np.clip(p * (float(dk) / np.sum(p, axis=1, keepdims=True)), eps, 1.0 - eps)


def loss_for_probs(probs: np.ndarray, y_true: np.ndarray, dk: int) -> float:
    """Compute BCE Log-Loss (main) or categorical Cross-Entropy (PB)."""
    eps = 1e-12
    p = np.clip(probs, eps, 1.0 - eps)
    if dk == 1:
        p = p / np.sum(p, axis=1, keepdims=True)
        return float(-np.mean(np.sum(y_true * np.log(np.clip(p, eps, 1.0)), axis=1)))
    return float(-np.mean(y_true * np.log(p) + (1.0 - y_true) * np.log(1.0 - p)))


class DeepSetTransformerEnergy(nn.Module):
    """Sequence Transformer predicting next-draw ball logits from prior windows."""

    def __init__(self, pool_max: int, seq_len: int = 16, d_model: int = 64, nhead: int = 4) -> None:
        super().__init__()
        self.proj = nn.Sequential(nn.Linear(pool_max, d_model), nn.LayerNorm(d_model), nn.GELU())
        self.pos = nn.Parameter(torch.randn(1, seq_len, d_model) * 0.02)
        enc = nn.TransformerEncoderLayer(
            d_model=d_model, nhead=nhead, dim_feedforward=d_model * 2,
            dropout=0.30, activation="gelu", batch_first=True,
        )
        self.enc = nn.TransformerEncoder(enc, num_layers=2)
        self.cal = nn.Linear(2, 16)
        self.head = nn.Sequential(
            nn.Dropout(0.30), nn.Linear(d_model + 16, d_model), nn.GELU(),
            nn.Dropout(0.20), nn.Linear(d_model, pool_max),
        )

    def forward(self, sx: torch.Tensor, cx: torch.Tensor) -> torch.Tensor:
        h = self.enc(self.proj(sx) + self.pos[:, : sx.size(1), :])[:, -1, :]
        return self.head(torch.cat([h, torch.relu(self.cal(cx))], dim=-1))


def train_gpu_transformer_sweep(
    d: dict[str, Any],
    device: torch.device,
    use_amp: bool,
    amp_dtype: torch.dtype,
    max_epochs: int = 45,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """5-seed mixed-precision Deep Set-Transformer + Gumbel-Softmax entropy sweep on GPU."""
    pool_max, dk = d["M"], d["dk"]
    tr, va, te = d["tr"], d["va"], d["te"]
    configs = [(48, 1e-3, 42), (64, 8e-4, 1337), (96, 6e-4, 2026), (128, 5e-4, 777), (64, 1e-3, 999)] if use_amp else [(48, 1e-3, 42)]
    crit = nn.CrossEntropyLoss() if dk == 1 else nn.BCEWithLogitsLoss()

    va_logits_ens, te_logits_ens, best_epochs = [], [], []
    sx_tr = torch.tensor(d["seq"][tr], dtype=torch.float32, device=device)
    cx_tr = torch.tensor(d["cal"][tr], dtype=torch.float32, device=device)
    y_tr = torch.tensor(np.argmax(d["y"][tr], 1) if dk == 1 else d["y"][tr], dtype=torch.long if dk == 1 else torch.float32, device=device)
    sx_va = torch.tensor(d["seq"][va], dtype=torch.float32, device=device)
    cx_va = torch.tensor(d["cal"][va], dtype=torch.float32, device=device)
    y_va = torch.tensor(np.argmax(d["y"][va], 1) if dk == 1 else d["y"][va], dtype=torch.long if dk == 1 else torch.float32, device=device)
    sx_te = torch.tensor(d["seq"][te], dtype=torch.float32, device=device)
    cx_te = torch.tensor(d["cal"][te], dtype=torch.float32, device=device)

    for d_mod, lr_v, seed_v in configs:
        torch.manual_seed(seed_v)
        net = DeepSetTransformerEnergy(pool_max, d["seq"].shape[1], d_model=d_mod).to(device)
        opt = torch.optim.AdamW(net.parameters(), lr=lr_v, weight_decay=2e-2)
        sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=max_epochs)
        best_st = {k: v.detach().cpu().clone() for k, v in net.state_dict().items()}
        best_vl, best_ep = float("inf"), max_epochs

        for ep in range(1, max_epochs + 1):
            net.train()
            opt.zero_grad()
            with torch.amp.autocast("cuda", enabled=use_amp, dtype=amp_dtype):
                logits = net(sx_tr, cx_tr)
                probs_soft = torch.softmax(logits, dim=-1) if dk == 1 else torch.sigmoid(logits)
                loss = crit(logits, y_tr) + 0.005 * torch.mean((probs_soft - dk / float(pool_max)) ** 2)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1.0)
            opt.step()
            sched.step()

            net.eval()
            with torch.no_grad(), torch.amp.autocast("cuda", enabled=use_amp, dtype=amp_dtype):
                vl = float(crit(net(sx_va, cx_va), y_va).item())
                if vl < best_vl:
                    best_vl, best_ep = vl, ep
                    best_st = {k: v.detach().cpu().clone() for k, v in net.state_dict().items()}

        net.load_state_dict({k: v.to(device) for k, v in best_st.items()})
        net.eval()
        with torch.no_grad():
            va_logits_ens.append(net(sx_va, cx_va).float().cpu().numpy())
            te_logits_ens.append(net(sx_te, cx_te).float().cpu().numpy())
        best_epochs.append(best_ep)

    nx_logits_ens = []
    refit_ep = max(5, int(np.median(best_epochs)))
    sx_all = torch.tensor(d["seq"], dtype=torch.float32, device=device)
    cx_all = torch.tensor(d["cal"], dtype=torch.float32, device=device)
    y_all = torch.tensor(np.argmax(d["y"], 1) if dk == 1 else d["y"], dtype=torch.long if dk == 1 else torch.float32, device=device)
    sx_nx = torch.tensor(d["next_seq"], dtype=torch.float32, device=device)
    cx_nx = torch.tensor(d["next_cal"], dtype=torch.float32, device=device)

    for d_mod, lr_v, seed_v in configs:
        torch.manual_seed(seed_v)
        net_f = DeepSetTransformerEnergy(pool_max, d["seq"].shape[1], d_model=d_mod).to(device)
        opt_f = torch.optim.AdamW(net_f.parameters(), lr=lr_v, weight_decay=2e-2)
        for _ in range(refit_ep):
            net_f.train()
            opt_f.zero_grad()
            with torch.amp.autocast("cuda", enabled=use_amp, dtype=amp_dtype):
                loss = crit(net_f(sx_all, cx_all), y_all)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(net_f.parameters(), 1.0)
            opt_f.step()
        net_f.eval()
        with torch.no_grad():
            nx_logits_ens.append(net_f(sx_nx, cx_nx).float().cpu().numpy())

    return np.mean(va_logits_ens, axis=0), np.mean(te_logits_ens, axis=0), np.mean(nx_logits_ens, axis=0)


def calibrate_logits(
    va_l: np.ndarray,
    te_l: np.ndarray,
    nx_l: np.ndarray,
    y_va: np.ndarray,
    dk: int,
    pool_max: int,
) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Tune temperature tau and uniform shrinkage lambda on validation Log-Loss."""
    p0 = dk / float(pool_max)
    best: tuple[float, Any, Any, Any] = (float("inf"), None, None, None)

    def to_p(logits: np.ndarray, tau: float) -> np.ndarray:
        if dk == 1:
            s = np.exp((logits / tau) - np.max(logits / tau, axis=1, keepdims=True))
            return np.clip(s / s.sum(1, keepdims=True), 1e-6, 1.0 - 1e-6)
        return renormalize_probs(1.0 / (1.0 + np.exp(-np.clip(logits / tau, -20.0, 20.0))), dk)

    for tau in (1.0, 2.0, 4.0, 8.0, 16.0):
        pv0 = to_p(va_l, tau)
        for lam in (0.0, 0.25, 0.50, 0.75, 0.90, 0.98):
            pv = renormalize_probs((1.0 - lam) * pv0 + lam * p0, dk)
            lv = loss_for_probs(pv, y_va, dk)
            if lv < best[0]:
                pt = renormalize_probs((1.0 - lam) * to_p(te_l, tau) + lam * p0, dk)
                pn = renormalize_probs((1.0 - lam) * to_p(nx_l, tau) + lam * p0, dk)
                best = (lv, pv, pt, pn)
    return best[1], best[2], best[3]


def crowd_weights_arr(pool_max: int) -> np.ndarray:
    """Human cognitive selection bias weights."""
    b = np.arange(1, pool_max + 1, dtype=np.float64)
    w = np.where(b <= 12, 1.35, np.where(b <= 31, 1.18, 0.68))
    for lk in (7, 11, 19, 21):
        if lk <= pool_max:
            w[lk - 1] += 0.12
    return w


def run_benchmark_for_target(
    d: dict[str, Any],
    device: torch.device,
    use_amp: bool,
    amp_dtype: torch.dtype,
) -> tuple[np.ndarray, list[dict[str, Any]], dict[str, float]]:
    """Train and evaluate all 5 base models + CalibratedStackingEnsemble."""
    pool_max, dk = d["M"], d["dk"]
    tr, va, te = d["tr"], d["va"], d["te"]
    nf = d["x"].shape[-1]

    sc_tr = StandardScaler().fit(d["x"][tr].reshape(-1, nf))
    x_tr = sc_tr.transform(d["x"][tr].reshape(-1, nf)).reshape(len(tr), pool_max, nf)
    x_va = sc_tr.transform(d["x"][va].reshape(-1, nf)).reshape(len(va), pool_max, nf)
    x_te = sc_tr.transform(d["x"][te].reshape(-1, nf)).reshape(len(te), pool_max, nf)

    sc_full = StandardScaler().fit(d["x"].reshape(-1, nf))
    x_full = sc_full.transform(d["x"].reshape(-1, nf)).reshape(len(d["y"]), pool_max, nf)
    x_nx = sc_full.transform(d["next_x"].reshape(-1, nf)).reshape(1, pool_max, nf)

    p0 = dk / float(pool_max)
    va_m, te_m, nx_m = {}, {}, {}
    va_m["UniformBaseline"] = np.full((len(va), pool_max), p0)
    te_m["UniformBaseline"] = np.full((len(te), pool_max), p0)
    nx_m["UniformBaseline"] = np.full((1, pool_max), p0)

    # Dirichlet EB (evaluating both main and barrel10 counts if available)
    srcs = [("main", d["cnts"], d["next_cnt"])]
    if d["b10s"].sum() > 0:
        srcs.append(("barrel10", d["b10s"] * (7.0 / 10.0), d["next_b10"] * (7.0 / 10.0)))
    best_d: tuple[float, Any, Any, Any] = (float("inf"), None, None, None)
    for _, c_all, c_nx in srcs:
        for a0 in (25.0, 100.0, 500.0, 1000.0, 5000.0):
            pv = renormalize_probs((c_all[va] + a0 * p0) / np.maximum(d["seen"][va, None] + a0, 1.0), dk)
            lv = loss_for_probs(pv, d["y"][va], dk)
            if lv < best_d[0]:
                pt = renormalize_probs((c_all[te] + a0 * p0) / np.maximum(d["seen"][te, None] + a0, 1.0), dk)
                pn = renormalize_probs((c_nx[None, :] + a0 * p0) / float(d["next_seen"] + a0), dk)
                best_d = (lv, pv, pt, pn)
    va_m["EmpiricalBayesDirichlet"], te_m["EmpiricalBayesDirichlet"], nx_m["EmpiricalBayesDirichlet"] = best_d[1], best_d[2], best_d[3]

    # Regularized Logistic
    best_l: tuple[float, float, Any, Any] = (float("inf"), 1e-3, None, None)
    for cv in (1e-4, 1e-3, 1e-2, 0.1, 1.0):
        clf = LogisticRegression(C=cv, solver="lbfgs", max_iter=1000, random_state=42).fit(x_tr.reshape(-1, nf), d["y"][tr].reshape(-1))
        pv = renormalize_probs(clf.predict_proba(x_va.reshape(-1, nf))[:, 1].reshape(len(va), pool_max), dk)
        lv = loss_for_probs(pv, d["y"][va], dk)
        if lv < best_l[0]:
            pt = renormalize_probs(clf.predict_proba(x_te.reshape(-1, nf))[:, 1].reshape(len(te), pool_max), dk)
            best_l = (lv, cv, pv, pt)
    clf_f = LogisticRegression(C=best_l[1], solver="lbfgs", max_iter=1000, random_state=42).fit(x_full.reshape(-1, nf), d["y"].reshape(-1))
    va_m["RegularizedLogisticHazard"], te_m["RegularizedLogisticHazard"] = best_l[2], best_l[3]
    nx_m["RegularizedLogisticHazard"] = renormalize_probs(clf_f.predict_proba(x_nx.reshape(-1, nf))[:, 1].reshape(1, pool_max), dk)

    # GBDT
    gb = HistGradientBoostingClassifier(max_depth=2, min_samples_leaf=40, l2_regularization=20.0, learning_rate=0.02, max_iter=150, early_stopping=True, random_state=42)
    gb.fit(x_tr.reshape(-1, nf), d["y"][tr].reshape(-1))
    gb_f = HistGradientBoostingClassifier(max_depth=2, min_samples_leaf=40, l2_regularization=20.0, learning_rate=0.02, max_iter=150, early_stopping=True, random_state=42)
    gb_f.fit(x_full.reshape(-1, nf), d["y"].reshape(-1))

    def p2l(pr: np.ndarray) -> np.ndarray:
        pr = np.clip(pr, 1e-6, 1.0 - 1e-6)
        return np.log(pr / (1.0 - pr))

    va_m["GradientBoostedHazard"], te_m["GradientBoostedHazard"], nx_m["GradientBoostedHazard"] = calibrate_logits(
        p2l(gb.predict_proba(x_va.reshape(-1, nf))[:, 1].reshape(len(va), pool_max)),
        p2l(gb.predict_proba(x_te.reshape(-1, nf))[:, 1].reshape(len(te), pool_max)),
        p2l(gb_f.predict_proba(x_nx.reshape(-1, nf))[:, 1].reshape(1, pool_max)),
        d["y"][va],
        dk,
        pool_max,
    )

    # 5-seed GPU DeepSetTransformer
    va_tl, te_tl, nx_tl = train_gpu_transformer_sweep(d, device, use_amp, amp_dtype)
    va_m["DeepSetTransformerGPU"], te_m["DeepSetTransformerGPU"], nx_m["DeepSetTransformerGPU"] = calibrate_logits(
        va_tl, te_tl, nx_tl, d["y"][va], dk, pool_max
    )

    names = list(va_m.keys())
    st_va = np.stack([va_m[n] for n in names], axis=0)
    res = minimize(
        lambda w: loss_for_probs(np.tensordot(w, st_va, (0, 0)), d["y"][va], dk),
        np.full(len(names), 1.0 / len(names)),
        method="SLSQP",
        bounds=[(0.0, 1.0)] * len(names),
        constraints={"type": "eq", "fun": lambda w: float(np.sum(w) - 1.0)},
    )
    w_opt = np.clip(res.x, 0.0, 1.0)
    w_opt /= np.sum(w_opt)
    te_m["CalibratedStackingEnsemble"] = renormalize_probs(sum(w * te_m[n] for w, n in zip(w_opt, names)), dk)
    nx_m["CalibratedStackingEnsemble"] = renormalize_probs(sum(w * nx_m[n] for w, n in zip(w_opt, names)), dk)

    rng = np.random.default_rng(42)

    def vec_loss(pr: np.ndarray) -> np.ndarray:
        pr = np.clip(pr, 1e-12, 1.0 - 1e-12)
        if dk == 1:
            return -np.sum(d["y"][te] * np.log(pr / pr.sum(1, keepdims=True)), axis=1)
        return -np.mean(d["y"][te] * np.log(pr) + (1.0 - d["y"][te]) * np.log(1.0 - pr), axis=1)

    u_vec = vec_loss(te_m["UniformBaseline"])
    rows_b = []
    for n in names + ["CalibratedStackingEnsemble"]:
        m_vec = vec_loss(te_m[n])
        diff = m_vec - u_vec
        bm = diff[rng.integers(0, len(diff), size=(1000, len(diff)))].mean(1)
        rows_b.append(
            {
                "model": n,
                "test_log_loss": round(float(m_vec.mean()), 6),
                "loss_diff_vs_uniform": round(float(diff.mean()), 6),
                "loss_diff_ci95": [round(float(np.quantile(bm, 0.025)), 6), round(float(np.quantile(bm, 0.975)), 6)],
                "test_brier": round(float(brier_score_loss(d["y"][te].reshape(-1), te_m[n].reshape(-1))), 6),
            }
        )
    return nx_m["CalibratedStackingEnsemble"][0], rows_b, {n: round(float(w), 4) for n, w in zip(names, w_opt)}


def exhaustive_vandermonde_gpu_sweep(
    game_key: str,
    df_mod: pd.DataFrame,
    p_main: np.ndarray,
    p_pb: np.ndarray | None,
    q15: int,
    q85: int,
    device: torch.device,
) -> dict[str, Any]:
    """100% exhaustive Vandermonde median-split evaluation of ALL C(M, 7) combinations on GPU."""
    spec = SPECS[game_key]
    pool_max, dk = spec.main_max, spec.main_count
    cw = crowd_weights_arr(pool_max)

    rng = np.random.default_rng(42)
    h_w = cw / cw.sum()
    h_sc = np.log(h_w)[None, :] - np.log(-np.log(np.clip(rng.random((50_000, pool_max)), 1e-9, 1.0 - 1e-9)))
    h_base = float(np.median(np.prod(cw[np.argpartition(h_sc, -dk, axis=1)[:, -dk:]], axis=1)))

    last_main = torch.tensor(df_mod.iloc[-1]["main_numbers"], dtype=torch.int16, device=device)
    log_p_t = torch.tensor(np.log(np.clip(p_main, 1e-7, 1.0 - 1e-7)), dtype=torch.float32, device=device)
    cw_t = torch.tensor(cw, dtype=torch.float32, device=device)
    triples = torch.tensor(list(itertools.combinations(range(1, pool_max + 1), 3)), dtype=torch.int16, device=device)

    e_base = (1.0 - math.exp(-0.45)) / 0.45
    total_eval = 0
    total_valid = 0
    pool_cands, pool_post, pool_ev, pool_rc = [], [], [], []
    t0 = time.time()

    for m_val in range(4, pool_max - 2):
        left = triples[triples[:, 2] < m_val]
        right = triples[triples[:, 0] > m_val]
        n_l, n_r = left.size(0), right.size(0)
        if n_l == 0 or n_r == 0:
            continue
        cands = torch.empty((n_l, n_r, 7), dtype=torch.int16, device=device)
        cands[:, :, :3] = left[:, None, :]
        cands[:, :, 3] = m_val
        cands[:, :, 4:] = right[None, :, :]
        cands = cands.reshape(-1, 7)
        total_eval += int(cands.size(0))

        sums = cands.sum(dim=1, dtype=torch.int32)
        odds = (cands & 1).sum(dim=1)
        spans = cands[:, 6] - cands[:, 0]
        c1 = cands[(sums >= q15) & (sums <= q85) & (odds >= 2) & (odds <= 5) & (spans >= int(0.45 * pool_max))]
        if c1.size(0) == 0:
            continue

        diffs = c1[:, 1:] - c1[:, :-1]
        run3 = ((diffs[:, :-1] == 1) & (diffs[:, 1:] == 1)).any(dim=1)
        arith = torch.std(diffs.float(), dim=1) < 1.0
        reps = (c1.unsqueeze(-1) == last_main.view(1, 1, -1)).any(dim=-1).sum(dim=1)
        g_mask = (~run3) & (~arith) & (reps <= 2)
        valid = c1[g_mask]
        if valid.size(0) == 0:
            continue
        total_valid += int(valid.size(0))

        v_idx = valid.long() - 1
        lp = log_p_t[v_idx].sum(dim=1)
        consec = (diffs[g_mask] == 1).sum(dim=1).float()
        rc = (torch.prod(cw_t[v_idx], dim=1) * (1.0 + 0.12 * consec)) / h_base
        lam_t = torch.clamp(0.45 * rc, min=1e-6)
        ev_idx = ((1.0 - torch.exp(-lam_t)) / lam_t) / e_base
        ev_obj = lp + 2.0 * torch.log(ev_idx)

        top_p = torch.topk(lp, min(400, valid.size(0))).indices
        top_e = torch.topk(ev_obj, min(1200, valid.size(0))).indices
        sel = torch.unique(torch.cat([top_p, top_e]))
        pool_cands.append(valid[sel].cpu().numpy())
        pool_post.append(lp[sel].cpu().numpy())
        pool_ev.append(ev_idx[sel].cpu().numpy())
        pool_rc.append(rc[sel].cpu().numpy())

    if device.type == "cuda":
        torch.cuda.synchronize()
    elapsed = time.time() - t0

    all_c = np.vstack(pool_cands)
    all_post = np.concatenate(pool_post)
    all_ev = np.concatenate(pool_ev)
    all_rc = np.concatenate(pool_rc)
    all_obj = all_post + 2.0 * np.log(all_ev)

    def diverse_pick(scores: np.ndarray, n_pick: int) -> list[int]:
        chosen, sets = [], []
        for idx in np.argsort(scores)[::-1]:
            s = set(map(int, all_c[idx]))
            if all(len(s & p) <= 3 for p in sets):
                chosen.append(int(idx))
                sets.append(s)
                if len(chosen) >= n_pick:
                    break
        return chosen

    def submodular_wheel(scores: np.ndarray, n_games: int = 8, pool_lim: int = 1500) -> tuple[list[int], int, int]:
        top_ord = np.argsort(scores)[::-1][:pool_lim]
        sub = all_c[top_ord]
        p_sets, t_sets = [], []
        for row in sub:
            arr = [int(x) for x in row]
            p_sets.append({(arr[i], arr[j]) for i in range(7) for j in range(i + 1, 7)})
            t_sets.append({(arr[i], arr[j], arr[l]) for i in range(7) for j in range(i + 1, 7) for l in range(j + 1, 7)})
        cov_p, cov_t, picked = set(), set(), []
        for _ in range(min(n_games, len(sub))):
            best_i, best_g = -1, -1.0
            for i in range(len(sub)):
                if i in picked:
                    continue
                g = len(p_sets[i] - cov_p) + 0.25 * len(t_sets[i] - cov_t) + 0.01 * float(scores[top_ord[i]])
                if g > best_g:
                    best_g, best_i = g, i
            picked.append(best_i)
            cov_p |= p_sets[best_i]
            cov_t |= t_sets[best_i]
        return [int(top_ord[i]) for i in picked], len(cov_p), len(cov_t)

    p1_idx = diverse_pick(all_post, 5)
    p2_idx = diverse_pick(all_obj, 5)
    p3_idx, w_pairs, w_trips = submodular_wheel(all_obj, 8)

    if spec.pb_max is not None and p_pb is not None:
        pb_cw = crowd_weights_arr(spec.pb_max)
        pb_post_ord = (np.argsort(p_pb)[::-1] + 1).tolist()
        pb_ev_ord = (np.argsort(p_pb / np.power(pb_cw, 0.45))[::-1] + 1).tolist()
    else:
        pb_post_ord, pb_ev_ord = [], []

    def fmt(idxs: list[int], pb_ord: list[int]) -> list[dict[str, Any]]:
        out = []
        for k_i, ci in enumerate(idxs):
            arr = [int(x) for x in all_c[ci]]
            out.append(
                {
                    "main_numbers": arr,
                    "powerball": int(pb_ord[k_i % len(pb_ord)]) if pb_ord else None,
                    "sum": int(sum(arr)),
                    "span": int(arr[-1] - arr[0]),
                    "odd_count": int(sum(1 for x in arr if x % 2 == 1)),
                    "posterior_log_prob": round(float(all_post[ci]), 4),
                    "crowd_relative_popularity": round(float(all_rc[ci]), 4),
                    "unshared_ev_index": round(float(all_ev[ci]), 4),
                }
            )
        return out

    ball_ev_score = p_main / np.power(cw, 0.55)
    return {
        "total_combinations_evaluated": int(total_eval),
        "full_tickets_evaluated": int(total_eval * (spec.pb_max or 1)),
        "structurally_valid_combinations": int(total_valid),
        "sweep_seconds": round(elapsed, 3),
        "wheel_unique_pairs_covered": int(w_pairs),
        "wheel_unique_triplets_covered": int(w_trips),
        "system_8_pool": sorted(int(b + 1) for b in np.argsort(ball_ev_score)[::-1][:8]),
        "system_9_pool": sorted(int(b + 1) for b in np.argsort(ball_ev_score)[::-1][:9]),
        "portfolios": {
            "calibrated_posterior_top5": fmt(p1_idx, pb_post_ord),
            "research_anticrowd_ev_top5": fmt(p2_idx, pb_ev_ord),
            "balanced_coverage_wheel_8": fmt(p3_idx, pb_ev_ord),
        },
    }


def main() -> None:
    """Run full G4 GPU training and 100% exhaustive combinatorial evaluation."""
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    use_amp = device.type == "cuda"
    bf16_ok = use_amp and torch.cuda.is_bf16_supported()
    amp_dtype = torch.bfloat16 if bf16_ok else torch.float16
    gpu_info = {
        "device": str(device),
        "gpu_name": torch.cuda.get_device_name(0) if use_amp else "CPU",
        "vram_gb": round(torch.cuda.get_device_properties(0).total_memory / 1e9, 2) if use_amp else 0.0,
        "cuda_version": torch.version.cuda if use_amp else None,
        "bf16_supported": bool(bf16_ok),
    }
    print("Hardware:", json.dumps(gpu_info))

    raw_dfs = {k: fetch_lottolyzer(spec) for k, spec in SPECS.items()}
    mod_dfs = {k: df[df["draw_number"] >= spec.current_regime_min_draw].copy().reset_index(drop=True) for k, df in raw_dfs.items() for spec in [SPECS[k]]}

    audits = {}
    sum_gates = {}
    for k, spec in SPECS.items():
        latest = mod_dfs[k].iloc[-1]
        s_grid, s_pmf = exact_sum_pmf(spec.main_max, spec.main_count)
        s_cdf = np.cumsum(s_pmf)
        sum_gates[k] = (int(s_grid[np.searchsorted(s_cdf, 0.15)]), int(s_grid[np.searchsorted(s_cdf, 0.85)]))
        audits[k] = {
            "modern_draws": int(len(mod_dfs[k])),
            "latest_draw": int(latest["draw_number"]),
            "latest_date": str(latest["draw_date"]),
            "next_draw": int(latest["draw_number"]) + 1,
            "next_date": next_weekday(str(latest["draw_date"]), spec.next_weekday),
            "sum_gate_q15_q85": list(sum_gates[k]),
        }

    # Check PB homogeneity for pooled prior
    pb_full = raw_dfs["powerball"]
    leg_pb = pb_full[(pb_full["draw_number"] >= 877) & (pb_full["draw_number"] < 1144)]
    mod_pb = mod_dfs["powerball"]
    c_l = np.bincount(leg_pb["powerball"].astype(int).to_numpy(), minlength=21)[1:]
    c_m = np.bincount(mod_pb["powerball"].astype(int).to_numpy(), minlength=21)[1:]
    _, p_hom, _, _ = stats.chi2_contingency(np.vstack([c_l, c_m]))
    extra_pb_c = c_l.astype(float) if p_hom >= 0.05 else None
    extra_pb_n = int(len(leg_pb)) if p_hom >= 0.05 else 0

    ds_pb_main = build_causal_tensors(mod_dfs["powerball"], SPECS["powerball"], audits["powerball"]["next_date"], "main")
    ds_pb_bonus = build_causal_tensors(mod_dfs["powerball"], SPECS["powerball"], audits["powerball"]["next_date"], "powerball", extra_prior_counts=extra_pb_c, extra_prior_draws=extra_pb_n)
    ds_oz_main = build_causal_tensors(mod_dfs["oz_lotto"], SPECS["oz_lotto"], audits["oz_lotto"]["next_date"], "main")

    p_pb_main, b_pb_main, w_pb_main = run_benchmark_for_target(ds_pb_main, device, use_amp, amp_dtype)
    p_pb_bonus, b_pb_bonus, w_pb_bonus = run_benchmark_for_target(ds_pb_bonus, device, use_amp, amp_dtype)
    p_oz_main, b_oz_main, w_oz_main = run_benchmark_for_target(ds_oz_main, device, use_amp, amp_dtype)

    sweep_oz = exhaustive_vandermonde_gpu_sweep("oz_lotto", mod_dfs["oz_lotto"], p_oz_main, None, *sum_gates["oz_lotto"], device)
    sweep_pb = exhaustive_vandermonde_gpu_sweep("powerball", mod_dfs["powerball"], p_pb_main, p_pb_bonus, *sum_gates["powerball"], device)

    payload = {
        "hardware": gpu_info,
        "audits": audits,
        "benchmarks": {
            "oz_lotto_main": {"metrics": b_oz_main, "weights": w_oz_main},
            "powerball_main": {"metrics": b_pb_main, "weights": w_pb_main},
            "powerball_bonus": {"metrics": b_pb_bonus, "weights": w_pb_bonus},
        },
        "exhaustive_sweeps": {
            "oz_lotto": sweep_oz,
            "powerball": sweep_pb,
        },
    }
    print("===G4_RESULTS_JSON_START===")
    print(json.dumps(payload, indent=2))
    print("===G4_RESULTS_JSON_END===")


if __name__ == "__main__":
    main()
