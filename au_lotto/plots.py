"""Publication-quality diagnostic and model benchmark plots for Powerball and Oz Lotto."""

from __future__ import annotations

from pathlib import Path
from typing import Any

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np

from .config import FIGURES_DIR


def _setup_style() -> None:
    """Configure readable typography and gridlines."""
    plt.rcParams.update(
        {
            "figure.dpi": 150,
            "axes.spines.top": False,
            "axes.spines.right": False,
            "axes.grid": True,
            "grid.alpha": 0.25,
            "font.size": 10,
            "axes.titlesize": 11,
            "axes.labelsize": 10,
        }
    )


def plot_powerball_frequency_and_gaps(pb_stats: dict[str, Any], out_dir: Path) -> Path:
    """Plot Powerball 1..35 main & 1..20 PB uniformity with 95% CI bands and current droughts."""
    _setup_style()
    fig, axes = plt.subplots(2, 2, figsize=(15, 9), constrained_layout=True)

    # Panel A: Main 1..35 observed vs expected
    main_u = pb_stats["uniformity"]["main_uniformity"]
    balls = np.array([r["ball"] for r in main_u["per_ball"]])
    counts = np.array([r["count"] for r in main_u["per_ball"]])
    exp_c = main_u["expected_count"]
    se_c = np.sqrt(main_u["n_draws"] * main_u["expected_prob"] * (1.0 - main_u["expected_prob"]))

    colors = ["#0ea5e9" if b <= 31 else "#10b981" for b in balls]
    axes[0, 0].bar(balls, counts, color=colors, alpha=0.85, label="Observed Count")
    axes[0, 0].axhline(exp_c, color="#ef4444", lw=1.8, label=f"Expected ({exp_c:.1f})")
    axes[0, 0].axhspan(exp_c - 1.96 * se_c, exp_c + 1.96 * se_c, color="#ef4444", alpha=0.12, label="95% Binomial Band")
    axes[0, 0].set_title(f"Powerball Main (1–35, N={main_u['n_draws']}) — Adj. χ²={main_u['chi2_fpc_adjusted']}, p={main_u['p_value']}")
    axes[0, 0].set_xlabel("Ball Number (Blue: 1–31, Green: 32–35)")
    axes[0, 0].set_ylabel("Draw Count")
    axes[0, 0].legend(loc="lower right", fontsize=8)

    # Panel B: Main 1..35 current drought
    droughts = np.array([r["current_drought"] for r in pb_stats["gap_survival"]["current_ball_state"]])
    d_colors = ["#f59e0b" if d >= np.quantile(droughts, 0.75) else "#64748b" for d in droughts]
    axes[0, 1].bar(balls, droughts, color=d_colors, alpha=0.88)
    axes[0, 1].axhline(1.0 / main_u["expected_prob"], color="#ef4444", ls="--", lw=1.5, label=f"Mean Gap ({1/main_u['expected_prob']:.1f})")
    axes[0, 1].set_title(f"Powerball Main Current Drought (Amber = Top Quartile, Fisher p={pb_stats['gap_survival']['gamblers_fallacy_test']['fisher_p_value']})")
    axes[0, 1].set_xlabel("Ball Number")
    axes[0, 1].set_ylabel("Draws Since Last Seen")
    axes[0, 1].legend(fontsize=8)

    # Panel C: Powerball 1..20 modern vs pooled
    pb_u = pb_stats["uniformity"]["pb_modern_uniformity"]
    pb_pool = pb_stats["uniformity"]["pb_pooled_uniformity"]
    pb_balls = np.array([r["ball"] for r in pb_u["per_ball"]])
    pb_cnt = np.array([r["count"] for r in pb_u["per_ball"]])
    pb_exp = pb_u["expected_count"]
    pb_se = np.sqrt(pb_u["n_draws"] * pb_u["expected_prob"] * (1.0 - pb_u["expected_prob"]))
    axes[1, 0].bar(pb_balls, pb_cnt, color="#8b5cf6", alpha=0.85, label=f"Modern N={pb_u['n_draws']}")
    axes[1, 0].axhline(pb_exp, color="#ef4444", lw=1.8, label=f"Expected ({pb_exp:.1f})")
    axes[1, 0].axhspan(pb_exp - 1.96 * pb_se, pb_exp + 1.96 * pb_se, color="#ef4444", alpha=0.12)
    axes[1, 0].set_title(f"Powerball Barrel (1–20) — Modern p={pb_u['p_value']}, Pooled 717-Draw p={pb_pool['p_value']}")
    axes[1, 0].set_xlabel("Powerball Number")
    axes[1, 0].set_ylabel("Draw Count")
    axes[1, 0].legend(fontsize=8)

    # Panel D: Powerball 1..20 current drought
    pb_dr = np.array([r["current_drought"] for r in pb_stats["gap_survival"]["current_pb_state"]])
    axes[1, 1].bar(pb_balls, pb_dr, color="#ec4899", alpha=0.85)
    axes[1, 1].axhline(20.0, color="#0f172a", ls="--", lw=1.4, label="Theoretical Mean Gap (20.0)")
    axes[1, 1].set_title("Powerball Barrel (1–20) Current Drought")
    axes[1, 1].set_xlabel("Powerball Number")
    axes[1, 1].set_ylabel("Draws Since Last Seen")
    axes[1, 1].legend(fontsize=8)

    out_path = out_dir / "powerball_frequency_and_gaps.png"
    fig.savefig(out_path, bbox_inches="tight")
    plt.close(fig)
    return out_path


