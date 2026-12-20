import test from "node:test";
import assert from "node:assert/strict";

import {
  getRecommendedStreamIdentityKey,
  scoreStreamForRecommendation,
  selectRecommendedStream,
  promoteRecommendedStream
} from "./streamRecommendation.js";

test("scoreStreamForRecommendation penalizes incompatible Dolby Vision and AV1 on legacy TVs", () => {
  const legacyCaps = {
    supportsHevc: false,
    supportsAv1: false,
    supportsVp9: true,
    supportsEac3: false,
    supportsDts: false,
    supportsHdr: false,
    isLegacy: true,
    isConstrained: true,
    isWebOS: true,
    connectionMbps: 15,
    effectiveType: "4g"
  };

  const incompatibleDvAv1 = {
    id: "dv-av1",
    url: "https://cdn.example.com/movie.4k.dv.av1.mkv",
    quality: "2160p",
    name: "Torrentio 4K DV AV1 DTS",
    description: "2160p Dolby Vision AV1 DTS-HD"
  };
  const compatible1080pMp4 = {
    id: "h264-mp4",
    url: "https://cdn.example.com/movie.1080p.x264.mp4",
    quality: "1080p",
    name: "Torrentio 1080p H.264 MP4",
    description: "1080p WEB-DL x264 AAC MP4",
    behaviorHints: { videoSize: 2.2 * 1024 * 1024 * 1024 }
  };

  assert.ok(
    scoreStreamForRecommendation(compatible1080pMp4, { capabilities: legacyCaps }) >
      scoreStreamForRecommendation(incompatibleDvAv1, { capabilities: legacyCaps })
  );
});

test("selectRecommendedStream prefers reachable fast mirror over failing or slow server", async () => {
  const deadFastLooking = {
    id: "dead-4k",
    url: "https://dead.example.com/video.2160p.mp4",
    quality: "2160p",
    name: "4K HDR Instant",
    description: "2160p HDR MP4"
  };
  const live1080 = {
    id: "live-1080",
    url: "https://healthy.example.com/video.1080p.mp4",
    quality: "1080p",
    name: "1080p Direct MP4",
    description: "1080p MP4",
    behaviorHints: { videoSize: 2.5 * 1024 * 1024 * 1024 }
  };

  const winner = await selectRecommendedStream([deadFastLooking, live1080], {
    fetchImpl: async (url) => {
      if (String(url).includes("dead.example.com")) {
        return { ok: false, status: 503 };
      }
      return { ok: true, status: 206 };
    }
  });

  assert.equal(winner?.key, getRecommendedStreamIdentityKey(live1080));
});

test("promoteRecommendedStream moves chosen stream to top after any partyShared rows", () => {
  const party = { id: "party", partyShared: true, url: "https://party.example.com/a.mp4" };
  const s1 = { id: "s1", url: "https://a.example.com/1.mp4" };
  const s2 = { id: "s2", url: "https://b.example.com/2.mp4" };
  const key2 = getRecommendedStreamIdentityKey(s2);

  const promoted = promoteRecommendedStream([party, s1, s2], key2);
  assert.deepEqual(
    promoted.map((x) => x.id),
    ["party", "s2", "s1"]
  );
});

test("scoreStreamForRecommendation prefers R2 direct over Pixeldrain ORB-blocked stream in browser runtime", () => {
  const browserCaps = {
    supportsHevc: false,
    supportsAv1: true,
    supportsVp9: true,
    supportsEac3: false,
    supportsDts: false,
    supportsHdr: false,
    isLegacy: false,
    isConstrained: false,
    isWebOS: false,
    isBrowser: true,
    isIosSafari: false,
    connectionMbps: 35,
    effectiveType: "4g"
  };
  const pixeldrain = {
    id: "pd",
    url: "https://pixeldrain.dev/api/file/kd96UDzU?download",
    quality: "1080p",
    name: "HDhub4u 1080p Pixeldrain",
    description: "1080p x264 MKV"
  };
  const r2 = {
    id: "r2",
    url: "https://701ab416771ea1b49a24683d35a33206.r2.cloudflarestorage.com/hub/movie.mkv",
    quality: "1080p",
    name: "HDhub4u 1080p FSLv2 R2",
    description: "1080p x264 MKV"
  };
  const corsProbe = { ok: null, corsBlocked: true, rttMs: 900, status: 0, estimatedMbps: 0 };
  const r2Score = scoreStreamForRecommendation(r2, { capabilities: browserCaps, probeResult: corsProbe });
  const pdScore = scoreStreamForRecommendation(pixeldrain, { capabilities: browserCaps, probeResult: corsProbe });
  assert.ok(r2Score > pdScore && r2Score > 0);
});
