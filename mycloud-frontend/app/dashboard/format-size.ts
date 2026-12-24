const sizeFormat = new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 1 });

export function formatSize(bytes: number) {
  if (bytes < 1000) return `${sizeFormat.format(bytes)} B`;
  if (bytes < 1_000_000) return `${sizeFormat.format(bytes / 1000)} KB`;
  if (bytes < 1_000_000_000) return `${sizeFormat.format(bytes / 1_000_000)} MB`;
  return `${sizeFormat.format(bytes / 1_000_000_000)} GB`;
}
