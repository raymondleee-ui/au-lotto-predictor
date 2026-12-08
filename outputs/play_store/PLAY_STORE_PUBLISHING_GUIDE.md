# Google Play Console Publishing Guide — AU Lotto Lucky Picks (`v2.3.0`, versionCode `18`)

## 1. Ready-Made Build Artifacts
| Artifact | Purpose | Path |
|---|---|---|
| **Play Store Signed App Bundle (.aab)** | Upload directly to Google Play Console (Internal/Closed Testing or Production) — **built with live AdMob IDs** | `outputs/play_store/AU_Lotto_Lucky_Picks_v2.3.0.aab` |
| **Play Store Preview APK (.apk)** | Side-load on your Android phone to preview Free / Ads / Billing UI (**built with live AdMob IDs** — do not tap live ads on personal devices) | `outputs/play_store/AU_Lotto_Lucky_Picks_PlayStore_Preview_v2.3.0.apk` |
| **Personal Unlocked APK (.apk)** | Your private 100% unlocked ad-free build (synced to private Google Drive) | `outputs/AU_Lotto_Predictor_v2.0.apk` |
| **Play Store High-Res Icon (512×512)** | Upload under Store Listing -> App icon | `outputs/play_store/play_store_icon_512x512.png` |
| **Play Store Feature Graphic (1024×500)** | Upload under Store Listing -> Feature graphic | `outputs/play_store/feature_graphic_1024x500.png` |
| **Privacy Policy HTML & app-ads.txt** | Publish via GitHub Pages (`/docs`) at `https://raymondleee-ui.github.io/au-lotto-predictor/privacy-policy.html` (`docs/app-ads.txt` also published) | `docs/privacy-policy.html` |

---

## 2. Monetization Tiers Built Into `playstore` Flavor
- **Free Explorer:**
  - Full `My Tickets` auto-checker & prize grading + live results + `Hot & Rare` + `Guide`
  - **Line 1 preview** of `Smart Jackpot` and `Classic Mix` across all 5 AU games (Lines 2–5 locked)
  - **3 basic phone spins/day** (`FREE_DAILY_SPIN_LIMIT = 3`)
  - Bottom **AdMob Adaptive Banner** (`AdMobBannerBar`)
- **Rewarded Video Ad (Free 24-Hour Cloud Pass):**
  - Watching 1 rewarded video unlocks **all 5 `Smart Jackpot` & 5 `Classic Mix` cloud lines across all 5 games for 24 hours**, and pauses banner ads during the pass.
- **Ad-Free Lite (`ad_free_lite` — `$4.99 AUD` one-time):**
  - Removes banner ads permanently + unlimited basic phone spins.
- **VIP Pro (`vip_monthly` `$2.99/mo`, `vip_yearly` `$19.99/yr` AUD):**
  - 100% Ad-Free + permanent `100% Cloud Scan` + `PowerHit (PH)` + `Wide Net (8)` + `Varied System 7–12 & PowerHit Systems` + `Spin & Lock Lucky Numbers`.

> **Live AdMob Production Mode (`BuildConfig.IS_TEST_ADS == false`):** `AU_Lotto_Lucky_Picks_v2.3.0.aab` is now compiled with your live AdMob IDs (`ca-app-pub-1377789432365095~4158106855`), so the test-mode `"Preview Tiers"` strip is automatically hidden and live AdMob units are active. Do **not** tap live ads during testing on your own phone; register your Android device as an AdMob Test Device in the AdMob console before clicking any test ads.

---

## 3. Live AdMob IDs & Future Key Rotation
Your live AdMob IDs are stored in local `android_app/keystore.properties` (git-ignored, never committed to GitHub) and automatically injected during `playstore` builds:
- **App ID:** `ca-app-pub-1377789432365095~4158106855`
- **Banner Unit ID:** `ca-app-pub-1377789432365095/4462514135`
- **Rewarded Unit ID:** `ca-app-pub-1377789432365095/1587396795`
- **`docs/app-ads.txt`:** `google.com, pub-1377789432365095, DIRECT, f08c47fec0942fa0`

To rotate IDs or bump versions later:
1. Update the `ADMOB_*` values in `android_app/keystore.properties` and increment `versionCode` / `versionName` in `android_app/app/build.gradle.kts`.
2. Rebuild ONLY the Play Store bundle:
   ```powershell
   cd c:\Users\raymo\lotto\android_app
   .\gradlew.bat bundlePlaystoreRelease
   ```
