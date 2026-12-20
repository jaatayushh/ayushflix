import { Readable } from "node:stream";

const HOP_BY_HOP_HEADERS = new Set([
  "connection",
  "keep-alive",
  "proxy-authenticate",
  "proxy-authorization",
  "te",
  "trailer",
  "transfer-encoding",
  "upgrade",
  "set-cookie",
  "content-encoding",
  "content-length"
]);

function isBlockedHostname(hostname = "") {
  const host = String(hostname || "")
    .trim()
    .toLowerCase()
    .replace(/^\[|\]$/g, "");
  if (!host) {
    return true;
  }
  if (host === "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
    return true;
  }
  if (host === "::1" || host === "0:0:0:0:0:0:0:1") {
    return true;
  }
  const ipv4 = host.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (ipv4) {
    const a = Number(ipv4[1]);
    const b = Number(ipv4[2]);
    if (a === 10 || a === 127 || a === 0) return true;
    if (a === 169 && b === 254) return true;
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 192 && b === 168) return true;
    if (a === 100 && b >= 64 && b <= 127) return true;
  }
  if (/^(fc|fd|fe80):/i.test(host)) {
    return true;
  }
  return false;
}

function setCorsHeaders(response) {
  response.setHeader("Access-Control-Allow-Origin", "*");
  response.setHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
  response.setHeader("Access-Control-Allow-Headers", "Range, Accept, Content-Type, Origin");
  response.setHeader(
    "Access-Control-Expose-Headers",
    "Content-Length, Content-Range, Content-Type, Accept-Ranges"
  );
  response.setHeader("Cache-Control", "no-store");
}

function toProxyUrl(targetUrl, proxyPath = "/api/proxy") {
  return `${proxyPath}?url=${encodeURIComponent(targetUrl)}`;
}

function isLikelyHlsManifest(urlString, contentType = "") {
  const ct = String(contentType || "").toLowerCase();
  if (ct.includes("mpegurl")) {
    return true;
  }
  let decoded = String(urlString || "");
  try {
    decoded = decodeURIComponent(decoded);
  } catch (_) {}
  return /\.m3u8(?:$|[?#&])|\/hls\//i.test(decoded);
}

export function rewriteHlsManifest(manifestText, baseUrl, proxyPath = "/api/proxy") {
  const lines = String(manifestText || "").split(/\r?\n/);
  const rewriteUri = (rawUri) => {
    const trimmed = String(rawUri || "").trim();
    if (!trimmed || trimmed.startsWith("data:") || trimmed.startsWith("blob:")) {
      return trimmed;
    }
    try {
      const resolved = new URL(trimmed, baseUrl).href;
      return toProxyUrl(resolved, proxyPath);
    } catch (_) {
      return trimmed;
    }
  };

  return lines
    .map((line) => {
      const trimmed = line.trim();
      if (!trimmed) {
        return line;
      }
      if (trimmed.startsWith("#")) {
        return line.replace(/URI="([^"]+)"/gi, (_, uri) => `URI="${rewriteUri(uri)}"`);
      }
      return rewriteUri(trimmed);
    })
    .join("\n");
}

export async function handleStreamProxyRequest(request, response, { proxyPath = "/api/proxy" } = {}) {
  setCorsHeaders(response);

  const method = String(request.method || "GET").toUpperCase();
  if (method === "OPTIONS") {
    response.writeHead(204);
    response.end();
    return;
  }
  if (method !== "GET" && method !== "HEAD") {
    response.writeHead(405, { "Content-Type": "application/json; charset=utf-8" });
    response.end(JSON.stringify({ error: "Method not allowed" }));
    return;
  }

  let parsedReqUrl;
  try {
    parsedReqUrl = new URL(request.url || "/", `http://${request.headers?.host || "localhost"}`);
  } catch (_) {
    response.writeHead(400, { "Content-Type": "application/json; charset=utf-8" });
    response.end(JSON.stringify({ error: "Invalid request URL" }));
    return;
  }

  const rawTarget = String(parsedReqUrl.searchParams.get("url") || "").trim();
  let targetUrl;
  try {
    targetUrl = new URL(rawTarget);
  } catch (_) {
    response.writeHead(400, { "Content-Type": "application/json; charset=utf-8" });
    response.end(JSON.stringify({ error: "Missing or invalid url query parameter" }));
    return;
  }

  if (!["http:", "https:"].includes(targetUrl.protocol) || isBlockedHostname(targetUrl.hostname)) {
    response.writeHead(403, { "Content-Type": "application/json; charset=utf-8" });
    response.end(JSON.stringify({ error: "Blocked target URL" }));
    return;
  }

  const upstreamHeaders = {};
  if (request.headers?.range) {
    upstreamHeaders.Range = String(request.headers.range);
  }
  if (request.headers?.accept) {
    upstreamHeaders.Accept = String(request.headers.accept);
  }
  if (request.headers?.["user-agent"]) {
    upstreamHeaders["User-Agent"] = String(request.headers["user-agent"]);
  }

  const controller = typeof AbortController === "function" ? new AbortController() : null;
  const timeout = controller ? setTimeout(() => controller.abort(), 25000) : null;
  const onClose = () => controller?.abort();
  request.on?.("close", onClose);

  try {
    const upstream = await fetch(targetUrl.href, {
      method,
      headers: upstreamHeaders,
      redirect: "follow",
      signal: controller?.signal
    });
    if (timeout) {
      clearTimeout(timeout);
    }

    const finalUrl = upstream.url || targetUrl.href;
    const contentType = String(upstream.headers.get("content-type") || "");
    const maybeHls = method === "GET" && upstream.ok && isLikelyHlsManifest(finalUrl, contentType);

    if (maybeHls) {
      const bodyText = await upstream.text();
      if (bodyText.trimStart().startsWith("#EXTM3U")) {
        const rewritten = rewriteHlsManifest(bodyText, finalUrl, proxyPath);
        response.writeHead(upstream.status, {
          "Content-Type": "application/vnd.apple.mpegurl; charset=utf-8"
        });
        response.end(rewritten);
        return;
      }
      response.writeHead(upstream.status, {
        "Content-Type": contentType || "application/octet-stream"
      });
      response.end(bodyText);
      return;
    }

    const outHeaders = {};
    upstream.headers.forEach((value, key) => {
      const lower = String(key || "").toLowerCase();
      if (HOP_BY_HOP_HEADERS.has(lower) || lower.startsWith("access-control-")) {
        return;
      }
      outHeaders[key] = value;
    });
    const contentLength = upstream.headers.get("content-length");
    if (contentLength) {
      outHeaders["Content-Length"] = contentLength;
    }
    response.writeHead(upstream.status, outHeaders);

    if (method === "HEAD" || !upstream.body) {
      response.end();
      return;
    }

    const nodeStream = Readable.fromWeb(upstream.body);
    nodeStream.on("error", () => {
      if (!response.writableEnded) {
        response.end();
      }
    });
    nodeStream.pipe(response);
  } catch (error) {
    if (timeout) {
      clearTimeout(timeout);
    }
    if (!response.headersSent) {
      response.writeHead(502, { "Content-Type": "application/json; charset=utf-8" });
    }
    if (!response.writableEnded) {
      response.end(JSON.stringify({ error: String(error?.message || error || "Proxy fetch failed") }));
    }
  } finally {
    request.off?.("close", onClose);
  }
}
