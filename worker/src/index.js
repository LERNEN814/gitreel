const MAX_MEDIA_BYTES = 12 * 1024 * 1024;
const MAX_REDIRECT_HOPS = 3;

const ALLOWED_MEDIA_HOSTS = new Set([
  "avatars.githubusercontent.com",
  "raw.githubusercontent.com",
  "user-attachments.githubusercontent.com",
  "private-user-images.githubusercontent.com",
  "opengraph.githubassets.com",
  "camo.githubusercontent.com",
]);

const ALLOWED_SHARD_HOSTS = new Set([
  "raw.githubusercontent.com",
  "fastly.jsdelivr.net",
  "cdn.jsdelivr.net",
]);

const OAUTH_ROUTE_MAP = new Map([
  ["/oauth/device/code", "https://github.com/login/device/code"],
  ["/oauth/access_token", "https://github.com/login/oauth/access_token"],
]);

function json(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8" },
  });
}

function isMediaUrlAllowed(url) {
  if (url.protocol !== "https:" || url.username || url.password) return false;
  if (url.port && url.port !== "443") return false;
  const host = url.hostname.toLowerCase();
  if (ALLOWED_MEDIA_HOSTS.has(host)) return true;
  if (host === "github.com" && /^\/[A-Za-z0-9-]{1,39}\.png$/.test(url.pathname)) return true;
  return false;
}

function isShardUrlAllowed(url, env) {
  if (url.protocol !== "https:" || url.username || url.password) return false;
  if (url.port && url.port !== "443") return false;
  const host = url.hostname.toLowerCase();
  if (ALLOWED_SHARD_HOSTS.has(host) || host.endsWith(".github.io")) return true;
  if (env?.ALLOWED_SHARD_ORIGIN) {
    try {
      const configured = new URL(env.ALLOWED_SHARD_ORIGIN);
      return configured.origin === url.origin;
    } catch {
      return false;
    }
  }
  return false;
}

async function fetchAllowlistedWithRedirects(startUrl, isAllowed, fetchImpl, headers, signal) {
  let current = startUrl;
  let hops = 0;
  for (;;) {
    const res = await fetchImpl(current.href, {
      method: "GET",
      headers,
      redirect: "manual",
      signal,
    });
    if (res.status < 300 || res.status >= 400) return { res, finalUrl: current };
    const loc = res.headers.get("location");
    if (!loc || ++hops > MAX_REDIRECT_HOPS) return { error: json({ error: "bad_redirect" }, 502) };
    try {
      current = new URL(loc, current);
    } catch {
      return { error: json({ error: "bad_redirect" }, 502) };
    }
    if (!isAllowed(current)) return { error: json({ error: "redirect_not_allowed" }, 502) };
  }
}

async function proxyMedia(reqUrl, fetchImpl) {
  const raw = reqUrl.searchParams.get("u") || "";
  if (!raw || raw.length > 2048) return json({ error: "bad_url" }, 400);
  let target;
  try {
    target = new URL(raw);
  } catch {
    return json({ error: "bad_url" }, 400);
  }
  if (!isMediaUrlAllowed(target)) return json({ error: "host_not_allowed" }, 403);

  const ctl = new AbortController();
  const timer = setTimeout(() => ctl.abort(), 12_000);
  if (typeof timer?.unref === "function") timer.unref();
  let outcome;
  try {
    outcome = await fetchAllowlistedWithRedirects(
      target,
      isMediaUrlAllowed,
      fetchImpl,
      { "User-Agent": "gitreel-worker/1.0", Accept: "image/*,video/*,text/plain,*/*;q=0.5" },
      ctl.signal,
    );
  } catch {
    clearTimeout(timer);
    return json({ error: "upstream_unreachable" }, 502);
  }
  if (outcome.error) {
    clearTimeout(timer);
    return outcome.error;
  }

  const { res, finalUrl } = outcome;
  if (!res.ok || !res.body) {
    clearTimeout(timer);
    return json({ error: "upstream_error" }, res.status === 404 ? 404 : 502);
  }
  const ctype = (res.headers.get("content-type") || "").toLowerCase();
  const isRawText =
    finalUrl.hostname.toLowerCase() === "raw.githubusercontent.com" &&
    (ctype.startsWith("text/") || ctype.includes("octet-stream"));
  if (!ctype.startsWith("image/") && !ctype.startsWith("video/") && !isRawText) {
    clearTimeout(timer);
    return json({ error: "bad_content_type" }, 502);
  }
  const declaredLen = Number(res.headers.get("content-length") || 0);
  if (declaredLen > MAX_MEDIA_BYTES) {
    clearTimeout(timer);
    return json({ error: "too_large" }, 502);
  }

  let seen = 0;
  const capped = res.body.pipeThrough(
    new TransformStream({
      transform(chunk, controller) {
        seen += chunk.byteLength;
        if (seen > MAX_MEDIA_BYTES) {
          clearTimeout(timer);
          ctl.abort();
          controller.error(new Error("byte_cap_exceeded"));
          return;
        }
        controller.enqueue(chunk);
      },
      flush() {
        clearTimeout(timer);
      },
    }),
  );

  const isPrivate = finalUrl.hostname.toLowerCase().includes("private-user-images");
  return new Response(capped, {
    status: 200,
    headers: {
      "Content-Type": isRawText ? "text/plain; charset=utf-8" : ctype,
      "Cache-Control": isPrivate ? "private, no-store" : "public, max-age=86400, immutable",
      "X-Content-Type-Options": "nosniff",
      "Content-Security-Policy": "default-src 'none'; sandbox",
    },
  });
}

