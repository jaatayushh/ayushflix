export const ADMIN_ANN_STATE_KEY = "ayushflix_admin_ann_state_v1";
export const DEFAULT_ACCENT_COLOR = "#E50914";

const ALLOWED_KINDS = new Set(["popup", "notification", "both"]);
const ALLOWED_DISPLAY_MODES = new Set(["once", "daily", "always"]);
const ALLOWED_ACTION_TYPES = new Set(["url", "dismiss", "share"]);
const DAY_MS = 24 * 60 * 60 * 1000;

function clampInt(value, fallback, min, max) {
  const num = Number(value);
  if (!Number.isFinite(num)) return fallback;
  return Math.min(max, Math.max(min, Math.round(num)));
}

export function normalizeAccentColor(raw) {
  const val = String(raw || "").trim();
  return /^#[0-9a-f]{6}$/i.test(val) ? val.toUpperCase() : DEFAULT_ACCENT_COLOR;
}

export function sanitizeAnnouncementUrl(raw) {
  const val = String(raw || "").trim();
  if (!val) return "";
  if (/^(javascript|data|vbscript|file):/i.test(val)) return "";
  try {
    const parsed = new URL(val);
    const proto = parsed.protocol.toLowerCase();
    if (proto === "http:" || proto === "https:" || proto === "mailto:" || proto === "tg:" || proto === "ayushflix:") {
      return parsed.toString();
    }
    return "";
  } catch (_) {
    return "";
  }
}

function sanitizeImageUrl(raw) {
  const safe = sanitizeAnnouncementUrl(raw);
  if (!safe) return "";
  return /^https?:\/\//i.test(safe) ? safe : "";
}

export function normalizeAnnouncement(raw) {
  if (!raw || typeof raw !== "object") return null;
  const id = String(raw.id || "").trim();
  const title = String(raw.title || "").trim();
  const message = String(raw.message || "").trim();
  if (!id || !title || !message) return null;

  const kindRaw = String(raw.kind || "popup").trim().toLowerCase();
  const kind = ALLOWED_KINDS.has(kindRaw) ? kindRaw : "popup";

  let displayModeRaw = String(raw.displayMode || "once").trim().toLowerCase();
  let displayMode = ALLOWED_DISPLAY_MODES.has(displayModeRaw) ? displayModeRaw : "once";

  const maxImpressions = raw.maxImpressions === undefined || raw.maxImpressions === null
    ? (displayMode === "once" ? 1 : 0)
    : clampInt(raw.maxImpressions, 1, 0, 100);
  if (maxImpressions > 1 && displayMode === "once") {
    displayMode = "always";
  }

  const targetPlatforms = Array.isArray(raw.targetPlatforms) && raw.targetPlatforms.length
    ? raw.targetPlatforms.map((p) => String(p || "").trim().toLowerCase()).filter(Boolean)
    : ["all"];

  const rawButtons = Array.isArray(raw.buttons) ? raw.buttons.slice(0, 3) : [];
  const buttons = [];
  for (let i = 0; i < rawButtons.length; i += 1) {
    const b = rawButtons[i] || {};
    const label = String(b.label || "").trim().slice(0, 42);
    if (!label) continue;
    const actionRaw = String(b.actionType || "dismiss").trim().toLowerCase();
    const actionType = ALLOWED_ACTION_TYPES.has(actionRaw) ? actionRaw : "dismiss";
    const url = actionType === "url" ? sanitizeAnnouncementUrl(b.url) : "";
    if (actionType === "url" && !url) continue;
    buttons.push({
      id: String(b.id || `btn_${i + 1}`),
      label,
      actionType,
      url,
      style: String(b.style || (i === 0 ? "primary" : "secondary")).toLowerCase() === "primary" ? "primary" : "secondary"
    });
  }
  if (buttons.length === 0) {
    buttons.push({
      id: "btn_1",
      label: "Got It",
      actionType: "dismiss",
      url: "",
      style: "primary"
    });
  }

  return {
    id,
    enabled: raw.enabled !== false,
    kind,
    badge: String(raw.badge || "").trim().slice(0, 30),
    title: title.slice(0, 120),
    message: message.slice(0, 800),
    imageUrl: sanitizeImageUrl(raw.imageUrl),
    accentColor: normalizeAccentColor(raw.accentColor),
    targetPlatforms: targetPlatforms.length ? targetPlatforms : ["all"],
    displayMode,
    maxImpressions,
    launchInterval: clampInt(raw.launchInterval, 1, 1, 50),
    startAfterLaunches: clampInt(raw.startAfterLaunches, 0, 0, 50),
    autoDismissSec: clampInt(raw.autoDismissSec, 0, 0, 300),
    dismissible: raw.dismissible !== false,
    showQrForLinks: raw.showQrForLinks !== false,
    buttons,
    expiresAt: Math.max(0, Number(raw.expiresAt || 0) || 0)
  };
}

