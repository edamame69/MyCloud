type CsrfToken = { headerName: string; token: string };
export type MultipartSession = { fileId: string; partSizeBytes: number };
export type UploadedPart = { partNumber: number; etag: string };

export class UploadError extends Error {
  constructor(message: string, readonly status?: number) {
    super(message);
  }
}

export function createUploadClient() {
  let csrf: Promise<CsrfToken> | undefined;

  async function post(path: string, body?: object, signal?: AbortSignal) {
    csrf ??= fetch("/api/auth/web/csrf", { cache: "no-store" }).then((response) => {
      if (!response.ok) throw new UploadError("Không thể xác thực yêu cầu tải lên.", response.status);
      return response.json() as Promise<CsrfToken>;
    }).catch((error: unknown) => {
      csrf = undefined;
      throw error;
    });

    const { headerName, token } = await csrf;
    const response = await fetch(path, {
      method: "POST",
      headers: { [headerName]: token, ...(body ? { "Content-Type": "application/json" } : {}) },
      body: body ? JSON.stringify(body) : undefined,
      signal,
    });
    if (response.status === 403) {
      csrf = undefined;
      throw new UploadError("Không có quyền tải lên hoặc yêu cầu xác thực đã hết hạn.", 403);
    }
    if (!response.ok) {
      const message = response.status === 409 && path === "/api/files/multipart-upload-request"
        ? "Tên đã tồn tại trong thư mục đích."
        : response.status === 400 ? "Thông tin tệp hoặc phần tải lên không hợp lệ."
          : "Không thể tải tệp lên. Vui lòng thử lại.";
      throw new UploadError(message, response.status);
    }
    return response;
  }

  return {
    async open(file: File, folderId: string | null): Promise<MultipartSession> {
      const response = await post("/api/files/multipart-upload-request", {
        name: file.name,
        sizeBytes: file.size,
        contentType: file.type || "application/octet-stream",
        folderId,
      });
      return response.json();
    },
    async partUrl(fileId: string, partNumber: number, signal: AbortSignal): Promise<string> {
      const response = await post(`/api/files/${fileId}/parts/${partNumber}/upload-url`, undefined, signal);
      const { uploadUrl }: { uploadUrl: string } = await response.json();
      return uploadUrl;
    },
    async complete(fileId: string, parts: UploadedPart[]) {
      await post(`/api/files/${fileId}/multipart-complete`, { parts });
    },
  };
}

export async function sendUploadPart(url: string, part: Blob, signal: AbortSignal, onProgress: (bytes: number) => void) {
  signal.throwIfAborted();
  return new Promise<string>((resolve, reject) => {
    const request = new XMLHttpRequest();
    const abort = () => request.abort();
    request.upload.onprogress = (event) => onProgress(event.loaded);
    request.onload = () => {
      if (request.status < 200 || request.status >= 300) {
        reject(new UploadError("S3 không nhận được phần tải lên. Vui lòng thử lại."));
        return;
      }
      const etag = request.getResponseHeader("ETag");
      if (etag) resolve(etag);
      else reject(new UploadError("Không đọc được xác nhận tải lên từ S3."));
    };
    request.onerror = () => reject(new UploadError("Vui lòng kiểm tra lại kết nối mạng."));
    request.onabort = () => reject(signal.reason);
    request.onloadend = () => signal.removeEventListener("abort", abort);
    request.open("PUT", url);
    signal.addEventListener("abort", abort, { once: true });
    request.send(part);
  });
}
