# Australian Powerball & Oz Lotto Research and Prediction System

An end-to-end statistical auditing, causal machine learning, PyTorch sequence modeling, and parimutuel expected-value (EV) optimization system for **Australian Powerball (`7/35 + PB 1/20`)** and **Oz Lotto (`7/47 + 3 Supp`)**.

## Architecture

- **`au_lotto/data.py`**: Fetches and caches official historical draw tables from Lottolyzer (`en.lottolyzer.com`) with `powerball.net` fallback, persists raw and rule-regime-filtered CSVs under `data/`, and audits schema integrity and missing values.
- **`au_lotto/stats_research.py`**: Runs finite-population corrected $\chi^2$ uniformity tests, Benjamini-Hochberg FDR, Powerball regime homogeneity tests, Oz Lotto 10-ball physical barrel variance reduction analysis, exact DP sum convolutions, Wald-Wolfowitz runs, Ljung-Box $Q$ autocorrelation, Gambler's Fallacy Fisher exact tests, 1,000-MC pair co-occurrence FWER thresholds, and K-Means + 2D PCA draw clustering.
- **`au_lotto/features.py` & `au_lotto/models.py`**: Constructs strictly causal per-ball rolling/EWMA/drought/pair-context features on chronological `70% / 15% / 15%` Train/Val/Test splits (`StandardScaler` fit strictly on `train`) and benchmarks `UniformBaseline`, `EmpiricalBayesDirichlet`, `RegularizedLogisticHazard`, `GradientBoostedHazard`, PyTorch `DeepSetTransformer`, and `CalibratedStackingEnsemble`.
- **`au_lotto/backtest.py`**: Computes out-of-sample Log-Loss, Brier Score, ROC-AUC, PR-AUC, top-$k$ hit rate, confusion matrices, calibration reliability bins, slice error analysis (`1..31` vs `32+`), and 1,000-bootstrap 95% confidence intervals.
- **`au_lotto/predictor.py`**: Combines calibrated ensemble posteriors with a Poisson crowd-sharing model (birthday/lucky-number anti-crowd optimization) and runs vectorized Monte Carlo candidate filtering + submodular wheel coverage to generate 3 portfolios per game.
- **`notebooks/au_lotto_colab_gpu.ipynb`**: Self-contained **Google Colab Cloud GPU** notebook (powered by your Gemini subscription Compute Units) scaling Deep Set-Transformer multi-seed sweeps and **25,000,000-combination CUDA Tensor Monte Carlo** search on T4/L4/A100 GPUs.

## Quickstart (Local CLI)

```powershell
# Run full fetch, audit, statistical research, ML benchmark, plots & predictions
.\.venv\Scripts\python.exe -m au_lotto run-all

# Force live refresh from archive
.\.venv\Scripts\python.exe -m au_lotto run-all --refresh

# Run automated unit & causal non-leakage tests
.\.venv\Scripts\pytest.exe -v tests/test_lotto_system.py
```

## Using Your Gemini Colab Cloud GPU

1. Open `notebooks/au_lotto_colab_gpu.ipynb` in your IDE (or upload/open in Google Colab).
2. Click the kernel selector in the top-right and select **Colab** (connect to a GPU runtime such as **T4**, **L4**, or **A100** using your Gemini subscription Compute Units).
3. Click **Run All** — the notebook automatically fetches live draw histories and scales the CUDA tensor Monte Carlo search to **25,000,000 combinations**.