async function proxyShards(reqUrl, env, fetchImpl) {
  const rawOrigin = env?.ALLOWED_SHARD_ORIGIN;
  const rel = reqUrl.pathname.replace(/^\/shards\/?/, "");
  if (!rawOrigin || !rel || rel.includes("..") || rel.includes("\\")) {
    return json({ error: "shard_not_configured" }, 404);
  }
  let target;
  try {
    target = new URL(rel, rawOrigin.endsWith("/") ? rawOrigin : `${rawOrigin}/`);
  } catch {
    return json({ error: "bad_shard_url" }, 400);
  }
  if (!isShardUrlAllowed(target, env)) return json({ error: "host_not_allowed" }, 403);
  const res = await fetchImpl(target.href, {
    method: "GET",
    headers: { "User-Agent": "gitreel-worker/1.0", Accept: "application/json" },
    redirect: "manual",
  });
  return new Response(res.body, {
    status: res.status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "public, max-age=120, stale-while-revalidate=300",
    },
  });
}

async function proxyGithubApi(request, reqUrl, fetchImpl) {
  const subPath = reqUrl.pathname.slice("/gh".length);
  if (!subPath.startsWith("/") || subPath.includes("..") || subPath.includes("\\")) {
    return json({ error: "bad_path" }, 400);
  }
  const target = new URL(`https://api.github.com${subPath}${reqUrl.search}`);
  const forwardHeaders = new Headers({
    Accept: request.headers.get("accept") || "application/vnd.github+json",
    "User-Agent": "gitreel-worker/1.0",
  });
  const auth = request.headers.get("authorization");
  if (auth) forwardHeaders.set("Authorization", auth);
  const ctype = request.headers.get("content-type");
  if (ctype) forwardHeaders.set("Content-Type", ctype);

  const res = await fetchImpl(target.href, {
    method: request.method,
    headers: forwardHeaders,
    body: request.method === "GET" || request.method === "HEAD" ? undefined : request.body,
  });
  const outHeaders = new Headers({
    "Content-Type": res.headers.get("content-type") || "application/json; charset=utf-8",
  });
  for (const h of ["x-ratelimit-remaining", "x-ratelimit-limit", "x-ratelimit-reset", "retry-after", "etag"]) {
    const v = res.headers.get(h);
    if (v) outHeaders.set(h, v);
  }
  return new Response(res.body, { status: res.status, headers: outHeaders });
}

async function proxyOAuth(request, reqUrl, fetchImpl) {
  const target = OAUTH_ROUTE_MAP.get(reqUrl.pathname);
  if (!target) return json({ error: "not_found" }, 404);
  if (request.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const res = await fetchImpl(target, {
    method: "POST",
    headers: {
      Accept: "application/json",
      "Content-Type": request.headers.get("content-type") || "application/x-www-form-urlencoded",
      "User-Agent": "gitreel-worker/1.0",
    },
    body: request.body,
  });
  return new Response(res.body, {
    status: res.status,
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}

export async function handleRequest(request, env = {}, fetchImpl = fetch) {
  const reqUrl = new URL(request.url);
  if (reqUrl.pathname === "/health") return json({ ok: true });
  if (reqUrl.pathname === "/media" && request.method === "GET") return proxyMedia(reqUrl, fetchImpl);
  if (reqUrl.pathname.startsWith("/shards/") && request.method === "GET") return proxyShards(reqUrl, env, fetchImpl);
  if (reqUrl.pathname.startsWith("/gh/")) return proxyGithubApi(request, reqUrl, fetchImpl);
  if (reqUrl.pathname.startsWith("/oauth/")) return proxyOAuth(request, reqUrl, fetchImpl);
  return json({ error: "not_found" }, 404);
}

export default {
  fetch: (request, env) => handleRequest(request, env, fetch),
};
