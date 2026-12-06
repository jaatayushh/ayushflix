import { safeApiCall } from "../../core/network/safeApiCall.js";
import { addonRepository } from "./addonRepository.js";
import { catalogRepository } from "./catalogRepository.js";
import { SubtitleApi } from "../remote/api/subtitleApi.js";

const PER_ADDON_TIMEOUT_MS = 20000;
const CINEMETA_BASE_URL = "https://v3-cinemeta.strem.io";

function normalizeMatchText(value = "") {
  return String(value || "")
    .trim()
    .toLowerCase()
    .replace(/\s+/g, " ")
    .trim();
}

function releaseYear(value = "") {
  return String(value || "").match(/\b(19|20)\d{2}\b/)?.[0] || "";
}

export function selectCanonicalCinemetaId(items = [], { type, title, year } = {}) {
  const rawType = String(type || "")
    .trim()
    .toLowerCase();
  const normalizedType = rawType === "tv" ? "series" : rawType;
  const cleanedTitle = String(title || "")
    .replace(/(?:\((?:19|20)\d{2}\)|\[[^\]]*]|\b(?:hindi|english|dual audio|multi audio|1080p|720p|2160p|4k|hdrip|webrip|web-dl|bluray|hevc|x264|x265)\b).*$/i, "")
    .trim() || String(title || "");
  const normalizedTitle = normalizeMatchText(cleanedTitle);
  const normalizedYear = releaseYear(year) || releaseYear(title);
  if (!["movie", "series"].includes(normalizedType) || !normalizedTitle) {
    return "";
  }

  const byTypeAndTitle = (items || []).filter((item) => {
    const rawItemType = String(item?.type || "")
      .trim()
      .toLowerCase();
    const itemType = rawItemType === "tv" ? "series" : rawItemType;
    return (
      /^tt\d+$/i.test(String(item?.id || "").trim()) &&
      itemType === normalizedType &&
      normalizeMatchText(item?.name) === normalizedTitle
    );
  });

  if (normalizedYear) {
    const yearMatches = byTypeAndTitle.filter(
      (item) => releaseYear(item?.releaseInfo || item?.year) === normalizedYear
    );
    const yearIds = Array.from(new Set(yearMatches.map((item) => String(item.id).trim())));
    if (yearIds.length === 1) return yearIds[0];
    if (yearIds.length > 0) return yearIds[0];
  } else {
    const titleIds = Array.from(new Set(byTypeAndTitle.map((item) => String(item.id).trim())));
    if (titleIds.length === 1) return titleIds[0];
  }
  return "";
}

export function buildSubtitleIdCandidates({
  type,
  ids = [],
  videoId = null,
  season = null,
  episode = null,
  idPrefixes = []
} = {}) {
  const candidates = [];
  const push = (value) => {
    const normalized = String(value || "").trim();
    if (!normalized || candidates.includes(normalized)) {
      return;
    }
    candidates.push(normalized);
  };
  const normalizedType = String(type || "")
    .trim()
    .toLowerCase();
  const seasonNumber = Number(season);
  const episodeNumber = Number(episode);

  if (normalizedType === "series") {
    push(videoId);
    if (
      Number.isFinite(seasonNumber) &&
      seasonNumber > 0 &&
      Number.isFinite(episodeNumber) &&
      episodeNumber > 0
    ) {
      (ids || []).forEach((id) => {
        if (/^tt\d+$/i.test(String(id || "").trim())) {
          push(`${String(id).trim()}:${seasonNumber}:${episodeNumber}`);
        }
      });
    }
    if (!candidates.length) {
      (ids || []).forEach(push);
    }
  } else {
    (ids || []).forEach(push);
  }

  const prefixes = (idPrefixes || []).map((value) => String(value || "").trim()).filter(Boolean);
  const compatible = prefixes.length
    ? candidates.filter((candidate) => prefixes.some((prefix) => candidate.startsWith(prefix)))
    : candidates;
  if (compatible.length) {
    return compatible;
  }
  return prefixes.length ? [] : candidates;
}

const OPENSUBTITLES_FALLBACK_URL = "https://opensubtitles-v3.strem.io";
const OPENSUBTITLES_FALLBACK_ID = "org.stremio.opensubtitlesv3";

