#!/usr/bin/env node
import fs from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { execSync } from "node:child_process";
import { parseReadme, flagHeavyMedia, rawGithubUrl } from "./readme-parser.mjs";
import { computeAccentRgb } from "./accent-color.mjs";
import { selectTieredPool, isJunkRepo } from "./tier-selector.mjs";
import { translateIncrementally, createOpenAiLlmTranslator } from "./translator.mjs";
import { writeShards } from "./shard-writer.mjs";

const DAY_MS = 86_400_000;
const ROLLING_POOL_TTL_MS = 7 * DAY_MS;

function parseArgs(argv) {
  const opts = { seedOnly: false, out: "out", seedOut: null, state: "state/cache.json" };
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === "--seed-only") opts.seedOnly = true;
    else if (argv[i] === "--full") opts.seedOnly = false;
    else if (argv[i] === "--out" && argv[i + 1]) opts.out = argv[++i];
    else if (argv[i] === "--seed-out" && argv[i + 1]) opts.seedOut = argv[++i];
    else if (argv[i] === "--state" && argv[i + 1]) opts.state = argv[++i];
  }
  return opts;
}

function resolveGithubToken() {
  if (process.env.GITHUB_TOKEN) return process.env.GITHUB_TOKEN.trim();
  try {
    return execSync("gh auth token", { encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] }).trim();
  } catch {
    return "";
  }
}

const isoDaysAgo = (days) => new Date(Date.now() - days * DAY_MS).toISOString().slice(0, 10);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function buildQueries(seedOnly) {
  const rot = Math.floor(Date.now() / 3_600_000);
  const pick = (arr) => arr[rot % arr.length];
  const base = [
    // Tier 1: Gems (50..1999 stars, created <= 60d or active fast risers)
    `stars:50..1999 created:>${isoDaysAgo(45)} pushed:>${isoDaysAgo(20)}`,
    `stars:80..1999 topic:${pick(["ai-agent", "llm", "mcp", "cli"])} pushed:>${isoDaysAgo(25)}`,
    `stars:60..1999 topic:${pick(["android", "jetpack-compose", "flutter", "self-hosted"])} pushed:>${isoDaysAgo(25)}`,
    `stars:60..1999 language:${pick(["Rust", "Kotlin", "Go", "TypeScript"])} created:>${isoDaysAgo(60)}`,
    // Tier 2: Rising (2000..9999 stars, active <= 30d)
    `stars:2000..9999 pushed:>${isoDaysAgo(14)}`,
    `stars:2000..9999 topic:${pick(["developer-tools", "self-hosted", "ai-agent", "game"])} pushed:>${isoDaysAgo(25)}`,
    `stars:2000..9999 language:${pick(["Python", "TypeScript", "Rust", "Kotlin"])} pushed:>${isoDaysAgo(25)}`,
    // Tier 3: Classics (>=10000 stars, strictly capped <=20% downstream)
    `stars:>10000 pushed:>${isoDaysAgo(7)}`,
  ];

  if (seedOnly) return base;

  return [
    ...base,
    `stars:50..1999 language:Python created:>${isoDaysAgo(50)}`,
    `stars:50..1999 language:Rust created:>${isoDaysAgo(50)}`,
    `stars:50..1999 language:TypeScript created:>${isoDaysAgo(50)}`,
    `stars:50..1999 language:Go created:>${isoDaysAgo(50)}`,
    `stars:50..1999 language:Kotlin pushed:>${isoDaysAgo(25)}`,
    `stars:50..1999 language:"C++" created:>${isoDaysAgo(55)}`,
    `stars:50..1999 topic:self-hosted pushed:>${isoDaysAgo(25)}`,
    `stars:50..1999 topic:game pushed:>${isoDaysAgo(25)}`,
    `stars:2000..9999 language:Go pushed:>${isoDaysAgo(25)}`,
    `stars:2000..9999 language:Kotlin pushed:>${isoDaysAgo(25)}`,
    `stars:2000..9999 language:"C++" pushed:>${isoDaysAgo(25)}`,
    `stars:2000..9999 topic:llm pushed:>${isoDaysAgo(20)}`,
    `stars:2000..9999 topic:cli pushed:>${isoDaysAgo(25)}`,
  ];
}

export function buildSearchSpecs(seedOnly) {
  const queries = buildQueries(seedOnly);
  return queries.map((query) => ({
    query,
    perPage: seedOnly ? 45 : 100,
    pages: seedOnly ? 1 : 2,
  }));
}

