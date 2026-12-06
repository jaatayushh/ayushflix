import { NuvioDialog } from "./nuvioDialog.js";
import { QrCodeGenerator } from "../../core/qr/qrCodeGenerator.js";
import { KOFI_URL } from "../../core/firebase/firebaseBackend.js";
import { Platform } from "../../platform/index.js";

function escapeHtml(value) {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

let activeSupportDialog = null;

export function showSupportPopupPrompt({ supportId = "", onDismiss = null } = {}) {
  if (typeof document === "undefined" || !document.body) {
    return null;
  }
  if (activeSupportDialog) {
    return activeSupportDialog;
  }

  let closed = false;
  const finish = () => {
    if (closed) return;
    closed = true;
    if (activeSupportDialog === dialog) {
      activeSupportDialog = null;
    }
    onDismiss?.();
  };

  const content = document.createElement("div");
  content.className = "support-popup-content";
  content.innerHTML = `
    <div class="support-popup-qr-wrap">
      <canvas class="support-popup-qr-canvas" aria-label="Ko-fi QR Code"></canvas>
    </div>
    <div class="support-popup-url">ko-fi.com/jaatayushh</div>
    ${supportId ? `<div class="support-popup-id">Support ID: ${escapeHtml(supportId)} • Press Back to close</div>` : ""}
  `;

  const canvas = content.querySelector(".support-popup-qr-canvas");
  if (canvas) {
    try {
      void QrCodeGenerator.generate(canvas, KOFI_URL, 260);
    } catch (error) {
      console.warn("Unable to render Ko-fi QR code", error);
    }
  }

  const dialog = new NuvioDialog({
    title: "Support Ayushflix",
    subtitle: "Ayushflix is 100% free with zero ads. Scan the QR code on your phone or donate on Ko-fi to keep it growing!",
    widthVw: 46,
    panelClassName: "app-update-dialog support-popup-dialog",
    actionsClassName: "app-update-actions app-update-actions-install",
    content,
    buttons: [
      {
        label: "Donate to Ko-fi",
        key: "donate",
        onAction: () => {
          try {
            if (typeof Platform?.openUrl === "function") {
              Platform.openUrl(KOFI_URL);
            } else if (typeof window?.open === "function") {
              window.open(KOFI_URL, "_blank");
            }
          } catch (_) {}
          finish();
        }
      }
    ],
    onDismiss: finish
  });

  activeSupportDialog = dialog;
  dialog.mount(document.body);
  return dialog;
}