class SubtitleRepository {
  async getSubtitles(type, id, videoId = null, options = {}) {
    const rawCanonicalType = this.canonicalSubtitleType(type);
    const hasEpisodeContext = Number(options?.season) > 0 && Number(options?.episode) > 0;
    const normalizedType =
      rawCanonicalType === "other" ? (hasEpisodeContext ? "series" : "movie") : rawCanonicalType;
    const rawId = String(id || "").trim();
    const normalizedId = this.normalizeIdForLookup(rawId);
    const canonicalId = /^tt\d+$/i.test(normalizedId)
      ? normalizedId
      : await this.resolveCanonicalId(normalizedType, options);
    const idCandidates = this.uniqueNonEmpty([canonicalId, rawId]);
    const addons = await addonRepository.getInstalledAddons({
      cacheOnly: Boolean(options?.manifestCacheOnly)
    });

    const compatibleTypes = this.uniqueNonEmpty([normalizedType, rawCanonicalType]);
    const subtitleAddons = addons.filter((addon) =>
      (addon.resources || []).some((resource) => {
        if (
          !this.isSubtitleResource(resource?.name) ||
          !compatibleTypes.some((candType) => this.supportsType(resource, candType))
        ) {
          return false;
        }
        // Same prefix rule as Android TV: the add-on owns the id it declares,
        // so compare against the real ids (raw or resolved), never the prefix alone.
        return idCandidates.some((candidateId) =>
          addonRepository.resourceSupportsId(addon, resource, candidateId)
        );
      })
    );

    const hasNonCncSubtitleAddon = subtitleAddons.some((addon) => {
      const url = String(addon.baseUrl || "").toLowerCase();
      const id = String(addon.id || "").toLowerCase();
      return !url.includes("cncverse") && !id.includes("cncverse");
    });
    const hasOpenSubtitles = subtitleAddons.some(
      (addon) =>
        addon.id === OPENSUBTITLES_FALLBACK_ID ||
        String(addon.baseUrl || "").toLowerCase().includes("opensubtitles-v3.strem.io")
    );
    const hasDisabledOpenSubtitles = addons.some(
      (addon) =>
        addon.enabled === false &&
        (addon.id === OPENSUBTITLES_FALLBACK_ID ||
          String(addon.baseUrl || "").toLowerCase().includes("opensubtitles-v3.strem.io"))
    );
    const hasResolvedImdb = Boolean(canonicalId && /^tt\d+$/i.test(canonicalId));
    if (
      !hasNonCncSubtitleAddon &&
      !hasOpenSubtitles &&
      !hasDisabledOpenSubtitles &&
      hasResolvedImdb &&
      (normalizedType === "movie" || normalizedType === "series")
    ) {
      subtitleAddons.push({
        id: OPENSUBTITLES_FALLBACK_ID,
        name: "OpenSubtitles v3",
        displayName: "OpenSubtitles v3",
        baseUrl: OPENSUBTITLES_FALLBACK_URL,
        idPrefixes: ["tt"],
        resources: [{ name: "subtitles", types: ["movie", "series"], idPrefixes: ["tt"] }]
      });
    }

    const allResults = await Promise.all(
      subtitleAddons.map((addon) =>
        this.fetchSubtitlesFromAddon(addon, normalizedType, idCandidates, videoId, options)
      )
    );

    const mergedResults = [];
    allResults.forEach((items) => {
      if (Array.isArray(items) && items.length) {
        mergedResults.push(...items);
      }
    });
    return mergedResults;
  }

  async fetchSubtitlesFromAddon(addon, type, idCandidates = [], videoId, options = {}) {
    const candidateIds = this.buildActualIdCandidates(type, idCandidates, videoId, {
      ...options,
      idPrefixes: addon?.idPrefixes
    });
    if (!candidateIds.length) {
      return [];
    }

    const merged = [];
    const seen = new Set();
    for (const actualId of candidateIds) {
      const url = this.buildSubtitlesUrl(addon.baseUrl, type, actualId, options);
      const result = await this.withTimeout(
        safeApiCall(() => SubtitleApi.getSubtitles(url)),
        PER_ADDON_TIMEOUT_MS
      );
      if (!result || result.status !== "success") {
        continue;
      }

      const subtitles = (result.data?.subtitles || [])
        .map((subtitle) => {
          const headers = subtitle.headers || subtitle.behaviorHints?.proxyHeaders?.request;
          return {
            id:
              subtitle.id ||
              `${subtitle.lang || "unk"}-${this.makeDeterministicId(subtitle.url || "")}`,
            url: subtitle.url,
            lang: subtitle.lang || "unknown",
            // Stremio subtitle label, shown as the title only (Android Subtitle.label); kept apart
            // from label so it never changes the language, forced or SDH detection.
            ...(typeof subtitle.label === "string" && subtitle.label.trim()
              ? { stremioLabel: subtitle.label.trim() }
              : {}),
            ...(headers ? { headers } : {}),
            addonName: addon.displayName,
            addonLogo: addon.logo
          };
        })
        .filter((subtitle) => Boolean(subtitle.url));

      subtitles.forEach((subtitle) => {
        const key = `${subtitle.url}::${String(subtitle.lang || "").toLowerCase()}`;
        if (seen.has(key)) {
          return;
        }
        seen.add(key);
        merged.push(subtitle);
      });
    }

    return merged;
  }

  isSubtitleResource(name) {
    const resourceName = String(name || "").toLowerCase();
    return resourceName === "subtitles" || resourceName === "subtitle";
  }

