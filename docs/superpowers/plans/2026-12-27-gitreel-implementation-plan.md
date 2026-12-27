# GitReel Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build GitReel from scratch — a clean-room native Android short-video GitHub discovery app (`android/`), its zero-cost GitHub Actions pre-enriched sharded feed pipeline (`pipeline/`), and an optional strict-allowlist Cloudflare Worker accelerator (`worker/`).

**Architecture:** Three cleanly isolated layers in one monorepo (`E:\Project\gitreel`): (1) `pipeline/` pre-fetches 3,000–5,000+ repos with strict anti-star-monopoly tier quotas, extracts safe README media/hooks/install commands/dominant RGB, incrementally translates to Chinese, and publishes compact channel shards (`40–80 KB` each) plus an offline APK seed bundle; (2) `worker/` optionally proxies strictly allowlisted GitHub shard/media/API/device-auth paths with zero token logging; (3) `android/` uses Kotlin + Jetpack Compose (`VerticalPager` with `beyondViewportPageCount = 1`), Room double-buffered zero-wait queues, 30-day seen cooldown, multi-signal taste/MMR/UCB ranking, Coil 3 next-2-card pre-decode, a single shared Media3 ExoPlayer pool, and a zero-allocation Compose `Canvas` geek particle background.

**Tech Stack:** Kotlin 2.2+, Jetpack Compose BOM + Material 3, Room (SQLite WAL), DataStore, OkHttp 4, Kotlinx Serialization, Coil 3 (GIF/WebP), Media3 ExoPlayer, Android Keystore AES-256-GCM, CommonMark; Node.js 26 ESM (`node --test`); Cloudflare Workers.

