<p align="center">
  <img src="assets/logo.png" alt="Ayushflix Logo" width="128" />
</p>
<p align="center">
  <img src="assets/wordmark.png" alt="Ayushflix" width="260" />
</p>

<h1 align="center">Ayushflix 3.0.0 — Full App Reformed</h1>

<p align="center">
  Unified streaming suite for <strong>Mobile (Android &amp; iOS)</strong>, <strong>Desktop (Windows, macOS &amp; Linux)</strong>, <strong>Android TV</strong>, and <strong>Smart TV (LG webOS &amp; Samsung Tizen)</strong>.
</p>

---

## Platforms Included

| Platform | Directory | Outputs |
| --- | --- | --- |
| **Android Mobile** | [`mobile/`](mobile/) | `Ayushflix-Mobile-3.0.0-*.apk` (universal + ABI splits) |
| **Android TV** | [`tv/`](tv/) | `Ayushflix-TV-3.0.0-*.apk` (universal + ABI splits) |
| **Desktop** | [`desktop/`](desktop/) | Windows `.msi`, macOS `.dmg` (`arm64` / `x86_64`), Linux `.deb` / `.rpm` / `.AppImage` |
| **Smart TV (webOS / Tizen)** | [`webtv/`](webtv/) | `Ayushflix-WebOS-3.0.0.ipk`, `Ayushflix-Tizen-3.0.0.wgt` |
| **webOS Homebrew Metadata** | [`webosbrew-meta/`](webosbrew-meta/) | [`webosbrew/apps.json`](webosbrew-meta/webosbrew/apps.json) |

## What Was Reformed in 3.0.0

- **Unified Branding & Logo**: Consistent Ayushflix identity, crimson app icon, and wordmark across Mobile, Desktop, Android TV, LG webOS, and Samsung Tizen.
- **Preloaded Catalog Source**: Preconfigured default catalog preloading normalized cleanly under the **Ayushflix** banner across Home shelves and Discover grids.
- **Clean Metadata & UI**: Cleaned media titles, filtered release junk tags, unified poster search grids without provider clutter, and removed external plugin/supporter gates.
- **Clean Stream Picker & Playback**: Stream pickers present **Quality + Language** only, automatically filtering out MPEG-DASH (`.mpd`) and promotional entries, with clean playback and subtitle overlays.
- **Instant Access & Offline Avatars**: Anonymous/local profile entry on startup with the 293 curated avatars bundled offline.
- **Telemetry**: Search, detail selection, watch progress, and playback error reporting unified for Ayushflix.