def plot_oz_lotto_frequency_and_barrel10(oz_stats: dict[str, Any], out_dir: Path) -> Path:
    """Plot Oz Lotto 7/47 main vs 10/47 full barrel frequencies and drought profile."""
    _setup_style()
    fig, axes = plt.subplots(2, 1, figsize=(15, 8.5), constrained_layout=True)

    main_u = oz_stats["uniformity"]["main_uniformity"]
    b10_u = oz_stats["uniformity"]["barrel10_uniformity"]
    balls = np.array([r["ball"] for r in main_u["per_ball"]])

    f7 = np.array([r["freq"] for r in main_u["per_ball"]]) / main_u["expected_prob"]
    f10 = np.array([r["freq"] for r in b10_u["per_ball"]]) / b10_u["expected_prob"]

    w = 0.42
    axes[0].bar(balls - w / 2, f7, width=w, color="#0ea5e9", label=f"Main 7/47 Relative Freq (p={main_u['p_value']})")
    axes[0].bar(balls + w / 2, f10, width=w, color="#10b981", label=f"Full Barrel 10/47 Relative Freq (p={b10_u['p_value']})")
    axes[0].axhline(1.0, color="#ef4444", lw=1.6, ls="--", label="Uniform Expectation (1.00)")
    axes[0].set_title(
        f"Oz Lotto (1–47, N={main_u['n_draws']}): Main 7/47 vs Full 10-Ball Physical Barrel (+42.9% observations/draw)"
    )
    axes[0].set_xlabel("Ball Number")
    axes[0].set_ylabel("Observed / Expected Ratio")
    axes[0].legend(fontsize=9)

    droughts = np.array([r["current_drought"] for r in oz_stats["gap_survival"]["current_ball_state"]])
    colors = ["#10b981" if b >= 32 else "#3b82f6" for b in balls]
    axes[1].bar(balls, droughts, color=colors, alpha=0.88)
    axes[1].axhline(47.0 / 7.0, color="#ef4444", ls="--", lw=1.5, label=f"Theoretical Mean Gap ({47/7:.2f})")
    axes[1].set_title("Oz Lotto Current Drought by Ball (Blue: Birthday 1–31, Green: Anti-Crowd 32–47)")
    axes[1].set_xlabel("Ball Number")
    axes[1].set_ylabel("Draws Since Last Seen")
    axes[1].legend(fontsize=9)

    out_path = out_dir / "oz_lotto_frequency_and_barrel10.png"
    fig.savefig(out_path, bbox_inches="tight")
    plt.close(fig)
    return out_path


