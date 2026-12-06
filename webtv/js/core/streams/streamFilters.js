export function isDashStream(stream = {}) {
  const url = String(stream?.url || stream?.externalUrl || "")
    .trim()
    .toLowerCase();
  const mime = String(stream?.mimeType || stream?.type || stream?.sourceType || stream?.source || "")
    .trim()
    .toLowerCase();
  const text = `${stream?.name || ""} ${stream?.title || ""} ${stream?.description || ""} ${stream?.label || ""}`
    .toLowerCase();

  if (
    url.includes(".mpd") ||
    url.includes("/dash/") ||
    url.includes("format=dash") ||
    url.includes("type=dash")
  ) {
    return true;
  }
  if (mime.includes("dash+xml") || mime === "dash" || mime.includes("mpeg-dash")) {
    return true;
  }
  if (/\bmpeg[\s_-]?dash\b|\b\.mpd\b|\bdash\s+stream\b/i.test(text)) {
    return true;
  }
  return false;
}

export function isPromotionalOrDonationStream(stream = {}) {
  const url = String(stream?.url || stream?.externalUrl || "").trim();
  const infoHash = String(stream?.infoHash || stream?.clientResolve?.infoHash || "").trim();
  const ytId = String(stream?.ytId || "").trim();
  if (!url && !infoHash && !ytId && !stream?.clientResolve?.mediaServer) {
    return true;
  }
  const combined = `${stream?.name || ""} ${stream?.title || ""} ${stream?.description || ""} ${url}`.toLowerCase();
  if (
    /\b(donate|donation|support\s+us|patreon|ko-?fi|buymeacoffee|paypal|telegram\.me|t\.me\/|join\s+channel|subscribe\s+now|promo|advertisement)\b/i.test(
      combined
    )
  ) {
    return true;
  }
  return false;
}

const QUALITY_PATTERNS = [
  [/\b(2160p|4k|uhd)\b/i, "4K"],
  [/\b1440p\b/i, "1440p"],
  [/\b(1080p|fhd|full\s*hd)\b/i, "1080p"],
  [/\b(720p|hd)\b/i, "720p"],
  [/\b480p\b/i, "480p"],
  [/\b360p\b/i, "360p"],
  [/\b240p\b/i, "240p"],
  [/\bsd\b/i, "SD"]
];

const LANGUAGE_PATTERNS = [
  [/\b(multi[\s._-]*audio|multi[\s._-]*lang(?:uage)?)\b/i, "Multi Audio"],
  [/\bdual[\s._-]*audio\b/i, "Dual Audio"],
  [/\bhindi\b|\bhin\b/i, "Hindi"],
  [/\benglish\b|\beng\b/i, "English"],
  [/\btamil\b|\btam\b/i, "Tamil"],
  [/\btelugu\b|\btel\b/i, "Telugu"],
  [/\bmalayalam\b|\bmal\b/i, "Malayalam"],
  [/\bkannada\b|\bkan\b/i, "Kannada"],
  [/\bbengali\b|\bbangla\b/i, "Bengali"],
  [/\bmarathi\b/i, "Marathi"],
  [/\bpunjabi\b/i, "Punjabi"],
  [/\bgujarati\b/i, "Gujarati"],
  [/\burdu\b/i, "Urdu"],
  [/\bjapanese\b|\bjpn\b/i, "Japanese"],
  [/\bkorean\b|\bkor\b/i, "Korean"],
  [/\bspanish\b|\bespa[nñ]ol\b|\bspa\b|\blatino\b/i, "Spanish"],
  [/\bfrench\b|\bfre\b|\bfra\b/i, "French"],
  [/\bgerman\b|\bger\b|\bdeu\b/i, "German"],
  [/\bitalian\b|\bita\b/i, "Italian"],
  [/\bportuguese\b|\bpor\b|\bdublado\b/i, "Portuguese"],
  [/\brussian\b|\brus\b/i, "Russian"],
  [/\barabic\b|\bara\b/i, "Arabic"],
  [/\bturkish\b|\btur\b/i, "Turkish"],
  [/\bchinese\b|\bchi\b|\bmandarin\b|\bcantonese\b/i, "Chinese"],
  [/\bindonesian\b/i, "Indonesian"]
];

export function formatStreamQualityAndLanguage(stream = {}) {
  const filename = stream?.behaviorHints?.filename || stream?.raw?.behaviorHints?.filename || "";
  const combined = [
    stream?.quality,
    stream?.name,
    stream?.title,
    stream?.description,
    stream?.label,
    filename
  ]
    .filter(Boolean)
    .join(" ");

  let quality = "";
  for (const [re, label] of QUALITY_PATTERNS) {
    if (re.test(combined)) {
      quality = label;
      break;
    }
  }
  if (!quality) {
    quality = "HD";
  }

  const languages = [];
  for (const [re, label] of LANGUAGE_PATTERNS) {
    if (re.test(combined) && !languages.includes(label)) {
      languages.push(label);
    }
  }
  const language = languages.join(", ");
  const headline = language ? `${quality} • ${language}` : quality;
  return {
    quality,
    language,
    headline
  };
}
