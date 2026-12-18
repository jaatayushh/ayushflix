import { NuvioDialog } from "./nuvioDialog.js";
import { QrCodeGenerator } from "../../core/qr/qrCodeGenerator.js";
import { RELEASE_URL } from "../../core/firebase/firebaseBackend.js";

function escapeHtml(value) {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

let activeAnnouncementDialog = null;
let activeBannerTimer = null;

function openUrlOrCopy(url) {
  try {
    if (typeof globalThis.open === "function") {
      globalThis.open(url, "_blank", "noopener,noreferrer");
    }
  } catch (_) {}
  try {
    if (globalThis.navigator?.clipboard?.writeText) {
      void globalThis.navigator.clipboard.writeText(url);
    }
  } catch (_) {}
}

export function showAdminAnnouncementNotification({ announcement } = {}) {
  if (!announcement || typeof document === "undefined" || !document.body) {
    return null;
  }
  const existing = document.getElementById("admin-announcement-banner");
  if (existing) existing.remove();
  if (activeBannerTimer) {
    clearTimeout(activeBannerTimer);
    activeBannerTimer = null;
  }

  const banner = document.createElement("div");
  banner.id = "admin-announcement-banner";
  banner.className = "admin-ann-banner";
  banner.style.borderLeftColor = announcement.accentColor || "#E50914";

  const firstLinkBtn = (announcement.buttons || []).find((b) => b.actionType === "url" && b.url);
  banner.innerHTML = `
    <div class="admin-ann-banner-copy">
      ${announcement.badge ? `<span class="admin-ann-badge" style="background:${escapeHtml(announcement.accentColor || "#E50914")}">${escapeHtml(announcement.badge)}</span>` : ""}
      <div class="admin-ann-banner-title">${escapeHtml(announcement.title)}</div>
      <div class="admin-ann-banner-msg">${escapeHtml(announcement.message)}</div>
      ${firstLinkBtn ? `<div class="admin-ann-banner-link">${escapeHtml(firstLinkBtn.label)}: ${escapeHtml(firstLinkBtn.url)}</div>` : ""}
    </div>
  `;

  document.body.appendChild(banner);
  const durationMs = announcement.autoDismissSec > 0 ? announcement.autoDismissSec * 1000 : 12000;
  activeBannerTimer = setTimeout(() => {
    banner.remove();
    activeBannerTimer = null;
  }, durationMs);
  return banner;
}

export function showAdminAnnouncementPopup({ announcement, onDismiss = null } = {}) {
  if (!announcement || typeof document === "undefined" || !document.body) {
    return null;
  }
  if (activeAnnouncementDialog) {
    return activeAnnouncementDialog;
  }

  let closed = false;
  let autoTimer = null;
  let dialog = null;
  const finish = () => {
    if (closed) return;
    closed = true;
    if (autoTimer) {
      clearTimeout(autoTimer);
      autoTimer = null;
    }
    if (activeAnnouncementDialog === dialog) {
      activeAnnouncementDialog = null;
    }
    dialog?.destroy?.();
    onDismiss?.();
  };

  const firstUrlBtn = (announcement.buttons || []).find((b) => b.actionType === "url" && b.url);
  const showQr = Boolean(announcement.showQrForLinks && firstUrlBtn);

  const content = document.createElement("div");
  content.className = "admin-ann-content";
  content.innerHTML = `
    ${announcement.imageUrl ? `<img class="admin-ann-image" src="${escapeHtml(announcement.imageUrl)}" alt="">` : ""}
    ${announcement.badge ? `<div class="admin-ann-badge-row"><span class="admin-ann-badge" style="background:${escapeHtml(announcement.accentColor || "#E50914")}">${escapeHtml(announcement.badge)}</span></div>` : ""}
    ${showQr ? `
      <div class="support-popup-qr-wrap">
        <canvas class="support-popup-qr-canvas" aria-label="Announcement QR Code"></canvas>
      </div>
      <div class="admin-ann-url-caption">${escapeHtml(firstUrlBtn.url)}</div>
    ` : ""}
  `;

  const img = content.querySelector(".admin-ann-image");
  if (img) {
    img.addEventListener("error", () => {
      img.style.display = "none";
    });
  }

  if (showQr) {
    const canvas = content.querySelector(".support-popup-qr-canvas");
    if (canvas) {
      try {
        void QrCodeGenerator.generate(canvas, firstUrlBtn.url, 220);
      } catch (err) {
        console.warn("Unable to render announcement QR code", err);
      }
    }
  }

  const dialogButtons = (announcement.buttons || []).map((btn, idx) => ({
    label: btn.label,
    key: btn.id || `ann_btn_${idx}`,
    onAction: () => {
      if (btn.actionType === "url" && btn.url) {
        openUrlOrCopy(btn.url);
      } else if (btn.actionType === "share") {
        openUrlOrCopy(RELEASE_URL);
      }
      finish();
    }
  }));

  dialog = new NuvioDialog({
    title: announcement.title,
    subtitle: announcement.message,
    widthVw: 48,
    panelClassName: "app-update-dialog admin-ann-dialog",
    actionsClassName: "app-update-actions app-update-actions-install",
    content,
    buttons: dialogButtons,
    onDismiss: () => {
      if (!announcement.dismissible) return false;
      finish();
      return true;
    }
  });

  activeAnnouncementDialog = dialog;
  dialog.mount(document.body);

  if (announcement.autoDismissSec > 0) {
    autoTimer = setTimeout(() => {
      finish();
    }, announcement.autoDismissSec * 1000);
  }
  return dialog;
}
