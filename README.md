# GitReel

A clean-room native Android short-video-style GitHub discovery client built with Kotlin, Jetpack Compose, Room WAL, Coil 3, and Media3 ExoPlayer, backed by a zero-cost GitHub Actions pre-enriched sharded feed pipeline and an optional strict-allowlist Cloudflare Worker accelerator.

## Architecture

- **`android/`** — Native Android app (`minSdk = 26`, `compileSdk = 36`, `targetSdk = 35`):
  - `VerticalPager(beyondViewportPageCount = 1)` with crisp critical-damping spring snap, 0ms hot-buffer pull-to-refresh, Coil 3 next-2-card pre-decoding, and single shared Media3 `ExoPlayer` pool.
  - Room WAL local database with 30-day hard seen cooldown, multi-signal taste engine (30-day half-life decay), `0.25..3.2x` taste affinity, MMR + bounded UCB exploration, custom radars, and transparent "Why recommended" explanations.
  - Zero-allocation Compose `Canvas` geek particle background (`OFF` / `SUBTLE` / `GEEK`) tinted with each repo's precomputed accent RGB.
  - Zero-backend GitHub authentication via Classic OAuth Device Flow (`public_repo user:follow`) plus quick PAT login encrypted via Android Keystore AES-256-GCM.
  - Native CommonMark README viewer with automatic `README.zh-CN.md` priority and optional BYOK OpenAI-compatible block translation (preserving fenced code blocks).
- **`pipeline/`** — Node.js ESM sharded feed builder (`.github/workflows/feed-pipeline.yml`):
  - Enforces anti-star-monopoly tier quotas (**~40% Hidden Gems `50..2k★`**, **~40% Rising `2k..10k★`**, **≤20% Classics `>10k★`**).
  - Pre-extracts safe README media (flagging `>6 MB` GIFs), safe install commands, hooks/summaries, dominant RGB, and incremental Chinese translations; publishes compact shards to an orphan `data` branch plus an offline APK seed bundle.
- **`worker/`** — Optional ~120-line Cloudflare Worker strict-allowlist accelerator for mainland China networks (shards, GitHub media with per-hop redirect validation & 12 MB stream cap, `api.github.com`, and GitHub Device Flow endpoints; zero credential logging).

## Build & Test

```powershell
# 1. Pipeline tests + generate offline APK seed
node --test pipeline/test/*.test.mjs
node pipeline/src/build-pool.mjs --seed-only --out pipeline/out --seed-out android/app/src/main/assets/seed

# 2. Cloudflare Worker tests
node --test worker/test/worker.test.mjs

# 3. Android unit tests + debug APK
cd android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

## License

MIT — see [LICENSE](LICENSE).
