import { SUPABASE_ANON_KEY, SUPABASE_URL } from "../../config.js";
import { getSyncClientId } from "../sync/syncClientIdentity.js";
import {
  evaluateAnnouncementDecision,
  readAnnouncementState,
  writeAnnouncementState
} from "./adminAnnouncement.js";

export const FIREBASE_RTDB_BASE_URL = "https://movieauth-46600-default-rtdb.firebaseio.com";
export const FIREBASE_NAMESPACE = "ayushflix_v3";
export const FIREBASE_PROJECT_ID = "movieauth-46600";
export const FIREBASE_WEB_API_KEY = "AIzaSyC3_PQOTM1nKWBSwGeUclofBKIVYfx2E6A";
export const FIRESTORE_KV_BASE = `https://firestore.googleapis.com/v1/projects/${FIREBASE_PROJECT_ID}/databases/(default)/documents/ayushflix_kv`;
export const FIRESTORE_DOCS_BASE = `https://firestore.googleapis.com/v1/projects/${FIREBASE_PROJECT_ID}/databases/(default)/documents`;
export const IDENTITY_TOOLKIT_BASE = "https://identitytoolkit.googleapis.com/v1";
export const SECURE_TOKEN_BASE = "https://securetoken.googleapis.com/v1";
export const KOFI_URL = "https://ko-fi.com/jaatayushh";
export const RELEASE_URL = "https://github.com/jaatayushh/ayushflix/releases/latest";
export const DEVICE_LINK_URL = "https://ayushflix-admin-panel.vercel.app/link";

const LAUNCH_COUNT_KEY = "ayushflix_launch_count";
const DONOR_SUPPRESSED_KEY = "ayushflix_donor_suppressed";
const ORIGINAL_FETCH = typeof globalThis.fetch === "function" ? globalThis.fetch : null;

let activeSessionUserId = null;
let activeSessionEmail = null;
let hasCheckedLaunchThisSession = false;
let hasCheckedAnnouncementThisSession = false;

function utf8ToBytes(str) {
  const input = String(str ?? "");
  const out = [];
  for (let i = 0; i < input.length; i += 1) {
    let code = input.charCodeAt(i);
    if (code < 0x80) {
      out.push(code);
    } else if (code < 0x800) {
      out.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
    } else if (code >= 0xd800 && code <= 0xdbff && i + 1 < input.length) {
      const next = input.charCodeAt(i + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        const cp = 0x10000 + ((code - 0xd800) << 10) + (next - 0xdc00);
        out.push(
          0xf0 | (cp >> 18),
          0x80 | ((cp >> 12) & 0x3f),
          0x80 | ((cp >> 6) & 0x3f),
          0x80 | (cp & 0x3f)
        );
        i += 1;
      }
    } else {
      out.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
    }
  }
  return out;
}

function bytesToUtf8(bytes) {
  let out = "";
  let i = 0;
  while (i < bytes.length) {
    const b0 = bytes[i++];
    if (b0 < 0x80) {
      out += String.fromCharCode(b0);
    } else if ((b0 & 0xe0) === 0xc0 && i < bytes.length) {
      const b1 = bytes[i++];
      out += String.fromCharCode(((b0 & 0x1f) << 6) | (b1 & 0x3f));
    } else if ((b0 & 0xf0) === 0xe0 && i + 1 < bytes.length) {
      const b1 = bytes[i++];
      const b2 = bytes[i++];
      out += String.fromCharCode(((b0 & 0x0f) << 12) | ((b1 & 0x3f) << 6) | (b2 & 0x3f));
    } else if ((b0 & 0xf8) === 0xf0 && i + 2 < bytes.length) {
      const b1 = bytes[i++];
      const b2 = bytes[i++];
      const b3 = bytes[i++];
      const cp = ((b0 & 0x07) << 18) | ((b1 & 0x3f) << 12) | ((b2 & 0x3f) << 6) | (b3 & 0x3f);
      const offset = cp - 0x10000;
      out += String.fromCharCode(0xd800 + (offset >> 10), 0xdc00 + (offset & 0x3ff));
    }
  }
  return out;
}

const SHA256_K = [
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
];

function rotr(value, shift) {
  return (value >>> shift) | (value << (32 - shift));
}

export function sha256Hex(input) {
  const bytes = utf8ToBytes(input);
  const h = [
    0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
    0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19
  ];
  const bitLen = bytes.length * 8;
  const totalLen = Math.ceil((bytes.length + 9) / 64) * 64;
  const padded = new Uint8Array(totalLen);
  padded.set(bytes);
  padded[bytes.length] = 0x80;
  const high = Math.floor(bitLen / 0x100000000);
  const low = bitLen >>> 0;
  padded[totalLen - 8] = (high >>> 24) & 0xff;
  padded[totalLen - 7] = (high >>> 16) & 0xff;
  padded[totalLen - 6] = (high >>> 8) & 0xff;
  padded[totalLen - 5] = high & 0xff;
  padded[totalLen - 4] = (low >>> 24) & 0xff;
  padded[totalLen - 3] = (low >>> 16) & 0xff;
  padded[totalLen - 2] = (low >>> 8) & 0xff;
  padded[totalLen - 1] = low & 0xff;

  const w = new Int32Array(64);
  for (let offset = 0; offset < totalLen; offset += 64) {
    for (let i = 0; i < 16; i += 1) {
      const j = offset + i * 4;
      w[i] = (padded[j] << 24) | (padded[j + 1] << 16) | (padded[j + 2] << 8) | padded[j + 3];
    }
    for (let i = 16; i < 64; i += 1) {
      const s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >>> 3);
      const s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >>> 10);
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) | 0;
    }
    let [a, b, c, d, e, f, g, hh] = h;
    for (let i = 0; i < 64; i += 1) {
      const S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
      const ch = (e & f) ^ (~e & g);
      const temp1 = (hh + S1 + ch + SHA256_K[i] + w[i]) | 0;
      const S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
      const maj = (a & b) ^ (a & c) ^ (b & c);
      const temp2 = (S0 + maj) | 0;
      hh = g;
      g = f;
      f = e;
      e = (d + temp1) | 0;
      d = c;
      c = b;
      b = a;
      a = (temp1 + temp2) | 0;
    }
    h[0] = (h[0] + a) | 0;
    h[1] = (h[1] + b) | 0;
    h[2] = (h[2] + c) | 0;
    h[3] = (h[3] + d) | 0;
    h[4] = (h[4] + e) | 0;
    h[5] = (h[5] + f) | 0;
    h[6] = (h[6] + g) | 0;
    h[7] = (h[7] + hh) | 0;
  }

  return h.map((v) => (v >>> 0).toString(16).padStart(8, "0")).join("");
}

const B64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

function base64UrlEncodeBytes(bytes) {
  let out = "";
  let i = 0;
  while (i < bytes.length) {
    const b0 = bytes[i++] & 0xff;
    const hasB1 = i < bytes.length;
    const b1 = hasB1 ? bytes[i++] & 0xff : 0;
    const hasB2 = i < bytes.length;
    const b2 = hasB2 ? bytes[i++] & 0xff : 0;
    out += B64URL[b0 >>> 2];
    out += B64URL[((b0 & 0x03) << 4) | (b1 >>> 4)];
    if (hasB1) out += B64URL[((b1 & 0x0f) << 2) | (b2 >>> 6)];
    if (hasB2) out += B64URL[b2 & 0x3f];
  }
  return out;
}

function base64UrlDecodeBytes(text) {
  const clean = String(text || "").replace(/=+$/, "");
  const out = [];
  let buffer = 0;
  let bits = 0;
  for (let i = 0; i < clean.length; i += 1) {
    let ch = clean[i];
    if (ch === "+") ch = "-";
    if (ch === "/") ch = "_";
    const val = B64URL.indexOf(ch);
    if (val < 0) continue;
    buffer = (buffer << 6) | val;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      out.push((buffer >>> bits) & 0xff);
    }
  }
  return out;
}

function generateRandomHex(byteCount) {
  const bytes = new Uint8Array(byteCount);
  if (globalThis.crypto?.getRandomValues) {
    globalThis.crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < bytes.length; i += 1) {
      bytes[i] = Math.floor(Math.random() * 256);
    }
  }
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

