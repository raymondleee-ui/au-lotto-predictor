"""Statistical hypothesis testing, exact combinatorics, and unsupervised draw clustering."""

from __future__ import annotations

import math
from typing import Any

import numpy as np
import pandas as pd
from scipy import stats
from sklearn.cluster import KMeans
from sklearn.decomposition import PCA
from sklearn.metrics import silhouette_score
from sklearn.preprocessing import StandardScaler

from .config import RANDOM_SEED, WARMUP_DRAWS, GameSpec


def bh_fdr(p_values: np.ndarray) -> np.ndarray:
    """Compute Benjamini-Hochberg false discovery rate q-values."""
    p = np.asarray(p_values, dtype=float)
    m = len(p)
    order = np.argsort(p)
    ranked = p[order]
    q_sorted = np.minimum.accumulate((ranked * m / np.arange(1, m + 1))[::-1])[::-1]
    q_sorted = np.clip(q_sorted, 0.0, 1.0)
    out = np.empty(m, dtype=float)
    out[order] = q_sorted
    return out


def exact_sum_pmf(pool_max: int, draw_k: int) -> tuple[np.ndarray, np.ndarray]:
    """Exact probability mass function of the sum of draw_k distinct balls from 1..pool_max."""
    max_sum = sum(range(pool_max - draw_k + 1, pool_max + 1))
    dp = np.zeros((draw_k + 1, max_sum + 1), dtype=np.float64)
    dp[0, 0] = 1.0
    for val in range(1, pool_max + 1):
        for c in range(min(draw_k, val), 0, -1):
            dp[c, val:] += dp[c - 1, :-val]
    total_combos = math.comb(pool_max, draw_k)
    pmf = dp[draw_k] / float(total_combos)
    sums = np.arange(max_sum + 1, dtype=int)
    min_sum = draw_k * (draw_k + 1) // 2
    return sums[min_sum:], pmf[min_sum:]


def _ball_count_matrix(draw_lists: list[tuple[int, ...]], pool_max: int) -> np.ndarray:
    """Convert list of draw tuples into binary matrix of shape (N, pool_max)."""
    mat = np.zeros((len(draw_lists), pool_max), dtype=np.int32)
    for idx, balls in enumerate(draw_lists):
        for b in balls:
            mat[idx, b - 1] = 1
    return mat


def _uniformity_stats_for_matrix(mat: np.ndarray, draw_k: int) -> dict[str, Any]:
    """Compute finite-population adjusted Chi-square, exact binomial p-values, and BH FDR."""
    n_draws, pool_max = mat.shape
    counts = mat.sum(axis=0).astype(int)
    p_expected = draw_k / float(pool_max)
    expected = n_draws * p_expected

    chi2_raw = float(np.sum((counts - expected) ** 2 / expected))
    # Finite-population correction factor for drawing draw_k distinct balls without replacement
    fpc = (pool_max - 1.0) / float(pool_max - draw_k) if draw_k > 1 else 1.0
    chi2_adj = chi2_raw * fpc
    df = pool_max - 1
    p_chi2_adj = float(stats.chi2.sf(chi2_adj, df=df))

    pvals = np.array([stats.binomtest(int(c), n_draws, p_expected).pvalue for c in counts], dtype=float)
    qvals = bh_fdr(pvals)
    se = math.sqrt(n_draws * p_expected * (1.0 - p_expected))
    z_scores = (counts - expected) / se

    per_ball = [
        {
            "ball": b + 1,
            "count": int(counts[b]),
            "expected": round(expected, 2),
            "freq": round(float(counts[b] / n_draws), 5),
            "z_score": round(float(z_scores[b]), 3),
            "p_value": round(float(pvals[b]), 5),
            "fdr_q": round(float(qvals[b]), 5),
        }
        for b in range(pool_max)
    ]

    return {
        "n_draws": int(n_draws),
        "pool_max": int(pool_max),
        "draw_k": int(draw_k),
        "expected_count": round(expected, 3),
        "expected_prob": round(p_expected, 6),
        "chi2_raw": round(chi2_raw, 3),
        "chi2_fpc_adjusted": round(chi2_adj, 3),
        "df": int(df),
        "p_value": round(p_chi2_adj, 5),
        "min_fdr_q": round(float(qvals.min()), 5),
        "fdr_significant_count": int(np.sum(qvals < 0.05)),
        "min_observed": int(counts.min()),
        "max_observed": int(counts.max()),
        "per_ball": per_ball,
    }