def plot_structural_distributions_and_pca(
    pb_stats: dict[str, Any],
    oz_stats: dict[str, Any],
    out_dir: Path,
) -> Path:
    """Plot exact DP sum PMFs vs empirical sums, K-Means silhouette curves, and 2D PCA clusters."""
    _setup_style()
    fig, axes = plt.subplots(2, 3, figsize=(16, 9), constrained_layout=True)

    for row_idx, (label, st) in enumerate([("Powerball (7/35)", pb_stats), ("Oz Lotto (7/47)", oz_stats)]):
        sd = st["structure"]["sum_distribution"]
        cl = st["structure"]["clustering"]

        # Col 0: Empirical histogram vs exact DP theoretical PMF
        axes[row_idx, 0].hist(sd["empirical_sums"], bins=22, density=True, color="#3b82f6", alpha=0.55, label="Empirical Draws")
        axes[row_idx, 0].plot(sd["dp_sums"], sd["dp_pmf"], color="#ef4444", lw=2.0, label="Exact DP Theory PMF")
        axes[row_idx, 0].axvline(sd["theoretical_mean"], color="#0f172a", ls="--", lw=1.2, label=f"Mean={sd['theoretical_mean']:.1f}")
        axes[row_idx, 0].set_title(f"{label} Sum Distribution (p={sd['mean_ttest_p_value']})")
        axes[row_idx, 0].set_xlabel("Sum of 7 Main Balls")
        axes[row_idx, 0].set_ylabel("Density / Probability")
        axes[row_idx, 0].legend(fontsize=8)

        # Col 1: Silhouette sweep + 2D PCA colored by Cluster
        ks = [x["k"] for x in cl["silhouette_sweep"]]
        sils = [x["silhouette"] for x in cl["silhouette_sweep"]]
        axes[row_idx, 1].plot(ks, sils, marker="o", color="#8b5cf6", lw=2)
        axes[row_idx, 1].axvline(cl["optimal_k"], color="#ef4444", ls="--", label=f"Best k={cl['optimal_k']} (sil={cl['best_silhouette']})")
        axes[row_idx, 1].set_title(f"{label} K-Means Silhouette Sweep")
        axes[row_idx, 1].set_xlabel("Number of Clusters (k)")
        axes[row_idx, 1].set_ylabel("Silhouette Score")
        axes[row_idx, 1].legend(fontsize=8)

        # Col 2: 2D PCA scatter colored by cluster & annotated with explained variance
        sc = axes[row_idx, 2].scatter(
            cl["pca_x"],
            cl["pca_y"],
            c=cl["cluster_labels"],
            cmap="tab10",
            alpha=0.72,
            s=22,
        )
        axes[row_idx, 2].set_title(
            f"{label} 2D PCA Clusters ({100*cl['pca_explained_variance_ratio'][0]:.1f}% + {100*cl['pca_explained_variance_ratio'][1]:.1f}% var)"
        )
        axes[row_idx, 2].set_xlabel("PC1")
        axes[row_idx, 2].set_ylabel("PC2")
        fig.colorbar(sc, ax=axes[row_idx, 2], label="Cluster")

    out_path = out_dir / "structural_distributions_and_pca.png"
    fig.savefig(out_path, bbox_inches="tight")
    plt.close(fig)
    return out_path


