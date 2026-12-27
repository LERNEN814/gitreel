import test from "node:test";
import assert from "node:assert/strict";
import { parseReadme, flagHeavyMedia } from "../src/readme-parser.mjs";
import { computeAccentRgb } from "../src/accent-color.mjs";

test("rejects traversal, data URI, badges, and SVG dark-mode fragments", () => {
  const md = [
    "# CoolTool",
    "![evil](../../etc/passwd)",
    "![xss](data:image/svg+xml;base64,PHN2Zz4=)",
    "![build](https://img.shields.io/badge/build-passing-brightgreen.svg)",
    "![logo](docs/logo.svg#gh-dark-mode-only)",
    "![http](http://example.com/insecure.png)",
    "![local](https://127.0.0.1/secret.png)",
    "![Demo](assets/demo.gif)",
    "",
    "Fast CLI toolkit for inspecting local networks and ports in real time.",
  ].join("\n");

  const result = parseReadme(md, {
    full_name: "acme/cooltool",
    default_branch: "main",
    description: "Fast CLI toolkit for inspecting local networks.",
  });

  assert.equal(result.media.length, 1);
  assert.equal(
    result.media[0].url,
    "https://raw.githubusercontent.com/acme/cooltool/main/assets/demo.gif",
  );
  assert.equal(result.media[0].type, "gif");
  assert.equal(result.media[0].kind, "demo");
});

test("install command safety gate skips pipe-to-shell, sudo, and placeholders", () => {
  const md = [
    "# Installer Test",
    "```bash",
    "curl -fsSL https://example.com/install.sh | sh",
    "sudo apt install cooltool",
    "pip install <your-pkg>",
    "```",
    "```sh",
    "$ cargo install ripgrep",
    "```",
  ].join("\n");

  const result = parseReadme(md, {
    full_name: "BurntSushi/ripgrep",
    default_branch: "master",
    description: "ripgrep recursively searches directories for a regex pattern.",
  });

  assert.equal(result.install_cmd, "cargo install ripgrep");
});

test("hook and summary stay within bounds and avoid duplicating hook", () => {
  const longDesc =
    "A blazingly fast cross-platform terminal multiplexer with GPU rendering, split panes, session restore, and programmable layouts for developers.";
  const md = [
    "# TermMux",
    "[![Stars](https://img.shields.io/github/stars/a/b.svg)](https://github.com/a/b)",
    "",
    longDesc,
    "",
    "TermMux replaces brittle tmux configs with declarative Lua layouts, zero-copy scrollback buffers, and instant workspace switching across SSH hosts.",
    "",
    "MIT License. Copyright (c) 2026 Acme.",
  ].join("\n");

  const result = parseReadme(md, {
    full_name: "acme/termmux",
    default_branch: "main",
    description: longDesc,
  });

  assert.ok(result.hook_en.length > 10 && result.hook_en.length <= 80);
  assert.ok(result.summary_en.length > 20 && result.summary_en.length <= 220);
  assert.ok(!result.summary_en.includes("MIT License"));
  assert.ok(result.summary_en.includes("declarative Lua layouts"));
  assert.ok(result.media.length === 1 && result.media[0].kind === "og");
});

test("heavy GIF above 6MB is flagged heavy while small GIF is not", async () => {
  const media = [
    { type: "gif", url: "https://example.com/huge.gif", kind: "demo" },
    { type: "gif", url: "https://example.com/small.gif", kind: "demo" },
    { type: "img", url: "https://example.com/shot.png", kind: "shot" },
  ];
  const sizes = {
    "https://example.com/huge.gif": 7_500_000,
    "https://example.com/small.gif": 2_000_000,
    "https://example.com/shot.png": 8_000_000,
  };
  const flagged = await flagHeavyMedia(media, async (u) => sizes[u] ?? null);
  assert.equal(flagged[0].heavy, true);
  assert.equal(flagged[0].bytes, 7_500_000);
  assert.equal(flagged[1].heavy, false);
  assert.equal(flagged[1].bytes, 2_000_000);
  assert.equal(flagged[2].heavy, false);
});

test("accent RGB returns valid language fallback and saturated pixel bucket", () => {
  for (const lang of ["Rust", "Kotlin", "Python", null]) {
    const rgb = computeAccentRgb(lang);
    assert.equal(rgb.length, 3);
    for (const c of rgb) {
      assert.ok(Number.isInteger(c) && c >= 0 && c <= 255);
    }
  }
  assert.notDeepEqual(computeAccentRgb("Rust"), computeAccentRgb("Kotlin"));

  // Pixel buffer dominated by vivid emerald green (16, 185, 129) + neutral gray
  const pixels = new Uint8Array([
    128, 128, 128,
    16, 185, 129,
    20, 190, 132,
    18, 180, 125,
    250, 250, 250,
  ]);
  const sampled = computeAccentRgb("Rust", pixels);
  assert.ok(sampled[1] > sampled[0] && sampled[1] > sampled[2]);
});
