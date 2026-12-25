const KEY_PATTERN = /^adb-bridge\/[A-Za-z0-9._-]+$/;

function isMutableFile(filename) {
  return filename.endsWith(".json") || filename === "SHA256SUMS";
}

function contentTypeFor(filename) {
  if (filename.endsWith(".json")) return "application/json; charset=utf-8";
  if (filename === "SHA256SUMS" || filename.endsWith(".txt")) {
    return "text/plain; charset=utf-8";
  }
  if (filename.endsWith(".apk")) return "application/vnd.android.package-archive";
  return "application/octet-stream";
}

function cacheControlFor(filename) {
  if (isMutableFile(filename)) {
    return "no-cache, max-age=0";
  }
  return "public, max-age=31536000, immutable";
}

function jsonResponse(data, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
      ...extraHeaders,
    },
  });
}

async function authorizeUpload(request, env) {
  const expected = env.UPLOAD_TOKEN;
  if (!expected || typeof expected !== "string") {
    return false;
  }
  const auth = request.headers.get("Authorization") || "";
  const prefix = "Bearer ";
  if (!auth.startsWith(prefix)) {
    return false;
  }
  const provided = auth.slice(prefix.length).trim();
  if (!provided) {
    return false;
  }
  const enc = new TextEncoder();
  const [a, b] = await Promise.all([
    crypto.subtle.digest("SHA-256", enc.encode(provided)),
    crypto.subtle.digest("SHA-256", enc.encode(expected)),
  ]);
  const ua = new Uint8Array(a);
  const ub = new Uint8Array(b);
  let diff = 0;
  for (let i = 0; i < ua.length; i++) {
    diff |= ua[i] ^ ub[i];
  }
  return diff === 0;
}

function resolveRange(range, totalSize) {
  if (!range || totalSize <= 0) return null;
  let offset = 0;
  let length = totalSize;
  if (typeof range.suffix === "number") {
    const suffix = Math.min(range.suffix, totalSize);
    offset = totalSize - suffix;
    length = suffix;
  } else {
    offset = typeof range.offset === "number" ? range.offset : 0;
    length = typeof range.length === "number" ? range.length : totalSize - offset;
  }
  if (offset < 0 || length <= 0 || offset >= totalSize) return null;
  if (offset + length > totalSize) {
    length = totalSize - offset;
  }
  return { offset, length, end: offset + length - 1 };
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const key = url.pathname.replace(/^\/+/, "");

    if ((request.method === "GET" || request.method === "HEAD") && (key === "" || key === "healthz")) {
      return jsonResponse({ ok: true, service: "adb-bridge-updates" });
    }

    if (!KEY_PATTERN.test(key) || key.includes("..")) {
      return jsonResponse({ ok: false, error: "invalid_key" }, 400);
    }

    const filename = key.slice(key.lastIndexOf("/") + 1);

    if (request.method === "PUT") {
      if (!(await authorizeUpload(request, env))) {
        console.log(JSON.stringify({ event: "upload_unauthorized", key }));
        return jsonResponse({ ok: false, error: "unauthorized" }, 401, {
          "WWW-Authenticate": 'Bearer realm="adb-bridge-updates"',
        });
      }
      if (!request.body) {
        return jsonResponse({ ok: false, error: "empty_body" }, 400);
      }
      const contentType = contentTypeFor(filename);
      const cacheControl = cacheControlFor(filename);
      const obj = await env.RELEASES.put(key, request.body, {
        httpMetadata: { contentType, cacheControl },
      });
      console.log(
        JSON.stringify({
          event: "upload",
          key,
          size: obj.size,
          etag: obj.httpEtag,
          cacheControl,
        })
      );
      return jsonResponse({
        ok: true,
        key,
        size: obj.size,
        etag: obj.httpEtag,
        cacheControl,
      });
    }

    if (request.method === "DELETE") {
      if (!(await authorizeUpload(request, env))) {
        return jsonResponse({ ok: false, error: "unauthorized" }, 401, {
          "WWW-Authenticate": 'Bearer realm="adb-bridge-updates"',
        });
      }
      await env.RELEASES.delete(key);
      console.log(JSON.stringify({ event: "delete", key }));
      return jsonResponse({ ok: true, deleted: key });
    }

    if (request.method === "HEAD") {
      const obj = await env.RELEASES.head(key);
      if (!obj) {
        return jsonResponse({ ok: false, error: "not_found" }, 404);
      }
      const headers = new Headers();
      obj.writeHttpMetadata(headers);
      if (!headers.has("Content-Type")) {
        headers.set("Content-Type", contentTypeFor(filename));
      }
      headers.set("Cache-Control", cacheControlFor(filename));
      headers.set("ETag", obj.httpEtag);
      headers.set("Accept-Ranges", "bytes");
      headers.set("Content-Length", String(obj.size));
      headers.set("X-Content-Type-Options", "nosniff");
      return new Response(null, { status: 200, headers });
    }

    if (request.method === "GET") {
      const hasRange = request.headers.has("range");
      const obj = await env.RELEASES.get(key, {
        range: hasRange ? request.headers : undefined,
        onlyIf: request.headers,
      });
      if (!obj) {
        return jsonResponse({ ok: false, error: "not_found" }, 404);
      }
      const headers = new Headers();
      obj.writeHttpMetadata(headers);
      if (!headers.has("Content-Type")) {
        headers.set("Content-Type", contentTypeFor(filename));
      }
      headers.set("Cache-Control", cacheControlFor(filename));
      headers.set("ETag", obj.httpEtag);
      headers.set("Accept-Ranges", "bytes");
      headers.set("X-Content-Type-Options", "nosniff");

      if (!("body" in obj) || obj.body === undefined) {
        return new Response(null, { status: 304, headers });
      }

      if (hasRange && obj.range) {
        const r = resolveRange(obj.range, obj.size);
        if (r) {
          headers.set("Content-Range", `bytes ${r.offset}-${r.end}/${obj.size}`);
          headers.set("Content-Length", String(r.length));
          return new Response(obj.body, { status: 206, headers });
        }
      }

      headers.set("Content-Length", String(obj.size));
      return new Response(obj.body, { status: 200, headers });
    }

    return jsonResponse({ ok: false, error: "method_not_allowed" }, 405, {
      Allow: "GET, HEAD, PUT, DELETE",
    });
  },
};
