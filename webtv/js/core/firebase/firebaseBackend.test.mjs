import assert from "node:assert/strict";
import test from "node:test";
import crypto from "node:crypto";

const storage = new Map();
globalThis.localStorage = {
  getItem: (k) => (storage.has(String(k)) ? storage.get(String(k)) : null),
  setItem: (k, v) => storage.set(String(k), String(v)),
  removeItem: (k) => storage.delete(String(k))
};

const { FirebaseBackend, SupportPopupController, sha256Hex, FIREBASE_RTDB_BASE_URL, DEVICE_LINK_URL } = await import(
  "./firebaseBackend.js"
);
const { QrLoginService } = await import("../auth/qrLoginService.js");
const { SessionStore } = await import("../storage/sessionStore.js");
const { RealtimeSocket } = await import("../network/realtimeClient.js");

test("sha256Hex matches Node crypto SHA-256 across ASCII and UTF-8", () => {
  for (const input of ["", "ayushflix@example.com", "nuvio-web-1234567890abcdef", "hello-🔥"]) {
    assert.equal(sha256Hex(input), crypto.createHash("sha256").update(input, "utf8").digest("hex"));
  }
});

test("FirebaseBackend handles email signup, signin, TV pairing, and Watch Party lifecycle", async () => {
  const originalFetch = globalThis.fetch;
  const db = {};

  const rtdbGet = (path) => {
    const clean = path.replace(/^ayushflix_v3\/?/, "").replace(/\.json$/, "");
    if (!clean) return db;
    const parts = clean.split("/");
    let cur = db;
    for (const part of parts) {
      if (cur == null || typeof cur !== "object") return null;
      cur = cur[part];
    }
    return cur ?? null;
  };
  const rtdbSet = (path, val, merge = false) => {
    const clean = path.replace(/^ayushflix_v3\/?/, "").replace(/\.json$/, "");
    const parts = clean.split("/");
    let cur = db;
    for (let i = 0; i < parts.length - 1; i += 1) {
      if (!cur[parts[i]] || typeof cur[parts[i]] !== "object") cur[parts[i]] = {};
      cur = cur[parts[i]];
    }
    const last = parts[parts.length - 1];
    if (merge && cur[last] && typeof cur[last] === "object" && val && typeof val === "object") {
      Object.assign(cur[last], val);
    } else {
      cur[last] = val;
    }
    return cur[last];
  };
  const rtdbDel = (path) => {
    const clean = path.replace(/^ayushflix_v3\/?/, "").replace(/\.json$/, "");
    const parts = clean.split("/");
    let cur = db;
    for (let i = 0; i < parts.length - 1; i += 1) {
      cur = cur?.[parts[i]];
      if (!cur) return;
    }
    delete cur[parts[parts.length - 1]];
  };

  globalThis.fetch = async (url, init = {}) => {
    const u = new URL(String(url));
    const p = u.pathname.replace(/^\//, "");
    const method = (init.method || "GET").toUpperCase();
    const body = init.body ? JSON.parse(init.body) : null;
    let out = null;
    if (method === "GET") out = rtdbGet(p);
    else if (method === "PUT") out = rtdbSet(p, body, false);
    else if (method === "PATCH") out = rtdbSet(p, body, true);
    else if (method === "DELETE") rtdbDel(p);
    return {
      ok: true,
      status: 200,
      text: async () => JSON.stringify(out),
      json: async () => out
    };
  };

  try {
    const signupRes = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/auth/v1/signup`,
      {
        method: "POST",
        body: JSON.stringify({ email: "user@ayushflix.app", password: "secret123" })
      }
    );
    assert.equal(signupRes.status, 200);
    const session = await signupRes.json();
    assert.ok(session.access_token);
    assert.equal(session.user.email, "user@ayushflix.app");

    const badLogin = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/auth/v1/token?grant_type=password`,
      {
        method: "POST",
        body: JSON.stringify({ email: "user@ayushflix.app", password: "wrong" })
      }
    );
    assert.equal(badLogin.status, 400);

    const createPartyRes = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/watch_party_create`,
      {
        method: "POST",
        headers: { Authorization: `Bearer ${session.access_token}` },
        body: JSON.stringify({
          p_device_id: "host-tv-1",
          p_display_name: "Host TV",
          p_profile_index: 1,
          p_media: { content_id: "tt0133093", content_type: "movie", title: "The Matrix" }
        })
      }
    );
    assert.equal(createPartyRes.status, 200);
    const created = await createPartyRes.json();
    assert.equal(created.ok, true);
    assert.equal(created.members.length, 1);

    const guestHdr = Buffer.from(JSON.stringify({ alg: "HS256", typ: "JWT" })).toString("base64url");
    const guestPayload = Buffer.from(JSON.stringify({ sub: "guest-user-2", email: "guest@example.com" })).toString("base64url");
    const guestJwt = `${guestHdr}.${guestPayload}.sig`;

    const crossLinkRes = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/watch_party_link_profile`,
      {
        method: "POST",
        headers: { Authorization: `Bearer ${guestJwt}` },
        body: JSON.stringify({ p_device_id: "guest-phone-2", p_profile_index: 1 })
      }
    );
    const crossLink = await crossLinkRes.json();
    assert.equal(crossLink.error, "party_not_found");

    const joinRes = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/watch_party_join`,
      {
        method: "POST",
        headers: { Authorization: `Bearer ${guestJwt}` },
        body: JSON.stringify({
          p_code: created.party.code,
          p_device_id: "guest-phone-2",
          p_display_name: "Guest Phone",
          p_profile_index: 1
        })
      }
    );
    const joined = await joinRes.json();
    assert.equal(joined.ok, true);
    assert.equal(joined.members.length, 2);
    assert.notEqual(joined.member_id, created.party.host_member_id);

    const msgRes = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/watch_party_send_message`,
      {
        method: "POST",
        headers: { Authorization: `Bearer ${guestJwt}` },
        body: JSON.stringify({
          p_party_id: created.party.id,
          p_device_id: "guest-phone-2",
          p_body: "Ready!"
        })
      }
    );
    const msgJson = await msgRes.json();
    assert.equal(msgJson.message.body, "Ready!");
    assert.equal(msgJson.message.mine, true);

    const listRes = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/watch_party_list_messages`,
      {
        method: "POST",
        headers: { Authorization: `Bearer ${session.access_token}` },
        body: JSON.stringify({ p_party_id: created.party.id, p_device_id: "host-tv-1", p_after: 0 })
      }
    );
    const listed = await listRes.json();
    assert.equal(listed.messages.length, 1);
    assert.equal(listed.messages[0].mine, false);

    // RealtimeSocket uses Firebase polling without constructing a WebSocket
    let wsConstructed = false;
    const sock = new RealtimeSocket({
      url: `wss://movieauth-46600-default-rtdb.firebaseio.com/realtime/v1/websocket`,
      createWebSocket: () => {
        wsConstructed = true;
        throw new Error("Should not create WebSocket in Firebase mode");
      }
    });
    const chan = sock.channel(`watch-party:${created.party.id}`, {
      presenceKey: joined.member_id
    });
    chan.subscribe();
    await new Promise((r) => setTimeout(r, 40));
    assert.equal(wsConstructed, false);
    assert.equal(chan.isSubscribed, true);
    sock.removeChannel(chan);

    // Supporter suppression blocks popup once donor email is flagged
    db.supporters = {
      [sha256Hex("donor@ayushflix.app")]: { hidePopup: true }
    };
    assert.equal(await FirebaseBackend.isSupporterSuppressed(["donor@ayushflix.app"]), true);
    assert.equal(await FirebaseBackend.isSupporterSuppressed(["other@ayushflix.app"]), false);

    storage.set("ayushflix_launch_count", "3");
    let shown = false;
    const triggered = await SupportPopupController.evaluateOnAppLaunch({
      email: "donor@ayushflix.app",
      onShowPopup: () => {
        shown = true;
      }
    });
    assert.equal(triggered, false);
    assert.equal(shown, false);

    // WebTV QR Login flow works signed out in Firebase mode without anonymous signup crash
    const hadDocument = Object.prototype.hasOwnProperty.call(globalThis, "document");
    const prevDocument = globalThis.document;
    globalThis.document = {};
    try {
      SessionStore.clear();
      const qrStart = await QrLoginService.start();
      assert.ok(qrStart && qrStart.code && qrStart.displayCode, QrLoginService.getLastError() || "qr start");
      assert.equal(qrStart.verificationUri, DEVICE_LINK_URL);
      assert.equal(qrStart.loginUrl, `${DEVICE_LINK_URL}?code=${qrStart.displayCode}`);

      const pollPending = await QrLoginService.poll(qrStart.code, qrStart.deviceNonce);
      assert.equal(pollPending?.status, "pending");

      // Simulate web approval (/link?code=...)
      const approveToken = "approvedtoken1234567890abcdef";
      db.sessions[approveToken] = { userId: session.user.id, email: session.user.email, createdAt: Date.now() };
      db.tv_logins[qrStart.code].status = "approved";
      db.tv_logins[qrStart.code].userId = session.user.id;
      db.tv_logins[qrStart.code].email = session.user.email;
      db.tv_logins[qrStart.code].sessionToken = approveToken;
      db.tv_login_user_codes[qrStart.displayCode].status = "approved";

      const pollApproved = await QrLoginService.poll(qrStart.code, qrStart.deviceNonce);
      assert.equal(pollApproved?.status, "approved");

      const exchanged = await QrLoginService.exchange(qrStart.code, qrStart.deviceNonce);
      assert.ok(exchanged && exchanged.access_token, QrLoginService.getLastError() || "qr exchange");
      assert.equal(exchanged.user.email, session.user.email);
      assert.equal(db.tv_logins[qrStart.code].status, "consumed");
      assert.equal(db.tv_login_user_codes[qrStart.displayCode].status, "consumed");
    } finally {
      if (hadDocument) {
        globalThis.document = prevDocument;
      } else {
        delete globalThis.document;
      }
    }
  } finally {
    globalThis.fetch = originalFetch;
  }
});
