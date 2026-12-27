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
