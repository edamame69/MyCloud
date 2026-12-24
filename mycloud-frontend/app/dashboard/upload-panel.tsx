"use client";

import { useState } from "react";
import { formatSize } from "./format-size";

export type UploadRow = {
  id: string;
  name: string;
  folderLabel: string;
  size: number;
  uploadedBytes: number;
  phase: "queued" | "uploading" | "paused" | "failed" | "completing" | "ready";
  error?: string;
};

const phaseLabel: Record<UploadRow["phase"], string> = {
  queued: "Đang chờ",
  uploading: "Đang tải lên",
  paused: "Đã tạm dừng",
  failed: "Tải lên thất bại",
  completing: "Đang xác minh…",
  ready: "Đã tải lên",
};

export function UploadPanel({ rows, onPause, onResume }: {
  rows: UploadRow[];
  onPause: (id: string) => void;
  onResume: (id: string) => void;
}) {
  const [expanded, setExpanded] = useState(true);
  if (rows.length === 0) return null;

  const active = rows.filter((row) => row.phase === "uploading" || row.phase === "completing").length;
  const waiting = rows.filter((row) => row.phase === "queued").length;
  const paused = rows.filter((row) => row.phase === "paused").length;
  const failed = rows.filter((row) => row.phase === "failed").length;
  const finished = rows.filter((row) => row.phase === "ready").length;
  const summary = [active && `${active} đang tải`, waiting && `${waiting} đang chờ`, paused && `${paused} tạm dừng`,
    failed && `${failed} lỗi`, finished && `${finished} hoàn tất`].filter(Boolean).join(" · ");

  return (
    <aside className="uploads-panel" aria-labelledby="uploads-title" data-expanded={expanded}>
      <div className="uploads-header">
        <div>
          <h2 id="uploads-title">Tải lên</h2>
          <p role="status">{summary}</p>
        </div>
        <button type="button" className="uploads-toggle" aria-expanded={expanded} aria-controls="uploads-list"
          onClick={() => setExpanded((current) => !current)}>
          {expanded ? "Thu gọn" : "Mở khung"}
        </button>
      </div>
      <ul id="uploads-list" className="uploads-list" hidden={!expanded}>
        {rows.map((row) => {
          const action = row.phase === "uploading" ? "Tạm dừng"
            : row.phase === "paused" ? "Tiếp tục" : row.phase === "failed" ? "Thử lại" : null;
          return (
            <li key={row.id} className="uploads-row" data-phase={row.phase}>
              <div className="uploads-row-header">
                <div className="uploads-row-name">
                  <strong id={`upload-${row.id}`}>{row.name}</strong>
                  <span>{row.folderLabel}</span>
                </div>
                {action && (
                  <button type="button" title={action} aria-label={`${action} ${row.name}`}
                    className="uploads-action" onClick={() => row.phase === "uploading" ? onPause(row.id) : onResume(row.id)}>
                    <span aria-hidden="true">{row.phase === "uploading" ? "Ⅱ" : row.phase === "paused" ? "▶" : "↻"}</span>
                  </button>
                )}
              </div>
              {row.phase !== "ready" && (
                <progress aria-labelledby={`upload-${row.id}`} max={Math.max(1, row.size)}
                  value={row.size === 0 && row.phase === "completing" ? 1 : row.uploadedBytes} />
              )}
              <div className="uploads-row-detail">
                <span>{phaseLabel[row.phase]}</span>
                <span>{formatSize(row.uploadedBytes)} / {formatSize(row.size)}</span>
              </div>
              {row.error && <p className="uploads-error" role="status">{row.error}</p>}
            </li>
          );
        })}
      </ul>
    </aside>
  );
}
