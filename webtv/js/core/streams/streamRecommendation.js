import { Environment } from "../../platform/environment.js";
import { isIosBrowser } from "../../platform/iosBrowser.js";
import { resolveBrowserPlaybackProxyUrl } from "../network/streamProxyUrl.js";
import { getTvRuntimePerformanceProfile } from "../../platform/tvRuntimePerformance.js";
import { isDashStream, isPromotionalOrDonationStream } from "./streamFilters.js";
import { extractBuiltInStreamBadges } from "./streamFilters.js";

const PROBE_TIMEOUT_MS = 900;
const MAX_PROBE_CANDIDATES = 8;

export function getRecommendedStreamIdentityKey(stream = {}) {
  if (!stream || typeof stream !== "object") return "";
  const url = String(stream.url || stream.externalUrl || stream.ytId || "").trim().toLowerCase();
  const infoHash = String(stream.infoHash || stream.clientResolve?.infoHash || "").trim().toLowerCase();
  const fileIdx = stream.fileIdx ?? stream.clientResolve?.fileIdx ?? "";
  const filename = String(stream.behaviorHints?.filename || "").trim().toLowerCase();
  const addonId = String(stream.addonId || stream.addonName || "").trim().toLowerCase();
  if (infoHash) return `hash:${infoHash}:${fileIdx}`;
  if (url) return `url:${url}`;
  if (filename) return `file:${addonId}:${filename}`;
  return String(stream.id || "").trim();
}

export function assessDeviceCapabilities() {
  let profile = { tier: "modern", isLegacy: false, isConstrained: false };
  try {
    profile = getTvRuntimePerformanceProfile() || profile;
  } catch (_) {}

  let canPlayType = () => "";
  try {
    if (typeof document !== "undefined" && typeof document.createElement === "function") {
      const video = document.createElement("video");
      if (video && typeof video.canPlayType === "function") {
        canPlayType = (mime) => {
          try {
            return String(video.canPlayType(mime) || "");
          } catch (_) {
            return "";
          }
        };
      }
    }
  } catch (_) {}

  const supportsHevc = Boolean(
    canPlayType('video/mp4; codecs="hvc1.1.6.L120.90"') ||
      canPlayType('video/mp4; codecs="hev1.1.6.L120.90"') ||
      !profile.isLegacy
  );
  const supportsAv1 = Boolean(canPlayType('video/mp4; codecs="av01.0.08M.08"'));
  const supportsVp9 = Boolean(canPlayType('video/webm; codecs="vp9"'));
  const supportsEac3 = Boolean(
    canPlayType('audio/mp4; codecs="ec-3"') || canPlayType('audio/mp4; codecs="ac-3"')
  );
  const supportsDts = Boolean(
    typeof Environment?.isTizen === "function" && Environment.isTizen() && !profile.isLegacy
  );

  let supportsHdr = false;
  try {
    if (typeof window !== "undefined" && typeof window.matchMedia === "function") {
      supportsHdr = Boolean(window.matchMedia("(dynamic-range: high)")?.matches);
    }
  } catch (_) {}
  if (!profile.isLegacy && !profile.isConstrained) {
    supportsHdr = true;
  }

  let connectionMbps = null;
  let effectiveType = "";
  try {
    const conn = typeof navigator !== "undefined" ? navigator.connection : null;
    if (conn) {
      const downlink = Number(conn.downlink);
      if (Number.isFinite(downlink) && downlink > 0) {
        connectionMbps = downlink;
      }
      effectiveType = String(conn.effectiveType || "").toLowerCase();
    }
  } catch (_) {}

  return {
    supportsHevc,
    supportsAv1,
    supportsVp9,
    supportsEac3,
    supportsDts,
    supportsHdr,
    isLegacy: Boolean(profile.isLegacy),
    isConstrained: Boolean(profile.isConstrained || profile.tier === "constrained"),
    isWebOS: Boolean(typeof Environment?.isWebOS === "function" && Environment.isWebOS()),
    isBrowser:
      typeof window !== "undefined" &&
      !(typeof Environment?.isWebOS === "function" && Environment.isWebOS()) &&
      !(typeof Environment?.isTizen === "function" && Environment.isTizen()),
    isIosSafari: isIosBrowser(),
    connectionMbps,
    effectiveType
  };
}