def test_ball_uniformity(df_modern: pd.DataFrame, df_full: pd.DataFrame, spec: GameSpec) -> dict[str, Any]:
    """Run main-barrel, bonus-barrel, and regime-homogeneity uniformity tests."""
    main_mat = _ball_count_matrix(df_modern["main_numbers"].tolist(), spec.main_max)
    results: dict[str, Any] = {
        "main_uniformity": _uniformity_stats_for_matrix(main_mat, spec.main_count),
    }

    if spec.key == "powerball" and spec.pb_max is not None:
        pb_draws = [(int(pb),) for pb in df_modern["powerball"].tolist()]
        pb_mat = _ball_count_matrix(pb_draws, spec.pb_max)
        results["pb_modern_uniformity"] = _uniformity_stats_for_matrix(pb_mat, 1)

        if spec.pb_barrel_min_draw is not None:
            legacy_pb = df_full[
                (df_full["draw_number"] >= spec.pb_barrel_min_draw)
                & (df_full["draw_number"] < spec.current_regime_min_draw)
            ]
            modern_pb = df_full[df_full["draw_number"] >= spec.current_regime_min_draw]
            c_leg = np.bincount(legacy_pb["powerball"].astype(int).to_numpy(), minlength=spec.pb_max + 1)[1:]
            c_mod = np.bincount(modern_pb["powerball"].astype(int).to_numpy(), minlength=spec.pb_max + 1)[1:]
            chi2_hom, p_hom, dof_hom, _ = stats.chi2_contingency(np.vstack([c_leg, c_mod]))

            pooled_pb = df_full[df_full["draw_number"] >= spec.pb_barrel_min_draw]
            pooled_mat = _ball_count_matrix([(int(pb),) for pb in pooled_pb["powerball"].tolist()], spec.pb_max)
            results["pb_pooled_uniformity"] = _uniformity_stats_for_matrix(pooled_mat, 1)
            results["pb_regime_homogeneity"] = {
                "legacy_draws": int(len(legacy_pb)),
                "modern_draws": int(len(modern_pb)),
                "chi2": round(float(chi2_hom), 3),
                "df": int(dof_hom),
                "p_value": round(float(p_hom), 5),
            }

    if spec.key == "oz_lotto":
        barrel_10 = [tuple(sorted(m + s)) for m, s in zip(df_modern["main_numbers"], df_modern["supp_numbers"])]
        b10_mat = _ball_count_matrix(barrel_10, spec.main_max)
        results["barrel10_uniformity"] = _uniformity_stats_for_matrix(b10_mat, spec.main_count + spec.supp_count)
        rel_cv_7 = math.sqrt((1.0 - 7.0 / 47.0) / (len(df_modern) * 7.0 / 47.0))
        rel_cv_10 = math.sqrt((1.0 - 10.0 / 47.0) / (len(df_modern) * 10.0 / 47.0))
        results["barrel10_precision_gain"] = {
            "extra_observations_pct": round((10.0 / 7.0 - 1.0) * 100.0, 2),
            "relative_se_reduction_pct": round((1.0 - rel_cv_10 / rel_cv_7) * 100.0, 2),
        }

    return results