export function mergeRollingPool(freshEnriched, cachedPool = {}, nowMs = Date.now()) {
  const nextPool = {};
  const byId = new Map();

  for (const [key, entry] of Object.entries(cachedPool || {})) {
    if (!entry?.item || !Number.isFinite(entry.enriched_at)) continue;
    if (nowMs - entry.enriched_at > ROLLING_POOL_TTL_MS) continue;
    nextPool[key] = entry;
    byId.set(entry.item.id, entry.item);
  }

  for (const item of freshEnriched) {
    if (!item || !item.id) continue;
    nextPool[String(item.id)] = { enriched_at: nowMs, item };
    byId.set(item.id, item);
  }

  return { mergedItems: [...byId.values()], nextPool };
}

async function searchGithub(query, headers, perPage = 50, page = 1) {
  const params = new URLSearchParams({
    q: query,
    sort: "stars",
    order: "desc",
    per_page: String(perPage),
    page: String(page),
  });
  const res = await fetch(`https://api.github.com/search/repositories?${params}`, {
    headers,
    signal: AbortSignal.timeout(15_000),
  });
  if (!res.ok) {
    throw new Error(`GitHub search ${res.status} for "${query}" (page ${page})`);
  }
  const data = await res.json();
  return Array.isArray(data?.items) ? data.items : [];
}

export async function fetchRawText(url, maxBytes = 250_000, timeoutMs = 4_500, fetchImpl = fetch) {
  const res = await fetchImpl(url, {
    headers: { "User-Agent": "gitreel-pipeline/1.0" },
    signal: AbortSignal.timeout(timeoutMs),
  });
  if (!res.ok) return null;
  if (!res.body || typeof res.body.getReader !== "function") {
    const text = await res.text();
    return text.slice(0, maxBytes);
  }

  const reader = res.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      const remaining = maxBytes - total;
      if (value.byteLength >= remaining) {
        chunks.push(value.subarray(0, remaining));
        total += remaining;
        await reader.cancel();
        break;
      }
      chunks.push(value);
      total += value.byteLength;
    }
  } finally {
    reader.releaseLock();
  }

  const merged = new Uint8Array(total);
  let offset = 0;
  for (const c of chunks) {
    merged.set(c, offset);
    offset += c.byteLength;
  }
  return new TextDecoder("utf-8", { fatal: false }).decode(merged);
}

async function probeContentLength(url) {
  const res = await fetch(url, {
    method: "HEAD",
    headers: { "User-Agent": "gitreel-pipeline/1.0" },
    signal: AbortSignal.timeout(3_500),
  });
  if (!res.ok) return null;
  const len = Number(res.headers.get("content-length") || 0);
  return Number.isFinite(len) && len > 0 ? len : null;
}

async function enrichRepo(repo, probeGifs) {
  const branch = repo.default_branch || "main";
  let md = "";
  for (const fname of ["README.md", "readme.md"]) {
    const text = await fetchRawText(rawGithubUrl(repo.full_name, branch, fname));
    if (text) {
      md = text;
      break;
    }
  }
  const parsed = parseReadme(md, {
    full_name: repo.full_name,
    default_branch: branch,
    description: repo.description || "",
  });
  const media = probeGifs
    ? await flagHeavyMedia(parsed.media, probeContentLength)
    : parsed.media;

  return {
    id: repo.id,
    full_name: repo.full_name,
    owner: repo.owner?.login || repo.full_name.split("/")[0],
    name: repo.name || repo.full_name.split("/")[1],
    avatar_url: repo.owner?.avatar_url || `https://github.com/${repo.owner?.login || "ghost"}.png?size=96`,
    description: repo.description || "",
    stars: repo.stargazers_count || 0,
    forks: repo.forks_count || 0,
    language: repo.language || null,
    license: repo.license?.spdx_id && repo.license.spdx_id !== "NOASSERTION" ? repo.license.spdx_id : null,
    topics: Array.isArray(repo.topics) ? repo.topics : [],
    created_at: repo.created_at,
    pushed_at: repo.pushed_at,
    default_branch: branch,
    homepage: typeof repo.homepage === "string" && repo.homepage.startsWith("https://") ? repo.homepage : null,
    hook_en: parsed.hook_en,
    summary_en: parsed.summary_en,
    install_cmd: parsed.install_cmd,
    media,
    accent_rgb: computeAccentRgb(repo.language),
  };
}

