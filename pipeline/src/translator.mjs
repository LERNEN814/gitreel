import crypto from "node:crypto";
import { parseReadme } from "./readme-parser.mjs";

const ZH_CHAR_RE = /[\u4e00-\u9fff]/;

export function contentHashOf(item) {
  const payload = `${item.hook_en || ""}\n${item.summary_en || ""}`;
  return crypto.createHash("sha256").update(payload).digest("hex").slice(0, 16);
}

export function createOpenAiLlmTranslator({ baseUrl, apiKey, model, fetchImpl = fetch } = {}) {
  if (!apiKey) return null;
  const endpoint = `${String(baseUrl || "https://api.openai.com/v1").replace(/\/+$/, "")}/chat/completions`;
  const targetModel = model || "gpt-4o-mini";

  return async function translateBatch(batch) {
    const promptItems = batch.map((it) => ({
      id: it.id,
      name: it.full_name,
      hook_en: it.hook_en,
      summary_en: it.summary_en,
    }));

    const res = await fetchImpl(endpoint, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Authorization: `Bearer ${apiKey}`,
      },
      body: JSON.stringify({
        model: targetModel,
        temperature: 0.2,
        response_format: { type: "json_object" },
        messages: [
          {
            role: "system",
            content:
              "Translate GitHub project hooks and summaries into crisp, natural developer Chinese. " +
              "Return JSON {\"items\":[{\"id\":number,\"hook_zh\":string<=40 chars,\"summary_zh\":string<=110 chars}]}. " +
              "Keep technical terms (CLI, Rust, LLM, Compose, Docker) in English.",
          },
          { role: "user", content: JSON.stringify(promptItems) },
        ],
      }),
      signal: AbortSignal.timeout(30_000),
    });

    if (!res.ok) throw new Error(`LLM HTTP ${res.status}`);
    const data = await res.json();
    const text = data?.choices?.[0]?.message?.content;
    if (!text) return [];
    const parsed = JSON.parse(text);
    return Array.isArray(parsed.items) ? parsed.items : [];
  };
}

export async function translateIncrementally(
  items,
  cacheMap = {},
  { fetchZhReadme = null, llmClient = null, batchSize = 20 } = {},
) {
  const updatedCache = { ...cacheMap };
  const output = items.map((it) => ({ ...it }));
  const llmQueue = [];

  const zhCandidates = [];
  for (const item of output) {
    const key = String(item.id);
    const hash = contentHashOf(item);

    // Already Chinese in English fields (e.g., Chinese-first repo)
    if (ZH_CHAR_RE.test(item.hook_en || "") && ZH_CHAR_RE.test(item.summary_en || "")) {
      item.hook_zh = item.hook_en;
      item.summary_zh = item.summary_en;
      continue;
    }

    // Check incremental hash cache first
    const cached = updatedCache[key];
    if (cached && cached.hash === hash && cached.hook_zh) {
      item.hook_zh = cached.hook_zh;
      if (cached.summary_zh) item.summary_zh = cached.summary_zh;
      continue;
    }

    zhCandidates.push({ item, key, hash });
  }

  // Priority 1: Native Chinese README (bounded parallel pool)
  if (typeof fetchZhReadme === "function" && zhCandidates.length > 0) {
    let cursor = 0;
    const workers = Array.from({ length: Math.min(16, zhCandidates.length) }, async () => {
      while (cursor < zhCandidates.length) {
        const entry = zhCandidates[cursor++];
        try {
          const zhMd = await fetchZhReadme(entry.item);
          if (zhMd && ZH_CHAR_RE.test(zhMd)) {
            const parsed = parseReadme(zhMd, {
              full_name: entry.item.full_name,
              default_branch: entry.item.default_branch,
              description: "",
            });
            if (ZH_CHAR_RE.test(parsed.hook_en)) {
              entry.item.hook_zh = parsed.hook_en.slice(0, 80);
              entry.item.summary_zh = (parsed.summary_en || parsed.hook_en).slice(0, 220);
              updatedCache[entry.key] = {
                hash: entry.hash,
                hook_zh: entry.item.hook_zh,
                summary_zh: entry.item.summary_zh,
              };
              entry.resolved = true;
            }
          }
        } catch {
          // Fall through to LLM / EN
        }
      }
    });
    await Promise.all(workers);
  }

  for (const entry of zhCandidates) {
    if (!entry.resolved && typeof llmClient === "function") {
      llmQueue.push(entry);
    }
  }

  // Priority 2: Batch OpenAI-compatible LLM translation
  if (typeof llmClient === "function" && llmQueue.length > 0) {
    for (let i = 0; i < llmQueue.length; i += batchSize) {
      const slice = llmQueue.slice(i, i + batchSize);
      try {
        const translated = await llmClient(slice.map((entry) => entry.item));
        const byId = new Map((translated || []).map((t) => [Number(t.id), t]));
        for (const entry of slice) {
          const hit = byId.get(Number(entry.item.id));
          if (hit?.hook_zh) {
            entry.item.hook_zh = String(hit.hook_zh).trim().slice(0, 80);
            if (hit.summary_zh) {
              entry.item.summary_zh = String(hit.summary_zh).trim().slice(0, 220);
            }
            updatedCache[entry.key] = {
              hash: entry.hash,
              hook_zh: entry.item.hook_zh,
              summary_zh: entry.item.summary_zh || "",
            };
          }
        }
      } catch {
        // Priority 3: Degrade silently to English without blocking shard build
      }
    }
  }

  return { items: output, updatedCache };
}