def plot_pair_cooccurrence_heatmaps(
    pb_stats: dict[str, Any],
    oz_stats: dict[str, Any],
    out_dir: Path,
) -> Path:
    """Plot standardized hypergeometric pair z-score matrices and Monte Carlo null max-|z|."""
    _setup_style()
    fig, axes = plt.subplots(2, 2, figsize=(14, 10), constrained_layout=True)

    for row_idx, (label, st) in enumerate([("Powerball (7/35)", pb_stats), ("Oz Lotto (7/47)", oz_stats)]):
        p_info = st["pairs"]
        z_mat = np.array(p_info["z_matrix"])
        im = axes[row_idx, 0].imshow(z_mat, cmap="coolwarm", vmin=-3.5, vmax=3.5, aspect="auto")
        axes[row_idx, 0].set_title(f"{label} Pairwise Co-Occurrence Z-Scores (Obs max|z|={p_info['obs_max_abs_z']})")
        axes[row_idx, 0].set_xlabel("Ball Index - 1")
        axes[row_idx, 0].set_ylabel("Ball Index - 1")
        fig.colorbar(im, ax=axes[row_idx, 0], label="Hypergeometric z")

        axes[row_idx, 1].hist(p_info["null_max_abs_z"], bins=28, color="#64748b", alpha=0.8, label="1,000 Uniform MC Nulls")
        axes[row_idx, 1].axvline(p_info["mc_fwer_95_threshold"], color="#f59e0b", lw=2, ls="--", label=f"95% FWER τ={p_info['mc_fwer_95_threshold']}")
        axes[row_idx, 1].axvline(p_info["obs_max_abs_z"], color="#ef4444", lw=2, label=f"Observed Max|z|={p_info['obs_max_abs_z']} (p={p_info['mc_fwer_p_value']})")
        axes[row_idx, 1].set_title(f"{label} Family-Wise Multiple Testing Null Distribution")
        axes[row_idx, 1].set_xlabel("Max |z| Across All Pairs")
        axes[row_idx, 1].set_ylabel("Simulated History Count")
        axes[row_idx, 1].legend(fontsize=8)

    out_path = out_dir / "pair_cooccurrence_heatmaps.png"
    fig.savefig(out_path, bbox_inches="tight")
    plt.close(fig)
    return out_path


def plot_model_benchmark_and_calibration(
    pb_eval: dict[str, Any],
    oz_eval: dict[str, Any],
    out_dir: Path,
) -> Path:
    """Plot out-of-sample Log-Loss vs Uniform with 95% bootstrap CIs and calibration reliability."""
    _setup_style()
    fig, axes = plt.subplots(2, 2, figsize=(15, 9), constrained_layout=True)

    for row_idx, (label, ev) in enumerate([("Powerball Main (7/35)", pb_eval), ("Oz Lotto Main (7/47)", oz_eval)]):
        rows = ev["metrics_table"]
        names = [r["model"].replace("EmpiricalBayesDirichlet", "DirichletEB").replace("RegularizedLogisticHazard", "RegLogistic").replace("GradientBoostedHazard", "GBDT").replace("CalibratedStackingEnsemble", "StackEnsemble").replace("DeepSetTransformer", "Transformer") for r in rows]
        diffs = [r["loss_diff_vs_uniform"] for r in rows]
        lo_err = [r["loss_diff_vs_uniform"] - r["loss_diff_ci95"][0] for r in rows]
        hi_err = [r["loss_diff_ci95"][1] - r["loss_diff_vs_uniform"] for r in rows]
        y_pos = np.arange(len(names))

        bar_colors = ["#10b981" if d < 0 else "#ef4444" for d in diffs]
        axes[row_idx, 0].barh(y_pos, diffs, xerr=[lo_err, hi_err], color=bar_colors, alpha=0.85, capsize=3)
        axes[row_idx, 0].axvline(0.0, color="#0f172a", lw=1.4, ls="--", label="Uniform Null (0.0)")
        axes[row_idx, 0].set_yticks(y_pos)
        axes[row_idx, 0].set_yticklabels(names, fontsize=9)
        axes[row_idx, 0].set_title(f"{label} Test Log-Loss Δ vs Uniform (±95% Bootstrap CI)")
        axes[row_idx, 0].set_xlabel("Log-Loss Difference (Negative = Better than Uniform)")
        axes[row_idx, 0].legend(fontsize=8)

        # Calibration curves
        for model_name, col in [
            ("UniformBaseline", "#0f172a"),
            ("EmpiricalBayesDirichlet", "#3b82f6"),
            ("DeepSetTransformer", "#8b5cf6"),
            ("CalibratedStackingEnsemble", "#10b981"),
        ]:
            bins = ev["calibration_curves"][model_name]
            axes[row_idx, 1].plot(
                [b["mean_pred"] for b in bins],
                [b["mean_obs"] for b in bins],
                marker="o",
                lw=1.8,
                color=col,
                label=model_name,
            )
        p_exp = ev["draw_k"] / float(ev["pool_max"])
        axes[row_idx, 1].plot([p_exp * 0.7, p_exp * 1.3], [p_exp * 0.7, p_exp * 1.3], ls=":", color="#64748b", label="Perfect Calibration")
        axes[row_idx, 1].set_title(f"{label} Out-of-Sample Reliability / Calibration")
        axes[row_idx, 1].set_xlabel("Predicted Ball Probability")
        axes[row_idx, 1].set_ylabel("Observed Hit Rate")
        axes[row_idx, 1].legend(fontsize=8)

    out_path = out_dir / "model_benchmark_and_calibration.png"
    fig.savefig(out_path, bbox_inches="tight")
    plt.close(fig)
    return out_path


