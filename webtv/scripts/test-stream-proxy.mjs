import test from "node:test";
import assert from "node:assert/strict";
import { rewriteHlsManifest, handleStreamProxyRequest } from "../api/_streamProxyCore.mjs";
import { resolveBrowserPlaybackProxyUrl } from "../js/core/network/streamProxyUrl.js";

test("rewriteHlsManifest rewrites variant playlists, keys, audio media URIs, and segments", () => {
  const raw = [
    "#EXTM3U",
    '#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="English",URI="audio/eng.m3u8?token=1"',
    "#EXT-X-STREAM-INF:BANDWIDTH=1200000",
    "720p/index.m3u8",
    '#EXT-X-KEY:METHOD=AES-128,URI="https://keys.example.com/k.bin"',
    "seg_001.ts"
  ].join("\n");

  const rewritten = rewriteHlsManifest(raw, "http://129.225.106.195/proxy/bound/master.m3u8");
  assert.match(
    rewritten,
    /URI="\/api\/proxy\?url=http%3A%2F%2F129\.225\.106\.195%2Fproxy%2Fbound%2Faudio%2Feng\.m3u8%3Ftoken%3D1"/
  );
  assert.match(
    rewritten,
    /^\/api\/proxy\?url=http%3A%2F%2F129\.225\.106\.195%2Fproxy%2Fbound%2F720p%2Findex\.m3u8$/m
  );
  assert.match(
    rewritten,
    /URI="\/api\/proxy\?url=https%3A%2F%2Fkeys\.example\.com%2Fk\.bin"/
  );
  assert.match(
    rewritten,
    /^\/api\/proxy\?url=http%3A%2F%2F129\.225\.106\.195%2Fproxy%2Fbound%2Fseg_001\.ts$/m
  );
});

test("resolveBrowserPlaybackProxyUrl proxies http streams on https origins and keeps http/native untouched", () => {
  const proxied = resolveBrowserPlaybackProxyUrl("http://129.225.106.195/proxy/bound?d=abc", {
    locationObj: { protocol: "https:", origin: "https://ayushflix.vercel.app" },
    isBrowser: true
  });
  assert.equal(
    proxied,
    "https://ayushflix.vercel.app/api/proxy?url=http%3A%2F%2F129.225.106.195%2Fproxy%2Fbound%3Fd%3Dabc"
  );
  assert.equal(resolveBrowserPlaybackProxyUrl(proxied, {
    locationObj: { protocol: "https:", origin: "https://ayushflix.vercel.app" },
    isBrowser: true
  }), proxied);
  assert.equal(
    resolveBrowserPlaybackProxyUrl("http://129.225.106.195/a.m3u8", {
      locationObj: { protocol: "http:", origin: "http://127.0.0.1:4173" },
      isBrowser: true
    }),
    "http://129.225.106.195/a.m3u8"
  );
});

test("handleStreamProxyRequest blocks loopback and private hosts", async () => {
  const headers = {};
  let statusCode = 0;
  let body = "";
  const mockRes = {
    headersSent: false,
    writableEnded: false,
    setHeader(k, v) {
      headers[k.toLowerCase()] = v;
    },
    writeHead(code) {
      statusCode = code;
      this.headersSent = true;
    },
    end(chunk = "") {
      body += String(chunk);
      this.writableEnded = true;
    }
  };
  await handleStreamProxyRequest(
    { method: "GET", url: "/api/proxy?url=http%3A%2F%2F127.0.0.1%3A2710%2Fsettings", headers: { host: "localhost" } },
    mockRes
  );
  assert.equal(statusCode, 403);
  assert.equal(headers["access-control-allow-origin"], "*");
  assert.match(body, /Blocked target URL/);
});
