import fs from "node:fs/promises";
import path from "node:path";
import crypto from "node:crypto";

export const SCHEMA_VERSION = 1;

const SHARD_CHANNELS = [
  "recommend",
  "gems",
  "rising",
  "ai",
  "tools",
  "selfhosted",
  "mobile",
  "systems",
  "fun",
  "python",
  "typescript",
  "rust",
  "go",
  "kotlin",
  "cpp",
];

const PRIVATE_IPV4_RE = /^(127\.|10\.|0\.|169\.254\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/;
const TRAVERSAL_RE = /(^|\/)\.\.(\/|$)|\\|%(2e|2f|5c)/i;

function isSafeMediaUrl(url) {
  if (typeof url !== "string" || !url.trim() || url.length > 2048) return false;
  const trimmed = url.trim();
  if (trimmed.startsWith("@")) {
    const rel = trimmed.slice(1);
    return Boolean(rel) && !rel.startsWith("/") && !TRAVERSAL_RE.test(rel);
  }
  let parsed;
  try {
    parsed = new URL(trimmed);
  } catch {
    return false;
  }
  if (parsed.protocol !== "https:" || parsed.username || parsed.password) return false;
  if (parsed.port && parsed.port !== "443") return false;
  const host = parsed.hostname.toLowerCase();
  if (
    !host ||
    host === "localhost" ||
    host.endsWith(".local") ||
    host.includes(":") ||
    PRIVATE_IPV4_RE.test(host)
  ) {
    return false;
  }
  return true;
}

function compactMediaUrl(url, fullName, branch) {
  const prefix = `https://raw.githubusercontent.com/${fullName}/${branch || "main"}/`;
  if (typeof url === "string" && url.startsWith(prefix)) {
    return `@${url.slice(prefix.length)}`;
  }
  return url;
}

export function validateAndCompactItem(raw) {
  if (!raw || typeof raw !== "object") throw new Error("Invalid repo item");
  if (!Number.isSafeInteger(raw.id) || raw.id <= 0) throw new Error(`Invalid id: ${raw.id}`);
  if (typeof raw.full_name !== "string" || !/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/.test(raw.full_name)) {
    throw new Error(`Invalid full_name: ${raw.full_name}`);
  }
  if (!Number.isFinite(raw.stars) || raw.stars < 0) throw new Error(`Invalid stars for ${raw.full_name}`);
  if (!Number.isFinite(raw.forks) || raw.forks < 0) throw new Error(`Invalid forks for ${raw.full_name}`);
  if (!["gem", "rising", "classic"].includes(raw.tier)) throw new Error(`Invalid tier: ${raw.tier}`);

  const branch = raw.default_branch || "main";
  const media = (Array.isArray(raw.media) ? raw.media : []).slice(0, 5).map((m) => {
    const urlStr = compactMediaUrl(m.url, raw.full_name, branch);
    if (!isSafeMediaUrl(urlStr)) {
      throw new Error(`Unsafe media url for ${raw.full_name}: ${m.url}`);
    }
    const compacted = {
      type: m.type,
      url: urlStr,
      kind: m.kind,
      heavy: Boolean(m.heavy),
    };
    if (Number.isInteger(m.w) && m.w > 0) compacted.w = m.w;
    if (Number.isInteger(m.h) && m.h > 0) compacted.h = m.h;
    if (Number.isInteger(m.bytes) && m.bytes > 0) compacted.bytes = m.bytes;
    return compacted;
  });

  const out = {
    id: raw.id,
    full_name: raw.full_name,
    owner: raw.owner || raw.full_name.split("/")[0],
    name: raw.name || raw.full_name.split("/")[1],
    avatar_url: raw.avatar_url || `https://avatars.githubusercontent.com/${raw.owner || raw.full_name.split("/")[0]}`,
    stars: Math.round(raw.stars),
    forks: Math.round(raw.forks),
    language: raw.language || null,
    license: raw.license || null,
    topics: (Array.isArray(raw.topics) ? raw.topics : []).slice(0, 6),
    created_at: raw.created_at,
    pushed_at: raw.pushed_at,
    tier: raw.tier,
    quality_score: Number(raw.quality_score || 0),
    velocity_score: Number(raw.velocity_score || 0),
    hook_en: String(raw.hook_en || "").slice(0, 80),
    summary_en: String(raw.summary_en || "").slice(0, 220),
    media,
    accent_rgb: Array.isArray(raw.accent_rgb) && raw.accent_rgb.length === 3 ? raw.accent_rgb : [59, 130, 246],
    default_branch: branch,
    channels: Array.isArray(raw.channels) && raw.channels.length ? raw.channels : ["recommend"],
  };
  if (raw.hook_zh) out.hook_zh = String(raw.hook_zh).slice(0, 80);
  if (raw.summary_zh) out.summary_zh = String(raw.summary_zh).slice(0, 220);
  if (raw.install_cmd) out.install_cmd = String(raw.install_cmd).slice(0, 140);
  if (raw.homepage && /^https:\/\//i.test(raw.homepage)) out.homepage = raw.homepage;
  return out;
}

function tierBreakdown(items) {
  const counts = { gem: 0, rising: 0, classic: 0 };
  for (const it of items) {
    if (counts[it.tier] !== undefined) counts[it.tier]++;
  }
  return counts;
}

async function writeJsonAtomic(filePath, obj) {
  await fs.mkdir(path.dirname(filePath), { recursive: true });
  const text = JSON.stringify(obj);
  const tmp = `${filePath}.tmp-${process.pid}`;
  await fs.writeFile(tmp, text, "utf8");
  await fs.rename(tmp, filePath);
  const sha256 = crypto.createHash("sha256").update(text).digest("hex");
  return { text, bytes: Buffer.byteLength(text, "utf8"), sha256 };
}

function selectBalancedSlice(pool, maxCount) {
  if (pool.length <= maxCount) return pool;
  const gems = pool.filter((it) => it.tier === "gem");
  const rising = pool.filter((it) => it.tier === "rising");
  const classic = pool.filter((it) => it.tier === "classic");

  // Single-tier shards (e.g., gems or rising channel) just take top maxCount directly
  const nonEmptyTiers = [gems, rising, classic].filter((arr) => arr.length > 0).length;
  if (nonEmptyTiers <= 1) return pool.slice(0, maxCount);

  const capClassic = Math.floor(maxCount * 0.2);
  const targetGem = Math.round(maxCount * 0.4);
  const targetRising = maxCount - targetGem - capClassic;

  const picked = [
    ...gems.slice(0, targetGem),
    ...rising.slice(0, targetRising),
    ...classic.slice(0, capClassic),
  ];
  if (picked.length < maxCount) {
    const used = new Set(picked.map((it) => it.id));
    for (const it of [...gems, ...rising]) {
      if (picked.length >= maxCount) break;
      if (!used.has(it.id)) {
        used.add(it.id);
        picked.push(it);
      }
    }
  }
  return picked;
}

export async function writeShards(
  items,
  outDir,
  {
    revision = Number(new Date().toISOString().replace(/[-T:]/g, "").slice(0, 10)),
    generatedAt = new Date().toISOString(),
    seedOutDir = null,
    seedCount = 180,
    maxPerShard = 300,
  } = {},
) {
  const compacted = items.map(validateAndCompactItem);
  const shardsMeta = {};
  const shardFiles = [];

  for (const chan of SHARD_CHANNELS) {
    const matching = compacted.filter((it) => chan === "recommend" || it.channels.includes(chan));
    const subset = selectBalancedSlice(matching, maxPerShard);
    if (!subset.length) continue;

    const relPath = `shards/${chan}.json`;
    const fullPath = path.join(outDir, relPath);
    const { bytes, sha256 } = await writeJsonAtomic(fullPath, {
      schema_version: SCHEMA_VERSION,
      channel: chan,
      revision,
      generated_at: generatedAt,
      items: subset,
    });
    shardsMeta[chan] = {
      path: relPath,
      sha256,
      count: subset.length,
      bytes,
      tier_breakdown: tierBreakdown(subset),
    };
    shardFiles.push(relPath);
  }

  const manifest = {
    schema_version: SCHEMA_VERSION,
    revision,
    generated_at: generatedAt,
    total_repos: compacted.length,
    shards: shardsMeta,
  };
  await writeJsonAtomic(path.join(outDir, "manifest.json"), manifest);

  if (seedOutDir) {
    // Select balanced seed subset respecting classic <= 20%
    const gems = compacted.filter((it) => it.tier === "gem");
    const rising = compacted.filter((it) => it.tier === "rising");
    const classic = compacted.filter((it) => it.tier === "classic");
    const capClassic = Math.floor(seedCount * 0.2);
    const targetGem = Math.round(seedCount * 0.4);
    const targetRising = seedCount - targetGem - capClassic;

    const seedItems = [
      ...gems.slice(0, targetGem),
      ...rising.slice(0, targetRising),
      ...classic.slice(0, capClassic),
    ];
    if (seedItems.length < seedCount) {
      const used = new Set(seedItems.map((it) => it.id));
      for (const it of [...gems, ...rising]) {
        if (seedItems.length >= seedCount) break;
        if (!used.has(it.id)) {
          used.add(it.id);
          seedItems.push(it);
        }
      }
    }

    const seedRel = "shards/recommend.json";
    const { bytes, sha256 } = await writeJsonAtomic(path.join(seedOutDir, seedRel), {
      schema_version: SCHEMA_VERSION,
      channel: "recommend",
      revision,
      generated_at: generatedAt,
      items: seedItems,
    });
    await writeJsonAtomic(path.join(seedOutDir, "manifest.json"), {
      schema_version: SCHEMA_VERSION,
      revision,
      generated_at: generatedAt,
      total_repos: seedItems.length,
      shards: {
        recommend: {
          path: seedRel,
          sha256,
          count: seedItems.length,
          bytes,
          tier_breakdown: tierBreakdown(seedItems),
        },
      },
    });
  }

  return { manifest, shardFiles };
}
