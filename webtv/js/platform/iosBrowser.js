export function isIosBrowser() {
  const nav = globalThis.navigator;
  if (!nav) {
    return false;
  }
  const ua = String(nav.userAgent || "");
  if (/iPhone|iPad|iPod/i.test(ua)) {
    return true;
  }
  // iPadOS Safari reports Macintosh with multi-touch points.
  return /Macintosh/i.test(ua) && Number(nav.maxTouchPoints || 0) > 1;
}

export function isUnsupportedSafariContainerUrl(url = "", mimeType = "") {
  const text = `${String(url || "")} ${String(mimeType || "")}`.toLowerCase();
  return /\.(mkv|avi|wmv|flv|ts)(?:$|[?#])|x-matroska|matroska/.test(text);
}

export function buildIosExternalPlayerLinks(url = "") {
  const raw = String(url || "").trim();
  if (!raw || !/^https?:\/\//i.test(raw)) {
    return [];
  }
  return [
    { id: "outplayer", label: "Outplayer", href: `outplayer://${raw}` },
    { id: "vlc", label: "VLC", href: `vlc://${raw}` },
    { id: "infuse", label: "Infuse", href: `infuse://x-callback-url/play?url=${encodeURIComponent(raw)}` }
  ];
}