function collectStreamMetadataText(stream = {}) {
  const filename = stream?.behaviorHints?.filename || stream?.raw?.behaviorHints?.filename || "";
  return [stream.quality, stream.name, stream.title, stream.description, stream.label, filename, stream.url]
    .filter(Boolean)
    .join(" ");
}

function streamQualityTier(stream = {}, combined = "") {
  if (/\b(?:2160p|4k|uhd)\b/i.test(combined)) return 2160;
  if (/\b1440p\b/i.test(combined)) return 1440;
  if (/\b1080p\b/i.test(combined)) return 1080;
  if (/\b720p\b/i.test(combined)) return 720;
  if (/\b(?:480p|540p|360p)\b/i.test(combined)) return 480;
  const val = Number(stream.qualityValue);
  if (Number.isFinite(val) && val >= 2160) return 2160;
  if (Number.isFinite(val) && val >= 1080) return 1080;
  if (Number.isFinite(val) && val >= 720) return 720;
  return 1080;
}

function estimateNetworkMbps(capabilities = {}, probeResult = null) {
  if (probeResult && Number.isFinite(probeResult.estimatedMbps) && probeResult.estimatedMbps > 0) {
    return probeResult.estimatedMbps;
  }
  if (Number.isFinite(capabilities.connectionMbps) && capabilities.connectionMbps > 0) {
    return capabilities.connectionMbps;
  }
  if (capabilities.effectiveType === "3g" || capabilities.effectiveType === "2g" || capabilities.effectiveType === "slow-2g") {
    return 4;
  }
  if (capabilities.isConstrained || capabilities.isLegacy) {
    return 18;
  }
  return 30;
}

