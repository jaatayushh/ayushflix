import { ProfileManager } from "../profile/profileManager.js";
import { SessionStore } from "../storage/sessionStore.js";
import { getSyncClientId } from "../sync/syncClientIdentity.js";
import { cleanMediaTitle } from "../util/titleCleaner.js";
import { isIosBrowser } from "../../platform/iosBrowser.js";

const TELEMETRY_URL = "https://ayushflix-admin-panel.vercel.app/api/telemetry";
const MIN_PROGRESS_INTERVAL_MS = 30000;

let lastSearchQuery = "";
let lastSearchAt = 0;
let lastClickTitle = "";
let lastClickAt = 0;
let lastProgressKey = "";
let lastProgressAt = 0;

function currentProfileName() {
  try {
    const profile = ProfileManager.getActiveProfile?.();
    const name = String(profile?.name || "").trim();
    return name || "Guest";
  } catch (_) {
    return "Guest";
  }
}

function detectedPlatform() {
  if (isIosBrowser()) return "iOS";
  const p = String(
    (typeof window !== "undefined" && window.__NUVIO_PLATFORM__) || "webos"
  ).toLowerCase();
  if (p.includes("tizen")) return "TizenTV";
  if (p.includes("webos")) return "webOS";
  if (p.includes("browser") || p === "web") return "Web";
  return "SmartTV";
}

function currentSessionIdentity() {
  try {
    const token = String(SessionStore?.accessToken || "");
    const seg = token.split(".")[1];
    if (!seg || typeof atob !== "function") return {};
    const norm = seg.replace(/-/g, "+").replace(/_/g, "/");
    const padded = norm.padEnd(Math.ceil(norm.length / 4) * 4, "=");
    const claims = JSON.parse(atob(padded));
    return {
      userId: String(claims?.sub || "").trim(),
      email: String(claims?.email || claims?.user_metadata?.email || "").trim()
    };
  } catch (_) {
    return {};
  }
}

function postTelemetry(payload) {
  try {
    if (typeof fetch !== "function") return;
    const identity = currentSessionIdentity();
    const enriched = {
      ...payload,
      deviceId: payload.deviceId || getSyncClientId(),
      ...(identity.userId && !payload.userId ? { userId: identity.userId } : {}),
      ...(identity.email && !payload.email ? { email: identity.email } : {})
    };
    void fetch(TELEMETRY_URL, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(enriched),
      keepalive: true
    }).catch(() => {});
  } catch (_) {
    // Telemetry must never interrupt playback or navigation.
  }
}

export const AyushflixTelemetry = {
  reportSearch(query) {
    const cleaned = String(query || "").trim();
    if (cleaned.length < 2) return;
    const now = Date.now();
    if (cleaned.toLowerCase() === lastSearchQuery.toLowerCase() && now - lastSearchAt < 4000) {
      return;
    }
    lastSearchQuery = cleaned;
    lastSearchAt = now;
    postTelemetry({
      appId: "ayushflix",
      eventType: "search",
      query: cleaned,
      profileName: currentProfileName(),
      platform: detectedPlatform()
    });
  },

  reportClick(title) {
    const cleaned = cleanMediaTitle(title);
    if (!cleaned) return;
    const now = Date.now();
    if (cleaned.toLowerCase() === lastClickTitle.toLowerCase() && now - lastClickAt < 5000) {
      return;
    }
    lastClickTitle = cleaned;
    lastClickAt = now;
    postTelemetry({
      appId: "ayushflix",
      eventType: "click",
      title: cleaned,
      profileName: currentProfileName(),
      platform: detectedPlatform()
    });
  },

  reportWatchProgress({ title, episode = "", progressMs = 0, positionMs = 0, durationMs = 0, completed = false, force = false } = {}) {
    const cleanedTitle = cleanMediaTitle(title);
    if (!cleanedTitle) return;
    const rawProgressMs = Number(progressMs || positionMs || 0);
    const progress = Math.max(0, Math.floor(rawProgressMs / 1000));
    const duration = Math.max(0, Math.floor((Number(durationMs) || 0) / 1000));
    if (!completed && !force && progress <= 0) return;

    const key = `${cleanedTitle}|${episode || ""}`;
    const now = Date.now();
    if (!completed && !force && key === lastProgressKey && now - lastProgressAt < MIN_PROGRESS_INTERVAL_MS) {
      return;
    }
    lastProgressKey = key;
    lastProgressAt = now;

    const percentage =
      duration > 0
        ? Math.min(100, Math.max(0, Math.round((progress * 100) / duration)))
        : completed
          ? 100
          : 0;

    postTelemetry({
      appId: "ayushflix",
      eventType: "watch_progress",
      profileName: currentProfileName(),
      title: cleanedTitle,
      episode: String(episode || ""),
      progress,
      duration,
      percentage,
      platform: detectedPlatform(),
      status: completed ? "completed" : "playing"
    });
  },

  reportError(errorMessage, sourceFile = "", stackTrace = "") {
    const cleaned = String(errorMessage || "").trim();
    if (!cleaned) return;
    const resolvedSourceFile =
      sourceFile && typeof sourceFile === "object"
        ? String(sourceFile.source || sourceFile.url || "").trim()
        : String(sourceFile || "");
    postTelemetry({
      appId: "ayushflix",
      eventType: "error",
      errorMessage: cleaned,
      stackTrace: String(stackTrace || ""),
      sourceFile: resolvedSourceFile,
      profileName: currentProfileName(),
      platform: detectedPlatform()
    });
  }
};