function generateUuidV4() {
  const h = generateRandomHex(16);
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-4${h.slice(13, 16)}-a${h.slice(17, 20)}-${h.slice(20, 32)}`;
}

function generatePartyCode() {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  let out = "";
  for (let i = 0; i < 6; i += 1) {
    out += alphabet[Math.floor(Math.random() * alphabet.length)];
  }
  return out;
}

function sanitizeSegment(raw) {
  const cleaned = String(raw ?? "").trim().replace(/[^A-Za-z0-9_-]/g, "_");
  return cleaned || "default";
}

function profileKey(value) {
  const num = Number.parseInt(value, 10);
  return String(Number.isFinite(num) && num >= 1 ? num : 1);
}

function watchedKey(contentId, season, episode) {
  return sha256Hex(`${contentId ?? ""}:${season ?? ""}:${episode ?? ""}`);
}

const LEAF_ONLY_ROOTS = new Set([
  "tv_logins",
  "tv_login_user_codes",
  "sync_codes",
  "supporters",
  "watch_party_codes",
  "legacy_accounts",
  "legacy_sessions",
  "uid_map"
]);

function cleanKvPath(path) {
  return String(path || "").replace(/^\/+|\/+$/g, "");
}

function kvDocId(path) {
  return cleanKvPath(path).replace(/\//g, "~");
}

function kvFields(path, data) {
  const clean = cleanKvPath(path);
  const parts = clean.split("/").filter(Boolean);
  const root = parts[0] || "";
  const scope = parts.length >= 2 ? `${parts[0]}/${parts[1]}` : clean;
  return {
    path: { stringValue: clean },
    root: { stringValue: root },
    scope: { stringValue: scope },
    valueJson: { stringValue: JSON.stringify(data) },
    updatedAt: { integerValue: String(Date.now()) }
  };
}

async function firestoreGetDoc(path) {
  const clean = cleanKvPath(path);
  if (!clean) return null;
  const res = await fetch(`${FIRESTORE_KV_BASE}/${encodeURIComponent(kvDocId(clean))}?key=${FIREBASE_WEB_API_KEY}`, {
    method: "GET",
    headers: { Accept: "application/json" }
  });
  if (res.status === 404) return null;
  if (!res.ok) {
    throw new Error(`Firestore GET ${clean} failed (${res.status})`);
  }
  const doc = await res.json().catch(() => null);
  const raw = doc?.fields?.valueJson?.stringValue;
  if (raw == null || raw === "") return null;
  try {
    return JSON.parse(raw);
  } catch (_) {
    return null;
  }
}

async function firestoreWriteDoc(path, data) {
  const clean = cleanKvPath(path);
  const res = await fetch(`${FIRESTORE_KV_BASE}/${encodeURIComponent(kvDocId(clean))}?key=${FIREBASE_WEB_API_KEY}`, {
    method: "PATCH",
    headers: { Accept: "application/json", "Content-Type": "application/json" },
    body: JSON.stringify({ fields: kvFields(clean, data) })
  });
  if (!res.ok) {
    throw new Error(`Firestore PUT ${clean} failed (${res.status})`);
  }
  return data;
}

async function firestoreDeleteDoc(path) {
  const clean = cleanKvPath(path);
  if (!clean) return;
  const res = await fetch(`${FIRESTORE_KV_BASE}/${encodeURIComponent(kvDocId(clean))}?key=${FIREBASE_WEB_API_KEY}`, {
    method: "DELETE",
    headers: { Accept: "application/json" }
  });
  if (!res.ok && res.status !== 404) {
    throw new Error(`Firestore DELETE ${clean} failed (${res.status})`);
  }
}

async function firestoreQueryField(fieldName, fieldValue) {
  const res = await fetch(`${FIRESTORE_DOCS_BASE}:runQuery?key=${FIREBASE_WEB_API_KEY}`, {
    method: "POST",
    headers: { Accept: "application/json", "Content-Type": "application/json" },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId: "ayushflix_kv" }],
        where: {
          fieldFilter: {
            field: { fieldPath: fieldName },
            op: "EQUAL",
            value: { stringValue: String(fieldValue) }
          }
        }
      }
    })
  });
  if (!res.ok) {
    throw new Error(`Firestore query ${fieldName}=${fieldValue} failed (${res.status})`);
  }
  const rows = await res.json().catch(() => []);
  if (!Array.isArray(rows)) return [];
  const docs = [];
  for (const row of rows) {
    const doc = row?.document;
    const p = doc?.fields?.path?.stringValue;
    const raw = doc?.fields?.valueJson?.stringValue;
    if (!p || raw == null) continue;
    try {
      docs.push({ path: p, value: JSON.parse(raw) });
    } catch (_) {}
  }
  return docs;
}

async function rtdbGet(path) {
  const clean = cleanKvPath(path);
  if (!clean) return null;
  const parts = clean.split("/").filter(Boolean);
  if (!(parts[0] === "watch_party" && parts.length === 2) && !(parts[0] === "users" && parts.length === 2)) {
    const direct = await firestoreGetDoc(clean);
    if (direct !== null) return direct;
    if (parts.length >= 2 && LEAF_ONLY_ROOTS.has(parts[0])) return null;
    if (parts[0] === "users" && parts.length >= 4 && parts[2] !== "profiles") return null;
    if (parts[0] === "users" && parts.length >= 5) return null;
  }

  const field = parts.length === 1 ? "root" : "scope";
  const val = parts.length === 1 ? parts[0] : `${parts[0]}/${parts[1]}`;
  const rows = await firestoreQueryField(field, val);
  const matching = rows
    .filter((r) => r.path === clean || r.path.startsWith(`${clean}/`))
    .sort((a, b) => a.path.split("/").length - b.path.split("/").length);
  if (matching.length === 0) return null;

  const exact = matching.find((r) => r.path === clean);
  if (matching.length === 1 && exact) return exact.value;

  const rootObj = {};
  for (const item of matching) {
    const rel = item.path === clean ? "" : item.path.slice(clean.length + 1);
    if (!rel || rel === "__meta") {
      if (item.value && typeof item.value === "object" && !Array.isArray(item.value)) {
        Object.assign(rootObj, item.value);
      }
      continue;
    }
    const segs = rel.split("/").filter(Boolean);
    let cursor = rootObj;
    for (let i = 0; i < segs.length - 1; i += 1) {
      const k = segs[i];
      if (!cursor[k] || typeof cursor[k] !== "object" || Array.isArray(cursor[k])) {
        cursor[k] = {};
      }
      cursor = cursor[k];
    }
    const leafKey = segs[segs.length - 1];
    if (leafKey === "__meta" && item.value && typeof item.value === "object" && !Array.isArray(item.value)) {
      Object.assign(cursor, item.value);
    } else if (
      cursor[leafKey] &&
      typeof cursor[leafKey] === "object" &&
      !Array.isArray(cursor[leafKey]) &&
      item.value &&
      typeof item.value === "object" &&
      !Array.isArray(item.value)
    ) {
      cursor[leafKey] = { ...cursor[leafKey], ...item.value };
    } else {
      cursor[leafKey] = item.value;
    }
  }
  return rootObj;
}

async function rtdbPut(path, data) {
  const clean = cleanKvPath(path);
  const parts = clean.split("/").filter(Boolean);
  if (parts[0] === "watch_party" && parts.length === 2 && data && typeof data === "object" && !Array.isArray(data)) {
    const meta = {};
    const ops = [];
    for (const [k, v] of Object.entries(data)) {
      if (k === "party") {
        ops.push(firestoreWriteDoc(`${clean}/party`, v));
      } else if (k === "members" && v && typeof v === "object") {
        for (const [mid, m] of Object.entries(v)) {
          ops.push(firestoreWriteDoc(`${clean}/members/${mid}`, m));
        }
      } else if (k === "messages" && v && typeof v === "object") {
        for (const [msgid, m] of Object.entries(v)) {
          ops.push(firestoreWriteDoc(`${clean}/messages/${msgid}`, m));
        }
      } else {
        meta[k] = v;
      }
    }
    if (Object.keys(meta).length > 0) ops.push(firestoreWriteDoc(`${clean}/__meta`, meta));
    await Promise.all(ops);
    return data;
  }
  return await firestoreWriteDoc(clean, data);
}

async function rtdbPatch(path, data) {
  const clean = cleanKvPath(path);
  const parts = clean.split("/").filter(Boolean);
  if (parts[0] === "watch_party" && parts.length === 2 && data && typeof data === "object" && !Array.isArray(data)) {
    const existingMeta = (await firestoreGetDoc(`${clean}/__meta`)) || {};
    const metaPatch = {};
    const ops = [];
    for (const [k, v] of Object.entries(data)) {
      if (k === "party" && v && typeof v === "object") {
        ops.push(rtdbPatch(`${clean}/party`, v));
      } else {
        metaPatch[k] = v;
      }
    }
    if (Object.keys(metaPatch).length > 0) {
      ops.push(firestoreWriteDoc(`${clean}/__meta`, { ...existingMeta, ...metaPatch }));
    }
    await Promise.all(ops);
    return data;
  }
  const existing = await firestoreGetDoc(clean);
  const merged =
    existing && typeof existing === "object" && !Array.isArray(existing) && data && typeof data === "object" && !Array.isArray(data)
      ? { ...existing, ...data }
      : data;
  return await firestoreWriteDoc(clean, merged);
}

async function rtdbDelete(path) {
  const clean = cleanKvPath(path);
  if (!clean) return;
  const parts = clean.split("/").filter(Boolean);
  await firestoreDeleteDoc(clean);
  const mightHaveChildren =
    parts.length === 1 ||
    (parts[0] === "users" && parts.length === 2) ||
    (parts[0] === "watch_party" && (parts.length === 2 || (parts.length === 4 && parts[2] === "members")));
  if (!mightHaveChildren) return;
  const field = parts.length === 1 ? "root" : "scope";
  const val = parts.length === 1 ? parts[0] : `${parts[0]}/${parts[1]}`;
  const rows = await firestoreQueryField(field, val).catch(() => []);
  const toDelete = rows.filter((r) => r.path === clean || r.path.startsWith(`${clean}/`));
  await Promise.all(toDelete.map((r) => firestoreDeleteDoc(r.path).catch(() => {})));
}

function makeResponse(status, bodyObjOrText, headersMap = {}) {
  const bodyText =
    typeof bodyObjOrText === "string"
      ? bodyObjOrText
      : bodyObjOrText == null
        ? ""
        : JSON.stringify(bodyObjOrText);
  const normalizedHeaders = {
    "content-type": "application/json; charset=utf-8",
    ...Object.fromEntries(
      Object.entries(headersMap).map(([k, v]) => [String(k).toLowerCase(), String(v)])
    )
  };
  const createClone = () => ({
    ok: status >= 200 && status < 300,
    status,
    statusText: status >= 200 && status < 300 ? "OK" : "Error",
    headers: {
      get: (name) => normalizedHeaders[String(name || "").toLowerCase()] ?? null
    },
    text: async () => bodyText,
    json: async () => {
      const trimmed = bodyText.trim();
      return trimmed ? JSON.parse(trimmed) : null;
    },
    clone: createClone
  });
  return createClone();
}

function authError(message, code) {
  return {
    error: code,
    error_code: code,
    error_description: message,
    msg: message,
    message
  };
}

function jsonError(message, code = "P0001") {
  return { code, message, details: message };
}

function buildUserJson(userId, email) {
  const iso = new Date().toISOString();
  return {
    id: userId,
    aud: "authenticated",
    role: "authenticated",
    email: email || "",
    email_confirmed_at: iso,
    confirmed_at: iso,
    created_at: iso,
    updated_at: iso,
    app_metadata: { provider: "email", providers: ["email"] },
    user_metadata: { email: email || "" },
    identities: []
  };
}

function buildSupabaseJwt(userId, email, iat, exp) {
  const header = base64UrlEncodeBytes(utf8ToBytes(JSON.stringify({ alg: "HS256", typ: "JWT" })));
  const payload = base64UrlEncodeBytes(
    utf8ToBytes(
      JSON.stringify({
        sub: userId,
        email: email || "",
        aud: "authenticated",
        role: "authenticated",
        iat,
        exp
      })
    )
  );
  const sig = sha256Hex(`${header}.${payload}`).slice(0, 32);
  return `${header}.${payload}.${base64UrlEncodeBytes(utf8ToBytes(sig))}`;
}

function buildSessionResponse(userId, email, refreshToken, nowMs = Date.now(), accessToken = null, expiresInSeconds = 3600) {
  const iat = Math.max(1, Math.floor(nowMs / 1000));
  const expiresIn = Number(expiresInSeconds) > 0 ? Number(expiresInSeconds) : 3600;
  return {
    access_token: accessToken || buildSupabaseJwt(userId, email, iat, iat + expiresIn),
    token_type: "bearer",
    expires_in: expiresIn,
    expires_at: iat + expiresIn,
    refresh_token: refreshToken,
    user: buildUserJson(userId, email)
  };
}

async function firebaseAuthCall(endpoint, bodyObj) {
  const res = await fetch(`${IDENTITY_TOOLKIT_BASE}/${endpoint}?key=${FIREBASE_WEB_API_KEY}`, {
    method: "POST",
    headers: { Accept: "application/json", "Content-Type": "application/json" },
    body: JSON.stringify(bodyObj)
  });
  const text = await res.text();
  let data = {};
  try {
    data = text ? JSON.parse(text) : {};
  } catch (_) {}
  return { ok: res.ok, status: res.status, data };
}

async function firebaseTokenRefresh(refreshToken) {
  const body = `grant_type=refresh_token&refresh_token=${encodeURIComponent(String(refreshToken || ""))}`;
  const res = await fetch(`${SECURE_TOKEN_BASE}/token?key=${FIREBASE_WEB_API_KEY}`, {
    method: "POST",
    headers: { Accept: "application/json", "Content-Type": "application/x-www-form-urlencoded" },
    body
  });
  const text = await res.text();
  let data = {};
  try {
    data = text ? JSON.parse(text) : {};
  } catch (_) {}
  return { ok: res.ok, status: res.status, data };
}

function mapFirebaseAuthError(fbMessage, fallbackMsg) {
  const msg = String(fbMessage || "").trim();
  if (msg.includes("EMAIL_EXISTS")) {
    return { status: 422, code: "user_already_exists", message: "User already registered with this email." };
  }
  if (msg.includes("WEAK_PASSWORD")) {
    return { status: 400, code: "weak_password", message: "Password is too short (minimum 6 characters)." };
  }
  if (msg.includes("INVALID_EMAIL")) {
    return { status: 400, code: "validation_failed", message: "Invalid email address." };
  }
  if (msg.includes("INVALID_LOGIN_CREDENTIALS") || msg.includes("INVALID_PASSWORD") || msg.includes("EMAIL_NOT_FOUND")) {
    return { status: 400, code: "invalid_grant", message: "Invalid login credentials" };
  }
  if (msg.includes("USER_DISABLED")) {
    return { status: 403, code: "user_banned", message: "This account has been disabled." };
  }
  if (msg.includes("TOO_MANY_ATTEMPTS")) {
    return { status: 429, code: "over_request_rate_limit", message: "Too many attempts. Please wait a moment." };
  }
  return { status: 400, code: "invalid_grant", message: fallbackMsg || msg || "Authentication failed." };
}

function defaultProfileJson(userId, isoNow) {
  return {
    id: `${sanitizeSegment(userId)}_1`,
    user_id: userId,
    profile_index: 1,
    name: "Default",
    avatar_color_hex: "#1E88E5",
    uses_primary_addons: false,
    uses_primary_plugins: false,
    pin_enabled: false,
    created_at: isoNow,
    updated_at: isoNow
  };
}

function readHeadersMap(headers) {
  const map = {};
  if (!headers) return map;
  if (typeof headers.forEach === "function") {
    headers.forEach((value, key) => {
      map[String(key).toLowerCase()] = String(value);
    });
    return map;
  }
  Object.entries(headers).forEach(([key, value]) => {
    map[String(key).toLowerCase()] = String(value);
  });
  return map;
}

function resolveCallerSession(headersMap) {
  const authHeader = String(headersMap.authorization || "");
  const token = authHeader.replace(/^Bearer\s+/i, "").trim();
  if (token.split(".").length === 3) {
    try {
      const payloadSeg = token.split(".")[1];
      const claims = JSON.parse(bytesToUtf8(base64UrlDecodeBytes(payloadSeg)));
      if (claims?.sub) {
        return { userId: String(claims.sub), email: String(claims.email || "") };
      }
    } catch (_) {}
  }
  if (activeSessionUserId) {
    return { userId: activeSessionUserId, email: activeSessionEmail || "" };
  }
  return null;
}

function parseUrlParts(fullUrl) {
  const qIndex = fullUrl.indexOf("?");
  const withoutQuery = qIndex >= 0 ? fullUrl.slice(0, qIndex) : fullUrl;
  const queryString = qIndex >= 0 ? fullUrl.slice(qIndex + 1) : "";
  const afterProto = withoutQuery.includes("://") ? withoutQuery.split("://")[1] : withoutQuery;
  const slashIdx = afterProto.indexOf("/");
  const path = slashIdx >= 0 ? afterProto.slice(slashIdx) : "/";
  const query = {};
  if (queryString) {
    for (const part of queryString.split("&")) {
      const eq = part.indexOf("=");
      if (eq > 0) {
        query[decodeURIComponent(part.slice(0, eq))] = decodeURIComponent(part.slice(eq + 1));
      }
    }
  }
  return { path, query };
}

function sanitizePartyMember(memberObj) {
  return {
    id: memberObj?.id || "",
    display_name: memberObj?.display_name || "User",
    avatar_url: memberObj?.avatar_url ?? null,
    avatar_color: memberObj?.avatar_color ?? null
  };
}

function buildPartySnapshot(room, memberId, nowMs) {
  const party = room?.party || null;
  const membersMap = room?.members && typeof room.members === "object" ? room.members : {};
  const members = Object.values(membersMap).filter(Boolean).map(sanitizePartyMember);
  return {
    party,
    members,
    ...(memberId ? { member_id: memberId } : {}),
    server_time_ms: nowMs,
    ok: true
  };
}

async function resolveEffectiveOwnerId(userId) {
  const seg = sanitizeSegment(userId);
  const owner = await rtdbGet(`users/${seg}/effective_owner`);
  if (typeof owner === "string" && owner.trim()) return owner.trim();
  const mapped = await rtdbGet(`uid_map/${seg}`).catch(() => null);
  if (mapped && typeof mapped.ownerId === "string" && mapped.ownerId.trim()) {
    return mapped.ownerId.trim();
  }
  return userId;
}

function findPartyMemberEntry(membersMap, devId, callerUserId, allowCompanionDevice = false) {
  const devSeg = devId ? sanitizeSegment(devId) : "";
  return (
    Object.entries(membersMap || {}).find(([, m]) => {
      if (!m) return false;
      const memberUserId = m.user_id ? String(m.user_id) : "";
      const userMatches = !callerUserId || !memberUserId || memberUserId === callerUserId;
      if (!userMatches) return false;
      if (devId && m.device_id === devId) return true;
      if (
        allowCompanionDevice &&
        devSeg &&
        callerUserId &&
        memberUserId === callerUserId &&
        m.companion_devices &&
        m.companion_devices[devSeg] === true
      ) {
        return true;
      }
      return false;
    }) || null
  );
}

async function handleRpc(fn, params, caller) {
  const userId = caller?.userId || "";
  const email = caller?.email || "";
  const nowMs = Date.now();

  switch (fn) {
    case "watch_party_enabled":
      return makeResponse(200, true);
    case "watch_party_clock":
      return makeResponse(200, nowMs);
    case "watch_party_create": {
      if (!userId) return makeResponse(200, { error: "unauthorized" });
      const partyId = generateUuidV4();
      const code = generatePartyCode();
      const memberId = `m_${generateRandomHex(8)}`;
      const member = {
        id: memberId,
        user_id: userId,
        device_id: String(params.p_device_id || ""),
        display_name: String(params.p_display_name || "User"),
        avatar_url: params.p_avatar_url ?? null,
        avatar_color: params.p_avatar_color ?? null,
        ...(params.p_profile_index != null ? { profile_index: params.p_profile_index } : {}),
        last_seen: nowMs
      };
      const room = {
        party: {
          id: partyId,
          code,
          host_member_id: memberId,
          host_user_id: userId,
          host_only: false,
          max_members: 10,
          media: params.p_media ?? null,
          playback: params.p_playback ?? null,
          updated_at: nowMs
        },
        ended: false,
        members: { [memberId]: member },
        updated_at: nowMs
      };
      await rtdbPut(`watch_party/${sanitizeSegment(partyId)}`, room);
      await rtdbPut(`watch_party_codes/${code}`, { partyId, updated_at: nowMs });
      return makeResponse(200, buildPartySnapshot(room, memberId, nowMs));
    }
    case "watch_party_join": {
      if (!userId) return makeResponse(200, { error: "unauthorized" });
      const rawCode = String(params.p_code || "")
        .toUpperCase()
        .replace(/[^A-Z0-9]/g, "");
      const codeEntry = await rtdbGet(`watch_party_codes/${rawCode}`);
      if (!codeEntry?.partyId) return makeResponse(200, { error: "party_not_found" });
      const pid = sanitizeSegment(codeEntry.partyId);
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room) return makeResponse(200, { error: "party_not_found" });
      if (room.ended) return makeResponse(200, { error: "party_ended" });
      const devId = String(params.p_device_id || "");
      const existingMembers = room.members || {};
      const existingEntry = findPartyMemberEntry(existingMembers, devId, userId);
      const maxMembers = Number(room.party?.max_members || 10);
      if (!existingEntry && Object.keys(existingMembers).length >= maxMembers) {
        return makeResponse(200, { error: "party_full" });
      }
      const memberId = existingEntry ? existingEntry[0] : `m_${generateRandomHex(8)}`;
      const member = {
        id: memberId,
        user_id: userId,
        device_id: devId,
        display_name: String(params.p_display_name || "User"),
        avatar_url: params.p_avatar_url ?? null,
        avatar_color: params.p_avatar_color ?? null,
        ...(params.p_profile_index != null ? { profile_index: params.p_profile_index } : {}),
        ...(existingEntry?.[1]?.presence ? { presence: existingEntry[1].presence } : {}),
        last_seen: nowMs
      };
      await rtdbPut(`watch_party/${pid}/members/${sanitizeSegment(memberId)}`, member);
      const refreshed = (await rtdbGet(`watch_party/${pid}`)) || room;
      return makeResponse(200, buildPartySnapshot(refreshed, memberId, nowMs));
    }
    case "watch_party_link_profile": {
      if (!userId) return makeResponse(200, { error: "party_not_found" });
      const targetMemberId = params.p_member_id || null;
      const devId = String(params.p_device_id || "");
      const profileIndex = Number(params.p_profile_index || 1);
      const all = (await rtdbGet("watch_party")) || {};
      for (const [partyId, room] of Object.entries(all)) {
        if (!room || room.ended) continue;
        const matched = Object.entries(room.members || {}).find(([id, m]) => {
          if (!m || String(m.user_id || "") !== userId) return false;
          if (targetMemberId) return id === targetMemberId;
          return Number(m.profile_index) === profileIndex && (!devId || m.device_id !== devId);
        });
        if (matched) {
          if (devId) {
            await rtdbPut(
              `watch_party/${sanitizeSegment(partyId)}/members/${sanitizeSegment(matched[0])}/companion_devices/${sanitizeSegment(devId)}`,
              true
            ).catch(() => {});
          }
          return makeResponse(200, buildPartySnapshot(room, matched[0], nowMs));
        }
      }
      return makeResponse(200, { error: "party_not_found" });
    }
    case "watch_party_preview": {
      const rawCode = String(params.p_code || "")
        .toUpperCase()
        .replace(/[^A-Z0-9]/g, "");
      const codeEntry = await rtdbGet(`watch_party_codes/${rawCode}`);
      if (!codeEntry?.partyId) return makeResponse(200, { error: "party_not_found" });
      const room = await rtdbGet(`watch_party/${sanitizeSegment(codeEntry.partyId)}`);
      if (!room) return makeResponse(200, { error: "party_not_found" });
      if (room.ended) return makeResponse(200, { error: "party_ended" });
      const membersMap = room.members || {};
      const host = room.party?.host_member_id ? membersMap[room.party.host_member_id] : null;
      return makeResponse(200, {
        media: room.party?.media ?? null,
        ...(host ? { host: sanitizePartyMember(host) } : {}),
        members: Object.keys(membersMap).length,
        max_members: room.party?.max_members || 10
      });
    }
    case "watch_party_heartbeat": {
      const pid = sanitizeSegment(params.p_party_id || "");
      const devId = String(params.p_device_id || "");
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room || room.ended) return makeResponse(200, { error: "party_ended" });
      const entry = findPartyMemberEntry(room.members, devId, userId);
      if (!entry) return makeResponse(200, { error: "not_member" });
      await rtdbPatch(`watch_party/${pid}/members/${sanitizeSegment(entry[0])}`, {
        last_seen: nowMs
      });
      return makeResponse(200, buildPartySnapshot(room, entry[0], nowMs));
    }
    case "watch_party_update": {
      const pid = sanitizeSegment(params.p_party_id || "");
      const devId = String(params.p_device_id || "");
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room || room.ended) return makeResponse(200, { error: "party_ended" });
      const callerEntry = findPartyMemberEntry(room.members, devId, userId);
      if (!callerEntry) return makeResponse(200, { error: "not_member" });
      const isHost = callerEntry[0] === room.party?.host_member_id;
      const hostOnly = Boolean(room.party?.host_only);
      const patch = { updated_at: nowMs };
      if (isHost && params.p_media !== undefined && params.p_media !== null) patch.media = params.p_media;
      if ((!hostOnly || isHost) && params.p_playback !== undefined && params.p_playback !== null)
        patch.playback = params.p_playback;
      await rtdbPatch(`watch_party/${pid}/party`, patch);
      const refreshed = (await rtdbGet(`watch_party/${pid}`)) || room;
      const entry = findPartyMemberEntry(refreshed.members, devId, userId);
      return makeResponse(200, buildPartySnapshot(refreshed, entry?.[0] || null, nowMs));
    }
    case "watch_party_leave": {
      const pid = sanitizeSegment(params.p_party_id || "");
      const devId = String(params.p_device_id || "");
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room) return makeResponse(200, { ok: true });
      const members = room.members || {};
      const entry = findPartyMemberEntry(members, devId, userId);
      if (entry) {
        const leavingId = entry[0];
        await rtdbDelete(`watch_party/${pid}/members/${sanitizeSegment(leavingId)}`);
        if (room.party?.host_member_id === leavingId) {
          const nextHost = Object.keys(members).find((k) => k !== leavingId);
          if (nextHost) {
            await rtdbPatch(`watch_party/${pid}/party`, { host_member_id: nextHost });
          } else {
            await rtdbPatch(`watch_party/${pid}`, { ended: true });
            if (room.party?.code) {
              await rtdbDelete(`watch_party_codes/${sanitizeSegment(room.party.code)}`);
            }
          }
        }
      }
      return makeResponse(200, { ok: true });
    }
    case "watch_party_end": {
      const pid = sanitizeSegment(params.p_party_id || "");
      const devId = String(params.p_device_id || "");
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room) return makeResponse(200, { ok: true });
      const callerEntry = findPartyMemberEntry(room.members, devId, userId);
      if (callerEntry?.[0] !== room.party?.host_member_id) {
        return makeResponse(200, { error: "not_host" });
      }
      await rtdbPatch(`watch_party/${pid}`, { ended: true, updated_at: nowMs });
      if (room?.party?.code) {
        await rtdbDelete(`watch_party_codes/${sanitizeSegment(room.party.code)}`);
      }
      return makeResponse(200, { ok: true });
    }
    case "watch_party_set_host_only": {
      const pid = sanitizeSegment(params.p_party_id || "");
      const devId = String(params.p_device_id || "");
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room || room.ended) return makeResponse(200, { error: "party_ended" });
      const callerEntry = findPartyMemberEntry(room.members, devId, userId);
      if (!callerEntry) return makeResponse(200, { error: "not_member" });
      if (callerEntry[0] !== room.party?.host_member_id) {
        return makeResponse(200, { error: "not_host" });
      }
      await rtdbPatch(`watch_party/${pid}/party`, {
        host_only: Boolean(params.p_host_only),
        updated_at: nowMs
      });
      const refreshed = await rtdbGet(`watch_party/${pid}`);
      if (!refreshed) return makeResponse(200, { error: "party_ended" });
      return makeResponse(200, buildPartySnapshot(refreshed, callerEntry[0], nowMs));
    }
    case "watch_party_remove_member": {
      const pid = sanitizeSegment(params.p_party_id || "");
      const devId = String(params.p_device_id || "");
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room || room.ended) return makeResponse(200, { error: "party_ended" });
      const callerEntry = findPartyMemberEntry(room.members, devId, userId);
      if (!callerEntry) return makeResponse(200, { error: "not_member" });
      if (callerEntry[0] !== room.party?.host_member_id) {
        return makeResponse(200, { error: "not_host" });
      }
      if (params.p_member_id && params.p_member_id !== room.party?.host_member_id) {
        await rtdbDelete(`watch_party/${pid}/members/${sanitizeSegment(params.p_member_id)}`);
      }
      const refreshed = await rtdbGet(`watch_party/${pid}`);
      if (!refreshed) return makeResponse(200, { error: "party_ended" });
      return makeResponse(200, buildPartySnapshot(refreshed, callerEntry[0], nowMs));
    }
    case "watch_party_send_message": {
      const pid = sanitizeSegment(params.p_party_id || "");
      const devId = String(params.p_device_id || "");
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room || room.ended) return makeResponse(200, { error: "party_ended" });
      const entry = findPartyMemberEntry(room.members, devId, userId, true);
      if (!entry) return makeResponse(200, { error: "not_member" });
      const msgId = nowMs * 100 + Math.floor(Math.random() * 90) + 10;
      const msg = {
        id: msgId,
        member_id: entry[0],
        name: entry[1]?.display_name || "Guest",
        avatar_url: entry[1]?.avatar_url ?? null,
        avatar_color: entry[1]?.avatar_color ?? null,
        body: String(params.p_body || ""),
        client_id: String(params.p_client_id || ""),
        sent_at: nowMs,
        mine: false
      };
      await rtdbPut(`watch_party/${pid}/messages/${msgId}`, msg);
      return makeResponse(200, { message: { ...msg, mine: true } });
    }
    case "watch_party_list_messages": {
      const pid = sanitizeSegment(params.p_party_id || "");
      const devId = String(params.p_device_id || "");
      const after = Number(params.p_after || 0);
      const room = await rtdbGet(`watch_party/${pid}`);
      if (!room) return makeResponse(200, { messages: [] });
      const selfEntry = findPartyMemberEntry(room.members, devId, userId, true);
      const selfId = selfEntry?.[0] || null;
      const messages = Object.values(room.messages || {})
        .filter((m) => m && Number(m.id || 0) > after)
        .sort((a, b) => Number(a.id || 0) - Number(b.id || 0))
        .map((m) => ({ ...m, mine: Boolean(selfId && m.member_id === selfId) }));
      return makeResponse(200, { messages });
    }

    case "start_device_login_session":
    case "start_tv_login_session": {
      const deviceCode = generateRandomHex(12);
      const userCode = generatePartyCode();
      const expiresMs = nowMs + 10 * 60 * 1000;
      const redirectBase = String(params.p_redirect_base_url || "").replace(/\/+$/, "") || DEVICE_LINK_URL;
      const verifyUrl = `${redirectBase}?code=${userCode}`;
      const record = {
        device_code: deviceCode,
        user_code: userCode,
        device_nonce: String(params.p_device_nonce || ""),
        device_name: String(params.p_device_name || "Smart TV"),
        device_type: String(params.p_device_type || "tv"),
        status: "pending",
        created_at_ms: nowMs,
        expires_at_ms: expiresMs
      };
      await rtdbPut(`tv_logins/${sanitizeSegment(deviceCode)}`, record);
      await rtdbPut(`tv_login_user_codes/${sanitizeSegment(userCode)}`, record);
      return makeResponse(200, [
        {
          device_code: deviceCode,
          user_code: userCode,
          code: userCode,
          web_url: verifyUrl,
          verification_uri: redirectBase,
          verification_uri_complete: verifyUrl,
          expires_at: new Date(expiresMs).toISOString(),
          poll_interval_seconds: 3,
          legacy: false
        }
      ]);
    }
    case "poll_tv_login_session": {
      const code = String(params.p_code || "").trim();
      const record =
        (await rtdbGet(`tv_logins/${sanitizeSegment(code)}`)) ||
        (await rtdbGet(`tv_login_user_codes/${sanitizeSegment(code.toUpperCase())}`));
      const expiresMs = Number(record?.expires_at_ms || 0);
      let status = "pending";
      if (!record || (expiresMs > 0 && nowMs > expiresMs)) {
        status = "expired";
      } else {
        status = String(record.status || "pending");
      }
      return makeResponse(200, [
        {
          status,
          ...(expiresMs > 0 ? { expires_at: new Date(expiresMs).toISOString() } : {}),
          poll_interval_seconds: 3
        }
      ]);
    }

    case "get_avatar_catalog":
    case "get_member_profile_avatar_catalog":
    case "get_member_profile_background_catalog":
    case "get_my_member_access":
    case "get_my_membership_overview":
      return makeResponse(200, []);

    default: {
      if (!userId) {
        return makeResponse(401, jsonError("Not authenticated", "401"));
      }
      const ownerId = await resolveEffectiveOwnerId(userId);
      const ownerSeg = sanitizeSegment(ownerId);

      switch (fn) {
        case "get_sync_owner":
          return makeResponse(200, ownerId);
        case "get_sync_overview": {
          const root = (await rtdbGet(`users/${ownerSeg}`)) || {};
          const items = Array.isArray(root.profiles?.items) ? root.profiles.items : [];
          const profilesMap = {};
          items.forEach((p) => {
            if (!p) return;
            const idx = String(p.profile_index ?? 1);
            profilesMap[idx] = {
              name: p.name || `Profile ${idx}`,
              color: p.avatar_color_hex || "#1E88E5"
            };
          });
          const countMap = (node) => {
            const container = root[node];
            if (!container || typeof container !== "object") return {};
            const out = {};
            for (const [pid, val] of Object.entries(container)) {
              if (Array.isArray(val)) out[pid] = val.length;
              else if (val && typeof val === "object") {
                out[pid] = Object.values(val).filter((x) => x && x.deleted !== true).length;
              }
            }
            return out;
          };
          return makeResponse(200, {
            addons: countMap("addons"),
            plugins: countMap("plugins"),
            library_items: countMap("library"),
            watch_progress: countMap("progress"),
            watched_items: countMap("watched"),
            profiles: profilesMap
          });
        }
        case "register_current_device": {
          const devId = sanitizeSegment(userId);
          const obj = {
            id: devId,
            owner_id: ownerSeg,
            device_user_id: userId,
            device_name: params.p_device_name || "Smart TV",
            linked_at: new Date().toISOString()
          };
          await rtdbPut(`users/${ownerSeg}/linked_devices/${devId}`, obj);
          return makeResponse(200, obj);
        }
        case "unlink_device": {
          if (params.p_device_user_id) {
            await rtdbDelete(
              `users/${ownerSeg}/linked_devices/${sanitizeSegment(params.p_device_user_id)}`
            );
          }
          return makeResponse(200, []);
        }
        case "generate_sync_code":
        case "get_sync_code": {
          const pin = String(params.p_pin || "");
          const existing = await rtdbGet(`users/${ownerSeg}/sync_code`);
          let code =
            existing && (!pin || existing.pin === pin) ? String(existing.code || "") : "";
          if (!code && fn === "generate_sync_code") {
            code = generatePartyCode();
            const payload = { code, pin, ownerId, createdAt: nowMs };
            await rtdbPut(`users/${ownerSeg}/sync_code`, payload);
            await rtdbPut(`sync_codes/${sanitizeSegment(code)}`, payload);
          }
          return makeResponse(200, code ? [{ code }] : []);
        }
        case "claim_sync_code": {
          const code = String(params.p_code || "").trim().toUpperCase();
          const pin = String(params.p_pin || "");
          const record = await rtdbGet(`sync_codes/${sanitizeSegment(code)}`);
          if (!record) {
            return makeResponse(200, [
              { result_owner_id: null, success: false, message: "No sync code found" }
            ]);
          }
          if (String(record.pin || "") !== pin) {
            return makeResponse(200, [
              { result_owner_id: null, success: false, message: "Incorrect PIN" }
            ]);
          }
          await rtdbPut(`users/${sanitizeSegment(userId)}/effective_owner`, String(record.ownerId));
          return makeResponse(200, [
            {
              result_owner_id: String(record.ownerId),
              success: true,
              message: "Linked successfully"
            }
          ]);
        }

        case "sync_pull_profiles": {
          let items = await rtdbGet(`users/${ownerSeg}/profiles/items`);
          if (!Array.isArray(items) || !items.length) {
            items = [defaultProfileJson(ownerId, new Date().toISOString())];
            await rtdbPut(`users/${ownerSeg}/profiles/items`, items);
          }
          const locksRaw = (await rtdbGet(`users/${ownerSeg}/profiles/locks`)) || {};
          const locks = Array.isArray(locksRaw)
            ? Object.fromEntries(locksRaw.map((v, i) => [String(i), v]).filter(([, v]) => v && typeof v === "object"))
            : locksRaw;
          const enriched = items.map((p) => {
            const idx = String(p?.profile_index ?? 1);
            return { ...p, pin_enabled: locks[idx]?.pin_enabled === true };
          });
          return makeResponse(200, enriched);
        }
        case "sync_push_profiles": {
          const raw = Array.isArray(params.p_profiles) ? params.p_profiles : [];
          const existing = (await rtdbGet(`users/${ownerSeg}/profiles/items`)) || [];
          const prevByIdx = new Map(
            existing.map((p) => [Number(p?.profile_index ?? -1), p])
          );
          const iso = new Date().toISOString();
          const next = raw.map((p) => {
            const idx = Number(p?.profile_index ?? 1);
            const prev = prevByIdx.get(idx);
            return {
              id: prev?.id || `${ownerSeg}_${idx}`,
              user_id: ownerId,
              profile_index: idx,
              name: p?.name || `Profile ${idx}`,
              avatar_color_hex: p?.avatar_color_hex || "#1E88E5",
              uses_primary_addons: Boolean(p?.uses_primary_addons),
              uses_primary_plugins: Boolean(p?.uses_primary_plugins),
              avatar_id: p?.avatar_id ?? null,
              avatar_url: p?.avatar_url ?? null,
              profile_background_id: p?.profile_background_id ?? null,
              profile_background_url: p?.profile_background_url ?? null,
              created_at: prev?.created_at || iso,
              updated_at: iso
            };
          });
          await rtdbPut(`users/${ownerSeg}/profiles/items`, next);
          return makeResponse(200, next);
        }
        case "sync_delete_profile_data": {
          const pid = Number(params.p_profile_id);
          if (Number.isFinite(pid)) {
            const existing = (await rtdbGet(`users/${ownerSeg}/profiles/items`)) || [];
            await rtdbPut(
              `users/${ownerSeg}/profiles/items`,
              existing.filter((p) => Number(p?.profile_index) !== pid)
            );
            await rtdbDelete(`users/${ownerSeg}/profiles/locks/${pid}`);
            await rtdbDelete(`users/${ownerSeg}/addons/${pid}`);
            await rtdbDelete(`users/${ownerSeg}/library/${pid}`);
            await rtdbDelete(`users/${ownerSeg}/progress/${pid}`);
            await rtdbDelete(`users/${ownerSeg}/watched/${pid}`);
          }
          return makeResponse(200, []);
        }
        case "sync_copy_profile_setup": {
          const fromId = profileKey(params.p_source_profile_id ?? params.p_from_profile_id);
          const toId = profileKey(params.p_target_profile_id ?? params.p_to_profile_id);
          if (fromId !== toId) {
            const addons = await rtdbGet(`users/${ownerSeg}/addons/${fromId}`);
            if (addons != null) await rtdbPut(`users/${ownerSeg}/addons/${toId}`, addons);
            const plugins = await rtdbGet(`users/${ownerSeg}/plugins/${fromId}`);
            if (plugins != null) await rtdbPut(`users/${ownerSeg}/plugins/${toId}`, plugins);
          }
          return makeResponse(200, [
            {
              source_profile_id: Number(fromId),
              target_profile_id: Number(toId),
              tv_status: "copied",
              provider_credentials_status: "copied"
            }
          ]);
        }
        case "sync_pull_profile_locks": {
          const locksRaw = (await rtdbGet(`users/${ownerSeg}/profiles/locks`)) || {};
          const entries = Array.isArray(locksRaw)
            ? locksRaw.map((val, idx) => [String(idx), val]).filter(([, val]) => val && typeof val === "object")
            : Object.entries(locksRaw).filter(([, val]) => val && typeof val === "object");
          const list = entries.map(([idx, val]) => ({
            profile_index: Number(String(idx).replace(/^p/, "")),
            pin_enabled: val?.pin_enabled === true,
            pin_locked_until: val?.pin_locked_until ?? null
          }));
          return makeResponse(200, list);
        }
        case "set_profile_pin": {
          const idx = Number(params.p_profile_id || 1);
          const newPin = String(params.p_pin ?? "").trim();
          const existing = await rtdbGet(`users/${ownerSeg}/profiles/locks/${idx}`);
          if (existing?.pin_enabled) {
            const cur = String(params.p_current_pin ?? "").trim();
            if (!cur) {
              return makeResponse(400, jsonError("Current PIN is required"));
            }
            if (sha256Hex(`${existing.pin_salt}:${cur}`) !== existing.pin_hash) {
              return makeResponse(400, jsonError("Current PIN is incorrect"));
            }
          }
          const salt = generateRandomHex(8);
          await rtdbPut(`users/${ownerSeg}/profiles/locks/${idx}`, {
            pin_enabled: true,
            pin_salt: salt,
            pin_hash: sha256Hex(`${salt}:${newPin}`),
            pin_locked_until: null
          });
          return makeResponse(200, []);
        }
        case "clear_profile_pin":
        case "clear_profile_pin_with_account_password": {
          const idx = Number(params.p_profile_id || 1);
          const existing = await rtdbGet(`users/${ownerSeg}/profiles/locks/${idx}`);
          if (existing?.pin_enabled) {
            if (fn === "clear_profile_pin_with_account_password") {
              const pwd = String(params.p_account_password || "");
              const cleanEmail = String(email || "").trim().toLowerCase();
              let verified = false;
              if (cleanEmail && pwd) {
                const fbCheck = await firebaseAuthCall("accounts:signInWithPassword", {
                  email: cleanEmail,
                  password: pwd,
                  returnSecureToken: false
                });
                if (fbCheck.ok) {
                  verified = true;
                } else {
                  const legacy = await rtdbGet(`legacy_accounts/${sha256Hex(cleanEmail)}`);
                  verified = Boolean(legacy && sha256Hex(`${legacy.passwordSalt}:${pwd}`) === legacy.passwordHash);
                }
              }
              if (!verified) {
                return makeResponse(400, jsonError("Invalid login credentials"));
              }
            } else {
              const cur = String(params.p_current_pin ?? "").trim();
              if (sha256Hex(`${existing.pin_salt}:${cur}`) !== existing.pin_hash) {
                return makeResponse(400, jsonError("Incorrect PIN"));
              }
            }
          }
          await rtdbDelete(`users/${ownerSeg}/profiles/locks/${idx}`);
          return makeResponse(200, []);
        }
        case "verify_profile_pin": {
          const idx = Number(params.p_profile_id || 1);
          const pin = String(params.p_pin ?? "").trim();
          const existing = await rtdbGet(`users/${ownerSeg}/profiles/locks/${idx}`);
          const unlocked =
            !existing?.pin_enabled ||
            sha256Hex(`${existing.pin_salt}:${pin}`) === existing.pin_hash;
          return makeResponse(200, [{ unlocked, retry_after_seconds: 0 }]);
        }

        case "sync_push_addons": {
          const pid = profileKey(params.p_profile_id);
          await rtdbPut(`users/${ownerSeg}/addons/${pid}`, params.p_addons || []);
          return makeResponse(200, []);
        }
        case "sync_push_plugins": {
          const pid = profileKey(params.p_profile_id);
          await rtdbPut(`users/${ownerSeg}/plugins/${pid}`, params.p_plugins || []);
          return makeResponse(200, []);
        }

        case "sync_get_library_delta_cursor":
          return handleGetCursor(ownerSeg, "library", params.p_profile_id);
        case "sync_pull_library_delta":
          return handlePullDelta(
            ownerSeg,
            "library",
            params.p_profile_id,
            params.p_since_event_id,
            params.p_limit
          );
        case "sync_pull_library":
          return handlePullMapCollection(
            ownerSeg,
            "library",
            params.p_profile_id,
            params.p_offset,
            params.p_limit
          );
        case "sync_push_library_items":
          return handlePushMapItems(ownerSeg, "library", params.p_profile_id, params.p_items, (it) =>
            sha256Hex(`${it.content_type || ""}:${it.content_id || ""}`)
          );
        case "sync_delete_library_items":
          return handleDeleteMapItems(ownerSeg, "library", params.p_profile_id, params.p_keys, (k) =>
            sha256Hex(`${k.content_type || ""}:${k.content_id || ""}`)
          );

        case "sync_get_watch_progress_delta_cursor":
          return handleGetCursor(ownerSeg, "progress", params.p_profile_id);
        case "sync_pull_watch_progress_delta":
          return handlePullDelta(
            ownerSeg,
            "progress",
            params.p_profile_id,
            params.p_since_event_id,
            params.p_limit
          );
        case "sync_pull_watch_progress":
          return handlePullMapCollection(
            ownerSeg,
            "progress",
            params.p_profile_id,
            0,
            params.p_limit || 2000,
            params.p_since_last_watched
          );
        case "sync_push_watch_progress":
          return handlePushMapItems(
            ownerSeg,
            "progress",
            params.p_profile_id,
            params.p_entries,
            (it) => sha256Hex(it.progress_key || `${it.content_id || ""}:${it.video_id || ""}`)
          );
        case "sync_delete_watch_progress": {
          const pid = profileKey(params.p_profile_id);
          const keys = Array.isArray(params.p_keys) ? params.p_keys : [];
          const existing = (await rtdbGet(`users/${ownerSeg}/progress/${pid}`)) || {};
          const patch = {};
          let cursor = nowMs;
          for (const pk of keys) {
            const key = sha256Hex(String(pk));
            cursor += 1;
            patch[key] = { ...(existing[key] || {}), progress_key: pk, deleted: true, event_id: cursor };
          }
          if (Object.keys(patch).length) await rtdbPatch(`users/${ownerSeg}/progress/${pid}`, patch);
          return makeResponse(200, []);
        }

        case "sync_get_watched_items_delta_cursor":
          return handleGetCursor(ownerSeg, "watched", params.p_profile_id);
        case "sync_pull_watched_items_delta":
          return handlePullDelta(
            ownerSeg,
            "watched",
            params.p_profile_id,
            params.p_since_event_id,
            params.p_limit
          );
        case "sync_pull_watched_items": {
          const page = Math.max(1, Number(params.p_page || 1));
          const pageSize = Math.max(1, Number(params.p_page_size || 500));
          return handlePullMapCollection(
            ownerSeg,
            "watched",
            params.p_profile_id,
            (page - 1) * pageSize,
            pageSize
          );
        }
        case "sync_push_watched_items":
          return handlePushMapItems(ownerSeg, "watched", params.p_profile_id, params.p_items, (it) =>
            watchedKey(it.content_id, it.season, it.episode)
          );
        case "sync_delete_watched_items":
          return handleDeleteMapItems(ownerSeg, "watched", params.p_profile_id, params.p_keys, (k) =>
            watchedKey(k.content_id, k.season, k.episode)
          );

        case "sync_pull_profile_settings_blob": {
          const pid = profileKey(params.p_profile_id);
          const platform = sanitizeSegment(params.p_platform || "tv");
          const stored = await rtdbGet(`users/${ownerSeg}/settings_blob/${pid}_${platform}`);
          return makeResponse(
            200,
            stored != null
              ? [{ profile_id: Number(pid), settings_json: stored, updated_at: new Date().toISOString() }]
              : []
          );
        }
        case "sync_push_profile_settings_blob": {
          const pid = profileKey(params.p_profile_id);
          const platform = sanitizeSegment(params.p_platform || "tv");
          await rtdbPut(
            `users/${ownerSeg}/settings_blob/${pid}_${platform}`,
            params.p_settings_json || {}
          );
          return makeResponse(200, []);
        }

        case "sync_pull_home_catalog_settings": {
          const pid = profileKey(params.p_profile_id);
          const platform = sanitizeSegment(params.p_platform || "home_catalog_shared");
          const stored = await rtdbGet(`users/${ownerSeg}/home_catalogs/${pid}_${platform}`);
          return makeResponse(
            200,
            stored && typeof stored === "object" ? [{ profile_id: Number(pid), settings_json: stored }] : []
          );
        }
        case "sync_push_home_catalog_settings": {
          const pid = profileKey(params.p_profile_id);
          const platform = sanitizeSegment(params.p_platform || "home_catalog_shared");
          await rtdbPut(
            `users/${ownerSeg}/home_catalogs/${pid}_${platform}`,
            params.p_settings_json || {}
          );
          return makeResponse(200, []);
        }

        case "sync_pull_collections": {
          const pid = profileKey(params.p_profile_id);
          const stored = await rtdbGet(`users/${ownerSeg}/collections/${pid}`);
          return makeResponse(
            200,
            stored != null ? [{ profile_id: Number(pid), collections_json: stored }] : []
          );
        }
        case "sync_push_collections": {
          const pid = profileKey(params.p_profile_id);
          await rtdbPut(`users/${ownerSeg}/collections/${pid}`, params.p_collections_json || []);
          return makeResponse(200, []);
        }

        case "sync_pull_media_servers": {
          const pid = profileKey(params.p_profile_id);
          const stored = await rtdbGet(`users/${ownerSeg}/media_servers/${pid}`);
          return makeResponse(
            200,
            Array.isArray(stored) ? [{ servers_json: stored, updated_at: new Date().toISOString() }] : []
          );
        }
        case "sync_push_media_servers": {
          const pid = profileKey(params.p_profile_id);
          await rtdbPut(`users/${ownerSeg}/media_servers/${pid}`, params.p_servers || []);
          return makeResponse(200, []);
        }

        case "sync_pull_provider_credentials": {
          const pid = profileKey(params.p_profile_id);
          const stored = await rtdbGet(`users/${ownerSeg}/provider_credentials/${pid}`);
          return makeResponse(200, Array.isArray(stored) ? stored : []);
        }
        case "sync_push_provider_credentials":
        case "sync_seed_provider_credentials": {
          const pid = profileKey(params.p_profile_id);
          await rtdbPut(`users/${ownerSeg}/provider_credentials/${pid}`, params.p_credentials || []);
          return makeResponse(200, []);
        }

        case "sync_pull_calendar_series": {
          const pid = profileKey(params.p_profile_id);
          const stored = await rtdbGet(`users/${ownerSeg}/calendar_series/${pid}`);
          return makeResponse(200, Array.isArray(stored) ? stored : []);
        }
        case "sync_push_calendar_series": {
          const pid = profileKey(params.p_profile_id);
          await rtdbPut(`users/${ownerSeg}/calendar_series/${pid}`, params.p_series || []);
          return makeResponse(200, []);
        }

        default:
          return makeResponse(200, []);
      }
    }
  }
}

async function handleGetCursor(ownerSeg, bucket, profileIdVal) {
  const pid = profileKey(profileIdVal);
  const mapObj = (await rtdbGet(`users/${ownerSeg}/${bucket}/${pid}`)) || {};
  let maxCursor = 0;
  for (const val of Object.values(mapObj)) {
    const id = Number(val?.event_id || 0);
    if (id > maxCursor) maxCursor = id;
  }
  return makeResponse(200, maxCursor);
}

async function handlePullMapCollection(ownerSeg, bucket, profileIdVal, offsetVal, limitVal, sinceLastWatched) {
  const pid = profileKey(profileIdVal);
  const mapObj = (await rtdbGet(`users/${ownerSeg}/${bucket}/${pid}`)) || {};
  const offset = Math.max(0, Number(offsetVal || 0));
  const limit = Math.max(1, Number(limitVal || 500));
  const items = Object.values(mapObj)
    .filter((v) => v && typeof v === "object" && v.deleted !== true)
    .filter((v) => sinceLastWatched == null || Number(v.last_watched || 0) >= Number(sinceLastWatched))
    .slice(offset, offset + limit);
  return makeResponse(200, items);
}

async function handlePullDelta(ownerSeg, bucket, profileIdVal, sinceVal, limitVal) {
  const pid = profileKey(profileIdVal);
  const since = Number(sinceVal || 0);
  const limit = Math.max(1, Number(limitVal || 500));
  const mapObj = (await rtdbGet(`users/${ownerSeg}/${bucket}/${pid}`)) || {};
  const events = Object.values(mapObj)
    .filter((v) => v && typeof v === "object" && Number(v.event_id || 0) > since)
    .sort((a, b) => Number(a.event_id || 0) - Number(b.event_id || 0))
    .slice(0, limit)
    .map((v) => {
      const copy = { ...v };
      const op = copy.deleted === true ? "delete" : "upsert";
      delete copy.deleted;
      copy.operation = op;
      return copy;
    });
  return makeResponse(200, events);
}

async function handlePushMapItems(ownerSeg, bucket, profileIdVal, itemsVal, keyOf) {
  const pid = profileKey(profileIdVal);
  const items = Array.isArray(itemsVal) ? itemsVal : [];
  const patch = {};
  let cursor = Date.now();
  for (const item of items) {
    if (!item || typeof item !== "object") continue;
    cursor += 1;
    patch[keyOf(item)] = { ...item, deleted: false, event_id: cursor };
  }
  if (Object.keys(patch).length) await rtdbPatch(`users/${ownerSeg}/${bucket}/${pid}`, patch);
  return makeResponse(200, []);
}

async function handleDeleteMapItems(ownerSeg, bucket, profileIdVal, keysVal, keyOf) {
  const pid = profileKey(profileIdVal);
  const keys = Array.isArray(keysVal) ? keysVal : [];
  const existing = (await rtdbGet(`users/${ownerSeg}/${bucket}/${pid}`)) || {};
  const patch = {};
  let cursor = Date.now();
  for (const k of keys) {
    if (!k || typeof k !== "object") continue;
    const key = keyOf(k);
    cursor += 1;
    patch[key] = { ...(existing[key] || {}), ...k, deleted: true, event_id: cursor };
  }
  if (Object.keys(patch).length) await rtdbPatch(`users/${ownerSeg}/${bucket}/${pid}`, patch);
  return makeResponse(200, []);
}

export const FirebaseBackend = {
  isFirebaseBackendUrl(url, configuration) {
    if (!url || configuration?.isCustom) return false;
    if (
      typeof document === "undefined" &&
      typeof globalThis.fetch === "function" &&
      ORIGINAL_FETCH !== null &&
      globalThis.fetch !== ORIGINAL_FETCH
    ) {
      return false;
    }
    const text = String(url);
    if (!text.startsWith(FIREBASE_RTDB_BASE_URL)) return false;
    return /\/(?:auth\/v1|rest\/v1|functions\/v1)\//i.test(text);
  },

  setActiveSessionHint(userId, email) {
    activeSessionUserId = userId ? String(userId) : null;
    activeSessionEmail = email ? String(email) : null;
  },

  currentSessionUserId() {
    return activeSessionUserId;
  },

  currentSessionEmail() {
    return activeSessionEmail;
  },

  async isSupporterSuppressed(identifiers = []) {
    const candidates = Array.from(
      new Set(
        identifiers
          .map((v) => String(v || "").trim())
          .filter((v) => v && v.toLowerCase() !== "guest")
      )
    );
    if (!candidates.length) return false;
    const hashes = candidates.map((id) => sha256Hex(id.toLowerCase()));
    try {
      if (SUPABASE_URL && SUPABASE_ANON_KEY && typeof fetch === "function") {
        const res = await fetch(`${SUPABASE_URL.replace(/\/+$/, "")}/rest/v1/rpc/check_supporter_hashes`, {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            apikey: SUPABASE_ANON_KEY
          },
          body: JSON.stringify({ p_hashes: hashes })
        });
        if (res.ok) {
          const matched = await res.json();
          if (matched === true) return true;
        }
      }
    } catch (_) {}
    return false;
  },

  async getAdminAnnouncements() {
    try {
      if (SUPABASE_URL && SUPABASE_ANON_KEY && typeof fetch === "function") {
        const res = await fetch(`${SUPABASE_URL.replace(/\/+$/, "")}/rest/v1/rpc/get_admin_announcements`, {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            apikey: SUPABASE_ANON_KEY
          },
          body: "{}"
        });
        if (res.ok) {
          const data = await res.json();
          if (data && typeof data === "object") return data;
        }
      }
    } catch (_) {}
    try {
      if (typeof fetch === "function") {
        const res = await fetch("https://ayushflix-admin-panel.vercel.app/api/announcements");
        if (res.ok) {
          const data = await res.json();
          if (data && typeof data === "object") return data;
        }
      }
    } catch (_) {}
    return null;
  },

  async getWatchPartyRaw(partyId) {
    try {
      return await rtdbGet(`watch_party/${sanitizeSegment(partyId)}`);
    } catch (_) {
      return null;
    }
  },

  async updateWatchPartyPresence(partyId, memberId, payload) {
    try {
      await rtdbPut(
        `watch_party/${sanitizeSegment(partyId)}/members/${sanitizeSegment(memberId)}/presence`,
        payload
      );
    } catch (_) {}
  },

  async writeWatchPartyChannelEvent(partyId, memberId, event, payload) {
    const pid = sanitizeSegment(partyId);
    const mid = sanitizeSegment(memberId);
    const nowMs = Date.now();
    if (event === "state") {
      await rtdbPatch(`watch_party/${pid}/party`, { playback: payload, updated_at: nowMs });
    } else if (event === "status") {
      await rtdbPut(`watch_party/${pid}/members/${mid}/presence`, payload);
    } else if (event === "control" && typeof payload?.host_only === "boolean") {
      await rtdbPatch(`watch_party/${pid}/party`, { host_only: payload.host_only, updated_at: nowMs });
    } else if (event === "media" && payload?.media) {
      await rtdbPatch(`watch_party/${pid}/party`, {
        media: payload.media,
        ...(payload.playback != null ? { playback: payload.playback } : {}),
        updated_at: nowMs
      });
    } else if (event === "stream") {
      await rtdbPatch(`watch_party/${pid}/party`, {
        stream: payload?.stream ?? null,
        stream_member_id: payload?.member_id || memberId,
        updated_at: nowMs
      });
    }
  },

  async handleHttpRequest(fullUrl, init = {}) {
    try {
      const method = String(init.method || "GET").toUpperCase();
      const headers = readHeadersMap(init.headers);
      const bodyText = typeof init.body === "string" ? init.body : "";
      let bodyObj = {};
      if (bodyText.trim().startsWith("{")) {
        try {
          bodyObj = JSON.parse(bodyText);
        } catch (_) {}
      }
      const { path, query } = parseUrlParts(String(fullUrl || ""));
      const caller = resolveCallerSession(headers);

      if (path.endsWith("/auth/v1/signup")) {
        const email = String(bodyObj.email || "").trim().toLowerCase();
        const password = String(bodyObj.password || "");
        if (!email.includes("@") || !email.includes(".")) {
          return makeResponse(400, authError("Invalid email address.", "validation_failed"));
        }
        if (password.length < 6) {
          return makeResponse(
            400,
            authError("Password is too short (minimum 6 characters).", "weak_password")
          );
        }
        const emailKey = sha256Hex(email);
        const legacy = await rtdbGet(`legacy_accounts/${emailKey}`);
        if (legacy) {
          return makeResponse(
            422,
            authError("User already registered with this email.", "user_already_exists")
          );
        }
        const fbRes = await firebaseAuthCall("accounts:signUp", {
          email,
          password,
          returnSecureToken: true
        });
        if (!fbRes.ok) {
          const mapped = mapFirebaseAuthError(fbRes.data?.error?.message, "Registration failed.");
          return makeResponse(mapped.status, authError(mapped.message, mapped.code));
        }
        const userId = String(fbRes.data.localId || "");
        const idToken = String(fbRes.data.idToken || "");
        const refreshToken = String(fbRes.data.refreshToken || "");
        const expiresIn = Number(fbRes.data.expiresIn || 3600);
        const nowMs = Date.now();
        await rtdbPut(`uid_map/${sanitizeSegment(userId)}`, { ownerId: userId, email, createdAt: nowMs });
        await rtdbPut(`users/${sanitizeSegment(userId)}/profiles/items`, [
          defaultProfileJson(userId, new Date(nowMs).toISOString())
        ]);
        this.setActiveSessionHint(userId, email);
        return makeResponse(200, buildSessionResponse(userId, email, refreshToken, nowMs, idToken, expiresIn));
      }

      if (path.endsWith("/auth/v1/token")) {
        const grantType = query.grant_type || "";
        if (grantType === "password") {
          const email = String(bodyObj.email || "").trim().toLowerCase();
          const password = String(bodyObj.password || "");
          if (!email || !password) {
            return makeResponse(400, authError("Invalid login credentials", "invalid_grant"));
          }
          const emailKey = sha256Hex(email);
          let fbRes = await firebaseAuthCall("accounts:signInWithPassword", {
            email,
            password,
            returnSecureToken: true
          });
          if (!fbRes.ok) {
            const errCode = String(fbRes.data?.error?.message || "");
            if (errCode.includes("INVALID_LOGIN_CREDENTIALS") || errCode.includes("EMAIL_NOT_FOUND") || errCode.includes("INVALID_PASSWORD")) {
              const legacy = await rtdbGet(`legacy_accounts/${emailKey}`);
              if (legacy && sha256Hex(`${legacy.passwordSalt}:${password}`) === legacy.passwordHash) {
                const migrated = await firebaseAuthCall("accounts:signUp", {
                  email,
                  password,
                  returnSecureToken: true
                });
                if (migrated.ok) {
                  const newUid = String(migrated.data.localId || "");
                  await rtdbPut(`uid_map/${sanitizeSegment(newUid)}`, {
                    ownerId: String(legacy.userId || newUid),
                    email,
                    migratedAt: Date.now()
                  });
                  await rtdbDelete(`legacy_accounts/${emailKey}`).catch(() => {});
                  fbRes = migrated;
                }
              }
            }
          }
          if (!fbRes.ok) {
            const mapped = mapFirebaseAuthError(fbRes.data?.error?.message, "Invalid login credentials");
            return makeResponse(mapped.status, authError(mapped.message, mapped.code));
          }
          const userId = String(fbRes.data.localId || "");
          const idToken = String(fbRes.data.idToken || "");
          const refreshToken = String(fbRes.data.refreshToken || "");
          const expiresIn = Number(fbRes.data.expiresIn || 3600);
          const existingMap = await rtdbGet(`uid_map/${sanitizeSegment(userId)}`).catch(() => null);
          if (!existingMap) {
            const legacy = await rtdbGet(`legacy_accounts/${emailKey}`).catch(() => null);
            await rtdbPut(`uid_map/${sanitizeSegment(userId)}`, {
              ownerId: String(legacy?.userId || userId),
              email,
              linkedAt: Date.now()
            }).catch(() => {});
          }
          this.setActiveSessionHint(userId, email);
          return makeResponse(200, buildSessionResponse(userId, email, refreshToken, Date.now(), idToken, expiresIn));
        }
        if (grantType === "refresh_token") {
          const token = String(bodyObj.refresh_token || "").trim();
          if (token) {
            const fbRefresh = await firebaseTokenRefresh(token);
            if (fbRefresh.ok && fbRefresh.data?.user_id) {
              const userId = String(fbRefresh.data.user_id);
              const idToken = String(fbRefresh.data.id_token || "");
              const nextToken = String(fbRefresh.data.refresh_token || token);
              const expiresIn = Number(fbRefresh.data.expires_in || 3600);
              const mapped = await rtdbGet(`uid_map/${sanitizeSegment(userId)}`).catch(() => null);
              const email = caller?.email || mapped?.email || "";
              this.setActiveSessionHint(userId, email);
              return makeResponse(200, buildSessionResponse(userId, email, nextToken, Date.now(), idToken, expiresIn));
            }
          }
          const legacySession = token ? await rtdbGet(`legacy_sessions/${sanitizeSegment(token)}`) : null;
          const userId = legacySession?.userId || caller?.userId;
          const email = legacySession?.email || caller?.email || "";
          if (!userId) {
            return makeResponse(401, authError("Invalid refresh token", "invalid_grant"));
          }
          const nextToken = token || generateRandomHex(24);
          this.setActiveSessionHint(userId, email);
          return makeResponse(200, buildSessionResponse(userId, email, nextToken, Date.now()));
        }
        return makeResponse(400, authError("Unsupported grant_type", "unsupported_grant_type"));
      }

      if (path.endsWith("/auth/v1/user")) {
        if (!caller?.userId) {
          return makeResponse(401, authError("Invalid JWT", "bad_jwt"));
        }
        if (method === "PUT" && bodyObj.password) {
          const authHeader = String(headers.authorization || "").replace(/^Bearer\s+/i, "").trim();
          const upd = await firebaseAuthCall("accounts:update", {
            idToken: authHeader,
            password: String(bodyObj.password),
            returnSecureToken: true
          });
          if (!upd.ok) {
            const mapped = mapFirebaseAuthError(upd.data?.error?.message, "Password update failed.");
            return makeResponse(mapped.status, authError(mapped.message, mapped.code));
          }
        }
        return makeResponse(200, buildUserJson(caller.userId, caller.email));
      }

      if (path.endsWith("/auth/v1/logout")) {
        return makeResponse(204, "");
      }

      if (path.endsWith("/functions/v1/delete-account")) {
        if (!caller?.userId) return makeResponse(401, authError("Unauthorized", "unauthorized"));
        const ownerSeg = sanitizeSegment(await resolveEffectiveOwnerId(caller.userId));
        const authHeader = String(headers.authorization || "").replace(/^Bearer\s+/i, "").trim();
        if (authHeader) {
          await firebaseAuthCall("accounts:delete", { idToken: authHeader }).catch(() => {});
        }
        if (caller.email) {
          await rtdbDelete(`legacy_accounts/${sha256Hex(caller.email.toLowerCase())}`).catch(() => {});
        }
        await rtdbDelete(`uid_map/${sanitizeSegment(caller.userId)}`).catch(() => {});
        await rtdbDelete(`users/${ownerSeg}`).catch(() => {});
        if (ownerSeg !== sanitizeSegment(caller.userId)) {
          await rtdbDelete(`users/${sanitizeSegment(caller.userId)}`).catch(() => {});
        }
        this.setActiveSessionHint(null, null);
        return makeResponse(200, { ok: true });
      }

      if (path.endsWith("/functions/v1/tv-logins-exchange")) {
        const code = String(bodyObj.code || "").trim();
        const nonce = String(bodyObj.device_nonce || "").trim();
        let deviceCode = code;
        let session = await rtdbGet(`tv_logins/${sanitizeSegment(code)}`);
        if (!session && code) {
          const lookup = await rtdbGet(`tv_login_user_codes/${sanitizeSegment(code.toUpperCase())}`);
          if (lookup?.device_code) {
            deviceCode = lookup.device_code;
            session = (await rtdbGet(`tv_logins/${sanitizeSegment(deviceCode)}`)) || lookup;
          }
        }
        if (!session) return makeResponse(404, jsonError("Invalid TV login session"));
        if (Number(session.expires_at_ms || 0) > 0 && Date.now() > Number(session.expires_at_ms)) {
          return makeResponse(410, jsonError("TV login code expired"));
        }
        if (session.device_nonce && nonce && session.device_nonce !== nonce) {
          return makeResponse(403, jsonError("TV login nonce mismatch"));
        }
        if (session.status !== "approved") {
          return makeResponse(409, jsonError("TV login pending approval"));
        }
        const refreshToken = String(session.sessionToken || generateRandomHex(24));
        let accessToken = session.idToken || null;
        let expiresIn = 3600;
        let nextRefresh = refreshToken;
        const refreshed = await firebaseTokenRefresh(refreshToken).catch(() => ({ ok: false }));
        if (refreshed.ok && refreshed.data?.id_token) {
          accessToken = String(refreshed.data.id_token);
          nextRefresh = String(refreshed.data.refresh_token || refreshToken);
          expiresIn = Number(refreshed.data.expires_in || 3600);
        }
        await rtdbPatch(`tv_logins/${sanitizeSegment(deviceCode)}`, { status: "consumed" });
        if (session.user_code) {
          await rtdbPatch(`tv_login_user_codes/${sanitizeSegment(String(session.user_code).toUpperCase())}`, {
            status: "consumed"
          }).catch(() => {});
        }
        this.setActiveSessionHint(session.userId, session.email);
        return makeResponse(
          200,
          buildSessionResponse(session.userId, session.email, nextRefresh, Date.now(), accessToken, expiresIn)
        );
      }

      if (path.includes("/rest/v1/rpc/")) {
        const fn = path.split("/rest/v1/rpc/")[1]?.split("/")[0]?.trim() || "";
        return await handleRpc(fn, bodyObj, caller);
      }

      if (path.endsWith("/rest/v1/addons") || path.endsWith("/rest/v1/plugins")) {
        if (!caller?.userId) return makeResponse(401, jsonError("Unauthorized", "401"));
        const col = path.endsWith("/plugins") ? "plugins" : "addons";
        const ownerSeg = sanitizeSegment(await resolveEffectiveOwnerId(caller.userId));
        const pid = String(query.profile_id || "eq.1").replace(/^eq\./, "") || "1";
        if (method === "GET") {
          const rows = await rtdbGet(`users/${ownerSeg}/${col}/${pid}`);
          return makeResponse(200, Array.isArray(rows) ? rows : []);
        }
        if (method === "DELETE") {
          await rtdbDelete(`users/${ownerSeg}/${col}/${pid}`);
          return makeResponse(200, []);
        }
        let parsed = [];
        try {
          parsed = JSON.parse(bodyText);
        } catch (_) {}
        await rtdbPut(`users/${ownerSeg}/${col}/${pid}`, Array.isArray(parsed) ? parsed : []);
        return makeResponse(200, Array.isArray(parsed) ? parsed : []);
      }

      if (path.endsWith("/rest/v1/linked_devices")) {
        if (!caller?.userId) return makeResponse(401, jsonError("Unauthorized", "401"));
        const ownerSeg = sanitizeSegment(await resolveEffectiveOwnerId(caller.userId));
        const mapObj = (await rtdbGet(`users/${ownerSeg}/linked_devices`)) || {};
        return makeResponse(200, Object.values(mapObj));
      }

      return makeResponse(200, []);
    } catch (error) {
      return makeResponse(500, jsonError(error?.message || "Firebase backend error", "500"));
    }
  }
};

export const SupportPopupController = {
  async evaluateOnAppLaunch({ userId = null, email = null, onShowPopup } = {}) {
    if (hasCheckedLaunchThisSession) return false;
    hasCheckedLaunchThisSession = true;

    let count = 1;
    try {
      const prev = Number.parseInt(globalThis.localStorage?.getItem(LAUNCH_COUNT_KEY) || "0", 10);
      count = (Number.isFinite(prev) && prev > 0 ? prev : 0) + 1;
      globalThis.localStorage?.setItem(LAUNCH_COUNT_KEY, String(count));
    } catch (_) {}

    if (count < 4 || count % 4 !== 0) return false;

    const suppressedRemote = await FirebaseBackend.isSupporterSuppressed([
      getSyncClientId(),
      userId,
      email
    ]);
    if (suppressedRemote) {
      try {
        globalThis.localStorage?.setItem(DONOR_SUPPRESSED_KEY, "1");
      } catch (_) {}
      return false;
    }

    try {
      if (globalThis.localStorage?.getItem(DONOR_SUPPRESSED_KEY) === "1") {
        return false;
      }
    } catch (_) {}

    onShowPopup?.({ supportId: getSyncClientId(), launchCount: count });
    return true;
  }
};

export const AdminAnnouncementController = {
  async evaluateOnAppLaunch({ platform = "webtv", subPlatform = "", onShowAnnouncement } = {}) {
    if (hasCheckedAnnouncementThisSession) {
      return { shouldShow: false, reason: "already_checked_session" };
    }
    hasCheckedAnnouncementThisSession = true;

    const raw = await FirebaseBackend.getAdminAnnouncements();
    const active = raw?.activePopup || null;
    const state = readAnnouncementState(globalThis.localStorage);
    const decision = evaluateAnnouncementDecision(active, {
      platform,
      subPlatform,
      state,
      nowMs: Date.now()
    });
    if (decision?.nextState) {
      writeAnnouncementState(decision.nextState, globalThis.localStorage);
    }
    if (decision.shouldShow) {
      onShowAnnouncement?.(decision);
    }
    return decision;
  }
};