export function readAnnouncementState(storage = globalThis.localStorage) {
  try {
    const raw = storage?.getItem(ADMIN_ANN_STATE_KEY);
    if (!raw) return { seenById: {} };
    const parsed = JSON.parse(raw);
    if (!parsed || typeof parsed !== "object") return { seenById: {} };
    const seenById = parsed.seenById && typeof parsed.seenById === "object" ? parsed.seenById : {};
    return { seenById };
  } catch (_) {
    return { seenById: {} };
  }
}

export function writeAnnouncementState(state, storage = globalThis.localStorage) {
  try {
    storage?.setItem(ADMIN_ANN_STATE_KEY, JSON.stringify(state || { seenById: {} }));
  } catch (_) {}
}

function cloneState(state) {
  const src = state && typeof state === "object" && state.seenById && typeof state.seenById === "object"
    ? state.seenById
    : {};
  const copy = {};
  const keys = Object.keys(src).slice(-20);
  for (const key of keys) {
    const e = src[key] || {};
    copy[key] = {
      shownCount: clampInt(e.shownCount, 0, 0, 10000),
      lastShownAt: Math.max(0, Number(e.lastShownAt || 0) || 0),
      launchCount: clampInt(e.launchCount, 0, 0, 100000)
    };
  }
  return { seenById: copy };
}

export function evaluateAnnouncementDecision(
  rawAnnouncement,
  { platform = "webtv", subPlatform = "", state = null, nowMs = Date.now() } = {}
) {
  const nextState = cloneState(state);
  const ann = normalizeAnnouncement(rawAnnouncement);
  if (!ann || !ann.enabled) {
    return { shouldShow: false, reason: "disabled", announcement: ann, nextState };
  }
  if (ann.expiresAt > 0 && nowMs >= ann.expiresAt) {
    return { shouldShow: false, reason: "expired", announcement: ann, nextState };
  }
  const targetSet = new Set(ann.targetPlatforms);
  const p = String(platform || "webtv").toLowerCase();
  const sp = String(subPlatform || "").toLowerCase();
  if (!targetSet.has("all") && !targetSet.has(p) && (!sp || !targetSet.has(sp))) {
    return { shouldShow: false, reason: "platform_mismatch", announcement: ann, nextState };
  }

  const prev = nextState.seenById[ann.id] || { shownCount: 0, lastShownAt: 0, launchCount: 0 };
  const launchCount = prev.launchCount + 1;
  const updatedEntry = { ...prev, launchCount };
  nextState.seenById[ann.id] = updatedEntry;

  const effectiveMax = ann.maxImpressions > 0 ? ann.maxImpressions : (ann.displayMode === "once" ? 1 : 0);
  if (effectiveMax > 0 && prev.shownCount >= effectiveMax) {
    return { shouldShow: false, reason: "max_impressions", announcement: ann, nextState };
  }
  if (launchCount <= ann.startAfterLaunches) {
    return { shouldShow: false, reason: "before_start_launch", announcement: ann, nextState };
  }
  const launchOffset = launchCount - ann.startAfterLaunches - 1;
  if (ann.launchInterval > 1 && launchOffset % ann.launchInterval !== 0) {
    return { shouldShow: false, reason: "launch_interval_skip", announcement: ann, nextState };
  }
  if (ann.displayMode === "daily" && prev.lastShownAt > 0 && nowMs - prev.lastShownAt < DAY_MS) {
    return { shouldShow: false, reason: "daily_cooldown", announcement: ann, nextState };
  }

  updatedEntry.shownCount = prev.shownCount + 1;
  updatedEntry.lastShownAt = nowMs;
  nextState.seenById[ann.id] = updatedEntry;

  return {
    shouldShow: true,
    reason: "matched",
    announcement: ann,
    nextState,
    showPopup: ann.kind === "popup" || ann.kind === "both",
    showNotification: ann.kind === "notification" || ann.kind === "both"
  };
}
