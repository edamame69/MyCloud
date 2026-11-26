"use client";

import { useRouter } from "next/navigation";
import { type FormEvent, useRef, useState } from "react";

type FolderError = { message: string; invalidName?: boolean };

export default function CreateFolderDialog({ parentId, onCreated }: {
  parentId: string | null;
  onCreated: () => void;
}) {
  const router = useRouter();
  const dialog = useRef<HTMLDialogElement>(null);
  const input = useRef<HTMLInputElement>(null);
  const [error, setError] = useState<FolderError | null>(null);
  const [pending, setPending] = useState(false);

  function showNameError(message: string) {
    setError({ message, invalidName: true });
    input.current?.focus();
  }

  async function createFolder(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending) return;

    const name = String(new FormData(event.currentTarget).get("name") ?? "").trim();
    if (!name) {
      showNameError("Nhập tên thư mục.");
      return;
    }

    setError(null);
    setPending(true);
    try {
      const csrf = await fetch("/api/auth/web/csrf", { cache: "no-store" });
      if (!csrf.ok) {
        setError({ message: "Không thể tạo thư mục. Vui lòng thử lại." });
        return;
      }
      const { headerName, token } = await csrf.json();
      const response = await fetch("/api/folders", {
        method: "POST",
        headers: { "Content-Type": "application/json", [headerName]: token },
        body: JSON.stringify(parentId ? { name, parentId } : { name }),
      });

      if (response.status === 401) {
        router.replace("/login?session=expired");
      } else if (response.status === 409) {
        showNameError("Tên đã tồn tại trong thư mục này.");
      } else if (response.status === 400) {
        showNameError("Tên thư mục không hợp lệ. Kiểm tra lại ký tự trong tên.");
      } else if (response.ok) {
        dialog.current?.close();
        onCreated();
      } else {
        setError({ message: "Không thể tạo thư mục. Vui lòng thử lại." });
      }
    } catch {
      setError({ message: "Vui lòng kiểm tra lại kết nối mạng" });
    } finally {
      setPending(false);
    }
  }

  return (
    <>
      <button className="folder-create-trigger" type="button" aria-haspopup="dialog" onClick={() => dialog.current?.showModal()}>
        <span aria-hidden="true">+</span> Tạo thư mục
      </button>
      <dialog
        ref={dialog}
        className="folder-create-dialog"
        aria-labelledby="folder-create-title"
        onCancel={(event) => { if (pending) event.preventDefault(); }}
        onClose={() => {
          if (input.current) input.current.value = "";
          setError(null);
        }}
      >
        <form onSubmit={createFolder}>
          <h2 id="folder-create-title">Tạo thư mục</h2>
          <label htmlFor="new-folder-name">Tên thư mục</label>
          <input
            ref={input}
            id="new-folder-name"
            name="name"
            autoComplete="off"
            maxLength={255}
            required
            readOnly={pending}
            aria-invalid={error?.invalidName || undefined}
            aria-describedby={error ? "folder-create-feedback" : undefined}
            onChange={() => { if (error) setError(null); }}
          />
          <p id="folder-create-feedback" role="status">{error?.message}</p>
          <div className="folder-dialog-actions">
            <button type="button" disabled={pending} onClick={() => dialog.current?.close()}>Hủy</button>
            <button type="submit" disabled={pending}>{pending ? "Đang tạo…" : "Tạo thư mục"}</button>
          </div>
        </form>
      </dialog>
    </>
  );
}