def _wald_wolfowitz_runs(seq: np.ndarray) -> dict[str, float]:
    """Two-sided Wald-Wolfowitz runs test around the sequence median."""
    med = float(np.median(seq))
    signs = [1 if x > med else -1 for x in seq if x != med]
    if len(signs) < 10:
        return {"n_eff": float(len(signs)), "runs": 0.0, "expected_runs": 0.0, "z": 0.0, "p_value": 1.0}
    n1 = sum(1 for s in signs if s == 1)
    n2 = len(signs) - n1
    if n1 == 0 or n2 == 0:
        return {"n_eff": float(len(signs)), "runs": 1.0, "expected_runs": 1.0, "z": 0.0, "p_value": 1.0}
    runs = 1 + sum(1 for a, b in zip(signs[:-1], signs[1:]) if a != b)
    n = n1 + n2
    exp_runs = 1.0 + (2.0 * n1 * n2) / n
    var_runs = (2.0 * n1 * n2 * (2.0 * n1 * n2 - n)) / (n * n * (n - 1.0))
    z = (runs - exp_runs) / math.sqrt(var_runs) if var_runs > 0 else 0.0
    p = 2.0 * float(stats.norm.sf(abs(z)))
    return {
        "n_eff": int(n),
        "runs": int(runs),
        "expected_runs": round(exp_runs, 2),
        "z": round(float(z), 4),
        "p_value": round(p, 5),
    }


def _ljung_box(seq: np.ndarray, max_lag: int = 5) -> dict[str, Any]:
    """Compute sample autocorrelations and Ljung-Box Q statistic up to max_lag."""
    x = np.asarray(seq, dtype=float) - np.mean(seq)
    n = len(x)
    denom = float(np.dot(x, x))
    acf = [float(np.dot(x[:-h], x[h:]) / denom) if denom > 0 else 0.0 for h in range(1, max_lag + 1)]
    q_stat = n * (n + 2.0) * sum((r * r) / (n - h) for h, r in enumerate(acf, start=1))
    p_val = float(stats.chi2.sf(q_stat, df=max_lag))
    return {
        "lags": [round(r, 4) for r in acf],
        "q_stat": round(float(q_stat), 4),
        "df": int(max_lag),
        "p_value": round(p_val, 5),
    }


def test_temporal_independence(df_modern: pd.DataFrame, spec: GameSpec) -> dict[str, Any]:
    """Evaluate Wald-Wolfowitz runs, Ljung-Box autocorrelation, and repeat-from-last vs hypergeometric PMF."""
    sums = np.array([sum(m) for m in df_modern["main_numbers"]], dtype=float)
    odds = np.array([sum(1 for b in m if b % 2 == 1) for m in df_modern["main_numbers"]], dtype=float)
    repeats = np.array(
        [len(set(a) & set(b)) for a, b in zip(df_modern["main_numbers"].iloc[:-1], df_modern["main_numbers"].iloc[1:])],
        dtype=int,
    )

    n_rep = len(repeats)
    probs = np.array([stats.hypergeom.pmf(r, spec.main_max, spec.main_count, spec.main_count) for r in range(spec.main_count + 1)])
    obs_counts = np.bincount(repeats, minlength=spec.main_count + 1)
    exp_counts = n_rep * probs

    # Merge tail categories so every expected bucket >= 5.0
    merged_obs: list[float] = []
    merged_exp: list[float] = []
    acc_o, acc_e = 0.0, 0.0
    for o, e in zip(obs_counts, exp_counts):
        acc_o += float(o)
        acc_e += float(e)
        if acc_e >= 5.0:
            merged_obs.append(acc_o)
            merged_exp.append(acc_e)
            acc_o, acc_e = 0.0, 0.0
    if acc_e > 0:
        if merged_exp:
            merged_obs[-1] += acc_o
            merged_exp[-1] += acc_e
        else:
            merged_obs.append(acc_o)
            merged_exp.append(acc_e)

    chi2_rep = float(np.sum((np.array(merged_obs) - np.array(merged_exp)) ** 2 / np.array(merged_exp)))
    df_rep = max(1, len(merged_obs) - 1)
    p_rep = float(stats.chi2.sf(chi2_rep, df=df_rep))

    out: dict[str, Any] = {
        "sum_runs_test": _wald_wolfowitz_runs(sums),
        "sum_ljung_box": _ljung_box(sums, max_lag=5),
        "odd_ljung_box": _ljung_box(odds, max_lag=5),
        "repeat_from_last": {
            "n_transitions": int(n_rep),
            "empirical_mean": round(float(repeats.mean()), 4),
            "theoretical_mean": round(spec.main_count * spec.main_count / float(spec.main_max), 4),
            "observed_bins": [int(x) for x in obs_counts[:5]],
            "expected_bins": [round(float(x), 2) for x in exp_counts[:5]],
            "chi2": round(chi2_rep, 4),
            "df": int(df_rep),
            "p_value": round(p_rep, 5),
        },
    }

    if spec.key == "powerball" and spec.pb_max is not None:
        pb_seq = df_modern["powerball"].astype(float).to_numpy()
        pb_repeat = int(np.sum(pb_seq[1:] == pb_seq[:-1]))
        out["pb_ljung_box"] = _ljung_box(pb_seq, max_lag=5)
        out["pb_consecutive_repeats"] = {
            "observed": pb_repeat,
            "expected": round((len(pb_seq) - 1) / float(spec.pb_max), 2),
        }

    return out