  canonicalSubtitleType(type) {
    const normalized = String(type || "")
      .trim()
      .toLowerCase();
    return normalized === "tv" ? "series" : normalized;
  }

  supportsType(resource, type) {
    const supportedTypes = Array.isArray(resource?.types)
      ? resource.types.map((value) => String(value || "").toLowerCase()).filter(Boolean)
      : [];
    const compatibleTypes = this.compatibleTypes(type);
    return (
      supportedTypes.length === 0 ||
      compatibleTypes.some((candidateType) => supportedTypes.includes(candidateType))
    );
  }

  normalizeIdForLookup(id) {
    const raw = String(id || "").trim();
    if (!raw) {
      return "";
    }
    return String(raw.split(":")[0] || "").trim() || raw;
  }

  compatibleTypes(type) {
    const normalized = this.canonicalSubtitleType(type);
    if (normalized === "series" || normalized === "tv") {
      return ["series", "tv"];
    }
    return [normalized];
  }

  uniqueNonEmpty(values = []) {
    const unique = [];
    const seen = new Set();
    (values || []).forEach((value) => {
      const normalized = String(value || "").trim();
      if (!normalized || seen.has(normalized)) {
        return;
      }
      seen.add(normalized);
      unique.push(normalized);
    });
    return unique;
  }

  buildActualIdCandidates(type, ids = [], videoId = null, options = {}) {
    return buildSubtitleIdCandidates({
      type,
      ids,
      videoId,
      season: options.season,
      episode: options.episode,
      idPrefixes: options.idPrefixes
    });
  }

  async resolveCanonicalId(type, options = {}) {
    const cleanedTitle = String(options?.title || "")
      .replace(/(?:\((?:19|20)\d{2}\)|\[[^\]]*]|\b(?:hindi|english|dual audio|multi audio|1080p|720p|2160p|4k|hdrip|webrip|web-dl|bluray|hevc|x264|x265)\b).*$/i, "")
      .trim();
    const title = cleanedTitle || String(options?.title || "").trim();
    if (!["movie", "series"].includes(type) || !title) {
      return "";
    }
    const result = await catalogRepository.getCatalog({
      addonBaseUrl: CINEMETA_BASE_URL,
      addonId: "org.cinemeta",
      addonName: "Cinemeta",
      catalogId: "top",
      catalogName: "Cinemeta Search",
      type,
      extraArgs: { search: title },
      supportsSkip: false
    });
    if (result?.status !== "success") {
      return "";
    }
    return selectCanonicalCinemetaId(result.data?.items || [], {
      type,
      title,
      year: options?.year || ""
    });
  }

  async withTimeout(promise, timeoutMs) {
    let timeoutId = null;
    try {
      const timeoutPromise = new Promise((resolve) => {
        timeoutId = setTimeout(
          () => {
            resolve({ status: "timeout" });
          },
          Math.max(500, Number(timeoutMs || 0))
        );
      });
      return await Promise.race([promise, timeoutPromise]);
    } finally {
      if (timeoutId) {
        clearTimeout(timeoutId);
      }
    }
  }

  buildSubtitlesUrl(baseUrl, type, id, options = {}) {
    const cleanBaseUrl = addonRepository.canonicalizeUrl(baseUrl);
    const queryStart = cleanBaseUrl.indexOf("?");
    const basePath =
      queryStart >= 0 ? cleanBaseUrl.slice(0, queryStart).replace(/\/+$/, "") : cleanBaseUrl;
    const baseQuery = queryStart >= 0 ? cleanBaseUrl.slice(queryStart) : "";
    const extraParams = this.buildExtraParams(options);
    const suffix = extraParams ? `/${extraParams}` : "";
    return `${basePath}/subtitles/${this.encode(type)}/${this.encodeSubtitleId(id)}${suffix}.json${baseQuery}`;
  }

  encode(value) {
    return encodeURIComponent(String(value || "")).replace(/\+/g, "%20");
  }

  encodeSubtitleId(value) {
    return encodeURIComponent(String(value || ""))
      .replace(/\+/g, "%20")
      .replace(/%3A/gi, ":");
  }

  makeDeterministicId(value) {
    let hash = 0;
    const str = String(value || "");
    for (let index = 0; index < str.length; index += 1) {
      hash = (hash << 5) - hash + str.charCodeAt(index);
      hash |= 0;
    }
    return Math.abs(hash);
  }

  buildExtraParams(options = {}) {
    const params = [];
    const push = (key, value) => {
      const normalized = String(value ?? "").trim();
      if (!normalized) {
        return;
      }
      params.push(`${key}=${encodeURIComponent(normalized).replace(/\+/g, "%20")}`);
    };
    push("videoHash", options.videoHash);
    const videoSize = Number(options.videoSize || 0);
    if (Number.isFinite(videoSize) && videoSize > 0) {
      push("videoSize", Math.trunc(videoSize));
    }
    push("filename", options.filename);
    return params.join("&");
  }
}

export const subtitleRepository = new SubtitleRepository();
