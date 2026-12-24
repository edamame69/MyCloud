"use client";

import { useRouter } from "next/navigation";
import { useId, useState } from "react";

const downloadErrors: Record<number, string> = {
  403: "Bạn không có quyền tải tệp này.",
  404: "Tệp không còn tồn tại.",
  409: "Tệp chưa sẵn sàng để tải xuống.",
};

export default function DownloadFileButton({ fileId, name }: { fileId: string; name: string }) {
  const router = useRouter();
  const feedbackId = useId();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");

  async function download() {
    if (pending) return;
    setPending(true);
    setError("");
    try {
      const response = await fetch(`/api/files/${encodeURIComponent(fileId)}/download`, { cache: "no-store" });
      if (response.status === 401) {
        router.replace("/login?session=expired");
        return;
      }
      if (!response.ok) {
        setError(downloadErrors[response.status] ?? "Không thể tải xuống. Vui lòng thử lại.");
        return;
      }

      const { downloadUrl }: { downloadUrl: string } = await response.json();
      const url = new URL(downloadUrl);
      if (url.protocol !== "https:") {
        setError("Liên kết tải xuống không hợp lệ.");
        return;
      }
      const link = document.createElement("a");
      link.href = url.href;
      link.rel = "noreferrer";
      link.click();
    } catch {
      setError("Không thể tải xuống. Vui lòng thử lại.");
    } finally {
      setPending(false);
    }
  }

  return (
    <>
      <button type="button" className="download-button" disabled={pending}
        aria-label={pending ? `Đang chuẩn bị tải xuống ${name}` : `Tải xuống ${name}`}
        aria-describedby={error ? feedbackId : undefined} onClick={download}>
        {pending ? "Đang chuẩn bị…" : "Tải xuống"}
      </button>
      <p id={feedbackId} className="download-feedback" role="status">{error}</p>
    </>
  );
}