def test_gap_survival(df_modern: pd.DataFrame, spec: GameSpec) -> dict[str, Any]:
    """Test geometric gap distribution and Gambler's Fallacy (top-quartile drought vs hit rate)."""
    mat = _ball_count_matrix(df_modern["main_numbers"].tolist(), spec.main_max)
    n_draws, pool_max = mat.shape
    p_hit = spec.main_count / float(pool_max)

    completed_gaps: list[int] = []
    current_gaps = np.zeros(pool_max, dtype=int)
    ewma_alpha = 0.12
    ewma_scores = np.full(pool_max, p_hit, dtype=float)

    drought_at_t: list[int] = []
    outcome_at_t: list[int] = []

    last_seen = np.full(pool_max, -1, dtype=int)
    for t in range(n_draws):
        if t >= WARMUP_DRAWS:
            for b in range(pool_max):
                gap_val = t - last_seen[b] if last_seen[b] >= 0 else t + 1
                drought_at_t.append(gap_val)
                outcome_at_t.append(int(mat[t, b]))

        for b in range(pool_max):
            hit = int(mat[t, b])
            ewma_scores[b] = ewma_alpha * hit + (1.0 - ewma_alpha) * ewma_scores[b]
            if hit == 1:
                if last_seen[b] >= 0:
                    completed_gaps.append(t - last_seen[b])
                last_seen[b] = t

    for b in range(pool_max):
        current_gaps[b] = (n_draws - 1) - last_seen[b] if last_seen[b] >= 0 else n_draws

    gaps_arr = np.array(completed_gaps, dtype=int)
    max_bin = int(max(12, np.quantile(gaps_arr, 0.90)))
    obs_g = [int(np.sum(gaps_arr == g)) for g in range(1, max_bin)] + [int(np.sum(gaps_arr >= max_bin))]
    exp_g = [len(gaps_arr) * ((1.0 - p_hit) ** (g - 1)) * p_hit for g in range(1, max_bin)] + [
        len(gaps_arr) * ((1.0 - p_hit) ** (max_bin - 1))
    ]
    chi2_geo = float(np.sum((np.array(obs_g) - np.array(exp_g)) ** 2 / np.array(exp_g)))
    p_geo = float(stats.chi2.sf(chi2_geo, df=len(obs_g) - 1))

    # Gambler's Fallacy 2x2 table: Top-Quartile Drought vs Recent/Normal
    drought_np = np.array(drought_at_t, dtype=int)
    out_np = np.array(outcome_at_t, dtype=int)
    q75 = int(np.quantile(drought_np, 0.75))
    hi_mask = drought_np >= q75
    lo_mask = ~hi_mask
    hi_hits, hi_total = int(out_np[hi_mask].sum()), int(hi_mask.sum())
    lo_hits, lo_total = int(out_np[lo_mask].sum()), int(lo_mask.sum())
    odds_ratio, p_fisher = stats.fisher_exact([[hi_hits, hi_total - hi_hits], [lo_hits, lo_total - lo_hits]])

    ball_state = [
        {
            "ball": b + 1,
            "current_drought": int(current_gaps[b]),
            "ewma_temp": round(float(ewma_scores[b]), 5),
        }
        for b in range(pool_max)
    ]

    result: dict[str, Any] = {
        "completed_gaps_count": int(len(gaps_arr)),
        "mean_gap_observed": round(float(gaps_arr.mean()), 3),
        "mean_gap_theoretical": round(1.0 / p_hit, 3),
        "geometric_chi2": round(chi2_geo, 3),
        "geometric_df": int(len(obs_g) - 1),
        "geometric_p_value": round(p_geo, 5),
        "gamblers_fallacy_test": {
            "drought_q75_threshold": q75,
            "high_drought_hit_rate": round(hi_hits / float(hi_total), 5),
            "other_hit_rate": round(lo_hits / float(lo_total), 5),
            "odds_ratio": round(float(odds_ratio), 4),
            "fisher_p_value": round(float(p_fisher), 5),
        },
        "current_ball_state": ball_state,
    }

    if spec.key == "powerball" and spec.pb_max is not None:
        pb_vals = df_modern["powerball"].astype(int).to_numpy()
        pb_last = np.full(spec.pb_max, -1, dtype=int)
        pb_ewma = np.full(spec.pb_max, 1.0 / spec.pb_max, dtype=float)
        for t, pb in enumerate(pb_vals):
            for b in range(spec.pb_max):
                pb_ewma[b] = ewma_alpha * (1.0 if (b + 1 == pb) else 0.0) + (1.0 - ewma_alpha) * pb_ewma[b]
            pb_last[pb - 1] = t
        result["current_pb_state"] = [
            {
                "ball": b + 1,
                "current_drought": int((len(pb_vals) - 1) - pb_last[b]) if pb_last[b] >= 0 else len(pb_vals),
                "ewma_temp": round(float(pb_ewma[b]), 5),
            }
            for b in range(spec.pb_max)
        ]

    return result


