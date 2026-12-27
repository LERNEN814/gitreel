import test from "node:test";
import assert from "node:assert/strict";
import { handleRequest } from "../src/index.js";

test("blocks SSRF private IP, metadata, and disallowed hosts on /media", async () => {
  const blockedUrls = [
    "https://proxy.example/media?u=" + encodeURIComponent("http://127.0.0.1/admin"),
    "https://proxy.example/media?u=" + encodeURIComponent("https://169.254.169.254/latest/meta-data"),
    "https://proxy.example/media?u=" + encodeURIComponent("https://evil.com/x.png"),
    "https://proxy.example/media?u=" + encodeURIComponent("https://user:pass@raw.githubusercontent.com/a/b/main/x.png"),
  ];
  let fetchCount = 0;
  const fakeFetch = async () => {
    fetchCount++;
    return new Response("should not run");
  };
  for (const url of blockedUrls) {
    const res = await handleRequest(new Request(url), {}, fakeFetch);
    assert.equal(res.status, 403, `Expected 403 for ${url}, got ${res.status}`);
  }
  assert.equal(fetchCount, 0);
});

test("blocks 302 redirect escape from allowlisted host to disallowed host", async () => {
  const calledHosts = [];
  const fakeFetch = async (url) => {
    calledHosts.push(new URL(url).hostname);
    return new Response(null, {
      status: 302,
      headers: { Location: "https://evil.com/steal.png" },
    });
  };
  const req = new Request(
    "https://proxy.example/media?u=" +
      encodeURIComponent("https://raw.githubusercontent.com/a/b/main/demo.png"),
  );
  const res = await handleRequest(req, {}, fakeFetch);
  assert.equal(res.status, 502);
  assert.deepEqual(calledHosts, ["raw.githubusercontent.com"]);
});

test("strips Authorization on /media and /shards but forwards it on /gh API", async () => {
  const seenHeaders = {};
  const fakeFetch = async (url, init) => {
    const h = new Headers(init?.headers || {});
    seenHeaders[new URL(url).hostname] = h.get("authorization");
    if (new URL(url).hostname === "raw.githubusercontent.com") {
      return new Response(new Uint8Array([1, 2, 3]), {
        status: 200,
        headers: { "Content-Type": "image/png" },
      });
    }
    return new Response(JSON.stringify({ login: "octocat" }), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  };

  const mediaReq = new Request(
    "https://proxy.example/media?u=" +
      encodeURIComponent("https://raw.githubusercontent.com/a/b/main/demo.png"),
    { headers: { Authorization: "Bearer super-secret-token" } },
  );
  const mediaRes = await handleRequest(mediaReq, {}, fakeFetch);
  assert.equal(mediaRes.status, 200);
  assert.equal(seenHeaders["raw.githubusercontent.com"], null);

  const apiReq = new Request("https://proxy.example/gh/user/starred", {
    headers: { Authorization: "Bearer super-secret-token" },
  });
  const apiRes = await handleRequest(apiReq, {}, fakeFetch);
  assert.equal(apiRes.status, 200);
  assert.equal(seenHeaders["api.github.com"], "Bearer super-secret-token");
});

test("enforces 12MB streaming byte cap even when Content-Length is absent", async () => {
  const chunk = new Uint8Array(1024 * 1024); // 1 MB chunk
  const stream = new ReadableStream({
    start(controller) {
      for (let i = 0; i < 14; i++) controller.enqueue(chunk);
      controller.close();
    },
  });
  const fakeFetch = async () =>
    new Response(stream, {
      status: 200,
      headers: { "Content-Type": "image/gif" }, // no Content-Length
    });
  const req = new Request(
    "https://proxy.example/media?u=" +
      encodeURIComponent("https://raw.githubusercontent.com/a/b/main/huge.gif"),
  );
  const res = await handleRequest(req, {}, fakeFetch);
  assert.equal(res.status, 200);

  let total = 0;
  let aborted = false;
  const reader = res.body.getReader();
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
    }
  } catch {
    aborted = true;
  }
  assert.ok(total <= 12 * 1024 * 1024, `Read ${total} bytes, exceeded 12MB cap`);
  assert.ok(aborted || total === 12 * 1024 * 1024);
});

