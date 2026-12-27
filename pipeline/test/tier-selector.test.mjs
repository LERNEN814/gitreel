import test from "node:test";
import assert from "node:assert/strict";
import { isJunkRepo, classifyTier, selectTieredPool } from "../src/tier-selector.mjs";

const DAY = 86_400_000;
const NOW = Date.parse("2026-12-27T12:00:00Z");

function makeRepo(overrides = {}) {
  return {
    id: Math.floor(Math.random() * 1e9),
    full_name: "acme/tool",
    owner: "acme",
    name: "tool",
    description: "A fast developer utility for analyzing binaries.",
    fork: false,
    archived: false,
    disabled: false,
    private: false,
    stars: 400,
    forks: 40,
    language: "Rust",
    topics: ["cli", "devtools"],
    created_at: new Date(NOW - 20 * DAY).toISOString(),
    pushed_at: new Date(NOW - 2 * DAY).toISOString(),
    ...overrides,
  };
}

test("junk filter drops forks, archived, awesome lists, and empty descriptions", () => {
  assert.equal(isJunkRepo(makeRepo({ fork: true })), true);
  assert.equal(isJunkRepo(makeRepo({ archived: true })), true);
  assert.equal(isJunkRepo(makeRepo({ description: "   " })), true);
  assert.equal(isJunkRepo(makeRepo({ full_name: "user/awesome-rust", name: "awesome-rust" })), true);
  assert.equal(isJunkRepo(makeRepo({ full_name: "x/free-proxies", name: "free-proxies" })), true);
  assert.equal(
    isJunkRepo(makeRepo({ description: "A curated list of awesome Android libraries" })),
    true,
  );
  assert.equal(isJunkRepo(makeRepo()), false);
});

test("classifyTier enforces star velocity and recency boundaries", () => {
  assert.equal(
    classifyTier(makeRepo({ stars: 120, created_at: new Date(NOW - 15 * DAY).toISOString() }), NOW),
    "gem",
  );
  assert.equal(classifyTier(makeRepo({ stars: 40 }), NOW), null);
  assert.equal(
    classifyTier(
      makeRepo({
        stars: 5000,
        created_at: new Date(NOW - 400 * DAY).toISOString(),
        pushed_at: new Date(NOW - 5 * DAY).toISOString(),
      }),
      NOW,
    ),
    "rising",
  );
  assert.equal(
    classifyTier(
      makeRepo({
        stars: 50000,
        created_at: new Date(NOW - 1000 * DAY).toISOString(),
        pushed_at: new Date(NOW - 45 * DAY).toISOString(),
      }),
      NOW,
    ),
    null,
  );
  assert.equal(
    classifyTier(
      makeRepo({
        stars: 50000,
        created_at: new Date(NOW - 1000 * DAY).toISOString(),
        pushed_at: new Date(NOW - 3 * DAY).toISOString(),
      }),
      NOW,
    ),
    "classic",
  );
});

test("selectTieredPool enforces ~40% gem, ~40% rising, hard <=20% classic cap and unique ids", () => {
  const repos = [];
  for (let i = 0; i < 300; i++) {
    repos.push(
      makeRepo({
        id: 10000 + i,
        full_name: `classic${i}/mega-${i}`,
        owner: `classic${i}`,
        name: `mega-${i}`,
        stars: 15000 + i * 200,
        created_at: new Date(NOW - 800 * DAY).toISOString(),
        pushed_at: new Date(NOW - 2 * DAY).toISOString(),
      }),
    );
  }
  for (let i = 0; i < 100; i++) {
    repos.push(
      makeRepo({
        id: 20000 + i,
        full_name: `rising${i}/mid-${i}`,
        owner: `rising${i}`,
        name: `mid-${i}`,
        stars: 2500 + i * 50,
        created_at: new Date(NOW - 200 * DAY).toISOString(),
        pushed_at: new Date(NOW - 3 * DAY).toISOString(),
      }),
    );
  }
  for (let i = 0; i < 100; i++) {
    repos.push(
      makeRepo({
        id: 30000 + i,
        full_name: `gem${i}/fresh-${i}`,
        owner: `gem${i}`,
        name: `fresh-${i}`,
        stars: 100 + i * 10,
        created_at: new Date(NOW - 18 * DAY).toISOString(),
        pushed_at: new Date(NOW - 1 * DAY).toISOString(),
      }),
    );
  }
  // Duplicate id with renamed repo should deduplicate
  repos.push(
    makeRepo({
      id: 30000,
      full_name: "gem0/fresh-renamed",
      owner: "gem0",
      name: "fresh-renamed",
      stars: 200,
    }),
  );

  const selected = selectTieredPool(repos, { targetCount: 100, nowMs: NOW });
  assert.equal(selected.length, 100);
  const classicCount = selected.filter((r) => r.tier === "classic").length;
  const risingCount = selected.filter((r) => r.tier === "rising").length;
  const gemCount = selected.filter((r) => r.tier === "gem").length;
  assert.ok(classicCount <= 20, `classic ${classicCount} exceeded 20% cap`);
  assert.ok(gemCount >= 35, `gem ${gemCount} below 35%`);
  assert.ok(risingCount >= 35, `rising ${risingCount} below 35%`);
  assert.equal(new Set(selected.map((r) => r.id)).size, 100);
});