export function scoreStreamForRecommendation(
  stream = {},
  { capabilities = null, probeResult = null } = {}
) {
  if (!stream || stream.partyShared || isPromotionalOrDonationStream(stream)) {
    return -1e9;
  }
  const caps = capabilities || assessDeviceCapabilities();
  const hasHttpUrl = /^https?:\/\//i.test(String(stream.url || ""));
  const hasTorrentOnly = !hasHttpUrl && Boolean(stream.infoHash || /^magnet:/i.test(String(stream.url || "")));
  const isCachedDebrid =
    String(stream.debridCacheStatus?.state || "").toUpperCase() === "CACHED" ||
    Boolean(stream.clientResolve?.isCached);

  if (!hasHttpUrl && !isCachedDebrid && !stream.serverTarget && !hasTorrentOnly) {
    return -1e9;
  }

  let score = 0;
  const combined = collectStreamMetadataText(stream);
  const quality = streamQualityTier(stream, combined);
  const badges = extractBuiltInStreamBadges(stream).map((b) => String(b.name || "").toUpperCase());

  // 1. Source readiness & reliability
  if (hasHttpUrl) score += 200;
  if (isCachedDebrid) score += 170;
  if (stream.serverTarget) score += 150;
  if (hasTorrentOnly) score -= 240;

  // 2. Device compatibility
  const hasDolbyVision = /\b(?:dolby[\s._-]*vision|dovi|dv)\b/i.test(combined) || badges.includes("DOLBY VISION");
  const hasHdr = /\bhdr(?:10\+?)?\b/i.test(combined) || badges.some((b) => b.startsWith("HDR"));
  const hasHevc = /\b(?:hevc|x265|h\.?265)\b/i.test(combined) || badges.includes("HEVC");
  const hasAv1 = /\bav1\b/i.test(combined) || badges.includes("AV1");
  const hasH264 = /\b(?:avc|x264|h\.?264)\b/i.test(combined) || badges.includes("H.264");
  const hasDtsOrTrueHd = /\b(?:dts|true[\s._-]*hd)\b/i.test(combined) || badges.includes("TRUEHD");
  let decodedUrl = String(stream.url || "");
  try {
    decodedUrl = decodeURIComponent(decodedUrl);
  } catch (_) {}
  const isBrowserRuntime = Boolean(
    caps.isBrowser ||
      (!caps.isWebOS &&
        !(typeof Environment?.isTizen === "function" && Environment.isTizen()) &&
        typeof window !== "undefined")
  );
  const isHls = /\.m3u8(?:$|[?#&])|\/hls\//i.test(decodedUrl) || /\.m3u8(?:$|[?#&])/i.test(String(stream.url || ""));
  const isMp4 = /\.mp4(?:$|[?#&])|\bmp4\b/i.test(combined);
  const isMkv = /\.mkv(?:$|[?#&])|\bmkv\b/i.test(combined);

  if (hasDolbyVision) {
    score += caps.supportsHdr && !caps.isLegacy && !caps.isConstrained ? 30 : -450;
  } else if (hasHdr) {
    score += caps.supportsHdr ? 35 : -120;
  }
  if (hasAv1) {
    score += caps.supportsAv1 ? 40 : -420;
  }
  if (hasHevc) {
    score += caps.supportsHevc ? 70 : -320;
  }
  if (hasH264) {
    score += caps.isLegacy || caps.isConstrained ? 120 : 60;
  }
  if (hasDtsOrTrueHd && caps.isWebOS) {
    score -= 180;
  } else if (hasDtsOrTrueHd && caps.isLegacy && !caps.supportsDts) {
    score -= 150;
  }
  const hasRequiredProxyHeaders = Boolean(
    stream?.behaviorHints?.proxyHeaders?.request &&
      Object.keys(stream.behaviorHints.proxyHeaders.request).length > 0
  );
  const isPixeldrainHost = /\bpixeldrain\.(?:dev|com|net)\b/i.test(decodedUrl);
  const isR2DirectHost = /\.r2\.cloudflarestorage\.com\b/i.test(decodedUrl);
  if (caps.isIosSafari) {
    if (isHls && !hasRequiredProxyHeaders) score += 260;
    else if (isMp4 && !hasRequiredProxyHeaders) score += 180;
    else if (isMkv || /\.(avi|wmv|flv)(?:$|[?#])/i.test(decodedUrl)) score -= 480;
    else if (isDashStream(stream)) score -= 220;
    if (isPixeldrainHost) score -= 450;
    if (hasRequiredProxyHeaders) score -= 350;
  } else if (isBrowserRuntime) {
    if (isHls && !hasRequiredProxyHeaders) score += 180;
    else if (isMp4 && !hasRequiredProxyHeaders) score += 120;
    else if (isMkv && isR2DirectHost && !hasRequiredProxyHeaders) score += 160;
    else if (isMkv) score += 10;
    if (isPixeldrainHost) score -= 450;
    if (hasRequiredProxyHeaders) score -= 350;
  } else {
    if (isMp4 || isHls) score += 75;
    else if (isDashStream(stream)) score += 35;
    else if (isMkv) score += caps.isLegacy ? 10 : 45;
  }

  // 3. Network compatibility (bitrate / file size vs measured network)
  const networkMbps = estimateNetworkMbps(caps, probeResult);
  const sizeBytes = Number(stream.behaviorHints?.videoSize || stream.raw?.behaviorHints?.videoSize || 0);
  const sizeGb = Number.isFinite(sizeBytes) && sizeBytes > 0 ? sizeBytes / (1024 * 1024 * 1024) : 0;

  if (probeResult) {
    if (probeResult.ok === false) {
      score -= 900;
    } else if (probeResult.ok === true) {
      const rtt = Number(probeResult.rttMs || 0);
      score += rtt > 0 && rtt <= 250 ? 200 : rtt <= 600 ? 140 : 60;
    }
  }

  if (networkMbps < 12) {
    if (quality >= 2160) score -= 280;
    else if (quality === 1080) score += 130;
    else if (quality === 720) score += 160;
    if (sizeGb > 6) score -= 260;
    else if (sizeGb > 0 && sizeGb <= 3.5) score += 110;
  } else if (networkMbps < 28) {
    if (quality === 1080) score += 170;
    else if (quality >= 2160) score += sizeGb > 14 ? -140 : 120;
    else if (quality === 720) score += 80;
    if (sizeGb > 22) score -= 200;
  } else {
    if (quality >= 2160) score += caps.isLegacy ? 40 : 200;
    else if (quality === 1080) score += 140;
    else if (quality === 720) score += 50;
    if (sizeGb > 35) score -= 60;
  }

  return score;
}

export async function probeTopStreamCandidates(
  streams = [],
  { capabilities = null, signal = null, fetchImpl = globalThis.fetch, timeoutMs = PROBE_TIMEOUT_MS } = {}
) {
  const results = new Map();
  if (typeof fetchImpl !== "function" || !Array.isArray(streams) || !streams.length) {
    return results;
  }
  const caps = capabilities || assessDeviceCapabilities();
  const candidates = streams
    .filter((stream) => /^https?:\/\//i.test(String(stream?.url || "")))
    .map((stream) => ({
      stream,
      key: getRecommendedStreamIdentityKey(stream),
      baseScore: scoreStreamForRecommendation(stream, { capabilities: caps })
    }))
    .filter((entry) => entry.key && entry.baseScore > 0)
    .sort((left, right) => right.baseScore - left.baseScore)
    .slice(0, MAX_PROBE_CANDIDATES);

  await Promise.all(
    candidates.map(async ({ stream, key }) => {
      if (signal?.aborted) return;
      const controller = typeof AbortController === "function" ? new AbortController() : null;
      let timer = null;
      const onOuterAbort = () => controller?.abort?.();
      if (signal && controller) {
        signal.addEventListener("abort", onOuterAbort, { once: true });
      }
      if (controller) {
        timer = setTimeout(() => controller.abort(), timeoutMs);
      }
      const startedAt = Date.now();
      try {
        const headers = {
          ...(stream?.behaviorHints?.proxyHeaders?.request || {}),
          Range: "bytes=0-65535"
        };
        const targetUrl = resolveBrowserPlaybackProxyUrl(stream.url);
        const response = await fetchImpl(targetUrl, {
          method: "GET",
          headers,
          signal: controller?.signal
        });
        try {
          await response?.body?.cancel?.();
        } catch (_) {}
        const rttMs = Math.max(1, Date.now() - startedAt);
        const contentType = String(response?.headers?.get?.("content-type") || "").toLowerCase();
        const isHtmlOrJson = contentType.includes("text/html") || contentType.includes("application/json");
        const ok = Boolean(response && (response.ok || response.status === 206) && !isHtmlOrJson);
        const estimatedMbps = ok
          ? rttMs <= 120
            ? 80
            : rttMs <= 280
              ? 40
              : rttMs <= 550
                ? 20
                : 9
          : 0;
        results.set(key, { ok, rttMs, status: Number(response?.status || 0), estimatedMbps });
      } catch (_) {
        results.set(key, { ok: null, corsBlocked: true, rttMs: timeoutMs, status: 0, estimatedMbps: 0 });
      } finally {
        if (timer) clearTimeout(timer);
        if (signal && controller) {
          signal.removeEventListener("abort", onOuterAbort);
        }
      }
    })
  );
  return results;
}

export async function selectRecommendedStream(
  streams = [],
  { signal = null, fetchImpl = globalThis.fetch, probe = true } = {}
) {
  if (!Array.isArray(streams) || !streams.length) {
    return null;
  }
  const capabilities = assessDeviceCapabilities();
  const probeResults = probe
    ? await probeTopStreamCandidates(streams, { capabilities, signal, fetchImpl })
    : new Map();
  if (signal?.aborted) {
    return null;
  }
  let best = null;
  let bestScore = -Infinity;
  streams.forEach((stream) => {
    const key = getRecommendedStreamIdentityKey(stream);
    if (!key) return;
    const score = scoreStreamForRecommendation(stream, {
      capabilities,
      probeResult: probeResults.get(key) || null
    });
    if (score > bestScore && score > 0) {
      bestScore = score;
      best = { stream, key, score };
    }
  });
  return best;
}

export function promoteRecommendedStream(streams = [], recommendedKey = "") {
  const list = Array.isArray(streams) ? streams : [];
  const targetKey = String(recommendedKey || "").trim();
  if (!targetKey || list.length <= 1) {
    return list;
  }
  const matchIndex = list.findIndex(
    (stream) => !stream?.partyShared && getRecommendedStreamIdentityKey(stream) === targetKey
  );
  if (matchIndex <= 0) {
    return list;
  }
  const chosen = list[matchIndex];
  const rest = list.filter((_, idx) => idx !== matchIndex);
  const firstNonPartyIndex = rest.findIndex((stream) => !stream?.partyShared);
  if (firstNonPartyIndex <= 0) {
    return [chosen, ...rest];
  }
  return [...rest.slice(0, firstNonPartyIndex), chosen, ...rest.slice(firstNonPartyIndex)];
}
