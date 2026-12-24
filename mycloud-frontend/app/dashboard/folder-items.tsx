"use client";

import { useRouter } from "next/navigation";
import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import CreateFolderDialog from "./create-folder-dialog";
import DownloadFileButton from "./download-file-button";
import { useDashboardUploads } from "./dashboard-uploads";
import { formatSize } from "./format-size";
import { loadFolderItems, type FolderItemsResult } from "./load-folder-items";

type ListingState =
  | { status: "loading" }
  | Exclude<FolderItemsResult, { status: "unauthorized" }>;

const dateFormat = new Intl.DateTimeFormat("vi-VN");

function folderHref(id: string) {
  return `/dashboard?folderId=${encodeURIComponent(id)}`;
}

export default function FolderItems({ folderId }: { folderId: string | null }) {
  const router = useRouter();
  const [state, setState] = useState<ListingState>({ status: "loading" });
  const [attempt, setAttempt] = useState(0);
  const [draggingFiles, setDraggingFiles] = useState(false);
  const dragDepth = useRef(0);
  const fileInput = useRef<HTMLInputElement>(null);
  const { addFiles, revisions } = useDashboardUploads();
  const targetId = folderId?.toLowerCase() ?? null;
  const revision = revisions.get(targetId) ?? 0;
  const folderLabel = state.status === "ready" ? state.breadcrumbs.at(-1)?.name ?? "Tệp của tôi"
    : folderId ? "Thư mục" : "Tệp của tôi";

  useEffect(() => {
    const request = new AbortController();

    async function load() {
      try {
        const result = await loadFolderItems(folderId, request.signal);
        if (request.signal.aborted) return;
        if (result.status === "unauthorized") {
          router.replace("/login?session=expired");
        } else {
          setState(result);
        }
      } catch {
        if (!request.signal.aborted) setState({ status: "error" });
      }
    }

    void load();
    return () => request.abort();
  }, [attempt, folderId, revision, router]);

  function queueFiles(files: FileList | null) {
    if (!files || state.status !== "ready") return;
    addFiles(Array.from(files), { folderId: targetId, folderLabel });
  }

  return (
    <section className="dashboard-panel root-items" aria-labelledby="root-items-title" aria-busy={state.status === "loading"}
      data-dragging={draggingFiles}
      onDragEnter={(event) => {
        if (state.status !== "ready" || !event.dataTransfer.types.includes("Files")) return;
        dragDepth.current++;
        setDraggingFiles(true);
      }}
      onDragOver={(event) => {
        if (state.status !== "ready" || !event.dataTransfer.types.includes("Files")) return;
        event.preventDefault();
        event.dataTransfer.dropEffect = "copy";
      }}
      onDragLeave={() => {
        dragDepth.current = Math.max(0, dragDepth.current - 1);
        if (dragDepth.current === 0) setDraggingFiles(false);
      }}
      onDrop={(event) => {
        if (!event.dataTransfer.types.includes("Files")) return;
        event.preventDefault();
        dragDepth.current = 0;
        setDraggingFiles(false);
        queueFiles(event.dataTransfer.files);
      }}>
      {folderId !== null && (
        <nav className="folder-breadcrumb" aria-label="Đường dẫn thư mục">
          <ol>
            <li><Link href="/dashboard">Tệp của tôi</Link></li>
            {state.status === "ready" && state.breadcrumbs.map((folder) => (
              <li key={folder.id}>
                <span aria-hidden="true">›</span>
                {folder.id === folderId.toLowerCase()
                  ? <span aria-current="page">{folder.name}</span>
                  : <Link href={folderHref(folder.id)}>{folder.name}</Link>}
              </li>
            ))}
          </ol>
        </nav>
      )}
      <div className="workspace-title">
        <h1 id="root-items-title">{folderLabel}</h1>
        {state.status === "ready" && (
          <div className="workspace-actions">
            <span className="workspace-count">{state.files.length + state.folders.length} mục</span>
            <CreateFolderDialog parentId={folderId} onCreated={() => setAttempt((current) => current + 1)} />
            <button type="button" className="upload-picker" onClick={() => fileInput.current?.click()}>Tải tệp lên</button>
            <input ref={fileInput} type="file" name="files" multiple hidden onChange={(event) => {
              queueFiles(event.currentTarget.files);
              event.currentTarget.value = "";
            }} />
          </div>
        )}
      </div>
      {draggingFiles && <div className="upload-drop-hint" aria-hidden="true">Thả tệp để tải lên</div>}
      {state.status === "loading" && (
        <>
          <p role="status">Đang tải tệp và thư mục…</p>
          <div className="root-items-skeleton" aria-hidden="true"><span /><span /><span /></div>
        </>
      )}
      {state.status === "error" && (
        <>
          <p className="dashboard-error" role="status">Không thể tải danh sách tệp. Vui lòng thử lại.</p>
          <button type="button" onClick={() => {
            setState({ status: "loading" });
            setAttempt((current) => current + 1);
          }}>Thử lại</button>
        </>
      )}
      {state.status === "unavailable" && (
        <p role="status">Thư mục không tồn tại hoặc bạn không có quyền truy cập.</p>
      )}
      {state.status === "ready" && state.files.length === 0 && state.folders.length === 0 && (
        <p role="status">Chưa có tệp hoặc thư mục.</p>
      )}
      {state.status === "ready" && state.files.length + state.folders.length > 0 && (
        <table aria-labelledby="root-items-title">
          <thead><tr><th scope="col">Tên</th><th scope="col" className="item-updated">Cập nhật</th><th scope="col" className="item-size">Dung lượng</th><th scope="col" className="item-action">Thao tác</th></tr></thead>
          <tbody>
            {state.folders.map((folder) => (
              <tr key={folder.id}>
                <th scope="row"><Link className="item-name" href={folderHref(folder.id)}><span className="item-icon item-icon-folder" aria-hidden="true" />{folder.name}</Link></th>
                <td className="item-updated">—</td><td className="item-size">—</td><td className="item-action" />
              </tr>
            ))}
            {state.files.map((file) => (
              <tr key={file.id}>
                <th scope="row"><span className="item-name"><span className="item-icon item-icon-file" aria-hidden="true" />{file.name}</span></th>
                <td className="item-updated"><time dateTime={file.updatedAt}>{dateFormat.format(new Date(file.updatedAt))}</time></td>
                <td className="item-size">{formatSize(file.sizeBytes)}</td>
                <td className="item-action">{file.status === "READY" && <DownloadFileButton fileId={file.id} name={file.name} />}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
