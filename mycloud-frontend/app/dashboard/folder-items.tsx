"use client";

import { useRouter } from "next/navigation";
import Link from "next/link";
import { useEffect, useState } from "react";
import CreateFolderDialog from "./create-folder-dialog";
import { loadFolderItems, type FolderItemsResult } from "./load-folder-items";

type ListingState =
  | { status: "loading" }
  | Exclude<FolderItemsResult, { status: "unauthorized" }>;

const dateFormat = new Intl.DateTimeFormat("vi-VN");
const sizeFormat = new Intl.NumberFormat("vi-VN", { maximumFractionDigits: 1 });

function formatSize(bytes: number) {
  if (bytes < 1000) return `${sizeFormat.format(bytes)} B`;
  if (bytes < 1_000_000) return `${sizeFormat.format(bytes / 1000)} KB`;
  if (bytes < 1_000_000_000) return `${sizeFormat.format(bytes / 1_000_000)} MB`;
  return `${sizeFormat.format(bytes / 1_000_000_000)} GB`;
}

function folderHref(id: string) {
  return `/dashboard?folderId=${encodeURIComponent(id)}`;
}

export default function FolderItems({ folderId }: { folderId: string | null }) {
  const router = useRouter();
  const [state, setState] = useState<ListingState>({ status: "loading" });
  const [attempt, setAttempt] = useState(0);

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
  }, [attempt, folderId, router]);

  return (
    <section className="dashboard-panel root-items" aria-labelledby="root-items-title" aria-busy={state.status === "loading"}>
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
        <h1 id="root-items-title">{state.status === "ready" ? state.breadcrumbs.at(-1)?.name ?? "Tệp của tôi" : folderId ? "Thư mục" : "Tệp của tôi"}</h1>
        {state.status === "ready" && (
          <div className="workspace-actions">
            <span className="workspace-count">{state.files.length + state.folders.length} mục</span>
            <CreateFolderDialog parentId={folderId} onCreated={() => setAttempt((current) => current + 1)} />
          </div>
        )}
      </div>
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
          <thead><tr><th scope="col">Tên</th><th scope="col" className="item-updated">Cập nhật</th><th scope="col">Dung lượng</th></tr></thead>
          <tbody>
            {state.folders.map((folder) => (
              <tr key={folder.id}>
                <th scope="row"><Link className="item-name" href={folderHref(folder.id)}><span className="item-icon item-icon-folder" aria-hidden="true" />{folder.name}</Link></th>
                <td className="item-updated">—</td><td>—</td>
              </tr>
            ))}
            {state.files.map((file) => (
              <tr key={file.id}>
                <th scope="row"><span className="item-name"><span className="item-icon item-icon-file" aria-hidden="true" />{file.name}</span></th>
                <td className="item-updated"><time dateTime={file.updatedAt}>{dateFormat.format(new Date(file.updatedAt))}</time></td>
                <td>{formatSize(file.sizeBytes)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