**Spec:** [2026-12-27-gitreel-android-design.md](file:///E:/Project/gitreel/docs/superpowers/specs/2026-12-27-gitreel-android-design.md)

## Global Constraints

- Clean-room MIT project at `E:\Project\gitreel`; zero code, CSS, copy, or assets copied from `songoao25/gitgit`.
- Android package/applicationId: `dev.gitreel.app`; `minSdk = 26`, `compileSdk = 36`, `targetSdk = 35`; JDK 17 + Gradle wrapper (`E:\DevCache\gradle`).
- Tier quotas in public pool: `gem` (`50 <= stars < 2,000`, high velocity or created ≤60d) ~40%, `rising` (`2,000 <= stars < 10,000`, active ≤30d) ~40%, `classic` (`stars >= 10,000`) **hard cap ≤20%**.
- Pre-enriched schema v1 (`schema_version = 1`): stable numeric GitHub `id`, max 5 media items, `hook_en`/`hook_zh` ≤80 chars, `summary_en`/`summary_zh` ≤220 chars, safe `install_cmd`, precomputed `accent_rgb: [r, g, b]`.
- Zero-wait refresh & cold start: bundled offline seed (`~150–200` repos in `assets/seed/`), cold start `<100ms` from Room, hot buffer maintains `≥15` ready cards ahead and refills silently when `<8`; pull-to-refresh swaps `0ms` from hot buffer.
- Personalization & cooldown: 30-day hard exclusion for viewed repos (`dwell >= 1.5s` or swiped past); `TasteFactor` range `0.25..3.2`; 30-day half-life decay; no consecutive same author; language penalty `×0.82` / topic penalty up to `-35%`; bounded explore slot every `N` cards (default `5`, cold start `3`).
- Scroll & media budget: `VerticalPager(beyondViewportPageCount = 1)` with stable `key = { id }`, `@Immutable` UI models, pre-decode `i+1` and `i+2` via Coil 3, max 1 shared `ExoPlayer` instance, images/GIFs do not auto-carousel (videos auto-play muted on settled page only).
- Particle background: 32–42 pre-allocated `FloatArray` particles, zero per-frame allocations, opacity capped at `≤18%` dark / `≤12%` light, pauses on background / reduce-motion, toggleable (`OFF` / `SUBTLE` / `GEEK`).
- Auth & Watch Later boundary: Classic OAuth Device Flow (`public_repo user:follow`) + PAT quick login stored in Keystore-encrypted prefs; Watch Later is always local; Star / Fork / Follow are real GitHub actions that prompt login when signed out and auto-resume once signed in.
- Translation: Cloud `pipeline/` prefers native `README.zh-CN.md` → optional OpenAI-compatible LLM secret → EN fallback; Android detail prefers native Chinese README → optional BYOK OpenAI-compatible API / Worker → clean original Markdown.
- Worker proxy (`worker/`): strict allowlist only (static shards, GitHub image/video/raw hosts, `api.github.com`, `github.com/login/device/*`), per-hop redirect validation, 12 MB streaming byte cap, zero credential logging.

## Review Focus

1. **Corrupted/stale shard rollback**: A mirror returns truncated JSON, `schema_version != 1`, negative stars, `javascript:` media URL, or `generated_at` older than Room's cached revision → `SyncEngine` must reject the payload without wiping or mutating existing Room queues and fall through to the next mirror. (Pinned in **Task 6**.)
2. **Unsafe/malformed README media & oversized GIFs**: A README contains relative path traversal (`../../secret`), `data:` URIs, `.svg#gh-dark-mode-only` badges, or a `>6 MB` GIF → `readme-parser` must reject unsafe/traversal/SVG-fragment URLs and mark `bytes > 6_000_000` GIFs as `heavy: true`, and `MediaPreloader` must load first-frame static image on metered networks for `heavy` GIFs. (Pinned in **Task 1** and **Task 8**.)
3. **30-day seen cooldown vs. tiny custom radar exhaustion**: Normal channels strictly drop repos seen within 30 days, while a tiny custom radar whose every matching repo is in `seen_history` must degrade gracefully to oldest-seen items flagged `isReviewFallback = true` instead of returning an empty screen or crash. (Pinned in **Task 5**.)
4. **Worker SSRF, redirect escape, auth leak, and chunked byte-cap**: Calling `worker/` with private IPs (`127.0.0.1`), disallowed hosts, a 302 redirect from an allowlisted host to `evil.com`, an `Authorization` header on `/media`, or a chunked `>12 MB` stream without `Content-Length` → `worker/` must block SSRF/redirect escapes with `403/502`, strip `Authorization` on `/media` and `/shards`, and abort streams exceeding `12 MB`. (Pinned in **Task 3**.)
5. **Cancelled pending auth intent & in-flight README translation race**: Dismissing the login dialog after double-tapping Star must clear the pending action so a later manual login never mutates the old repo; closing or switching `RepoDetailSheet` mid-translation must cancel the BYOK coroutine so stale translated blocks never overwrite a newly opened repo. (Pinned in **Task 6** and **Task 10**.)

---

## File Structure

- `pipeline/` — Phase 1: Pre-enriched sharded feed builder & Actions workflow
  - `pipeline/package.json` — ESM package, zero heavy runtime deps (`node --test`)
  - `pipeline/src/readme-parser.mjs` — Safe HTTPS/relative media extraction, badge/logo/SVG-fragment filtering, hook/summary cleaning, install command safety gate
  - `pipeline/src/accent-color.mjs` — Dominant RGB extraction from cover bytes (PNG/JPEG sampling via lightweight pure-JS decoder or language palette fallback)
  - `pipeline/src/tier-selector.mjs` — Junk/awesome-list filtering, 40/40/≤20 tier quota selection, channel tagging
  - `pipeline/src/translator.mjs` — Native `README.zh-CN.md` priority + incremental OpenAI-compatible LLM batch translation with hash cache + EN fallback
  - `pipeline/src/shard-writer.mjs` — Schema v1 validator, `@` relative-URL compaction, `manifest.json` + `shards/*.json` + APK offline `seed/` writer
  - `pipeline/src/build-pool.mjs` — CLI entrypoint (`--seed-only` for local ~150-200 repo seed; `--full` for 3,000–5,000 repo Actions build)
  - `.github/workflows/feed-pipeline.yml` — Bi-hourly GitHub Actions build pushing shards to orphan `data` branch
- `worker/` — Phase 2: Optional strict-allowlist Cloudflare Worker proxy
  - `worker/wrangler.toml` — Worker config
  - `worker/src/index.js` — Exported pure `handleRequest(request, env, fetchImpl)` + default `fetch` handler
  - `worker/test/worker.test.mjs` — Node test suite pinning allowlist, redirect hops, header stripping, and 12 MB stream cap
- `android/` — Phase 3: Native Kotlin + Jetpack Compose Android App
  - `android/settings.gradle.kts`, `android/build.gradle.kts`, `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`
  - `android/app/src/main/assets/seed/` — Bundled `manifest.json` + `recommend.json` (~150–200 pre-enriched repos)
  - `android/app/src/main/java/dev/gitreel/app/data/model/` — `@Immutable` domain/wire models (`RepoModels.kt`, `PersonalizationModels.kt`)
  - `android/app/src/main/java/dev/gitreel/app/data/local/` — Room DB (`GitReelDatabase.kt`, `Entities.kt`, `Daos.kt`), `SeedImporter.kt`, `PreferencesStore.kt`, `KeystoreTokenStore.kt`
  - `android/app/src/main/java/dev/gitreel/app/domain/` — `TasteEngine.kt`, `LocalRanker.kt`, `SearchIntentParser.kt`
  - `android/app/src/main/java/dev/gitreel/app/data/remote/` — `WorkerRoutingInterceptor.kt`, `MirrorSyncClient.kt`, `GitHubApiClient.kt`, `DeviceAuthClient.kt`, `ClientReadmeEnricher.kt`, `ByokTranslatorClient.kt`
  - `android/app/src/main/java/dev/gitreel/app/data/repo/` — `FeedRepository.kt`, `SyncEngine.kt`, `AuthRepository.kt`, `PersonalRecallService.kt`
  - `android/app/src/main/java/dev/gitreel/app/media/` — `MediaPreloader.kt`, `SharedVideoPlayer.kt`
  - `android/app/src/main/java/dev/gitreel/app/ui/theme/` — `GitReelTheme.kt`, `DesignTokens.kt`
  - `android/app/src/main/java/dev/gitreel/app/ui/components/` — `GeekParticleBackground.kt`, `MediaCarouselStage.kt`, `ActionRail.kt`, `RepoCardView.kt`, `MarkdownReadmeView.kt`
  - `android/app/src/main/java/dev/gitreel/app/ui/feed/` — `HomeFeedViewModel.kt`, `HomeFeedScreen.kt`, `ColdStartSheet.kt`
  - `android/app/src/main/java/dev/gitreel/app/ui/detail/` — `RepoDetailViewModel.kt`, `RepoDetailSheet.kt`
  - `android/app/src/main/java/dev/gitreel/app/ui/search/` — `SearchViewModel.kt`, `SearchScreen.kt`
  - `android/app/src/main/java/dev/gitreel/app/ui/profile/` — `AuthorProfileViewModel.kt`, `AuthorProfileScreen.kt`
  - `android/app/src/main/java/dev/gitreel/app/ui/settings/` — `SettingsViewModel.kt`, `MeAndSettingsScreen.kt`, `LoginSheet.kt`
  - `android/app/src/main/java/dev/gitreel/app/GitReelApp.kt`, `MainActivity.kt`

---

## Phase 1: Pre-Enriched Sharded Feed Pipeline (`pipeline/`)

### Task 1: Pipeline Core — README Parser, Safe Media/Install Extractor & Accent Color Sampler

**Files:**
- Create: `pipeline/package.json`
- Create: `pipeline/src/readme-parser.mjs`
- Create: `pipeline/src/accent-color.mjs`
- Test: `pipeline/test/readme-parser.test.mjs`

**Interfaces:**
- Consumes: none (standalone pure Node ESM modules)
- Produces:
  - `parseReadme(markdown: string, meta: { full_name: string, default_branch: string, description: string }): { hook_en: string, summary_en: string, install_cmd: string | null, media: Array<{ type: "video"|"gif"|"img", url: string, kind: "demo"|"shot"|"arch"|"og", w?: number, h?: number, bytes?: number, heavy?: boolean }> }`
  - `flagHeavyMedia(media: Array<MediaEntry>, probeSize: (url: string) => Promise<number | null>): Promise<Array<MediaEntry>>` (sets `bytes` and `heavy: bytes > 6_000_000` for GIFs)
  - `computeAccentRgb(language: string | null, imagePixelsRgb?: Uint8Array | null): [number, number, number]`

- [ ] **Step 1: Create `pipeline/package.json` and write failing parser/safety tests**

Create `pipeline/package.json` with `"type": "module"` and `"scripts": { "test": "node --test test/*.test.mjs" }`.
Create `pipeline/test/readme-parser.test.mjs` testing:
1. `test_rejects_traversal_data_uri_badges_and_svg_fragments`: README containing `![](../../etc/passwd)`, `![](data:image/svg+xml;base64,abc)`, `![](https://img.shields.io/badge/a-b.svg)`, `![](docs/logo.svg#gh-dark-mode-only)`, and a valid `![Demo](assets/demo.gif)` returns only `assets/demo.gif` resolved to `https://raw.githubusercontent.com/{full_name}/{branch}/assets/demo.gif` with `type: "gif", kind: "demo"`.
2. `test_install_command_safety_gate`: skips `curl -fsSL https://x.sh | sh`, `sudo apt install foo`, `pip install <your-pkg>`, and picks the next safe command (`cargo install ripgrep`).
3. `test_hook_and_summary_bounds_and_dedupe`: hook ≤80 chars, summary ≤220 chars, summary does not duplicate hook sentence, strips HTML/badge chrome.
4. `test_heavy_gif_flagged_above_6mb` *(Review Focus #2)*: `flagHeavyMedia` with mocked `probeSize` returning `7_500_000` sets `heavy: true, bytes: 7_500_000` on GIF entries and `heavy: false` on a `2_000_000` GIF.
5. `test_accent_rgb_language_fallback_and_pixel_sampling`: returns deterministic `[r, g, b]` in `0..255` for `"Rust"`, `"Kotlin"`, `null`, and saturated non-neutral RGB when pixel buffer is provided.

- [ ] **Step 2: Run tests to verify they fail**

Run: `node --test pipeline/test/readme-parser.test.mjs` (from `E:\Project\gitreel`)
Expected: FAIL (`Cannot find module '../src/readme-parser.mjs'`)

- [ ] **Step 3: Implement `pipeline/src/readme-parser.mjs` and `pipeline/src/accent-color.mjs`**

Implement `parseReadme`, `flagHeavyMedia`, and `computeAccentRgb`:
- Strictly normalize relative paths (reject any segment resolving above repo root `..`), require `https:` (reject `http:`, `data:`, `javascript:`, private/localhost/IP hosts), strip `.svg` even before `?query` or `#gh-dark-mode-only`, rank `video > demo gif > screenshot > arch > generic image`, cap to max 5 items (append GitHub OG `https://opengraph.githubassets.com/1/{full_name}` with `kind: "og"` if empty).
- Extract `hook_en` (≤80 chars) and `summary_en` (≤220 chars, non-overlapping with `hook_en`) stripping code fences, markdown links, badges, and license/sponsor paragraphs.
- Extract safe `install_cmd` matching package-manager allowlist (`npm|pnpm|bun|pip|uv|brew|cargo|go|docker|git|winget|gradle|apt` without `sudo`, pipe-to-shell, or `<placeholder>`).
- `computeAccentRgb`: if `imagePixelsRgb` is provided, weight non-neutral mid-lightness pixels into 30° hue buckets and return top bucket RGB; otherwise map `language` to a clean curated RGB table with `#3B82F6` (`[59, 130, 246]`) fallback.

- [ ] **Step 4: Run tests to verify they pass**

Run: `node --test pipeline/test/readme-parser.test.mjs`
Expected: PASS (all 5 tests green)

- [ ] **Step 5: Commit**

```bash
git add LICENSE docs/superpowers/specs/2026-12-27-gitreel-android-design.md docs/superpowers/plans/2026-12-27-gitreel-implementation-plan.md pipeline/package.json pipeline/src/readme-parser.mjs pipeline/src/accent-color.mjs pipeline/test/readme-parser.test.mjs
git commit -m "feat(pipeline): add safe README parser, heavy-GIF flagging, and accent RGB sampler"
```

---

### Task 2: Pipeline Tiered Anti-Monopoly Selector, Incremental Translator, Shard Writer & Seed Generator

**Files:**
- Create: `pipeline/src/tier-selector.mjs`
- Create: `pipeline/src/translator.mjs`
- Create: `pipeline/src/shard-writer.mjs`
- Create: `pipeline/src/build-pool.mjs`
- Create: `.github/workflows/feed-pipeline.yml`
- Test: `pipeline/test/tier-selector.test.mjs`
- Test: `pipeline/test/shard-writer.test.mjs`

**Interfaces:**
- Consumes: `parseReadme`, `flagHeavyMedia`, `computeAccentRgb` from Task 1
- Produces:
  - `classifyTier(repo, nowMs): "gem" | "rising" | "classic" | null`
  - `isJunkRepo(repo): boolean`
  - `selectTieredPool(repos, { targetCount, nowMs }): Array<TieredRepo>` (enforces ~40% `gem`, ~40% `rising`, hard cap ≤20% `classic`, deduplicates by numeric `id`)
  - `translateIncrementally(items, cacheMap, { fetchZhReadme, llmClient }): Promise<{ items, updatedCache }>` (prefers `README.zh-CN.md` → OpenAI-compatible LLM when `LLM_API_KEY` set → EN fallback; skips unchanged `repo_id + content_hash`)
  - `writeShards(items, outDir, { revision, generatedAt, seedOutDir?, seedCount? }): Promise<{ manifest, shardFiles }>`
  - Output bundle in `android/app/src/main/assets/seed/{manifest.json, shards/recommend.json}` (~150–200 real pre-enriched repos)

- [ ] **Step 1: Write failing tests for tier quotas, junk filtering, incremental translation, and shard validation**

Create `pipeline/test/tier-selector.test.mjs` testing:
1. `test_junk_filter_drops_forks_archived_awesome_lists_and_empty_desc`: asserts forks, archived repos, `awesome-rust`, `free-proxies`, and empty-description repos return `isJunkRepo(repo) === true`.
2. `test_select_tiered_pool_enforces_40_40_20_cap`: given 300 classic (>10k stars), 100 rising (2k–10k), and 100 gem (50–2k, high velocity) repos with `targetCount = 100`, asserts `classic <= 20`, `gem >= 35`, `rising >= 35`, and zero duplicate numeric `id`s.
3. `test_classify_tier_velocity_and_age_boundaries`: verifies `stars = 120` created 15d ago → `"gem"`, `stars = 40` → `null`, `stars = 5000` pushed 5d ago → `"rising"`, `stars = 50000` pushed 45d ago → `null`.

Create `pipeline/test/shard-writer.test.mjs` testing:
1. `test_incremental_translator_prefers_native_zh_then_cache_then_llm_then_en`: verifies native `README.zh-CN.md` skips LLM call, unchanged `content_hash` hits cache without calling LLM, missing `LLM_API_KEY` degrades cleanly to English without throwing.
2. `test_write_shards_produces_valid_schema_v1_manifest_compacted_urls_and_seed`: writes to a temp dir, asserts `manifest.json` has `schema_version === 1`, valid SHA-256 per shard, relative raw URLs compacted to `@path`, and `seedOutDir` writes ≤200 repos under 300 KB.

- [ ] **Step 2: Run tests to verify they fail**

Run: `node --test pipeline/test/tier-selector.test.mjs pipeline/test/shard-writer.test.mjs`
Expected: FAIL (`Cannot find module`)

- [ ] **Step 3: Implement `tier-selector.mjs`, `translator.mjs`, `shard-writer.mjs`, `build-pool.mjs`, and `.github/workflows/feed-pipeline.yml`**

- `tier-selector.mjs`: implement `isJunkRepo`, `classifyTier`, `computeScores` (`quality_score`, `velocity_score`), `deriveChannels` (`recommend`, `gems`, `rising`, `ai`, `tools`, `selfhosted`, `mobile`, `systems`, `fun`, `python`, `typescript`, `rust`, `go`, `kotlin`, `cpp`), and `selectTieredPool`.
- `translator.mjs`: implement `translateIncrementally` probing `README.zh-CN.md`/`README_CN.md`/`README-zh.md` first, checking hash cache, batching uncached English hooks/summaries (20 per prompt) to OpenAI-compatible `${LLM_BASE_URL}/chat/completions` if `LLM_API_KEY` is provided, and falling back silently to EN on missing key/error.
- `shard-writer.mjs`: validate every emitted item against Schema v1 invariants, compact `https://raw.githubusercontent.com/{full_name}/{branch}/` to `@`, compute SHA-256 per shard, write `manifest.json` + `shards/<chan>.json`, and emit `seed/` when `seedOutDir` is passed.
- `build-pool.mjs`: GitHub Search rotating queries across all 3 tiers (`gem` queries with `stars:50..2000`, `rising` `stars:2000..10000`, `classic` `stars:>10000` across domains/languages), respects `GITHUB_TOKEN` (or `gh auth token` locally), deadline-bounded concurrent README enrichment, supports `--seed-only` (fast ~180-repo pre-enriched seed run for local APK bundling) and `--full` (3,000–5,000 repo CI run).
- `.github/workflows/feed-pipeline.yml`: runs every 2 hours (`cron: '17 */2 * * *'`) + `workflow_dispatch`, uses Actions Cache for `state/cache.json`, pushes `out/` (`manifest.json` + `shards/*.json`) to orphan `data` branch.

- [ ] **Step 4: Run all pipeline unit tests and generate the real offline seed bundle**

Run: `node --test pipeline/test/*.test.mjs`
Expected: PASS (all pipeline tests green)
Run: `node pipeline/src/build-pool.mjs --seed-only --out pipeline/out --seed-out android/app/src/main/assets/seed`
Expected: Exits 0, creates `android/app/src/main/assets/seed/manifest.json` and `android/app/src/main/assets/seed/shards/recommend.json` with 120–200 real pre-enriched repos, `classic <= 20%`, total size ~150–300 KB.

- [ ] **Step 5: Commit**

```bash
git add pipeline/src/tier-selector.mjs pipeline/src/translator.mjs pipeline/src/shard-writer.mjs pipeline/src/build-pool.mjs pipeline/test/tier-selector.test.mjs pipeline/test/shard-writer.test.mjs .github/workflows/feed-pipeline.yml android/app/src/main/assets/seed/
git commit -m "feat(pipeline): add tiered anti-monopoly selector, incremental translator, shard writer, and offline seed"
```

---

## Phase 2: Optional Thin Cloudflare Worker Proxy (`worker/`)

### Task 3: Strict-Allowlist Cloudflare Worker Proxy

**Files:**
- Create: `worker/wrangler.toml`
- Create: `worker/src/index.js`
- Test: `worker/test/worker.test.mjs`

**Interfaces:**
- Consumes: none
- Produces:
  - `handleRequest(request: Request, env: { ALLOWED_SHARD_ORIGIN?: string }, fetchImpl?: typeof fetch): Promise<Response>`
  - Routes:
    - `GET /media?u=<https-url>` → allowlisted GitHub asset hosts (`avatars.githubusercontent.com`, `raw.githubusercontent.com`, `user-attachments.githubusercontent.com`, `private-user-images.githubusercontent.com`, `opengraph.githubassets.com`, `camo.githubusercontent.com`, `github.com/<user>.png`), strips `Authorization`/`Cookie`, validates every redirect hop (max 3), enforces `12 MB` (`12_582_912` bytes) streaming cap, sets `Content-Security-Policy: default-src 'none'; sandbox`
    - `GET /shards/*` → proxies configured shard origin (`ALLOWED_SHARD_ORIGIN` or allowlisted `raw.githubusercontent.com` / `fastly.jsdelivr.net` / `*.github.io`), strips `Authorization`/`Cookie`
    - `* /gh/*` → proxies `https://api.github.com/*` (forwards `Authorization` without logging)
    - `POST /oauth/device/*` → proxies `https://github.com/login/device/*` and `https://github.com/login/oauth/access_token` only
    - `GET /health` → `200 {"ok":true}`

- [ ] **Step 1: Write failing security & proxy tests *(Review Focus #4)***

Create `worker/test/worker.test.mjs` testing:
1. `test_blocks_ssrf_private_ip_and_disallowed_hosts`: `/media?u=http://127.0.0.1/a.png`, `/media?u=https://169.254.169.254/latest`, `/media?u=https://evil.com/x.png` all return `403`.
2. `test_blocks_redirect_escape_to_disallowed_host`: allowlisted `raw.githubusercontent.com` returning `302 Location: https://evil.com/x.png` returns `502` and never fetches `evil.com`.
3. `test_strips_authorization_on_media_and_forwards_on_gh_api`: verifies `Authorization: Bearer secret` is stripped before upstream fetch on `/media`, while forwarded on `/gh/user/starred`.
4. `test_enforces_12mb_streaming_cap_without_content_length`: chunked response emitting 13 MB without `Content-Length` terminates the stream before exceeding `12_582_912` bytes.
5. `test_allows_device_auth_and_health`: `GET /health` returns `200`, `POST /oauth/device/code` routes to `https://github.com/login/device/code`, and `POST /oauth/device/../../evil` returns `400/403`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `node --test worker/test/worker.test.mjs`
Expected: FAIL (`Cannot find module '../src/index.js'`)

- [ ] **Step 3: Implement `worker/src/index.js` (~120 lines) and `worker/wrangler.toml`**

Implement strict URL parsing, per-hop manual redirect validation against the host allowlist, `TransformStream` byte counter capping at `12 * 1024 * 1024`, auth header stripping on `/media` and `/shards`, path-traversal rejection on `/gh/*` and `/oauth/*`, and zero `console.log` of headers/tokens.

- [ ] **Step 4: Run tests to verify they pass**

Run: `node --test worker/test/worker.test.mjs`
Expected: PASS (all 5 tests green)

- [ ] **Step 5: Commit**

```bash
git add worker/wrangler.toml worker/src/index.js worker/test/worker.test.mjs
git commit -m "feat(worker): add strict-allowlist Cloudflare Worker proxy with redirect and byte-cap guards"
```

---

## Phase 3: Native Android App (`android/`)

### Task 4: Android Project Scaffold, Immutable Models, Room Database, Preferences & Seed Importer

**Files:**
- Create: `android/` Gradle scaffold (`settings.gradle.kts`, `build.gradle.kts`, `gradle/libs.versions.toml`, `gradle/wrapper/*`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/*`)
- Create: `android/app/src/main/java/dev/gitreel/app/data/model/RepoModels.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/model/PersonalizationModels.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/model/ShardParser.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/local/Entities.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/local/Daos.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/local/GitReelDatabase.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/local/SeedImporter.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/local/PreferencesStore.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/local/KeystoreTokenStore.kt`
- Test: `android/app/src/test/java/dev/gitreel/app/data/local/SeedImporterAndTokenTest.kt`

**Interfaces:**
- Consumes: Bundled `android/app/src/main/assets/seed/{manifest.json, shards/recommend.json}` from Task 2
- Produces:
  - `@Immutable data class RepoCard(val id: Long, val fullName: String, val owner: String, val name: String, val avatarUrl: String, val stars: Int, val forks: Int, val language: String?, val license: String?, val topics: List<String>, val createdAtEpochMs: Long, val pushedAtEpochMs: Long, val tier: RepoTier, val qualityScore: Double, val velocityScore: Double, val hookEn: String, val hookZh: String?, val summaryEn: String, val summaryZh: String?, val installCmd: String?, val media: List<MediaItem>, val accentRgb: Int, val homepage: String?, val defaultBranch: String, val channels: List<String>, val sourceLabel: String?, val recommendReason: String?)`
  - `@Immutable data class MediaItem(val type: MediaType, val url: String, val kind: MediaKind, val width: Int?, val height: Int?, val bytes: Long?, val heavy: Boolean)`
  - `enum class RepoTier { GEM, RISING, CLASSIC }`, `enum class ParticleMode { OFF, SUBTLE, GEEK }`, `enum class ThemeMode { SYSTEM, DARK, LIGHT }`
  - `GitReelDatabase` (Room SQLite WAL) exposing `repoDao()`, `seenDao()`, `tasteDao()`, `radarDao()`, `savedDao()`, `blockDao()`, `feedQueueDao()`, `readmeCacheDao()`
  - `ShardParser.parseManifest(json: String): FeedManifest` and `ShardParser.parseShard(json: String): List<RepoCard>` (validates `schema_version == 1`, non-negative counts, safe HTTPS/expanded `@` URLs; throws `InvalidShardException` on any violation)
  - `SeedImporter.importIfEmpty(assetOpener: (String) -> InputStream): Int` (uses `ShardParser`, inserts into Room only when DB is empty; returns imported count)
  - `PreferencesStore` (`Flow<UserPreferences>` for theme, particleMode, tierBias `0..4`, exploreBias `0..4`, customWorkerUrl, customShardBaseUrl, byokConfig, oauthClientId, onboardingCompleted)
  - `interface TokenCipher { fun encrypt(plain: ByteArray): ByteArray; fun decrypt(cipher: ByteArray): ByteArray }` + `AndroidKeystoreTokenCipher` (AES-256-GCM) + `KeystoreTokenStore`

- [ ] **Step 1: Scaffold `android/` project via `android create` and configure `libs.versions.toml` + `app/build.gradle.kts`**

Run `android create` with `--application-id dev.gitreel.app --namespace dev.gitreel.app --name GitReel --min-sdk 26 --output E:\Project\gitreel\android` (or copy Gradle 9.4.1 wrapper cleanly), configure `compileSdk = 36`, `targetSdk = 35`, `minSdk = 26`, Compose BOM `2026.02.00`, Kotlinx Serialization, Room + KSP, DataStore, OkHttp 4, Coil 3 (`coil-compose`, `coil-network-okhttp`, `coil-gif`), Media3 (`media3-exoplayer`, `media3-ui`), CommonMark, Chrome Custom Tabs (`androidx.browser:browser`), JUnit 4 + Kotlinx Coroutines Test + OkHttp MockWebServer. Add `BuildConfig` fields `DEFAULT_SHARD_BASE_URL`, `DEFAULT_GITHUB_CLIENT_ID`.

- [ ] **Step 2: Write failing unit tests for Schema v1 decoding, `@` URL expansion, seed import, and token cipher round-trip**

Create `android/app/src/test/java/dev/gitreel/app/data/local/SeedImporterAndTokenTest.kt` testing:
1. `test_parse_shard_expands_relative_at_urls_and_rejects_invalid_schema`: asserts `@assets/demo.gif` expands to `https://raw.githubusercontent.com/{full_name}/{branch}/assets/demo.gif`, while `schema_version = 2` or negative `stars` throws `InvalidShardException`.
2. `test_seed_importer_loads_bundled_assets_once_and_is_idempotent`: runs against the real `assets/seed/` files generated in Task 2 using an in-memory `RepoStore` fake, asserts `>= 100` repos imported on first call and `0` on second call when non-empty.
3. `test_token_store_encrypts_and_clears_github_token`: asserts stored token is never written in plaintext and `clear()` removes it.

- [ ] **Step 3: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.data.local.SeedImporterAndTokenTest"` (in `E:\Project\gitreel\android`)
Expected: FAIL (unresolved symbols)

- [ ] **Step 4: Implement models, Room database/DAOs, `SeedImporter`, `PreferencesStore`, and `KeystoreTokenStore`**

Implement all files listed above with `@Immutable` annotations on UI-facing models, Room `JournalMode.WRITE_AHEAD_LOGGING`, indices on `seen_history(seen_at)` and `repos(tier, pushed_at_ms)`, and AES-256-GCM Keystore cipher with zero deprecated `security-crypto` dependencies.

- [ ] **Step 5: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.data.local.SeedImporterAndTokenTest"`
Expected: PASS

- [ ] **Step 6: Commit**

```bash
git add android/
git commit -m "feat(android): scaffold Compose project, Room WAL schema, immutable models, and offline seed importer"
```

---

### Task 5: Personalization Engine — `TasteEngine`, `LocalRanker` & Double-Buffered `FeedRepository`

**Files:**
- Create: `android/app/src/main/java/dev/gitreel/app/domain/TasteEngine.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/domain/LocalRanker.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/repo/FeedRepository.kt`
- Test: `android/app/src/test/java/dev/gitreel/app/domain/LocalRankerAndTasteTest.kt`
- Test: `android/app/src/test/java/dev/gitreel/app/data/repo/FeedRepositoryBufferTest.kt`

**Interfaces:**
- Consumes: `RepoCard`, `RepoTier`, `CustomRadar`, `UserPreferences`, Room DAOs from Task 4
- Produces:
  - `enum class FeedbackSignal(val weight: Double)` (`FORK(+3.0)`, `STAR(+2.5)`, `COPY_INSTALL(+2.0)`, `WATCH_LATER(+1.5)`, `OPEN_DETAIL(+1.0)`, `CAROUSEL_COMPLETE(+0.8)`, `DWELL_LONG(+0.5)`, `FAST_SWIPE(-0.2)`, `UNSTAR(-1.2)`, `NOT_INTERESTED(-2.5)`)
  - `TasteEngine.applySignal(profile: TasteProfile, repo: RepoCard, signal: FeedbackSignal, nowMs: Long): TasteProfile` (applies 30-day half-life decay + updates `langWeights`, `topicWeights`, `ownerWeights`, `tierWeights`)
  - `LocalRanker.rank(candidates: List<RepoCard>, context: RankContext): RankResult` where `RankResult(val items: List<RepoCard>, val isReviewFallback: Boolean)`
  - `FeedRepository`:
    - `fun observeChannelFeed(channelId: String): Flow<ChannelFeedState>`
    - `suspend fun instantRefresh(channelId: String): RefreshResult` (0ms swap from pre-warmed hot buffer, triggers silent background top-up)
    - `suspend fun onCardSettled(channelId: String, index: Int, repo: RepoCard)` (checks `< 8` ahead watermark to top up to `>= 15`, records seen after `>= 1.5s`)
    - `suspend fun recordSignal(repo: RepoCard, signal: FeedbackSignal)`
    - `suspend fun queryLocalRadar(radar: CustomRadar): List<RepoCard>`

- [ ] **Step 1: Write failing tests for TasteEngine, LocalRanker, 30-day cooldown, MMR, UCB explore, radar exhaustion, and 0ms hot buffer**

Create `LocalRankerAndTasteTest.kt` testing:
1. `test_taste_factor_range_overrides_classic_star_bias`: a 300-star `GEM` matching strong user taste beats an unrelated 80,000-star `CLASSIC`, with `TasteFactor` spanning `0.25..3.2`.
2. `test_30_day_hard_cooldown_excludes_seen_repos`: repos seen 1 day or 29 days ago are excluded; repos seen 31 days ago re-enter eligibility.
3. `test_tiny_custom_radar_exhaustion_falls_back_to_oldest_seen_with_flag` *(Review Focus #3)*: a 5-repo custom radar where all 5 were seen within 2 days returns all 5 ordered oldest-seen-first with `isReviewFallback == true`, while a normal channel with all items seen returns `emptyList()` and `isReviewFallback == false`.
4. `test_mmr_never_places_same_author_adjacent_and_inserts_explore_slot`: asserts zero adjacent same-owner pairs across 30 ranked cards, applies language/topic penalties, and places an unexplored high-velocity topic candidate at slot index `exploreEvery - 1`.
5. `test_taste_30_day_half_life_decay_and_why_recommended_populated`: asserts weight halves after 30 days and every ranked `RepoCard.recommendReason` is non-blank.

Create `FeedRepositoryBufferTest.kt` testing:
6. `test_instant_refresh_swaps_from_hot_buffer_in_zero_network_calls_and_tops_up_below_8`: asserts `instantRefresh()` returns fresh unseen cards immediately from Room without invoking network, and advancing cursor past `size - 8` triggers silent buffer refill to `>= 15`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.domain.LocalRankerAndTasteTest" --tests "dev.gitreel.app.data.repo.FeedRepositoryBufferTest"`
Expected: FAIL

- [ ] **Step 3: Implement `TasteEngine.kt`, `LocalRanker.kt`, and `FeedRepository.kt`**

Implement exact spec weights, 30-day half-life (`0.5^(days/30)`), `Score = BaseQuality * TierFactor * TasteFactor(0.25..3.2) * Freshness * Jitter(0.92..1.08)`, MMR sliding-window reranker with UCB/novelty explore slot every `N` cards (`[10, 7, 5, 4, 3][exploreBias]`, or `3` in cold start), transparent Chinese/English `recommendReason` builder, and per-channel double-buffered queue with `>= 15` hot buffer / `< 8` silent refill watermark.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.domain.LocalRankerAndTasteTest" --tests "dev.gitreel.app.data.repo.FeedRepositoryBufferTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/dev/gitreel/app/domain/TasteEngine.kt android/app/src/main/java/dev/gitreel/app/domain/LocalRanker.kt android/app/src/main/java/dev/gitreel/app/data/repo/FeedRepository.kt android/app/src/test/java/dev/gitreel/app/domain/LocalRankerAndTasteTest.kt android/app/src/test/java/dev/gitreel/app/data/repo/FeedRepositoryBufferTest.kt
git commit -m "feat(android): implement TasteEngine, LocalRanker with 30-day cooldown, and 0ms double-buffer FeedRepository"
```

---

### Task 6: Network Layer, Worker-Aware Routing, Mirror Sync, GitHub Auth (Device Flow + PAT) & Personal Recall

**Files:**
- Create: `android/app/src/main/java/dev/gitreel/app/data/remote/WorkerRoutingInterceptor.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/remote/MirrorSyncClient.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/remote/GitHubApiClient.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/remote/DeviceAuthClient.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/remote/ClientReadmeEnricher.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/repo/SyncEngine.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/repo/AuthRepository.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/data/repo/PersonalRecallService.kt`
- Test: `android/app/src/test/java/dev/gitreel/app/data/remote/SyncAndAuthTest.kt`

**Interfaces:**
- Consumes: `GitReelDatabase`, `ShardParser`, `PreferencesStore`, `KeystoreTokenStore`, `RepoCard`, `CustomRadar` from Tasks 4–5
- Produces:
  - `WorkerRoutingInterceptor(workerBaseUrlProvider: () -> String?)`: rewrites `api.github.com/*` → `${worker}/gh/*`, `github.com/login/device/*` & `login/oauth/access_token` → `${worker}/oauth/*`, and failed direct media URLs via `mediaProxyUrl(rawUrl)` only when `workerBaseUrl` is non-blank.
  - `SyncEngine.syncManifestAndChannel(channelId: String): SyncOutcome` (hedged multi-mirror race: Primary Pages → jsDelivr → Raw, validates Schema v1 + freshness before touching Room)
  - `AuthRepository`:
    - `val authState: StateFlow<AuthState>` (`SignedOut`, `AwaitingDeviceCode(userCode, verificationUri, expiresAt)`, `SignedIn(user, method)`)
    - `suspend fun startDeviceFlow(clientId: String): DeviceCodeSession`
    - `suspend fun pollDeviceToken(session: DeviceCodeSession): Result<GitHubUser>`
    - `suspend fun signInWithPat(token: String): Result<GitHubUser>`
    - `fun holdPendingAction(action: PendingGitHubAction)` / `fun cancelPendingAction()` / `suspend fun consumeAndExecutePending(): Boolean`
    - `suspend fun toggleStar(fullName: String, star: Boolean): Result<Unit>`
    - `suspend fun forkRepo(fullName: String): Result<String>`
    - `suspend fun toggleFollow(login: String, follow: Boolean): Result<Unit>`
  - `PersonalRecallService.enrichAndIngestForSignedInUser()` and `PersonalRecallService.fetchLiveRadarAndEnrich(radar: CustomRadar)` (serial 2s search gate, fetches README media + summary + accent RGB *before* inserting into Room queue)

- [ ] **Step 1: Write failing tests covering mirror rollback, worker routing, device flow/PAT, pending-action cancel, and pre-enrichment gate**

Create `SyncAndAuthTest.kt` using OkHttp `MockWebServer` testing:
1. `test_sync_rejects_corrupted_or_stale_shard_and_falls_through_without_wiping_room` *(Review Focus #1)*: Mirror 1 returns truncated JSON / `schema_version = 99` / `javascript:` media URL; Mirror 2 returns older `generated_at` than Room; asserts Room retains existing repos intact; when Mirror 2 has valid newer shard, Room updates cleanly.
2. `test_worker_routing_interceptor_rewrites_only_when_configured`: verifies direct URLs pass untouched when `workerBaseUrl == null`, and `api.github.com/user` rewrites to `https://my.workers.dev/gh/user` with `Authorization` preserved when configured.
3. `test_device_flow_and_pat_signin_store_encrypted_token_and_fetch_user`: mocks `/login/device/code`, `/login/oauth/access_token` (`authorization_pending` then `access_token`), and `/user`.
4. `test_dismissed_login_cancels_pending_star_action` *(Review Focus #5)*: holds `PendingGitHubAction.Star("a/b")`, calls `cancelPendingAction()`, then completes a later PAT sign-in; asserts `PUT /user/starred/a/b` is NEVER called.
5. `test_personal_recall_enriches_readme_before_inserting_to_room_queue`: mocks GitHub Search + raw `README.md`, asserts stored `RepoCard` already has parsed `media` + `hookEn` + `accentRgb` when entering Room.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.data.remote.SyncAndAuthTest"`
Expected: FAIL

- [ ] **Step 3: Implement remote clients, `SyncEngine`, `AuthRepository`, and `PersonalRecallService`**

Implement hedged mirror fetch (1.2s hedge stagger), strict Schema v1 + URL validation before DB write, serial `Mutex` + `2000ms` search spacer in `PersonalRecallService`, Kotlin port of safe README media/install/hook extractor (`ClientReadmeEnricher`), Classic OAuth Device Flow (`scope=public_repo user:follow`) + PAT validation, and single-use cancellable `PendingGitHubAction`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.data.remote.SyncAndAuthTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/dev/gitreel/app/data/remote/ android/app/src/main/java/dev/gitreel/app/data/repo/SyncEngine.kt android/app/src/main/java/dev/gitreel/app/data/repo/AuthRepository.kt android/app/src/main/java/dev/gitreel/app/data/repo/PersonalRecallService.kt android/app/src/test/java/dev/gitreel/app/data/remote/SyncAndAuthTest.kt
git commit -m "feat(android): add mirror sync with rollback guards, worker routing, Device Flow/PAT auth, and personal recall"
```

---

### Task 7: Unified Design Tokens & Zero-Allocation `GeekParticleBackground`

**Files:**
- Create: `android/app/src/main/java/dev/gitreel/app/ui/theme/DesignTokens.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/theme/GitReelTheme.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/components/GeekParticleBackground.kt`
- Test: `android/app/src/test/java/dev/gitreel/app/ui/components/ParticleFieldEngineTest.kt`

**Interfaces:**
- Consumes: `ThemeMode`, `ParticleMode` from Task 4
- Produces:
  - `GitReelTheme(themeMode: ThemeMode, content: @Composable () -> Unit)` + `GitReelColors` (`canvas`, `surface`, `surfaceElevated`, `hairline`, `textPrimary`, `textSecondary`, `starGold`, `accent`)
  - `ParticleFieldEngine(count: Int, seed: Long)` (pre-allocated `FloatArray` arrays `x`, `y`, `vx`, `vy`, `radius`; `step(dtSec: Float)` wraps smoothly inside `[0f, 1f]`, zero allocations)
  - `GeekParticleBackground(accentColor: Color, mode: ParticleMode, isDark: Boolean, paused: Boolean, modifier: Modifier)` (single Compose `Canvas` in `graphicsLayer`, caps alpha `<= 0.18f` dark / `<= 0.12f` light, skips frame clock when `mode == OFF` or `paused` or system animator scale == 0)

- [ ] **Step 1: Write failing unit tests for particle physics, bounds, opacity caps, and color lerp**

Create `ParticleFieldEngineTest.kt` testing:
1. `test_particle_count_bounds_and_wraparound`: `ParticleFieldEngine(36)` steps 1,000 frames; every `x[i]` and `y[i]` stays strictly in `[0f, 1f]` with no `NaN`/infinity.
2. `test_opacity_cap_respects_contrast_guardrails`: asserts `particleMaxAlpha(isDark = true, mode = SUBTLE) <= 0.14f`, `particleMaxAlpha(isDark = true, mode = GEEK) <= 0.18f`, and `particleMaxAlpha(isDark = false, mode = GEEK) <= 0.12f`.
3. `test_accent_color_lerp_endpoints`: `lerpAccentRgb(rgbA, rgbB, 0f) == rgbA`, `1f == rgbB`, `0.5f` interpolates smoothly without clipping.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.ui.components.ParticleFieldEngineTest"`
Expected: FAIL

- [ ] **Step 3: Implement `DesignTokens.kt`, `GitReelTheme.kt`, and `GeekParticleBackground.kt`**

Use exact spec palette (`#0B0E14`, `#131924`, `#1C2433`, `#F0F6FC`, `#8B949E`, `#E3B341`, `#3B82F6` dark; `#F5F7FA`, `#FFFFFF`, `#EAEFF5`, `#111827`, `#57606A` light), tabular numerals (`fontFeatureSettings = "tnum"`) for stats, and `LaunchedEffect(mode, paused)` frame loop driven by `withFrameNanos` pausing automatically on lifecycle `ON_STOP` or `Settings.Global.ANIMATOR_DURATION_SCALE == 0f`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.ui.components.ParticleFieldEngineTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/dev/gitreel/app/ui/theme/ android/app/src/main/java/dev/gitreel/app/ui/components/GeekParticleBackground.kt android/app/src/test/java/dev/gitreel/app/ui/components/ParticleFieldEngineTest.kt
git commit -m "feat(android): add GitReel dark/light design tokens and zero-allocation geek particle background"
```

---

### Task 8: Media Pipeline — Coil 3 Preloader, Single Media3 ExoPlayer Pool & 3:2 `MediaCarouselStage`

**Files:**
- Create: `android/app/src/main/java/dev/gitreel/app/media/MediaPreloader.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/media/SharedVideoPlayer.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/components/MediaCarouselStage.kt`
- Test: `android/app/src/test/java/dev/gitreel/app/media/MediaPipelinePolicyTest.kt`

**Interfaces:**
- Consumes: `RepoCard`, `MediaItem`, `WorkerRoutingInterceptor.mediaProxyUrl` from Tasks 4, 6
- Produces:
  - `MediaPreloader.prewarmUpcoming(items: List<RepoCard>, settledIndex: Int, isMeteredNetwork: Boolean)` (enqueues Coil 3 memory+disk pre-decode for `settledIndex + 1` and `settledIndex + 2` cover images bounded to viewport width; resolves `heavy` GIFs on metered networks to static OG/first-frame policy)
  - `MediaLoadPlan = resolveMediaPlan(item: MediaItem, repoFullName: String, isMetered: Boolean, workerBaseUrl: String?)` (pure testable policy returning primary URL, fallback proxy URL, `animateGif: Boolean`)
  - `SharedVideoPlayer(context: Context)`: single lazily created `ExoPlayer` with `bind(videoUrl: String, playWhenReady: Boolean)`, `pause()`, `release()` (auto-pauses on drag/sheet/background)
  - `MediaCarouselStage(repo: RepoCard, isSettled: Boolean, isDraggingVertically: Boolean, videoPlayer: SharedVideoPlayer, workerBaseUrl: String?, onDoubleTapStar: () -> Unit, onLongPress: () -> Unit, onTapDetail: () -> Unit)` (3:2 aspect ratio, 16dp corner radius, internal `HorizontalPager` active only when `media.size > 1`, no auto-carousel for images/GIFs, muted looping video only when `isSettled && !isDraggingVertically`, crisp typographic fallback plate on load error)

- [ ] **Step 1: Write failing tests for heavy-GIF metered policy, next-2-card prewarm indices, and media proxy fallback *(Review Focus #2)***

Create `MediaPipelinePolicyTest.kt` testing:
1. `test_heavy_gif_disables_animation_on_metered_network`: `MediaItem(type = GIF, bytes = 8_000_000, heavy = true)` with `isMetered = true` yields `animateGif = false`; with `isMetered = false` yields `animateGif = true`.
2. `test_prewarm_selects_exactly_next_two_cards_within_bounds`: for `settledIndex = 3` in a 10-item list returns `[4, 5]`; for `settledIndex = 9` returns `emptyList()`.
3. `test_media_plan_builds_worker_fallback_only_when_worker_configured`: verifies `fallbackUrl` points to `${worker}/media?u=...` when configured and `null` otherwise.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.media.MediaPipelinePolicyTest"`
Expected: FAIL

- [ ] **Step 3: Implement `MediaPreloader.kt`, `SharedVideoPlayer.kt`, and `MediaCarouselStage.kt`**

Implement Coil 3 `ImageLoader` config (memory cache 20% heap, disk cache 150 MB, `ImageDecoderDecoder` on API 28+), retry-once fallback through `worker/media?u=...` on image load error, single `ExoPlayer` surface rebinding via `PlayerView` in `AndroidView`, and `pointerInput` double-tap/long-press/tap gesture handler.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.media.MediaPipelinePolicyTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/dev/gitreel/app/media/ android/app/src/main/java/dev/gitreel/app/ui/components/MediaCarouselStage.kt android/app/src/test/java/dev/gitreel/app/media/MediaPipelinePolicyTest.kt
git commit -m "feat(android): add Coil 3 preloader, single Media3 ExoPlayer pool, and 3:2 MediaCarouselStage"
```

---

### Task 9: Home Feed Screen — `VerticalPager`, 0ms Pull-to-Refresh, Cards, Action Rail & Cold-Start Onboarding

**Files:**
- Create: `android/app/src/main/java/dev/gitreel/app/ui/components/ActionRail.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/components/RepoCardView.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/feed/ColdStartSheet.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/feed/HomeFeedViewModel.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/feed/HomeFeedScreen.kt`
- Test: `android/app/src/test/java/dev/gitreel/app/ui/feed/HomeFeedViewModelTest.kt`

**Interfaces:**
- Consumes: `FeedRepository`, `SyncEngine`, `AuthRepository`, `PreferencesStore`, `MediaPreloader`, `SharedVideoPlayer`, `GeekParticleBackground`, `MediaCarouselStage` from Tasks 4–8
- Produces:
  - `HomeFeedViewModel` exposing `uiState: StateFlow<HomeFeedUiState>` (`activeChannelId`, `channels`, `cards`, `isReviewFallback`, `showOnboarding`, `toastMessage`, `quickActionRepo`, `showLoginSheet`) and handlers `selectChannel(id)`, `instantRefresh()`, `onPageSettled(index)`, `onStarTap(repo)`, `onForkTap(repo)`, `onFollowTap(owner)`, `onWatchLaterTap(repo)`, `onNotInterested(repo)`, `onBlockAuthor(owner)`, `completeOnboarding(selectedTopics)`
  - `HomeFeedScreen(...)` implementing full-screen `VerticalPager(beyondViewportPageCount = 1, key = { cards[it].id })` with crisp spring `flingBehavior` (`snapPositionalThreshold = 0.28f`, `DampingRatioNoBouncy`), 0ms pull-to-refresh at index 0, minimalist top channel bar (`推荐 · 黑马 · AI · 工具 · +雷达 · 🔍 · 头像`), `RepoCardView`, `ActionRail`, double-tap Star haptic + scale pop, long-press quick-action sheet (`不感兴趣 / 减少此类 / 屏蔽作者 / 稍后看 / 为什么推荐我`), and `ColdStartSheet` (pick 3 interests or skip).

- [ ] **Step 1: Write failing ViewModel tests for channel switch, 0ms refresh, logged-out Star auth gate vs local Watch Later, and dwell learning**

Create `HomeFeedViewModelTest.kt` testing:
1. `test_tapping_active_channel_triggers_instant_refresh_and_toast`: asserts tapping active channel invokes `FeedRepository.instantRefresh` and emits non-blocking refresh receipt without clearing cards.
2. `test_logged_out_star_opens_login_and_holds_pending_while_watch_later_saves_locally`: verifies `onWatchLaterTap` persists immediately while logged out; `onStarTap` holds `PendingGitHubAction.Star` and sets `showLoginSheet = true`.
3. `test_cold_start_selection_seeds_taste_weights_and_persists_completed`: verifies picking 3 topics boosts their weights and hides onboarding.
4. `test_not_interested_removes_card_and_records_negative_signal`: asserts repo leaves `uiState.cards` immediately and records `NOT_INTERESTED`.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.ui.feed.HomeFeedViewModelTest"`
Expected: FAIL

- [ ] **Step 3: Implement `ActionRail.kt`, `RepoCardView.kt`, `ColdStartSheet.kt`, `HomeFeedViewModel.kt`, and `HomeFeedScreen.kt`**

Keep dynamic pager offset reads (`currentPageOffsetFraction`) isolated inside `GeekParticleBackground`'s `graphicsLayer`/draw phase so scrolling causes zero recomposition of `RepoCardView` text/buttons. Ensure right rail reserves clean end padding so text never overlaps icons, and hook uses preferred language (`hookZh ?: hookEn`).

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.ui.feed.HomeFeedViewModelTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/dev/gitreel/app/ui/components/ActionRail.kt android/app/src/main/java/dev/gitreel/app/ui/components/RepoCardView.kt android/app/src/main/java/dev/gitreel/app/ui/feed/ android/app/src/test/java/dev/gitreel/app/ui/feed/HomeFeedViewModelTest.kt
git commit -m "feat(android): implement HomeFeedScreen VerticalPager, 0ms refresh, ActionRail, and ColdStartSheet"
```

---

### Task 10: Repo Detail Sheet, Native Markdown README & BYOK Translator

**Files:**
- Create: `android/app/src/main/java/dev/gitreel/app/data/remote/ByokTranslatorClient.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/components/MarkdownReadmeView.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/detail/RepoDetailViewModel.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/detail/RepoDetailSheet.kt`
- Test: `android/app/src/test/java/dev/gitreel/app/ui/detail/RepoDetailViewModelTest.kt`

**Interfaces:**
- Consumes: `RepoCard`, `GitHubApiClient`, `PreferencesStore` (`ByokConfig`), `ReadmeCacheDao`, `AuthRepository` from Tasks 4, 6
- Produces:
  - `ByokTranslatorClient.translateMarkdownBlocks(blocks: List<String>, config: ByokConfig): Result<List<String>>` (calls `${baseUrl}/chat/completions`, skips code fences, caches translated blocks in Room `readme_cache`)
  - `RepoDetailViewModel` (`openRepo(repo)`, `dismiss()`, `toggleChineseReadme()`, `copyInstallCmd()`, `onStar()`, `onFork()`, `onWatchLater()`)
  - `RepoDetailSheet(...)` (`ModalBottomSheet` expandable to full screen: hook, media gallery, structured summary, one-tap copy install command, "为什么推荐我" pill, native `MarkdownReadmeView`, Chinese toggle preferring repo's `README.zh-CN.md` → BYOK LLM block translation → prompt to configure BYOK if unset, Open on GitHub / Homepage)

- [ ] **Step 1: Write failing tests for native Chinese README preference, BYOK block translation preserving code blocks, and coroutine cancellation on dismiss *(Review Focus #5)***

Create `RepoDetailViewModelTest.kt` testing:
1. `test_prefers_native_zh_readme_without_calling_byok`: when `README.zh-CN.md` returns 200, toggling Chinese renders native Chinese README and invokes `ByokTranslatorClient` 0 times.
2. `test_byok_translates_prose_only_and_preserves_fenced_code_blocks`: asserts fenced code blocks are untouched while prose paragraphs are translated and cached in Room.
3. `test_dismiss_or_switch_repo_cancels_inflight_translation` *(Review Focus #5)*: starts slow BYOK translation for repo A, calls `openRepo(repoB)` before A finishes; asserts repo A's delayed completion never overwrites `uiState` showing repo B.

- [ ] **Step 2: Run tests to verify they fail**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.ui.detail.RepoDetailViewModelTest"`
Expected: FAIL

- [ ] **Step 3: Implement `ByokTranslatorClient.kt`, `MarkdownReadmeView.kt`, `RepoDetailViewModel.kt`, and `RepoDetailSheet.kt`**

Parse Markdown with CommonMark AST into lightweight Compose blocks (headings, paragraphs, bullet lists, inline code, horizontally scrollable fenced code blocks, clickable links, inline Coil images) for fast lazy rendering inside `ModalBottomSheet`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.ui.detail.RepoDetailViewModelTest"`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/dev/gitreel/app/data/remote/ByokTranslatorClient.kt android/app/src/main/java/dev/gitreel/app/ui/components/MarkdownReadmeView.kt android/app/src/main/java/dev/gitreel/app/ui/detail/ android/app/src/test/java/dev/gitreel/app/ui/detail/RepoDetailViewModelTest.kt
git commit -m "feat(android): add RepoDetailSheet, native Markdown README renderer, and cancellable BYOK translator"
```

---

### Task 11: Search, Custom Radars, Author Profile, Me/Settings Studio, App Wiring & Physical Device Verification

**Files:**
- Create: `android/app/src/main/java/dev/gitreel/app/domain/SearchIntentParser.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/search/SearchViewModel.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/search/SearchScreen.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/profile/AuthorProfileViewModel.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/profile/AuthorProfileScreen.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/settings/LoginSheet.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/settings/SettingsViewModel.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/ui/settings/MeAndSettingsScreen.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/GitReelApp.kt`
- Create: `android/app/src/main/java/dev/gitreel/app/MainActivity.kt`
- Create: `README.md`
- Test: `android/app/src/test/java/dev/gitreel/app/domain/SearchIntentParserTest.kt`

**Interfaces:**
- Consumes: all ViewModels, Repositories, Room DB, SyncEngine, MediaPreloader, SharedVideoPlayer from Tasks 4–10
- Produces:
  - `SearchIntentParser.parse(raw: String): SearchIntent` (`ExactRepo(owner, name)`, `Author(login)`, `Topic(topic)`, `Language(lang)`, `Keywords(query)`)
  - Complete Single-Activity Navigation graph (`Home` ↔ `Search` ↔ `AuthorProfile` (with vertical swipe sub-feed!) ↔ `MeAndSettings` (GitHub Device Flow + PAT login, Stars / Watch Later / 30-day History tabs, Personalization Studio with Popular↔Gems & Taste↔Explore sliders, Custom Radars CRUD, learned Top tastes & reset, Blocked authors/keywords, Theme & Particle toggle, BYOK LLM config, Worker acceleration URL))
  - Verified installable debug APK on connected physical Android device (`R5CY232R9YK`)

- [ ] **Step 1: Write failing unit tests for `SearchIntentParser`**

Create `SearchIntentParserTest.kt` testing `https://github.com/square/okhttp` → `ExactRepo("square", "okhttp")`, `torvalds/linux` → `ExactRepo`, `@jakewharton` → `Author("jakewharton")`, `topic:jetpack-compose` → `Topic`, `lang:rust` → `Language("rust")`, and `"android video player"` → `Keywords`.

- [ ] **Step 2: Run test to verify it fails**

Run: `.\gradlew.bat :app:testDebugUnitTest --tests "dev.gitreel.app.domain.SearchIntentParserTest"`
Expected: FAIL

- [ ] **Step 3: Implement `SearchIntentParser`, `SearchScreen`, `AuthorProfileScreen`, `LoginSheet`, `MeAndSettingsScreen`, `GitReelApp`, `MainActivity`, and root `README.md`**

- `SearchScreen`: instant local Room results as you type, live GitHub Search on submit, one-tap **"存为自定义雷达"** button creating a `CustomRadar` pinned to Home channel strip.
- `AuthorProfileScreen`: compact author header + Follow button + repo grid/list; tapping any repo opens an inline vertical swipe feed anchored at that repo.
- `LoginSheet`: supports **Classic OAuth Device Flow** (shows 8-char code + one-tap copy & launch Chrome Custom Tabs + live polling indicator) AND **"使用 GitHub PAT 快捷登录"** tab.
- `MeAndSettingsScreen`: Library (Stars / Watch Later / 30-day History), Personalization Studio (5-step Popular↔Gems slider, 5-step Taste↔Explore slider, Custom Radars manager, Top learned tastes with +/- adjust & reset, Blocked authors/keywords), Appearance (Theme + Particle mode `OFF/SUBTLE/GEEK`), Translation (BYOK Base URL / API Key / Model + test connection), Network (Auto / Direct / Custom Worker URL + Custom Shard Mirror URL).
- `GitReelApp`: wires clean manual `AppContainer` (zero annotation-heavy DI bloat), initializes Coil 3 `ImageLoader`, triggers `SeedImporter.importIfEmpty` on startup + background `SyncEngine`.
- `MainActivity`: Edge-to-Edge (`enableEdgeToEdge()`), reactive dark/light system bar styling, lifecycle hook pausing `SharedVideoPlayer` and `GeekParticleBackground` on `ON_STOP`.

- [ ] **Step 4: Run full unit test suite across all three modules (`pipeline/`, `worker/`, `android/`)**

Run:
- `node --test pipeline/test/*.test.mjs`
- `node --test worker/test/worker.test.mjs`
- `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug` (in `E:\Project\gitreel\android`)
Expected: All Node tests PASS, all Kotlin unit tests PASS, `app-debug.apk` builds cleanly with 0 errors.

- [ ] **Step 5: Install and smoke-verify on connected Android device (`R5CY232R9YK`)**

Run:
- `adb -s R5CY232R9YK install -r android\app\build\outputs\apk\debug\app-debug.apk`
- `adb -s R5CY232R9YK shell am start -n dev.gitreel.app/.MainActivity`
- Inspect `adb -s R5CY232R9YK logcat -d -s AndroidRuntime:E GitReel:*` and capture UI layout/screenshot via `android screen` / `adb exec-out screencap -p` to verify cold start renders real seeded cards with zero crash, zero blank media frames, visible subtle particle background, and smooth vertical swiping.

- [ ] **Step 6: Commit**

```bash
git add README.md android/
git commit -m "feat(android): wire Search, Custom Radars, Author Profile, Personalization Studio, and full navigation"
```