def analyze_pair_cooccurrence(
    df_modern: pd.DataFrame,
    spec: GameSpec,
    n_mc: int = 1000,
) -> dict[str, Any]:
    """Compute exact pairwise hypergeometric z-scores and Monte Carlo family-wise 95% threshold."""
    mat = _ball_count_matrix(df_modern["main_numbers"].tolist(), spec.main_max)
    n_draws, pool_max = mat.shape
    k = spec.main_count

    co_mat = (mat.T @ mat).astype(float)
    p_pair = (k * (k - 1)) / float(pool_max * (pool_max - 1))
    exp_pair = n_draws * p_pair
    sd_pair = math.sqrt(n_draws * p_pair * (1.0 - p_pair))
    z_mat = (co_mat - exp_pair) / sd_pair
    np.fill_diagonal(z_mat, 0.0)

    tri_i, tri_j = np.triu_indices(pool_max, k=1)
    obs_z_flat = z_mat[tri_i, tri_j]
    obs_abs_max = float(np.max(np.abs(obs_z_flat)))

    rng = np.random.default_rng(RANDOM_SEED)
    null_max_abs = np.empty(n_mc, dtype=float)
    for m in range(n_mc):
        # Generate N uniform k-subsets via random scores + argpartition
        scores = rng.random((n_draws, pool_max))
        idx = np.argpartition(scores, -k, axis=1)[:, -k:]
        sim_mat = np.zeros((n_draws, pool_max), dtype=np.float32)
        rows = np.arange(n_draws)[:, None]
        sim_mat[rows, idx] = 1.0
        sim_co = sim_mat.T @ sim_mat
        sim_z = (sim_co[tri_i, tri_j] - exp_pair) / sd_pair
        null_max_abs[m] = float(np.max(np.abs(sim_z)))

    tau_95 = float(np.quantile(null_max_abs, 0.95))
    fwer_p = float(np.mean(null_max_abs >= obs_abs_max))
    n_exceed = int(np.sum(np.abs(obs_z_flat) >= tau_95))

    top_idx = np.argsort(obs_z_flat)[::-1][:10]
    bot_idx = np.argsort(obs_z_flat)[:5]
    top_pairs = [
        {
            "pair": [int(tri_i[u] + 1), int(tri_j[u] + 1)],
            "count": int(co_mat[tri_i[u], tri_j[u]]),
            "expected": round(exp_pair, 2),
            "z_score": round(float(obs_z_flat[u]), 3),
        }
        for u in top_idx
    ]
    bot_pairs = [
        {
            "pair": [int(tri_i[u] + 1), int(tri_j[u] + 1)],
            "count": int(co_mat[tri_i[u], tri_j[u]]),
            "expected": round(exp_pair, 2),
            "z_score": round(float(obs_z_flat[u]), 3),
        }
        for u in bot_idx
    ]

    return {
        "n_pairs": int(len(tri_i)),
        "expected_pair_count": round(exp_pair, 3),
        "pair_sd": round(sd_pair, 3),
        "obs_max_abs_z": round(obs_abs_max, 3),
        "mc_fwer_95_threshold": round(tau_95, 3),
        "mc_fwer_p_value": round(fwer_p, 4),
        "pairs_exceeding_fwer_95": n_exceed,
        "top_pairs": top_pairs,
        "lowest_pairs": bot_pairs,
        "z_matrix": z_mat.tolist(),
        "null_max_abs_z": null_max_abs.tolist(),
    }