3. Copy `android_app\app\build\outputs\bundle\playstoreRelease\app-playstore-release.aab` and upload to Play Console.

---

## 4. Google Play Console Product SKUs to Create
Under **Monetize -> Products -> In-app products**:
1. Product ID: **`ad_free_lite`**
   - Name: `Ad-Free Lite (Lifetime Banner Removal)`
   - Price: `$4.99 AUD` (set AU default & auto-convert for global regions)

Under **Monetize -> Products -> Subscriptions**:
1. Subscription ID: **`vip_monthly`**
   - Base Plan ID: `monthly-auto` | Billing period: `1 Month` | Price: `$2.99 AUD`
2. Subscription ID: **`vip_yearly`**
   - Base Plan ID: `yearly-auto` | Billing period: `1 Year` | Price: `$19.99 AUD`

---

## 5. Google Play Console Store Listing Copy (Ready to Paste)
- **App Name (30 chars max):** `AU Lotto Lucky Picks`
- **Short Description (80 chars max):** `Smart statistical numbers & auto ticket checker for all 5 Australian lotteries.`
- **Full Description:**
  > AU Lotto Lucky Picks is an independent statistical companion and ticket tracker built specifically for Australian lottery games: **Powerball**, **Oz Lotto**, **Saturday Lotto**, **Weekday Windfall**, and **Set for Life**.
  >
  > **Key Features**
  > - **Daily & Weekly Statistical Cloud Picks:** Fresh number combinations updated automatically after every official draw result.
  > - **Prize-Splitting Awareness ("Smart Jackpot"):** Balances statistical draw trends with unpopularity filtering on rare high numbers (32+) so you avoid common calendar sequences.
  > - **Instant Auto Ticket Checker:** Save your picks once and automatically check matched numbers and prize divisions (Division 1 through Division 9) as soon as new results arrive.
  > - **Live Draw Sync & Hot/Rare Stats:** View the latest winning numbers, supplementary balls, overdue streaks, and draw frequency rankings offline or online.
  > - **Interactive Play Slip Grid:** Tap any line to highlight numbers on an authentic AU lotto coupon grid before filling out your paper or official digital slip.
  > - **Flexible Access:** Enjoy Line 1 previews, full ticket checking, and 3 free spins daily, watch an optional video for a 24-hour Cloud Pass, remove banners once with Ad-Free Lite, or unlock System 7–12 wheels, PowerHit (PH), Wide Net (8), and Spin & Lock numbers with VIP Pro.
  >
  > *Entertainment & Statistical Companion Notice: AU Lotto Lucky Picks does not sell lottery tickets, accept wagers, or guarantee prizes, and is not affiliated with any lottery operator. Must be 18+.*

---

## 6. Play Console Compliance Checklist
1. **Privacy Policy URL (GitHub Pages):**
   - Enable GitHub Pages on repo `raymondleee-ui/au-lotto-predictor` (`Branch: main`, `Folder: /docs`).
   - Live URL: `https://raymondleee-ui.github.io/au-lotto-predictor/privacy-policy.html`
   - Also paste your `app-ads.txt` line into `docs/app-ads.txt` later once AdMob gives you your Publisher ID (`pub-XXXXXXXXXXXXXXXX`).
2. **App Content -> Advertising ID:** Answer **Yes** -> Select **Advertising or marketing** & **Analytics** (required because `play-services-ads` merges `com.google.android.gms.permission.AD_ID` in the Play Store bundle).
3. **App Content -> Content Rating (IARC):** Choose **Utility / Entertainment** -> Flag **Simulated gambling / Lottery reference** as appropriate -> Select **18+ / Adults Only** target audience (never select children under 18).
4. **App Content -> Real-Money Gambling Disclosure:** Select **No** for real-money gambling/purchasing tickets inside the app; app is strictly an informational & statistical companion.
5. **App Content -> Data Safety Form:**
   - **Device or other IDs (Advertising ID):** Collected by Google AdMob SDK (optional/advertising, encrypted in transit).
   - **Financial info (Purchase history):** Handled by Google Play Billing for entitlement verification.
   - **App interactions & Diagnostics:** Collected by AdMob SDK for ad performance/crash stability.
6. **Closed Testing Rule (New Personal Play Console Accounts):** If your Play Console account is a newly registered personal developer account, Google requires **12 opted-in testers continuously for 14 days** on a Closed Testing track before enabling the Production release button.