async function runPool(items, concurrency, fn) {
  const out = new Array(items.length);
  let idx = 0;
  const workers = Array.from({ length: concurrency }, async () => {
    while (idx < items.length) {
      const i = idx++;
      try {
        out[i] = await fn(items[i]);
      } catch {
        out[i] = null;
      }
    }
  });
  await Promise.all(workers);
  return out.filter(Boolean);
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  const token = resolveGithubToken();
  const headers = {
    Accept: "application/vnd.github+json",
    "User-Agent": "gitreel-pipeline/1.0",
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
  };

  let cache = {};
  try {
    cache = JSON.parse(await fs.readFile(opts.state, "utf8"));
  } catch {
    cache = {};
  }
  const poolStatePath = path.join(path.dirname(opts.state), "pool.json");
  let cachedPool = {};
  if (!opts.seedOnly) {
    try {
      cachedPool = JSON.parse(await fs.readFile(poolStatePath, "utf8"));
    } catch {
      cachedPool = {};
    }
  }

  const specs = buildSearchSpecs(opts.seedOnly);
  const rawRepos = [];
  const spacingMs = token ? 700 : 2500;

  for (const spec of specs) {
    for (let page = 1; page <= spec.pages; page++) {
      try {
        const found = await searchGithub(spec.query, headers, spec.perPage, page);
        rawRepos.push(...found.filter((r) => !isJunkRepo(r)));
        if (found.length < spec.perPage) break;
      } catch (e) {
        console.warn(`[warn] ${e.message}`);
        break;
      }
      await sleep(spacingMs);
    }
  }

  const targetCount = opts.seedOnly ? 180 : 3500;
  const preSelected = selectTieredPool(rawRepos, { targetCount });
  console.log(
    `Selected ${preSelected.length} candidates (gems=${preSelected.filter((x) => x.tier === "gem").length}, rising=${preSelected.filter((x) => x.tier === "rising").length}, classic=${preSelected.filter((x) => x.tier === "classic").length})`,
  );

  // Reuse fresh (<7d) enriched entries whose pushed_at did not advance, enriching only new/updated repos
  const nowMs = Date.now();
  const toEnrich = [];
  const reusedFresh = [];
  for (const cand of preSelected) {
    const cached = cachedPool[String(cand.id)];
    if (
      !opts.seedOnly &&
      cached?.item &&
      nowMs - cached.enriched_at <= ROLLING_POOL_TTL_MS &&
      cached.item.pushed_at === cand.pushed_at
    ) {
      reusedFresh.push({ ...cached.item, stars: cand.stargazers_count ?? cached.item.stars, forks: cand.forks_count ?? cached.item.forks });
    } else {
      toEnrich.push(cand);
    }
  }

  const freshlyEnriched = await runPool(toEnrich, 20, (r) => enrichRepo(r, true));
  const { mergedItems, nextPool } = opts.seedOnly
    ? { mergedItems: freshlyEnriched, nextPool: cachedPool }
    : mergeRollingPool([...reusedFresh, ...freshlyEnriched], cachedPool, nowMs);
  const reselected = selectTieredPool(mergedItems, { targetCount });

  const llmClient = createOpenAiLlmTranslator({
    baseUrl: process.env.LLM_BASE_URL,
    apiKey: process.env.LLM_API_KEY,
    model: process.env.LLM_MODEL,
  });

  const { items: translated, updatedCache } = await translateIncrementally(reselected, cache, {
    fetchZhReadme: async (it) => {
      for (const name of ["README.zh-CN.md", "README_CN.md"]) {
        const text = await fetchRawText(rawGithubUrl(it.full_name, it.default_branch, name), 60_000, 3_500);
        if (text) return text;
      }
      return null;
    },
    llmClient,
  });

  const { manifest } = await writeShards(translated, opts.out, {
    seedOutDir: opts.seedOut,
    seedCount: 180,
  });

  await fs.mkdir(path.dirname(opts.state), { recursive: true });
  await fs.writeFile(opts.state, JSON.stringify(updatedCache), "utf8");
  if (!opts.seedOnly) {
    await fs.writeFile(poolStatePath, JSON.stringify(nextPool), "utf8");
  }

  console.log(
    `Published revision ${manifest.revision}: total=${manifest.total_repos}, shards=${Object.keys(manifest.shards).length}`,
  );
}

const isEntrypoint =
  process.argv[1] && path.resolve(process.argv[1]) === path.resolve(fileURLToPath(import.meta.url));
if (isEntrypoint) {
  main().catch((err) => {
    console.error(err);
    process.exit(1);
  });
}
