import { I18n } from "../../../i18n/index.js";

export function escapeHtml(value) {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

export function escapeAttribute(value) {
  return escapeHtml(value).replace(/'/g, "&#39;");
}

export function toTitleCase(value) {
  const raw = String(value || "").trim();
  if (!raw) {
    return "";
  }
  return raw.charAt(0).toUpperCase() + raw.slice(1).toLowerCase();
}

function normalizedCatalogType(value) {
  const normalized = String(value || "")
    .trim()
    .toLowerCase()
    .replace(/[\s_-]+/g, "");
  if (normalized === "tv") {
    return "tv";
  }
  if (normalized === "show" || normalized === "shows") {
    return "series";
  }
  if (normalized === "movies") {
    return "movie";
  }
  if (["channel", "channels", "live", "tvchannel", "tvchannels"].includes(normalized)) {
    return "channel";
  }
  return normalized;
}

export function formatContentTypeLabel(type, fallback = "") {
  const normalized = normalizedCatalogType(type || fallback || "movie");
  const fallbackLabel = toTitleCase(type || fallback || "movie") || "Movie";
  if (normalized === "movie") {
    return I18n.t("type_movie", {}, { fallback: "Movie" });
  }
  if (normalized === "series") {
    return I18n.t("type_series", {}, { fallback: "Series" });
  }
  if (normalized === "tv") {
    return "TV";
  }
  if (normalized === "channel") {
    return I18n.t("stream_info_channels", {}, { fallback: "Channels" });
  }
  if (normalized === "anime") {
    return I18n.t("profile_avatar_category_anime", {}, { fallback: "Anime" });
  }
  if (normalized === "other") {
    return "Ayushflix";
  }
  return fallbackLabel;
}

function escapeRegExp(value) {
  return String(value || "").replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

// The resume row of a media server mixes movies and series, so a type suffix
// would be wrong; its name carries the server name instead.
export function isMediaServerResumeRow(rowData) {
  return (
    String(rowData?.addonId || "").startsWith("media-server-") && rowData?.catalogId === "resume"
  );
}

export function formatCatalogRowTitle(catalogName, type, showTypeSuffix = true) {
  const rawBase = String(catalogName || "").trim();
  const base = rawBase ? rawBase.charAt(0).toUpperCase() + rawBase.slice(1) : "";
  const typeLabel = formatContentTypeLabel(type || "movie", "movie");
  if (!base) {
    return typeLabel;
  }
  if (!showTypeSuffix) {
    return base;
  }
  const rawTypeLabel = toTitleCase(type || "movie") || "Movie";
  const suffixPattern = new RegExp(
    `\\b(${escapeRegExp(typeLabel)}|${escapeRegExp(rawTypeLabel)})$`,
    "i"
  );
  return suffixPattern.test(base) ? base : `${base} - ${typeLabel}`;
}

export function prettyId(value) {
  const raw = String(value || "").trim();
  if (!raw) {
    return "Untitled";
  }
  if (raw.includes(":")) {
    return raw.split(":").pop() || raw;
  }
  return raw;
}

const RAW_IMDB_ID_RE = /^tt\d{5,}$/i;
const RAW_PREFIXED_ID_RE = /^(imdb|tmdb|trakt|mal|kitsu|anilist|anidb|tvdb|yt_id|youtube|server|cloud|local|nuvio|http|https|urn):\S+$/i;
const RAW_COLON_NUMERIC_ID_RE = /^[^\s:]{2,}:\d+(?::\d+)*$/;
const RAW_UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const RAW_HEX_ID_RE = /^[0-9a-f]{8,}$/i;
const RAW_OPAQUE_TOKEN_RE = /^(?=.*\d)(?=.*[a-zA-Z])[a-zA-Z0-9_-]{9,}$/;

export function looksLikeRawContentIdTitle(candidate, contentId = "", videoId = "") {
  const trimmed = String(candidate || "").trim();
  if (!trimmed) {
    return true;
  }
  const cleanContentId = String(contentId || "").trim();
  if (cleanContentId) {
    if (trimmed.toLowerCase() === cleanContentId.toLowerCase()) {
      return true;
    }
    if (cleanContentId.includes(":")) {
      const suffix = cleanContentId.split(":").pop().trim();
      if (suffix && trimmed.toLowerCase() === suffix.toLowerCase()) {
        return true;
      }
    }
  }
  const cleanVideoId = String(videoId || "").trim();
  if (cleanVideoId && trimmed.toLowerCase() === cleanVideoId.toLowerCase()) {
    return true;
  }
  return (
    RAW_IMDB_ID_RE.test(trimmed) ||
    RAW_PREFIXED_ID_RE.test(trimmed) ||
    RAW_COLON_NUMERIC_ID_RE.test(trimmed) ||
    RAW_UUID_RE.test(trimmed) ||
    RAW_HEX_ID_RE.test(trimmed) ||
    RAW_OPAQUE_TOKEN_RE.test(trimmed)
  );
}

export function formatContinueWatchingDisplayTitle(item = {}) {
  const contentId = String(item?.contentId || item?.id || "").trim();
  const videoId = String(item?.videoId || "").trim();
  const candidate = firstNonEmpty(item?.title, item?.name);
  if (!looksLikeRawContentIdTitle(candidate, contentId, videoId)) {
    return candidate;
  }
  const episodeFallback = firstNonEmpty(item?.episodeTitle, item?.subtitle);
  if (episodeFallback && !looksLikeRawContentIdTitle(episodeFallback, contentId, videoId)) {
    return episodeFallback;
  }
  const mediaType =
    firstNonEmpty(item?.contentType, item?.type) || (item?.season != null ? "series" : "movie");
  return formatContentTypeLabel(mediaType, item?.season != null ? "series" : "movie");
}

export function firstNonEmpty(...values) {
  for (const value of values) {
    const normalized = String(value || "").trim();
    if (normalized) {
      return normalized;
    }
  }
  return "";
}

export function uniqueNonEmptyValues(values = []) {
  const seen = new Set();
  const result = [];
  values.forEach((value) => {
    const normalized = String(value || "").trim();
    if (!normalized || seen.has(normalized)) {
      return;
    }
    seen.add(normalized);
    result.push(normalized);
  });
  return result;
}

export function limitTextToWordCount(value, maxWords = 0) {
  const text = String(value || "").trim();
  if (!text || !Number.isFinite(maxWords) || maxWords <= 0) {
    return { text, truncated: false };
  }
  const words = text.split(/\s+/).filter(Boolean);
  if (words.length <= maxWords) {
    return { text, truncated: false };
  }
  return {
    text: words.slice(0, maxWords).join(" "),
    truncated: true
  };
}

export function parseCssPx(value, fallback = 0) {
  const parsed = parseFloat(String(value || "").trim());
  return Number.isFinite(parsed) ? parsed : fallback;
}
