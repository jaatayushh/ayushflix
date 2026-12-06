const SQUARE_BRACKET_RE = /\[[^\]]*\]/g;
const CURLY_BRACE_RE = /\{[^\}]*\}/g;
const PAREN_RELEASE_RE =
  /\(\s*(?:(?:Season|Series|Part)\s*\d+|S\d{1,2}(?:E\d{1,3})?|Ep(?:isode)?s?\s*[\d\-–,\s]+(?:\s*Added)?|[\d\-–]+\s*Added|(?:19\d{2}|20[0-3]\d)(?:\s*-\s*(?:19\d{2}|20[0-3]\d))?|(?:Hindi|English|Eng|Tamil|Telugu|Malayalam|Kannada|Punjabi|Marathi|Bengali|Dual\s*Audio|Multi\s*Audio|Dubbed|Subbed|WEB-?DLP?|WEBRip|Blu-?Ray|HDRip|480p|540p|720p|1080p|2160p|4K|5\.1|7\.1|DD\+?5\.1|x26[45]|HEVC|ESubs?|Studio-?Dub)[^)]*)\s*\)/gi;
const RELEASE_SIGNAL_RE =
  /\b(?:Dual[\s.\-]*Audio|Multi[\s.\-]*Audio|WEB-?DLP?|WEBRip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|480p|540p|720p|1080p|2160p|4K|UHD|DDP?\s*5\.1|5\.1|7\.1|AAC|AC3|EAC3|Atmos|TrueHD|x26[45]|H\.?26[45]|HEVC|10[\s.\-]*bit|NF[\s.\-]*Series|NF[\s.\-]*Movie|Prime[\s.\-]*Video|PrimeVideo|Jio[\s.\-]*Hotstar|Hotstar|Disney\+?\s*Hotstar|Sony[\s.\-]*LIV|Zee5|MX[\s.\-]*Player|Studio[\s.\-]*Dub|ESubs?|MSubs?|Episode\s*\d+|VegaMovies|HDHub4U|4kHDHub|Movies4u|MovieBox|CNCVerse)\b/i;
const CUT_BOUNDARY_RE =
  /(?:^|\s|[:|\-/–—])(?:Dual[\s.\-]*Audio|Multi[\s.\-]*Audio|Hindi[\s.\-]+(?:Dubbed|ORG)|WEB-?DLP?|WEB-?Rip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|NF[\s.\-]*Series|NF[\s.\-]*Movie|Prime[\s.\-]*Video|PrimeVideo|Jio[\s.\-]*Hotstar|Hotstar|Disney\+?\s*Hotstar|Sony[\s.\-]*LIV|Zee5|MX[\s.\-]*Player|Apple[\s.\-]*TV\+?)\b.*/i;
const HARD_TOKEN_RE =
  /\b(?:480p|540p|720p|1080p|2160p|4K|8K|UHD|FHD|Full[\s.\-]*HD|WEB-?DLP?|WEBRip|WEB[\s.\-]*Rip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|DDP?\s*5\.1|DD\s*5\.1|5\.1|7\.1|2\.0|AAC(?:\s*[25]\.[01])?|AC3|EAC3|Atmos|TrueHD|DTS(?:-HD)?|FLAC|x264|x265|H\.?264|H\.?265|HEVC|AVC|10[\s.\-]*bit|8[\s.\-]*bit|ESubs?|E-?Sub|MSubs?|Subbed|Dubbed|Dual[\s.\-]*Audio|Multi[\s.\-]*Audio|Studio[\s.\-]*Dub|Uncut|Unrated|NF[\s.\-]*Series|NF[\s.\-]*Movie|Netflix|Amazon[\s.\-]*Prime|Prime[\s.\-]*Video|PrimeVideo|Disney\+?\s*Hotstar|Jio[\s.\-]*Hotstar|Hotstar|JioCinema|Zee5|SonyLIV|MX[\s.\-]*Player|Apple[\s.\-]*TV\+?|Hoichoi|SunNXT|VegaMovies|HDHub4U|4kHDHub|Movies4u|MovieBox|CNCVerse|SkymoviesHD|Filmyzilla|Filmywap)\b/gi;
const SOFT_TOKEN_RE =
  /\b(?:Hindi|English|Eng|Tamil|Telugu|Malayalam|Kannada|Punjabi|Marathi|Gujarati|Bengali|Urdu|Korean|Japanese|Spanish|French|German|Chinese|ORG|HQ|HD|NF|Full\s+Movie|Added|Complete\s+Season\s*\d+|Season\s*\d+|S\d{1,2}(?:E\d{1,3})?|Ep(?:isode)?s?\s*[\d\-–]+)\b/gi;
const TRAILING_YEAR_SEASON_RE =
  /(?:\s*[:|\-/–—]\s*|\s+)(?:(?:Season|Complete\s+Season)\s*\d+|S\d{1,2}|(?:Hindi|English|Dual|OTT)\b|202\d)$/i;
const YEAR_TOKEN_RE = /\b(?:19\d{2}|20[0-3]\d)\b/g;
const EMPTY_BRACKETS_RE = /\(\s*\)|\[\s*\]|\{\s*\}/g;
const ORPHAN_AMP_RE = /(?:\s+&\s+)(?=$|\s)/g;
const EDGE_PUNCT_RE = /^[\s\-–—:|/,.&+]+|[\s\-–—:|/,.&+]+$/g;
const MULTI_SPACE_RE = /\s{2,}/g;

const JUNK_HERO_SET = new Set([
  "home",
  "other",
  "all",
  "latest",
  "trending",
  "popular",
  "featured",
  "ayushflix"
]);

export function cleanMediaTitle(rawTitle = "") {
  const trimmed = String(rawTitle || "").trim();
  if (!trimmed) return "";

  const hasReleaseNoise = RELEASE_SIGNAL_RE.test(trimmed);
  let cleaned = trimmed.replace(SQUARE_BRACKET_RE, " ").replace(CURLY_BRACE_RE, " ");

  for (let i = 0; i < 3; i += 1) {
    const next = cleaned.replace(PAREN_RELEASE_RE, " ");
    if (next === cleaned) break;
    cleaned = next;
  }

  cleaned = cleaned.replace(CUT_BOUNDARY_RE, " ").replace(HARD_TOKEN_RE, " ");

  if (hasReleaseNoise) {
    cleaned = cleaned.replace(SOFT_TOKEN_RE, " ").replace(YEAR_TOKEN_RE, " ");
  }

  cleaned = cleaned
    .replace(EMPTY_BRACKETS_RE, " ")
    .replace(ORPHAN_AMP_RE, " ")
    .replace(MULTI_SPACE_RE, " ")
    .trim()
    .replace(EDGE_PUNCT_RE, "")
    .trim();

  for (let i = 0; i < 2; i += 1) {
    const next = cleaned.replace(TRAILING_YEAR_SEASON_RE, "").trim().replace(EDGE_PUNCT_RE, "").trim();
    if (!next || next === cleaned) break;
    cleaned = next;
  }

  return cleaned || trimmed;
}

export function isJunkHeroTag(raw = "") {
  const trimmed = String(raw || "").trim();
  if (!trimmed) return true;
  if (JUNK_HERO_SET.has(trimmed.toLowerCase())) return true;
  return (
    RELEASE_SIGNAL_RE.test(trimmed) ||
    HARD_TOKEN_RE.test(trimmed) ||
    /^(?:hindi|english|dual|ott|5\.1|7\.1|web-?dlp?|202\d)$/i.test(trimmed)
  );
}
