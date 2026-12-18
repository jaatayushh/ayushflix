import test from "node:test";
import assert from "node:assert/strict";

import {
  sanitizeAnnouncementUrl,
  normalizeAnnouncement,
  evaluateAnnouncementDecision
} from "./adminAnnouncement.js";

test("sanitizeAnnouncementUrl rejects script schemes and keeps valid http/deep URLs", () => {
  assert.equal(sanitizeAnnouncementUrl("javascript:alert(1)"), "");
  assert.equal(sanitizeAnnouncementUrl("data:text/html,xss"), "");
  assert.equal(
    sanitizeAnnouncementUrl("https://github.com/jaatayushh/ayushflix"),
    "https://github.com/jaatayushh/ayushflix"
  );
  assert.equal(sanitizeAnnouncementUrl("tg://resolve?domain=ayushflix"), "tg://resolve?domain=ayushflix");
});

test("evaluateAnnouncementDecision enforces maxImpressions, startAfterLaunches, launchInterval, and daily cooldown", () => {
  const campaign = {
    id: "camp_freq",
    enabled: true,
    kind: "both",
    badge: "PROMO",
    title: "Ayushflix 3.5.0",
    message: "Smart stream recommendations live!",
    accentColor: "#22C55E",
    targetPlatforms: ["webtv"],
    displayMode: "always",
    maxImpressions: 2,
    launchInterval: 2,
    startAfterLaunches: 1,
    autoDismissSec: 10,
    buttons: [{ id: "b1", label: "Open", actionType: "url", url: "https://github.com/jaatayushh/ayushflix", style: "primary" }]
  };

  // Launch 1 -> skipped because startAfterLaunches=1
  const r1 = evaluateAnnouncementDecision(campaign, { platform: "webtv", state: null, nowMs: 1000 });
  assert.equal(r1.shouldShow, false);
  assert.equal(r1.reason, "before_start_launch");

  // Launch 2 -> shown (#1)
  const r2 = evaluateAnnouncementDecision(campaign, { platform: "webtv", state: r1.nextState, nowMs: 2000 });
  assert.equal(r2.shouldShow, true);
  assert.equal(r2.showPopup, true);
  assert.equal(r2.showNotification, true);

  // Launch 3 -> skipped because launchInterval=2
  const r3 = evaluateAnnouncementDecision(campaign, { platform: "webtv", state: r2.nextState, nowMs: 3000 });
  assert.equal(r3.shouldShow, false);
  assert.equal(r3.reason, "launch_interval_skip");

  // Launch 4 -> shown (#2, hits maxImpressions=2)
  const r4 = evaluateAnnouncementDecision(campaign, { platform: "webtv", state: r3.nextState, nowMs: 4000 });
  assert.equal(r4.shouldShow, true);

  // Launch 6 -> blocked permanently by maxImpressions=2
  const r5 = evaluateAnnouncementDecision(campaign, { platform: "webtv", state: r4.nextState, nowMs: 5000 });
  const r6 = evaluateAnnouncementDecision(campaign, { platform: "webtv", state: r5.nextState, nowMs: 6000 });
  assert.equal(r6.shouldShow, false);
  assert.equal(r6.reason, "max_impressions");

  // Wrong platform is ignored
  const wrongPlat = evaluateAnnouncementDecision(campaign, { platform: "mobile", state: null, nowMs: 1000 });
  assert.equal(wrongPlat.shouldShow, false);
  assert.equal(wrongPlat.reason, "platform_mismatch");

  // Granular Smart TV platform targeting (tizen only)
  const tizenOnly = { ...campaign, id: "camp_tizen", targetPlatforms: ["tizen"], startAfterLaunches: 0 };
  assert.equal(evaluateAnnouncementDecision(tizenOnly, { platform: "webtv", subPlatform: "tizen", state: null, nowMs: 1000 }).shouldShow, true);
  assert.equal(evaluateAnnouncementDecision(tizenOnly, { platform: "webtv", subPlatform: "webos", state: null, nowMs: 1000 }).shouldShow, false);

  // Expired campaign is ignored
  const expired = normalizeAnnouncement({ ...campaign, expiresAt: 500 });
  const expDecision = evaluateAnnouncementDecision(expired, { platform: "webtv", state: null, nowMs: 1000 });
  assert.equal(expDecision.shouldShow, false);
  assert.equal(expDecision.reason, "expired");
});
