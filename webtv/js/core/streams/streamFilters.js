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

const WEBSITE_ALLOWED_SOURCE_PATTERN =
  /\b(?:netflix|nflx|nf|prime\s*video|amazon\s*prime|amzn|prime)\b/i;

const WEBSITE_ALLOWED_BINGE_GROUP_PATTERN =
  /\b(?:netflix|nflx|prime[\s_-]*video|amazon[\s_-]*prime|prime)\b/i;

const WEBSITE_ALLOWED_URL_PATTERN =
  /(?:\/hls\/(?:nf|pv|prime|netflix)\/|net\d+\.cc|prime(?:video)?)/i;

export function isWebsiteAllowedStream(stream = {}) {
  const fields = [
    stream?.name,
    stream?.title,
    stream?.description,
    stream?.label,
    stream?.addonName,
    stream?.provider,
    stream?.source,
    stream?.sourceName,
    stream?.streamOrigin?.addonName,
    stream?.raw?.name,
    stream?.raw?.title,
    stream?.raw?.description,
    stream?.raw?.addonName
  ]
    .filter(Boolean)
    .join(" ");
  if (fields && WEBSITE_ALLOWED_SOURCE_PATTERN.test(fields)) {
    return true;
  }
  const bingeGroup = [
    stream?.behaviorHints?.bingeGroup,
    stream?.raw?.behaviorHints?.bingeGroup
  ]
    .filter(Boolean)
    .join(" ");
  if (bingeGroup && WEBSITE_ALLOWED_BINGE_GROUP_PATTERN.test(bingeGroup)) {
    return true;
  }
  const rawUrl = String(stream?.url || stream?.raw?.url || "").trim();
  if (rawUrl) {
    let decodedUrl = rawUrl;
    try {
      decodedUrl = decodeURIComponent(rawUrl);
    } catch (_err) {
      // ignore malformed percent encoding
    }
    if (WEBSITE_ALLOWED_URL_PATTERN.test(decodedUrl)) {
      return true;
    }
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

const QUALITY_BADGE_COLORS = {
  "4K": ["#6D28D9", "#A78BFA", "#FFFFFF"],
  "1440p": ["#4F46E5", "#818CF8", "#FFFFFF"],
  "1080p": ["#1D4ED8", "#60A5FA", "#FFFFFF"],
  "720p": ["#0E7490", "#22D3EE", "#FFFFFF"],
  "HD": ["#0F766E", "#2DD4BF", "#FFFFFF"]
};

const HDR_BADGE_SPECS = [
  [/\b(?:dolby[\s._-]*vision|dovi|dv)\b/i, "Dolby Vision", "#1E1B4B", "#818CF8", "#E0E7FF"],
  [/\bhdr10\+\b/i, "HDR10+", "#78350F", "#FBBF24", "#FEF3C7"],
  [/\bhdr10\b/i, "HDR10", "#78350F", "#F59E0B", "#FEF3C7"],
  [/\bhdr\b/i, "HDR", "#78350F", "#F59E0B", "#FEF3C7"]
];

const FORMAT_BADGE_SPECS = [
  [/\b10[\s._-]*bit\b/i, "10-bit", "#1F2937", "#4B5563", "#F3F4F6"],
  [/\b(?:hevc|x265|h\.?265)\b/i, "HEVC", "#1E293B", "#475569", "#E2E8F0"],
  [/\bav1\b/i, "AV1", "#1E293B", "#475569", "#E2E8F0"],
  [/\b(?:avc|x264|h\.?264)\b/i, "H.264", "#1E293B", "#475569", "#E2E8F0"],
  [/\bremux\b/i, "REMUX", "#3B0764", "#A855F7", "#F3E8FF"],
  [/\b(?:blu[\s._-]*ray|bdrip)\b/i, "BluRay", "#172554", "#3B82F6", "#DBEAFE"],
  [/\bweb[\s._-]*dl\b/i, "WEB-DL", "#0F172A", "#38BDF8", "#E0F2FE"],
  [/\bweb[\s._-]*rip\b/i, "WEBRip", "#0F172A", "#38BDF8", "#E0F2FE"],
  [/\b(?:dolby[\s._-]*atmos|atmos)\b/i, "Atmos", "#064E3B", "#10B981", "#D1FAE5"],
  [/\btrue[\s._-]*hd\b/i, "TrueHD", "#064E3B", "#10B981", "#D1FAE5"],
  [/\b(?:ddp[\s._+-]*5\.?1|eac3|dd\+)\b/i, "DD+ 5.1", "#134E4A", "#14B8A6", "#CCFBF1"]
];

export function extractBuiltInStreamBadges(stream = {}) {
  const filename = stream?.behaviorHints?.filename || stream?.raw?.behaviorHints?.filename || "";
  const combined = [
    stream?.quality,
    stream?.name,
    stream?.title,
    stream?.description,
    stream?.label,
    filename
  ].filter(Boolean).join(" ");

  const { quality } = formatStreamQualityAndLanguage(stream);
  const [qBg, qBorder, qText] = QUALITY_BADGE_COLORS[quality] || ["#334155", "#64748B", "#FFFFFF"];
  const badges = [{ name: quality, tagColor: qBg, borderColor: qBorder, textColor: qText, tagStyle: "label" }];

  for (const [re, label, tagColor, borderColor, textColor] of HDR_BADGE_SPECS) {
    if (label === "HDR" && badges.some((b) => b.name.startsWith("HDR"))) continue;
    if (re.test(combined)) {
      badges.push({ name: label, tagColor, borderColor, textColor, tagStyle: "label" });
      break;
    }
  }

  for (const [re, label, tagColor, borderColor, textColor] of FORMAT_BADGE_SPECS) {
    if (re.test(combined)) {
      badges.push({ name: label, tagColor, borderColor, textColor, tagStyle: "label" });
    }
  }

  const containerSource = [
    stream?.url,
    stream?.externalUrl,
    stream?.mimeType,
    stream?.type,
    stream?.sourceType,
    stream?.source,
    filename,
    stream?.name,
    stream?.title,
    stream?.description,
    stream?.label
  ].filter(Boolean).join(" ");
  if (isDashStream(stream)) {
    badges.push({ name: "DASH", tagColor: "#7C2D12", borderColor: "#F97316", textColor: "#FFEDD5", tagStyle: "label" });
  }
  if (/\.mkv(?:$|[/?#&])|\bmkv\b|matroska/i.test(containerSource)) {
    badges.push({ name: "MKV", tagColor: "#4C1D95", borderColor: "#A78BFA", textColor: "#EDE9FE", tagStyle: "label" });
  }
  if (/\.mp4(?:$|[/?#&])|\bmp4\b|video\/mp4|mpeg4/i.test(containerSource)) {
    badges.push({ name: "MP4", tagColor: "#0C4A6E", borderColor: "#38BDF8", textColor: "#E0F2FE", tagStyle: "label" });
  }

  const rawMeta = [stream?.title, stream?.description, stream?.name].filter(Boolean).join("\n");
  const hasNegativeSub = /\bno\s+(?:included\s+)?subtitles?\b|🙊/i.test(rawMeta);
  const hasPositiveSub = /\b(?:included\s+subtitles?|esubs?|softsubs?|multi[\s._-]*subs?)\b/i.test(rawMeta);
  if ((Array.isArray(stream?.subtitles) && stream.subtitles.length > 0) || (!hasNegativeSub && hasPositiveSub)) {
    badges.push({ name: "Subs", tagColor: "#312E81", borderColor: "#6366F1", textColor: "#E0E7FF", tagStyle: "label" });
  }

  return badges;
}
