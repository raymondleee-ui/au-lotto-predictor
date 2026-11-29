# Automated Nightly Cloud Setup (No Colab Needed)

Your repository is already initialized locally on branch `main` with the full automated workflow in [nightly_lotto_sync.yml](.github/workflows/nightly_lotto_sync.yml).

## 3-Minute Setup to Activate Nightly Cloud Updates

1. **Create a new GitHub repository** (public or private) on github.com — for example `yourusername/au-lotto-predictor`.
2. **Push this local repository to GitHub** from `c:\Users\raymo\lotto`:
   ```powershell
   git remote add origin https://github.com/yourusername/au-lotto-predictor.git
   git push -u origin main
   ```
3. **Trigger a test run once** on GitHub -> **Actions** -> **Nightly AU Lotto Cloud Sweep** -> **Run workflow**.
   After that, GitHub Actions runs **every night automatically** (~1 hour after each Australian draw, with automatic late-publish retries) for **\$0.00/month** and updates `outputs/cloud_predictions.json`.
4. **Connect your Android app** (for public repos; optional since your phone also syncs directly from live archives automatically):
   - Open **AU Lotto Predictor** -> **Auto-Update** -> **Connect GitHub Cloud Feed**
   - Enter `yourusername/au-lotto-predictor` and tap **Save & Sync**.
   - Every phone running your app will immediately pull the latest 100% exhaustive 5-game cloud sweep!
