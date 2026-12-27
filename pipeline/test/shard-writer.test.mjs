import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import crypto from "node:crypto";
import { translateIncrementally, contentHashOf } from "../src/translator.mjs";
import { writeShards } from "../src/shard-writer.mjs";

test("incremental translator prefers native zh README, then hash cache, then LLM, then EN fallback", async () => {
  const llmCalls = [];
  const items = [
    {
      id: 1,
      full_name: "a/native-zh",
      default_branch: "main",
      hook_en: "Fast proxy",
      summary_en: "A fast local proxy for developers.",
    },
    {
      id: 2,
      full_name: "b/cached",
      default_branch: "main",
      hook_en: "SQL viewer",
      summary_en: "Inspect SQLite databases interactively.",
    },
    {
      id: 3,
      full_name: "c/needs-llm",
      default_branch: "main",
      hook_en: "Terminal chart library",
      summary_en: "Render crisp charts directly in terminal output.",
    },
  ];
  const cachedHash = contentHashOf(items[1]);
  const cacheMap = {
    "2": { hash: cachedHash, hook_zh: "交互式 SQLite 查看器", summary_zh: "在终端里快速查看 SQLite 数据库。" },
  };

  const { items: out, updatedCache } = await translateIncrementally(items, cacheMap, {
    fetchZhReadme: async (it) =>
      it.id === 1
        ? "# 极速代理\n\n一款专为开发者打造的超轻量本地反向代理工具，支持热重载和零配置 HTTPS。"
        : null,
    llmClient: async (batch) => {
      llmCalls.push(batch.map((x) => x.id));
      return batch.map((x) => ({
        id: x.id,
        hook_zh: "终端图表绘制库",
        summary_zh: "直接在终端渲染清晰的折线图与柱状图。",
      }));
    },
  });

  assert.equal(out[0].hook_zh.includes("代理"), true);
  assert.equal(out[1].hook_zh, "交互式 SQLite 查看器");
  assert.equal(out[2].hook_zh, "终端图表绘制库");
  assert.deepEqual(llmCalls, [[3]]);
  assert.equal(updatedCache["3"].hook_zh, "终端图表绘制库");

  // Missing llmClient degrades cleanly without throwing
  const degraded = await translateIncrementally([items[2]], {}, {
    fetchZhReadme: async () => null,
    llmClient: null,
  });
  assert.equal(degraded.items[0].hook_zh, undefined);
  assert.equal(degraded.items[0].hook_en, "Terminal chart library");
});

test("writeShards emits valid schema v1 manifest, compacted @ URLs, sha256, and compact seed", async () => {
  const tmpDir = await fs.mkdtemp(path.join(os.tmpdir(), "gitreel-shards-"));
  const outDir = path.join(tmpDir, "out");
  const seedDir = path.join(tmpDir, "seed");
  try {
    const items = Array.from({ length: 30 }, (_, i) => ({
      id: 100 + i,
      full_name: `dev${i}/repo${i}`,
      owner: `dev${i}`,
      name: `repo${i}`,
      avatar_url: `https://avatars.githubusercontent.com/u/${100 + i}`,
      stars: i < 12 ? 300 + i * 20 : i < 24 ? 3000 + i * 100 : 20000 + i * 500,
      forks: 20 + i,
      language: i % 2 === 0 ? "Kotlin" : "Rust",
      license: "MIT",
      topics: ["android", "compose"],
      created_at: "2026-12-10T00:00:00Z",
      pushed_at: "2026-12-26T00:00:00Z",
      tier: i < 12 ? "gem" : i < 24 ? "rising" : "classic",
      quality_score: 75.5,
      velocity_score: 18.2,
      hook_en: `Fast developer tool ${i}`,
      hook_zh: `极速开发者工具 ${i}`,
      summary_en: `Helps developers automate workflow ${i} cleanly.`,
      summary_zh: `帮助开发者自动化工作流 ${i}。`,
      install_cmd: `cargo install repo${i}`,
      media: [
        {
          type: "gif",
          url: `https://raw.githubusercontent.com/dev${i}/repo${i}/main/docs/demo.gif`,
          kind: "demo",
          heavy: false,
        },
      ],
      accent_rgb: [169, 123, 255],
      default_branch: "main",
      channels: i % 2 === 0 ? ["recommend", "gems", "mobile", "kotlin"] : ["recommend", "tools", "rust"],
    }));

    const { manifest } = await writeShards(items, outDir, {
      revision: 2026122714,
      generatedAt: "2026-12-27T14:00:00Z",
      seedOutDir: seedDir,
      seedCount: 25,
    });

    assert.equal(manifest.schema_version, 1);
    assert.equal(manifest.revision, 2026122714);
    assert.ok(manifest.shards.recommend);

    const recRaw = await fs.readFile(path.join(outDir, manifest.shards.recommend.path), "utf8");
    const digest = crypto.createHash("sha256").update(recRaw).digest("hex");
    assert.equal(digest, manifest.shards.recommend.sha256);

    const recJson = JSON.parse(recRaw);
    assert.equal(recJson.schema_version, 1);
    assert.equal(recJson.items[0].media[0].url, "@docs/demo.gif");

    const seedManifest = JSON.parse(await fs.readFile(path.join(seedDir, "manifest.json"), "utf8"));
    const seedRaw = await fs.readFile(path.join(seedDir, seedManifest.shards.recommend.path), "utf8");
    assert.ok(Buffer.byteLength(seedRaw, "utf8") < 300_000);
    assert.equal(JSON.parse(seedRaw).items.length, 25);
  } finally {
    await fs.rm(tmpDir, { recursive: true, force: true });
  }
});
