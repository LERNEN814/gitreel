const DAY_MS = 86_400_000;

const JUNK_NAME_RE =
  /(^|\/)(awesome[-_]|.*[-_]awesome$|free[-_ ]?prox|proxy[-_ ]?list|new[-_ ]?grad|internships?|interview[-_ ]?questions?|study[-_ ]?notes?|cheat[-_ ]?sheet|roadmap|lists?$|topics?$)/i;
const JUNK_DESC_RE =
  /^(an? |the )?(curated )?(awesome )?(list|collection|directory|index) of\b|免费节点|科学上网|面试题汇总|刷题笔记/i;

const CHANNEL_TOPICS = {
  ai: new Set([
    "ai", "llm", "llms", "ai-agent", "ai-agents", "agents", "mcp", "rag", "ollama",
    "machine-learning", "deep-learning", "generative-ai", "transformers", "vllm",
  ]),
  tools: new Set([
    "cli", "command-line", "terminal", "developer-tools", "devtools", "productivity",
    "devops", "automation", "editor", "ide", "git", "workflow", "tui",
  ]),
  selfhosted: new Set([
    "self-hosted", "selfhosted", "homelab", "docker", "home-server", "nas", "media-server",
  ]),
  mobile: new Set([
    "android", "ios", "flutter", "jetpack-compose", "kotlin-multiplatform", "swiftui", "react-native",
  ]),
  systems: new Set([
    "kernel", "embedded", "os", "operating-system", "compiler", "wasm", "webassembly",
    "database", "networking", "reverse-engineering", "security", "linux",
  ]),
  fun: new Set([
    "game", "games", "emulator", "creative-coding", "generative-art", "music", "retro", "shader", "3d",
  ]),
};

const LANG_CHANNELS = new Set(["python", "typescript", "rust", "go", "kotlin", "c++"]);

export function isJunkRepo(repo) {
  if (!repo || typeof repo !== "object") return true;
  if (repo.fork || repo.archived || repo.disabled || repo.private) return true;
  const fullName = String(repo.full_name || "").trim();
  const desc = String(repo.description || "").trim();
  if (!/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(fullName)) return true;
  if (desc.length < 8) return true;
  if (JUNK_NAME_RE.test(fullName)) return true;
  if (JUNK_DESC_RE.test(desc)) return true;
  return false;
}

export function classifyTier(repo, nowMs = Date.now()) {
  if (isJunkRepo(repo)) return null;
  const stars = Number(repo.stars ?? repo.stargazers_count ?? 0);
  if (!Number.isFinite(stars) || stars < 50) return null;

  const createdMs = Date.parse(repo.created_at || "");
  const pushedMs = Date.parse(repo.pushed_at || repo.created_at || "");
  const ageDays = Number.isFinite(createdMs) ? Math.max(1, (nowMs - createdMs) / DAY_MS) : 9999;
  const pushedDays = Number.isFinite(pushedMs) ? Math.max(0, (nowMs - pushedMs) / DAY_MS) : 9999;

  if (pushedDays > 30) return null;

  if (stars < 2000) {
    const velocity = stars / ageDays;
    if (ageDays <= 60 || velocity >= 3) return "gem";
    return null;
  }
  if (stars < 10000) {
    return "rising";
  }
  return "classic";
}

