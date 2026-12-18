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

test("FirebaseBackend handles Firebase Auth, legacy migration, Firestore Watch Party, and QR login", async () => {
  const originalFetch = globalThis.fetch;
  const kvDocs = new Map();
  const fbUsers = new Map(); // email -> { uid, email, password, refreshToken, idToken }
  let fbSeq = 1;

  const makeJwt = (uid, email) => {
    const hdr = Buffer.from(JSON.stringify({ alg: "RS256", typ: "JWT" })).toString("base64url");
    const pay = Buffer.from(JSON.stringify({ sub: uid, user_id: uid, email })).toString("base64url");
    return `${hdr}.${pay}.sig`;
  };

  const putKv = (pathStr, val) => {
    const clean = String(pathStr || "").replace(/^\/+|\/+$/g, "");
    const parts = clean.split("/").filter(Boolean);
    const docId = parts.join("~");
    kvDocs.set(docId, {
      name: `projects/movieauth-46600/databases/(default)/documents/ayushflix_kv/${docId}`,
      fields: {
        path: { stringValue: clean },
        root: { stringValue: parts[0] || "" },
        scope: { stringValue: parts.length >= 2 ? `${parts[0]}/${parts[1]}` : clean },
        valueJson: { stringValue: JSON.stringify(val) }
      }
    });
    return JSON.parse(JSON.stringify(val));
  };

  const getKvVal = (pathStr) => {
    const doc = kvDocs.get(String(pathStr).replace(/\//g, "~"));
    return doc ? JSON.parse(doc.fields.valueJson.stringValue) : null;
  };

  globalThis.fetch = async (url, init = {}) => {
    const u = new URL(String(url));
    const method = (init.method || "GET").toUpperCase();
    const rawBody = typeof init.body === "string" ? init.body : "";

    if (u.hostname === "identitytoolkit.googleapis.com") {
      const reqBody = rawBody ? JSON.parse(rawBody) : {};
      const email = String(reqBody.email || "").trim().toLowerCase();
      if (u.pathname.endsWith(":signUp")) {
        if (fbUsers.has(email)) {
          return { ok: false, status: 400, text: async () => JSON.stringify({ error: { message: "EMAIL_EXISTS" } }) };
        }
        const uid = `fb-uid-${fbSeq++}`;
        const refreshToken = `fb-rt-${uid}`;
        const idToken = makeJwt(uid, email);
        fbUsers.set(email, { uid, email, password: reqBody.password, refreshToken, idToken });
        return {
          ok: true,
          status: 200,
          text: async () => JSON.stringify({ localId: uid, email, idToken, refreshToken, expiresIn: "3600" })
        };
      }
      if (u.pathname.endsWith(":signInWithPassword")) {
        const user = fbUsers.get(email);
        if (!user || user.password !== reqBody.password) {
          return {
            ok: false,
            status: 400,
            text: async () => JSON.stringify({ error: { message: "INVALID_LOGIN_CREDENTIALS" } })
          };
        }
        return {
          ok: true,
          status: 200,
          text: async () => JSON.stringify({
            localId: user.uid,
            email: user.email,
            idToken: user.idToken,
            refreshToken: user.refreshToken,
            expiresIn: "3600"
          })
        };
      }
    }

    if (u.hostname === "securetoken.googleapis.com") {
      const params = new URLSearchParams(rawBody);
      const rt = params.get("refresh_token");
      const matched = Array.from(fbUsers.values()).find((x) => x.refreshToken === rt);
      if (!matched) {
        return { ok: false, status: 400, text: async () => JSON.stringify({ error: { message: "INVALID_REFRESH_TOKEN" } }) };
      }
      return {
        ok: true,
        status: 200,
        text: async () => JSON.stringify({
          user_id: matched.uid,
          id_token: matched.idToken,
          refresh_token: matched.refreshToken,
          expires_in: "3600"
        })
      };
    }

    if (u.hostname === "firestore.googleapis.com") {
      if (u.pathname.endsWith(":runQuery") && method === "POST") {
        const q = JSON.parse(rawBody || "{}");
        const f = q?.structuredQuery?.where?.fieldFilter;
        const fName = f?.field?.fieldPath;
        const fVal = f?.value?.stringValue;
        const matched = Array.from(kvDocs.values())
          .filter((doc) => doc.fields?.[fName]?.stringValue === fVal)
          .map((document) => ({ document }));
        return {
          ok: true,
          status: 200,
          text: async () => JSON.stringify(matched),
          json: async () => matched
        };
      }
      const marker = "/documents/ayushflix_kv/";
      const idx = u.pathname.indexOf(marker);
      const docId = idx >= 0 ? decodeURIComponent(u.pathname.slice(idx + marker.length)) : "";
      if (method === "GET") {
        const doc = kvDocs.get(docId);
        if (!doc) return { ok: false, status: 404, text: async () => JSON.stringify({ error: { status: "NOT_FOUND" } }) };
        return { ok: true, status: 200, text: async () => JSON.stringify(doc), json: async () => doc };
      }
      if (method === "PATCH") {
        const payload = JSON.parse(rawBody || "{}");
        const doc = {
          name: `projects/movieauth-46600/databases/(default)/documents/ayushflix_kv/${docId}`,
          fields: payload.fields || {}
        };
        kvDocs.set(docId, doc);
        return { ok: true, status: 200, text: async () => JSON.stringify(doc), json: async () => doc };
      }
      if (method === "DELETE") {
        kvDocs.delete(docId);
        return { ok: true, status: 200, text: async () => "{}" };
      }
    }

    if (u.hostname === "vxdhcweqpssaawohmsbd.supabase.co") {
      if (u.pathname.endsWith("/rest/v1/rpc/check_supporter_hashes")) {
        const payload = JSON.parse(rawBody || "{}");
        const hashes = Array.isArray(payload.p_hashes) ? payload.p_hashes : [];
        const found = hashes.some((h) => {
          const val = getKvVal(`supporters/${h}`);
          return val === true || val?.hidePopup === true;
        });
        return { ok: true, status: 200, json: async () => found, text: async () => JSON.stringify(found) };
      }

      if (u.pathname.endsWith("/rest/v1/rpc/get_admin_announcements")) {
        const val = getKvVal("admin_announcements") || { activePopup: null, notifications: [] };
        return { ok: true, status: 200, json: async () => val, text: async () => JSON.stringify(val) };
      }

      return FirebaseBackend.handleHttpRequest(
        `${FIREBASE_RTDB_BASE_URL}${u.pathname}${u.search}`,
        init
      );
    }

    return { ok: false, status: 404, text: async () => "{}" };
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

    // Legacy RTDB account auto-migrates on first password login & keeps existing ownerId
    const legacyEmail = "legacy@ayushflix.app";
    const legacySalt = "abc12345";
    putKv(`legacy_accounts/${sha256Hex(legacyEmail)}`, {
      userId: "legacy-owner-uuid-99",
      email: legacyEmail,
      passwordSalt: legacySalt,
      passwordHash: sha256Hex(`${legacySalt}:oldpass99`)
    });
    const legacyLogin = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/auth/v1/token?grant_type=password`,
      {
        method: "POST",
        body: JSON.stringify({ email: legacyEmail, password: "oldpass99" })
      }
    );
    assert.equal(legacyLogin.status, 200);
    const legacySession = await legacyLogin.json();
    assert.equal(fbUsers.has(legacyEmail), true);
    assert.equal(getKvVal(`legacy_accounts/${sha256Hex(legacyEmail)}`), null);
    const ownerRes = await FirebaseBackend.handleHttpRequest(
      `${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/get_sync_owner`,
      {
        method: "POST",
        headers: { Authorization: `Bearer ${legacySession.access_token}` },
        body: "{}"
      }
    );
    assert.equal(await ownerRes.text(), "legacy-owner-uuid-99");

    // Supporter suppression blocks popup once donor email is flagged
    putKv(`supporters/${sha256Hex("donor@ayushflix.app")}`, { hidePopup: true });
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

    // Profile lock PIN set, verify (even with whitespace), change error, array coercion, and clear
    const setPinRes = await FirebaseBackend.handleHttpRequest(`${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/set_profile_pin`, {
      method: "POST",
      headers: { Authorization: `Bearer ${session.access_token}`, "Content-Type": "application/json" },
      body: JSON.stringify({ p_profile_id: 1, p_pin: "2580" })
    });
    assert.equal(setPinRes.status, 200);

    const verifyOk = JSON.parse(
      await (
        await FirebaseBackend.handleHttpRequest(`${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/verify_profile_pin`, {
          method: "POST",
          headers: { Authorization: `Bearer ${session.access_token}`, "Content-Type": "application/json" },
          body: JSON.stringify({ p_profile_id: 1, p_pin: " 2580 " })
        })
      ).text()
    );
    assert.equal(verifyOk[0]?.unlocked, true);

    const verifyBad = JSON.parse(
      await (
        await FirebaseBackend.handleHttpRequest(`${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/verify_profile_pin`, {
          method: "POST",
          headers: { Authorization: `Bearer ${session.access_token}`, "Content-Type": "application/json" },
          body: JSON.stringify({ p_profile_id: 1, p_pin: "1111" })
        })
      ).text()
    );
    assert.equal(verifyBad[0]?.unlocked, false);

    const missingCurrent = await FirebaseBackend.handleHttpRequest(`${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/set_profile_pin`, {
      method: "POST",
      headers: { Authorization: `Bearer ${session.access_token}`, "Content-Type": "application/json" },
      body: JSON.stringify({ p_profile_id: 1, p_pin: "9999" })
    });
    assert.equal(missingCurrent.status, 400);
    assert.match(await missingCurrent.text(), /Current PIN is required/);

    const clearPinRes = await FirebaseBackend.handleHttpRequest(`${FIREBASE_RTDB_BASE_URL}/rest/v1/rpc/clear_profile_pin`, {
      method: "POST",
      headers: { Authorization: `Bearer ${session.access_token}`, "Content-Type": "application/json" },
      body: JSON.stringify({ p_profile_id: 1, p_current_pin: "2580" })
    });
    assert.equal(clearPinRes.status, 200);

    // WebTV QR Login flow works signed out in Firebase mode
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

      // Simulate web approval via Firebase Auth refresh token + Firestore
      const fbRec = fbUsers.get("user@ayushflix.app");
      putKv(`tv_logins/${qrStart.code}`, {
        ...getKvVal(`tv_logins/${qrStart.code}`),
        status: "approved",
        userId: session.user.id,
        email: session.user.email,
        sessionToken: fbRec.refreshToken,
        idToken: fbRec.idToken
      });
      putKv(`tv_login_user_codes/${qrStart.displayCode}`, {
        ...getKvVal(`tv_login_user_codes/${qrStart.displayCode}`),
        status: "approved"
      });

      const pollApproved = await QrLoginService.poll(qrStart.code, qrStart.deviceNonce);
      assert.equal(pollApproved?.status, "approved");

      const exchanged = await QrLoginService.exchange(qrStart.code, qrStart.deviceNonce);
      assert.ok(exchanged && exchanged.access_token, QrLoginService.getLastError() || "qr exchange");
      assert.equal(exchanged.user.email, session.user.email);
      assert.equal(getKvVal(`tv_logins/${qrStart.code}`).status, "consumed");
      assert.equal(getKvVal(`tv_login_user_codes/${qrStart.displayCode}`).status, "consumed");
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
