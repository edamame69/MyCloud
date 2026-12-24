"use client";

import { useRouter } from "next/navigation";
import { createContext, type ReactNode, useContext, useEffect, useRef, useState } from "react";
import { createUploadClient, type MultipartSession, sendUploadPart, type UploadedPart, UploadError } from "./multipart-upload";
import { UploadPanel, type UploadRow } from "./upload-panel";

const MAX_CONCURRENT_FILES = 3;

type UploadDestination = { folderId: string | null; folderLabel: string };
type UploadJob = UploadRow & {
  folderId: string | null;
  file: File | null;
  session?: MultipartSession;
  parts: UploadedPart[];
  controller?: AbortController;
};

const UploadContext = createContext<{
  addFiles: (files: File[], destination: UploadDestination) => void;
  revisions: ReadonlyMap<string | null, number>;
} | null>(null);

export function useDashboardUploads() {
  const uploads = useContext(UploadContext);
  if (!uploads) throw new Error("Upload controls must be inside the dashboard layout");
  return uploads;
}

function acknowledgedBytes(job: UploadJob) {
  return Math.min(job.size, job.parts.length * (job.session?.partSizeBytes ?? 0));
}

export function DashboardUploads({ children }: { children: ReactNode }) {
  const router = useRouter();
  const jobs = useRef<UploadJob[]>([]);
  const active = useRef(true);
  const [client] = useState(createUploadClient);
  const [rows, setRows] = useState<UploadRow[]>([]);
  const [revisions, setRevisions] = useState<ReadonlyMap<string | null, number>>(() => new Map());

  useEffect(() => {
    active.current = true;
    function preventFileNavigation(event: DragEvent) {
      if (event.dataTransfer?.types.includes("Files")) event.preventDefault();
    }
    window.addEventListener("dragover", preventFileNavigation);
    window.addEventListener("drop", preventFileNavigation);
    return () => {
      active.current = false;
      for (const job of jobs.current) job.controller?.abort();
      window.removeEventListener("dragover", preventFileNavigation);
      window.removeEventListener("drop", preventFileNavigation);
    };
  }, []);

  function publish() {
    if (!active.current) return;
    setRows(jobs.current.map(({ id, name, size, folderLabel, uploadedBytes, phase, error }) => ({
      id, name, size, folderLabel, uploadedBytes, phase, error,
    })));
  }

  async function run(job: UploadJob, file: File, signal: AbortSignal) {
    try {
      // Keep the session response even if the user pauses while Spring Boot creates it.
      const session = job.session ??= await client.open(file, job.folderId);
      signal.throwIfAborted();
      const { fileId, partSizeBytes } = session;
      if (!Number.isSafeInteger(partSizeBytes) || partSizeBytes < 1) {
        throw new UploadError("Máy chủ trả về kích thước phần tải lên không hợp lệ.");
      }
      const partCount = Math.max(1, Math.ceil(file.size / partSizeBytes));
      for (let partNumber = job.parts.length + 1; partNumber <= partCount; partNumber++) {
        const offset = (partNumber - 1) * partSizeBytes;
        const chunk = file.slice(offset, offset + partSizeBytes);
        const url = await client.partUrl(fileId, partNumber, signal);
        const etag = await sendUploadPart(url, chunk, signal, (bytes) => {
          if (signal.aborted) return;
          job.uploadedBytes = offset + Math.min(bytes, chunk.size);
          publish();
        });
        job.parts.push({ partNumber, etag });
        job.uploadedBytes = offset + chunk.size;
        signal.throwIfAborted();
        publish();
      }

      job.phase = "completing";
      publish();
      await client.complete(fileId, job.parts);
      if (!active.current) return;
      job.phase = "ready";
      job.file = null;
      job.parts = [];
      setRevisions((current) => new Map(current).set(job.folderId, (current.get(job.folderId) ?? 0) + 1));
    } catch (error) {
      if (signal.aborted || !active.current) return;
      if (error instanceof UploadError && error.status === 401) {
        active.current = false;
        for (const running of jobs.current) running.controller?.abort();
        router.replace("/login?session=expired");
        return;
      }
      job.phase = "failed";
      job.uploadedBytes = acknowledgedBytes(job);
      job.error = error instanceof UploadError ? error.message : "Vui lòng kiểm tra lại kết nối mạng.";
    } finally {
      job.controller = undefined;
      publish();
      pump();
    }
  }

  function pump() {
    if (!active.current) return;
    let slots = MAX_CONCURRENT_FILES - jobs.current.filter((job) => job.controller).length;
    for (const job of jobs.current) {
      if (slots <= 0) break;
      if (job.phase !== "queued" || job.controller || !job.file) continue;
      job.controller = new AbortController();
      job.phase = "uploading";
      slots--;
      void run(job, job.file, job.controller.signal);
    }
    publish();
  }

  function addFiles(files: File[], { folderId, folderLabel }: UploadDestination) {
    if (files.length === 0) return;
    for (const file of files) {
      jobs.current.push({
        id: crypto.randomUUID(), name: file.name, size: file.size, file, folderId, folderLabel,
        phase: "queued", uploadedBytes: 0, parts: [],
      });
    }
    pump();
  }

  function pause(id: string) {
    const job = jobs.current.find((entry) => entry.id === id);
    if (!job || job.phase !== "uploading") return;
    job.phase = "paused";
    job.uploadedBytes = acknowledgedBytes(job);
    job.controller?.abort();
    publish();
  }

  function resume(id: string) {
    const job = jobs.current.find((entry) => entry.id === id);
    if (!job || (job.phase !== "paused" && job.phase !== "failed")) return;
    job.phase = "queued";
    job.error = undefined;
    pump();
  }

  return (
    <UploadContext.Provider value={{ addFiles, revisions }}>
      {children}
      <UploadPanel rows={rows} onPause={pause} onResume={resume} />
    </UploadContext.Provider>
  );
}