export function computeScores(repo, nowMs = Date.now()) {
  const stars = Math.max(0, Number(repo.stars ?? repo.stargazers_count ?? 0));
  const forks = Math.max(0, Number(repo.forks ?? repo.forks_count ?? 0));
  const createdMs = Date.parse(repo.created_at || "");
  const pushedMs = Date.parse(repo.pushed_at || repo.created_at || "");
  const ageDays = Number.isFinite(createdMs) ? Math.max(1, (nowMs - createdMs) / DAY_MS) : 365;
  const pushedDays = Number.isFinite(pushedMs) ? Math.max(0, (nowMs - pushedMs) / DAY_MS) : 30;

  const velocityScore = Math.round(Math.min(100, Math.log10(stars / ageDays + 1) * 38) * 10) / 10;
  const recencyBonus = pushedDays <= 2 ? 16 : pushedDays <= 7 ? 12 : pushedDays <= 14 ? 8 : 4;
  const adoptionBonus = Math.min(14, Math.log10(forks + 1) * 4.5);
  const media = Array.isArray(repo.media) ? repo.media : [];
  const hasRealMedia = media.some((m) => m.kind !== "og");
  const hasMotion = media.some((m) => m.type === "video" || m.type === "gif");
  const mediaBonus = hasMotion ? 16 : hasRealMedia ? 10 : 0;
  const completeness =
    (repo.license ? 3 : 0) +
    (repo.install_cmd ? 4 : 0) +
    Math.min(5, (repo.topics || []).length);

  // Sub-linear star scaling so mega-repos cannot dominate quality_score
  const starComponent = Math.log10(stars + 1) * 12;
  const qualityScore =
    Math.round((starComponent + velocityScore * 0.45 + recencyBonus + adoptionBonus + mediaBonus + completeness) * 10) /
    10;

  return { quality_score: qualityScore, velocity_score: velocityScore };
}

export function deriveChannels(repo, tier) {
  const channels = new Set(["recommend"]);
  if (tier === "gem") channels.add("gems");
  if (tier === "rising") channels.add("rising");

  const topics = new Set((repo.topics || []).map((t) => String(t).toLowerCase()));
  for (const [chan, vocab] of Object.entries(CHANNEL_TOPICS)) {
    for (const t of topics) {
      if (vocab.has(t)) {
        channels.add(chan);
        break;
      }
    }
  }

  const lang = String(repo.language || "").toLowerCase();
  if (LANG_CHANNELS.has(lang)) {
    channels.add(lang === "c++" ? "cpp" : lang);
  }
  if (lang === "kotlin" || lang === "swift" || lang === "dart") channels.add("mobile");
  if (lang === "rust" || lang === "c++" || lang === "c" || lang === "zig") channels.add("systems");

  return [...channels];
}

export function selectTieredPool(repos, { targetCount = 3000, nowMs = Date.now() } = {}) {
  const byId = new Map();
  for (const raw of repos || []) {
    if (!raw || raw.id == null) continue;
    const id = Number(raw.id);
    if (!Number.isSafeInteger(id) || id <= 0) continue;
    const tier = classifyTier(raw, nowMs);
    if (!tier) continue;

    const normalized = {
      ...raw,
      id,
      stars: Number(raw.stars ?? raw.stargazers_count ?? 0),
      forks: Number(raw.forks ?? raw.forks_count ?? 0),
      tier,
    };
    const scores = computeScores(normalized, nowMs);
    normalized.quality_score = scores.quality_score;
    normalized.velocity_score = scores.velocity_score;
    normalized.channels = deriveChannels(normalized, tier);

    const prev = byId.get(id);
    if (!prev || normalized.quality_score > prev.quality_score) {
      byId.set(id, normalized);
    }
  }

  const buckets = { gem: [], rising: [], classic: [] };
  for (const item of byId.values()) {
    buckets[item.tier].push(item);
  }
  for (const key of Object.keys(buckets)) {
    buckets[key].sort((a, b) => b.quality_score - a.quality_score || b.velocity_score - a.velocity_score);
  }

  const classicCap = Math.floor(targetCount * 0.2);
  const gemTarget = Math.round(targetCount * 0.4);
  const risingTarget = targetCount - gemTarget - classicCap;

  const picked = [];
  const usedIds = new Set();
  const takeFrom = (list, count) => {
    for (const item of list) {
      if (count <= 0) break;
      if (usedIds.has(item.id)) continue;
      usedIds.add(item.id);
      picked.push(item);
      count--;
    }
  };

  takeFrom(buckets.gem, gemTarget);
  takeFrom(buckets.rising, risingTarget);
  takeFrom(buckets.classic, classicCap);

  // Backfill remaining seats ONLY from gem/rising so classic never exceeds 20% hard cap
  const remaining = targetCount - picked.length;
  if (remaining > 0) {
    const nonClassic = [...buckets.gem, ...buckets.rising]
      .filter((it) => !usedIds.has(it.id))
      .sort((a, b) => b.quality_score - a.quality_score);
    takeFrom(nonClassic, remaining);
  }

  return picked;
}