def plot_upcoming_predictions_profile(
    pb_pred: dict[str, Any],
    oz_pred: dict[str, Any],
    out_dir: Path,
) -> Path:
    """Visualize upcoming ball posterior probabilities vs anti-crowd EV multipliers."""
    _setup_style()
    fig, axes = plt.subplots(2, 1, figsize=(15, 8.5), constrained_layout=True)

    for idx, (pred, ax) in enumerate([(oz_pred, axes[0]), (pb_pred, axes[1])]):
        tbl = pred["main_ball_rankings"]
        balls = np.array([r["ball"] for r in tbl])
        post = np.array([r["posterior_prob"] for r in tbl])
        ev = np.array([r["ev_score"] for r in tbl])
        unif = tbl[0]["uniform_prob"]

        ev_norm = ev / np.mean(ev) * unif
        colors = ["#10b981" if b >= 32 else "#3b82f6" for b in balls]
        ax.bar(balls - 0.18, post, width=0.36, color="#64748b", alpha=0.75, label="Ensemble Posterior Prob")
        ax.bar(balls + 0.18, ev_norm, width=0.36, color=colors, alpha=0.88, label="Anti-Crowd EV Score (Scaled)")
        ax.axhline(unif, color="#ef4444", ls="--", lw=1.5, label=f"Uniform Baseline ({unif:.4f})")
        tgt = pred["upcoming_target"]
        ax.set_title(
            f"{pred['game_name']} Draw {tgt['draw_number']} ({tgt['draw_date']}): Posterior vs Anti-Crowd EV Profile (Green: Anti-Crowd 32+)"
        )
        ax.set_ylim(0.0, float(max(np.max(post), np.max(ev_norm))) * 1.24)
        ax.set_xlabel("Ball Number")
        ax.set_ylabel("Probability / Scaled EV Score")
        ax.legend(fontsize=8, loc="upper left", ncol=3)

    out_path = out_dir / "upcoming_predictions_profile.png"
    fig.savefig(out_path, bbox_inches="tight")
    plt.close(fig)
    return out_path


def generate_all_figures(
    pb_stats: dict[str, Any],
    oz_stats: dict[str, Any],
    pb_eval: dict[str, Any],
    oz_eval: dict[str, Any],
    pb_pred: dict[str, Any],
    oz_pred: dict[str, Any],
    out_dir: Path = FIGURES_DIR,
) -> list[Path]:
    """Render and save all 6 diagnostic and prediction PNG figures."""
    out_dir.mkdir(parents=True, exist_ok=True)
    return [
        plot_powerball_frequency_and_gaps(pb_stats, out_dir),
        plot_oz_lotto_frequency_and_barrel10(oz_stats, out_dir),
        plot_structural_distributions_and_pca(pb_stats, oz_stats, out_dir),
        plot_pair_cooccurrence_heatmaps(pb_stats, oz_stats, out_dir),
        plot_model_benchmark_and_calibration(pb_eval, oz_eval, out_dir),
        plot_upcoming_predictions_profile(pb_pred, oz_pred, out_dir),
    ]
