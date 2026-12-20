import { Platform } from "../../platform/index.js";

const PROXY_PATH = "/api/proxy";

export function isBrowserProxiedPlaybackUrl(url = "") {
  try {
    const parsed = new URL(String(url || "").trim(), globalThis.location?.origin || "http://localhost");
    return parsed.pathname === PROXY_PATH && parsed.searchParams.has("url");
  } catch (_) {
    return false;
  }
}

export function resolveBrowserPlaybackProxyUrl(
  url,
  { locationObj = globalThis.location, isBrowser = Platform.isBrowser?.() } = {}
) {
  const raw = String(url || "").trim();
  if (!raw || !isBrowser || isBrowserProxiedPlaybackUrl(raw)) {
    return raw;
  }
  const pageProtocol = String(locationObj?.protocol || "").toLowerCase();
  const pageOrigin = String(locationObj?.origin || "").trim();
  if (pageProtocol !== "https:" || !pageOrigin || pageOrigin === "null") {
    return raw;
  }
  if (/^http:\/\//i.test(raw)) {
    return `${pageOrigin}${PROXY_PATH}?url=${encodeURIComponent(raw)}`;
  }
  return raw;
}
