export type ListedFile = {
  id: string;
  name: string;
  updatedAt: string;
  sizeBytes: number;
  status?: "PENDING" | "UPLOADING" | "READY" | "FAILED" | null;
};

export type ListedFolder = { id: string; name: string };

export type FolderItemsResult =
  | { status: "ready"; files: ListedFile[]; folders: ListedFolder[]; breadcrumbs: ListedFolder[] }
  | { status: "unauthorized" }
  | { status: "unavailable" }
  | { status: "error" };

const folderUuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export async function loadFolderItems(folderId: string | null, signal: AbortSignal): Promise<FolderItemsResult> {
  if (folderId !== null && !folderUuid.test(folderId)) return { status: "unavailable" };

  const options = { signal, cache: "no-store" } as const;
  const [filesResponse, foldersResponse, breadcrumbsResponse] = await Promise.all([
    fetch(folderId ? `/api/files?folderId=${folderId}` : "/api/files", options),
    fetch(folderId ? `/api/folders?parentId=${folderId}` : "/api/folders", options),
    folderId ? fetch(`/api/folders/${folderId}/breadcrumbs`, options) : null,
  ]);
  const responses = [filesResponse, foldersResponse, breadcrumbsResponse];

  if (responses.some((response) => response?.status === 401)) {
    return { status: "unauthorized" };
  }
  if (folderId && responses.some((response) => response?.status === 403 || response?.status === 404)) {
    return { status: "unavailable" };
  }
  if (responses.some((response) => response && !response.ok)) {
    return { status: "error" };
  }

  const [files, folders, breadcrumbs]: [ListedFile[], ListedFolder[], ListedFolder[]] = await Promise.all([
    filesResponse.json(),
    foldersResponse.json(),
    breadcrumbsResponse ? breadcrumbsResponse.json() : [],
  ]);
  return { status: "ready", files: files.filter((file) => !file.status || file.status === "READY"), folders, breadcrumbs };
}
