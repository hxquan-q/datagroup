/** Saves a URL as a file through a temporary link; object URLs are revoked after the click. */
export function downloadUrl(url: string, filename: string, revoke: boolean) {
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  if (revoke) window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function downloadBlob(blob: Blob, filename: string) {
  downloadUrl(URL.createObjectURL(blob), filename, true);
}
