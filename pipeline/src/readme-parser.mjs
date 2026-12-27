const PRIVATE_HOST_RE = /^(localhost|.*\.localhost|.*\.local|.*\.internal|\d{1,3}(?:\.\d{1,3}){3}|\[.*\])$/i;
const BAD_MEDIA_RE =
  /(shields\.io|badgen\.net|codecov\.io|travis-ci|circleci|appveyor|opencollective|star-history|contrib\.rocks|wakatime|hits\.seeyoufarm|readme-typing-svg|skillicons|buymeacoffee|ko-fi|patreon|discord\.com\/api\/guilds|scarf\.sh|tracking|analytics|pixel|badge|sponsor|favicon|(^|[\/_-])(logo|icon)([\/_.-]|$))/i;
const SVG_EXT_RE = /\.svg(?:[?#].*)?$/i;
const VIDEO_EXT_RE = /\.(mp4|webm|mov)(?:[?#].*)?$/i;
const GIF_EXT_RE = /\.gif(?:[?#].*)?$/i;
const RASTER_EXT_RE = /\.(png|jpe?g|webp|avif)(?:[?#].*)?$/i;

const LICENSE_OR_CHROME_RE =
  /(SPDX-License-Identifier|MIT License|Apache License|GNU (?:General|Affero|Lesser) Public License|Copyright \(c\)|All rights reserved|Permission is hereby granted|Table of Contents|Contributing|Code of Conduct|Sponsors?|Donate|Buy me a coffee|翻译说明|以英文.*为准)/i;

const SAFE_PKG_CMD_RE =
  /^(npm|pnpm|yarn|bun|npx|bunx|pip|pipx|uv|uvx|poetry|brew|cargo|go|docker|podman|git|winget|scoop|choco|apt|apt-get|pacman|nix|helm|kubectl|gradle|mvn|dotnet|gem|composer)\b/i;
const UNSAFE_INSTALL_RE =
  /(\|\s*(sudo\s+)?(ba|z|fi)?sh\b|\|\s*(sudo\s+)?(python3?|perl|ruby|node|php)\b|^\s*sudo\b|--privileged\b|-v\s+\/:\/)/i;
const PLACEHOLDER_RE =
  /(<[^>\s]+>|\byour[-_ ]|\bYOUR[_-]|XXX+|\$\{[A-Z0-9_]+\}|example\.(com|org)|\bowner\/repo\b|\busername\b)/i;

export const HEAVY_GIF_BYTES = 6_000_000;

function encodeSegments(path) {
  return String(path || "")
    .split("/")
    .filter(Boolean)
    .map((seg) => encodeURIComponent(seg))
    .join("/");
}

export function rawGithubUrl(fullName, branch, relPath) {
  const safeRepo = encodeSegments(fullName);
  const safeBranch = encodeSegments(branch || "main");
  return `https://raw.githubusercontent.com/${safeRepo}/${safeBranch}/${relPath}`;
}

export function resolveSafeMediaUrl(rawUrl, fullName, branch) {
  if (typeof rawUrl !== "string") return null;
  const trimmed = rawUrl.trim().replace(/^<|>$/g, "").split(/\s+/)[0];
  if (!trimmed || trimmed.length > 2048) return null;
  if (/^(data|javascript|vbscript|file|blob):/i.test(trimmed)) return null;
  if (SVG_EXT_RE.test(trimmed)) return null;

  if (/^https?:\/\//i.test(trimmed) || trimmed.startsWith("//")) {
    let parsed;
    try {
      parsed = new URL(trimmed.startsWith("//") ? `https:${trimmed}` : trimmed);
    } catch {
      return null;
    }
    if (parsed.protocol !== "https:") return null;
    if (parsed.username || parsed.password) return null;
    if (parsed.port && parsed.port !== "443") return null;
    const host = parsed.hostname.toLowerCase().replace(/\.$/, "");
    if (!host.includes(".") || host.includes(":") || PRIVATE_HOST_RE.test(host)) {
      return null;
    }
    if (SVG_EXT_RE.test(parsed.pathname)) return null;
    return parsed.href;
  }

  // Relative path: normalize strictly and forbid escaping repo root
  if (trimmed.startsWith("/") || trimmed.includes("\\")) return null;
  const [pathOnly, suffix = ""] = trimmed.split(/(?=[?#])/);
  if (/%(?:2e|2f|5c)/i.test(pathOnly)) return null;
  const segments = pathOnly.replace(/^\.\//, "").split("/");
  const stack = [];
  for (const seg of segments) {
    if (!seg || seg === ".") continue;
    if (seg === "..") {
      if (stack.length === 0) return null; // traversal above repo root
      stack.pop();
    } else {
      stack.push(seg);
    }
  }
  if (!stack.length) return null;
  const normalized = stack.join("/");
  if (SVG_EXT_RE.test(normalized)) return null;
  const cleanSuffix =
    /^\?(?:raw=true|v=\d+)$/.test(suffix) || /^#gh-(?:light|dark)-mode-only$/.test(suffix)
      ? suffix
      : "";
  return rawGithubUrl(fullName, branch, `${normalized}${cleanSuffix}`);
}

function classifyMediaKind(hint) {
  const h = String(hint || "").toLowerCase();
  if (/(architecture|diagram|flowchart|pipeline|system[-_ ]?design|架构|流程图)/.test(h)) {
    return "arch";
  }
  if (/(^|[\/_.\- ])(demo|preview|showcase|walkthrough)([\/_.\- ]|$)|录屏|演示|效果图/.test(h)) {
    return "demo";
  }
  if (/(screenshot|screen[-_ ]?shot|screenshots|ui|dashboard|界面|截图)/.test(h)) {
    return "shot";
  }
  return "shot";
}

function extractCandidates(md) {
  const stripped = String(md || "").replace(/```[\s\S]*?```|~~~[\s\S]*?~~~|<!--[\s\S]*?-->/g, "\n");
  const candidates = [];
  let m;

  const mdImgRe = /!\[([^\]]*)\]\(([^)\s]+(?:\([^)]*\))?[^)\s]*)(?:\s+"[^"]*")?\)/g;
  while ((m = mdImgRe.exec(stripped))) {
    candidates.push({ url: m[2], alt: m[1] || "", pos: m.index, ctx: "img" });
  }

  const refMap = Object.create(null);
  for (const rm of stripped.matchAll(/^\s*\[([^\]]+)\]:\s*(\S+)/gm)) {
    refMap[rm[1].toLowerCase()] = rm[2];
  }
  const refImgRe = /!\[([^\]]*)\]\[([^\]]+)\]/g;
  while ((m = refImgRe.exec(stripped))) {
    const u = refMap[m[2].toLowerCase()];
    if (u) candidates.push({ url: u, alt: m[1] || "", pos: m.index, ctx: "img" });
  }

  const attr = (tag, name) => {
    const r = new RegExp(`\\s${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)'|([^\\s>]+))`, "i").exec(tag);
    return (r?.[1] ?? r?.[2] ?? r?.[3] ?? "").replace(/&amp;/gi, "&");
  };
  const px = (v) => (/^\d+(?:px)?$/i.test(v) ? parseInt(v, 10) : null);

  let inVideo = false;
  const tagRe = /<\/?(?:img|video|source)\b[^>]*>/gi;
  while ((m = tagRe.exec(stripped))) {
    const tag = m[0];
    if (/^<\/video/i.test(tag)) {
      inVideo = false;
      continue;
    }
    const isImgTag = /^<img/i.test(tag);
    if (/^<video/i.test(tag)) inVideo = !/\/>$/.test(tag);
    if (!isImgTag && !inVideo && !/^<video/i.test(tag)) continue;
    const url = attr(tag, "src");
    if (!url) continue;
    const w = px(attr(tag, "width"));
    const h = px(attr(tag, "height"));
    if ((w !== null && w < 220) || (h !== null && h <= 80)) continue;
    candidates.push({
      url,
      alt: attr(tag, "alt"),
      w,
      h,
      pos: m.index,
      ctx: isImgTag ? "img" : "video",
    });
  }

  const bareVideoRe =
    /(?:^|\s|\()(https:\/\/(?:github\.com\/user-attachments\/assets\/[0-9a-f-]{36}|[^\s)"'<>]+\.(?:mp4|webm|mov))(?:\?[^\s)"'<>]*)?)/gim;
  while ((m = bareVideoRe.exec(stripped))) {
    candidates.push({ url: m[1], alt: "", pos: m.index, ctx: "video" });
  }

  candidates.sort((a, b) => a.pos - b.pos);
  return candidates;
}

function extractMedia(md, fullName, branch) {
  const seen = new Set();
  const scored = [];
  const raw = extractCandidates(md);

  raw.forEach((c, rank) => {
    const url = resolveSafeMediaUrl(c.url, fullName, branch);
    if (!url || seen.has(url) || BAD_MEDIA_RE.test(url)) return;
    if (c.w && c.h && (c.w / c.h > 4 || c.w / c.h < 0.25)) return;

    const isVideo =
      VIDEO_EXT_RE.test(url) ||
      c.ctx === "video" ||
      /user-attachments\/assets\/[0-9a-f-]{36}/i.test(url);
    const isGif = !isVideo && GIF_EXT_RE.test(url);
    const isRaster =
      !isVideo &&
      !isGif &&
      (RASTER_EXT_RE.test(url) ||
        (c.ctx === "img" && /githubusercontent\.com|user-attachments/i.test(url)));

    if (!isVideo && !isGif && !isRaster) return;
    if (isGif && c.w && c.w < 240) return;

    seen.add(url);
    const kind = classifyMediaKind(`${c.alt} ${url}`);
    let score = isVideo ? 110 : isGif ? (kind === "demo" ? 95 : 70) : 55;
    if (kind === "demo") score += 25;
    else if (kind === "shot") score += 15;
    else if (kind === "arch") score += 8;
    if (c.w && c.w >= 800) score += 10;
    score += Math.max(0, 10 - rank);

    const entry = {
      type: isVideo ? "video" : isGif ? "gif" : "img",
      url,
      kind,
      heavy: false,
    };
    if (c.w) entry.w = c.w;
    if (c.h) entry.h = c.h;
    scored.push({ entry, score, pos: c.pos });
  });

  scored.sort((a, b) => b.score - a.score || a.pos - b.pos);
  const top = scored.slice(0, 5).map((s) => s.entry);
  if (top.length === 0) {
    top.push({
      type: "img",
      url: `https://opengraph.githubassets.com/1/${fullName}`,
      kind: "og",
      w: 1280,
      h: 640,
      heavy: false,
    });
  }
  return top;
}

function cleanText(raw) {
  return String(raw || "")
    .replace(/```[\s\S]*?```|~~~[\s\S]*?~~~/g, " ")
    .replace(/<!--[\s\S]*?-->/g, " ")
    .replace(/!\[[^\]]*\]\([^)]*\)/g, " ")
    .replace(/\[([^\]]+)\]\([^)]*\)/g, "$1")
    .replace(/<[^>]+>/g, " ")
    .replace(/[\p{Extended_Pictographic}\uFE0F]/gu, "")
    .replace(/[*`~>#]/g, "")
    .replace(/\s+/g, " ")
    .trim();
}

function truncateClean(text, maxLen) {
  const s = cleanText(text);
  if (s.length <= maxLen) return s;
  const slice = s.slice(0, maxLen - 1);
  const sentEnd = Math.max(slice.lastIndexOf(". "), slice.lastIndexOf("。"), slice.lastIndexOf("! "));
  if (sentEnd >= Math.floor(maxLen * 0.5)) {
    return slice.slice(0, sentEnd + 1).trim();
  }
  const wordEnd = slice.lastIndexOf(" ");
  return (wordEnd >= Math.floor(maxLen * 0.5) ? slice.slice(0, wordEnd) : slice).trim() + "…";
}

function tokenOverlap(a, b) {
  const tokenize = (s) =>
    new Set(
      String(s || "")
        .toLowerCase()
        .split(/[^a-z0-9\u4e00-\u9fff]+/)
        .filter((w) => w.length >= 2),
    );
  const sa = tokenize(a);
  const sb = tokenize(b);
  if (!sa.size || !sb.size) return 0;
  let shared = 0;
  for (const w of sa) if (sb.has(w)) shared++;
  return shared / Math.min(sa.size, sb.size);
}

function extractParagraphs(md) {
  const noCode = String(md || "")
    .replace(/<!--[\s\S]*?-->/g, "\n\n")
    .replace(/```[\s\S]*?```|~~~[\s\S]*?~~~/g, "\n\n");
  const out = [];
  for (const block of noCode.split(/\n\s*\n/)) {
    const lines = block
      .split("\n")
      .map((l) => l.trim())
      .filter(Boolean);
    if (!lines.length) continue;
    if (lines.every((l) => l.startsWith("#") || l.startsWith("|") || l.startsWith("---"))) continue;
    if (lines[0].startsWith("#")) lines.shift();
    const cleaned = cleanText(lines.join(" "));
    if (cleaned.length < 30) continue;
    if (LICENSE_OR_CHROME_RE.test(cleaned)) continue;
    if ((cleaned.match(/https?:\/\//g) || []).length > 2) continue;
    if ((cleaned.match(/[|·•]/g) || []).length >= 4) continue;
    out.push(cleaned);
    if (out.length >= 5) break;
  }
  return out;
}

export function extractSafeInstallCmd(md) {
  const blocks = [...String(md || "").matchAll(/```[a-zA-Z0-9_-]*\n([\s\S]*?)```/g)].map(
    (m) => m[1],
  );
  let fallback = null;
  for (const block of blocks) {
    for (const rawLine of block.split("\n")) {
      const line = rawLine.trim().replace(/^\$\s*/, "");
      if (!line || line.startsWith("#") || line.length > 140) continue;
      if (UNSAFE_INSTALL_RE.test(line) || PLACEHOLDER_RE.test(line)) continue;
      if (!SAFE_PKG_CMD_RE.test(line)) continue;
      if (/\b(install|add|clone|run|get|create|init|up|pull)\b/i.test(line)) {
        return line;
      }
      if (!fallback) fallback = line;
    }
  }
  return fallback;
}

export function parseReadme(markdown, meta) {
  const fullName = meta?.full_name || "unknown/repo";
  const branch = meta?.default_branch || "main";
  const desc = cleanText(meta?.description || "");
  const paragraphs = extractParagraphs(markdown);

  const hookSource = desc || paragraphs[0] || fullName;
  const hook_en = truncateClean(hookSource, 80);

  const distinctSummary =
    paragraphs.find((p) => tokenOverlap(p, hook_en) < 0.6) || paragraphs[0] || desc;
  const summary_en = truncateClean(distinctSummary, 220);

  return {
    hook_en,
    summary_en,
    install_cmd: extractSafeInstallCmd(markdown),
    media: extractMedia(markdown, fullName, branch),
  };
}

export async function flagHeavyMedia(mediaList, probeSize) {
  const list = Array.isArray(mediaList) ? mediaList : [];
  const results = [];
  for (const entry of list) {
    const copy = { ...entry, heavy: Boolean(entry.heavy) };
    if (copy.type === "gif" && typeof probeSize === "function") {
      try {
        const bytes = await probeSize(copy.url);
        if (Number.isFinite(bytes) && bytes > 0) {
          copy.bytes = Math.round(bytes);
          copy.heavy = copy.bytes > HEAVY_GIF_BYTES;
        }
      } catch {
        // Probe failure keeps default non-heavy state
      }
    }
    results.push(copy);
  }
  return results;
}