def analyze_structure_and_clusters(df_modern: pd.DataFrame, spec: GameSpec) -> dict[str, Any]:
    """Compare empirical sums to exact DP convolution and run Silhouette + 2D PCA K-Means clustering."""
    sums_grid, sum_pmf = exact_sum_pmf(spec.main_max, spec.main_count)
    sum_cdf = np.cumsum(sum_pmf)
    theo_mean = float(np.sum(sums_grid * sum_pmf))
    theo_sd = float(math.sqrt(np.sum(((sums_grid - theo_mean) ** 2) * sum_pmf)))
    q10_theo = int(sums_grid[np.searchsorted(sum_cdf, 0.10)])
    q15_theo = int(sums_grid[np.searchsorted(sum_cdf, 0.15)])
    q85_theo = int(sums_grid[np.searchsorted(sum_cdf, 0.85)])
    q90_theo = int(sums_grid[np.searchsorted(sum_cdf, 0.90)])

    half_point = spec.main_max // 2
    records: list[dict[str, float]] = []
    prev_set: set[int] | None = None
    for _, row in df_modern.iterrows():
        balls = row["main_numbers"]
        arr = np.array(balls, dtype=int)
        rep = len(set(balls) & prev_set) if prev_set is not None else 0
        records.append(
            {
                "sum_balls": float(arr.sum()),
                "span": float(arr[-1] - arr[0]),
                "min_ball": float(arr[0]),
                "max_ball": float(arr[-1]),
                "odd_count": float(np.sum(arr % 2 == 1)),
                "low_half_count": float(np.sum(arr <= half_point)),
                "consecutive_pairs": float(np.sum(np.diff(arr) == 1)),
                "repeat_prev": float(rep),
            }
        )
        prev_set = set(balls)

    feat_df = pd.DataFrame(records)
    emp_sums = feat_df["sum_balls"].to_numpy()
    t_stat, p_sum_mean = stats.ttest_1samp(emp_sums, popmean=theo_mean)
    in_80_band = float(np.mean((emp_sums >= q10_theo) & (emp_sums <= q90_theo)))

    # Standardize and sweep K-Means clusters (descriptive full-sample structure analysis)
    scaler = StandardScaler()
    x_scaled = scaler.fit_transform(feat_df.to_numpy())

    silhouettes: list[dict[str, Any]] = []
    best_k = 2
    best_sil = -1.0
    best_labels = np.zeros(len(feat_df), dtype=int)

    for k_val in range(2, 8):
        km = KMeans(n_clusters=k_val, n_init=20, random_state=RANDOM_SEED)
        labels = km.fit_predict(x_scaled)
        sil = float(silhouette_score(x_scaled, labels))
        silhouettes.append({"k": k_val, "silhouette": round(sil, 4)})
        if sil > best_sil:
            best_sil = sil
            best_k = k_val
            best_labels = labels

    pca = PCA(n_components=2, random_state=RANDOM_SEED)
    coords = pca.fit_transform(x_scaled)

    feat_df["cluster"] = best_labels
    cluster_profiles = []
    for cid in sorted(feat_df["cluster"].unique()):
        sub = feat_df[feat_df["cluster"] == cid]
        cluster_profiles.append(
            {
                "cluster": int(cid),
                "count": int(len(sub)),
                "share": round(float(len(sub) / len(feat_df)), 4),
                "mean_sum": round(float(sub["sum_balls"].mean()), 1),
                "mean_span": round(float(sub["span"].mean()), 1),
                "mean_odd": round(float(sub["odd_count"].mean()), 2),
                "mean_low_half": round(float(sub["low_half_count"].mean()), 2),
                "mean_consecutive": round(float(sub["consecutive_pairs"].mean()), 2),
            }
        )

    return {
        "sum_distribution": {
            "theoretical_mean": round(theo_mean, 3),
            "theoretical_sd": round(theo_sd, 3),
            "empirical_mean": round(float(emp_sums.mean()), 3),
            "empirical_sd": round(float(emp_sums.std(ddof=1)), 3),
            "mean_ttest_p_value": round(float(p_sum_mean), 5),
            "theoretical_q10_q90": [q10_theo, q90_theo],
            "theoretical_q15_q85": [q15_theo, q85_theo],
            "empirical_pct_in_q10_q90": round(in_80_band, 4),
            "dp_sums": sums_grid.tolist(),
            "dp_pmf": sum_pmf.tolist(),
            "empirical_sums": emp_sums.astype(int).tolist(),
        },
        "clustering": {
            "silhouette_sweep": silhouettes,
            "optimal_k": int(best_k),
            "best_silhouette": round(best_sil, 4),
            "pca_explained_variance_ratio": [round(float(v), 4) for v in pca.explained_variance_ratio_],
            "cluster_profiles": cluster_profiles,
            "pca_x": np.round(coords[:, 0], 4).tolist(),
            "pca_y": np.round(coords[:, 1], 4).tolist(),
            "cluster_labels": best_labels.astype(int).tolist(),
            "odd_counts": feat_df["odd_count"].astype(int).tolist(),
        },
    }


def run_statistical_research(
    df_modern: pd.DataFrame,
    df_full: pd.DataFrame,
    spec: GameSpec,
    n_mc_pairs: int = 1000,
) -> dict[str, Any]:
    """Execute full statistical randomness and structural research suite for one game."""
    return {
        "uniformity": test_ball_uniformity(df_modern, df_full, spec),
        "temporal": test_temporal_independence(df_modern, spec),
        "gap_survival": test_gap_survival(df_modern, spec),
        "pairs": analyze_pair_cooccurrence(df_modern, spec, n_mc=n_mc_pairs),
        "structure": analyze_structure_and_clusters(df_modern, spec),
    }