test("allows /health and exact /oauth device endpoints while blocking traversal", async () => {
  const fetched = [];
  const fakeFetch = async (url) => {
    fetched.push(url);
    return new Response(JSON.stringify({ user_code: "ABCD-1234" }), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  };

  const health = await handleRequest(new Request("https://proxy.example/health"), {}, fakeFetch);
  assert.equal(health.status, 200);

  const devCode = await handleRequest(
    new Request("https://proxy.example/oauth/device/code", { method: "POST", body: "client_id=x" }),
    {},
    fakeFetch,
  );
  assert.equal(devCode.status, 200);
  assert.equal(fetched[0], "https://github.com/login/device/code");

  const tokenReq = await handleRequest(
    new Request("https://proxy.example/oauth/access_token", { method: "POST", body: "client_id=x" }),
    {},
    fakeFetch,
  );
  assert.equal(tokenReq.status, 200);
  assert.equal(fetched[1], "https://github.com/login/oauth/access_token");

  const traversal = await handleRequest(
    new Request("https://proxy.example/oauth/device/../../evil", { method: "POST" }),
    {},
    fakeFetch,
  );
  assert.ok(traversal.status === 400 || traversal.status === 403 || traversal.status === 404);
});

test("blocks /shards path-prefix escape, strips Authorization on /shards, and does not cache errors", async () => {
  const seen = [];
  const env = { ALLOWED_SHARD_ORIGIN: "https://raw.githubusercontent.com/my-org/my-repo/data" };
  const fakeFetch = async (url, init) => {
    const h = new Headers(init?.headers || {});
    seen.push({ url, auth: h.get("authorization") });
    if (url.endsWith("/missing.json")) {
      return new Response(JSON.stringify({ error: "not found" }), { status: 404 });
    }
    return new Response(JSON.stringify({ schema_version: 1 }), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  };

  // Leading-slash escape: /shards//other-org/other-repo/main/x.json must NEVER escape my-org/my-repo/data
  const escaped = await handleRequest(
    new Request("https://proxy.example/shards//other-org/other-repo/main/x.json"),
    env,
    fakeFetch,
  );
  assert.ok(escaped.status === 400 || escaped.status === 403, `Expected 400/403, got ${escaped.status}`);
  assert.equal(seen.length, 0, "Escaped shard path must not trigger upstream fetch");

  // Encoded traversal %2e%2e (normalized by URL parser to 404) and %2f / %5c must be rejected
  const encodedEscape = await handleRequest(
    new Request("https://proxy.example/shards/%2e%2e/other/x.json"),
    env,
    fakeFetch,
  );
  assert.ok([400, 403, 404].includes(encodedEscape.status), `Unexpected status ${encodedEscape.status}`);
  const encodedSlash = await handleRequest(
    new Request("https://proxy.example/shards/foo%2f..%5cbar.json"),
    env,
    fakeFetch,
  );
  assert.equal(encodedSlash.status, 400);
  assert.equal(seen.length, 0);

  // Valid shard strips Authorization header
  const validShard = await handleRequest(
    new Request("https://proxy.example/shards/shards/recommend.json", {
      headers: { Authorization: "Bearer super-secret" },
    }),
    env,
    fakeFetch,
  );
  assert.equal(validShard.status, 200);
  assert.equal(seen[0].url, "https://raw.githubusercontent.com/my-org/my-repo/data/shards/recommend.json");
  assert.equal(seen[0].auth, null);
  assert.ok((validShard.headers.get("cache-control") || "").includes("max-age=120"));

  // 404 error must NOT be cached publicly
  const missingShard = await handleRequest(
    new Request("https://proxy.example/shards/shards/missing.json"),
    env,
    fakeFetch,
  );
  assert.equal(missingShard.status, 404);
  assert.equal(missingShard.headers.get("cache-control"), "no-store");
});

test("/gh handles 204 No Content safely and blocks upstream redirect escape", async () => {
  const calledHosts = [];
  const fakeFetch = async (url) => {
    calledHosts.push(new URL(url).hostname);
    if (url.includes("/user/starred/")) {
      // Simulate a runtime where res.body is non-null or status is 204
      return {
        status: 204,
        ok: true,
        body: new ReadableStream({ start(c) { c.close(); } }),
        headers: new Headers(),
      };
    }
    return new Response(null, {
      status: 302,
      headers: { Location: "https://evil.com/steal-token" },
    });
  };

  const starRes = await handleRequest(
    new Request("https://proxy.example/gh/user/starred/acme/demo", {
      method: "PUT",
      headers: { Authorization: "Bearer gho_secret" },
    }),
    {},
    fakeFetch,
  );
  assert.equal(starRes.status, 204);
  assert.equal(starRes.body, null);
  assert.equal(starRes.headers.get("content-type"), null);

  const redirectRes = await handleRequest(
    new Request("https://proxy.example/gh/repos/acme/demo", {
      headers: { Authorization: "Bearer gho_secret" },
    }),
    {},
    fakeFetch,
  );
  assert.equal(redirectRes.status, 502);
  assert.deepEqual(calledHosts, ["api.github.com", "api.github.com"]);
});
