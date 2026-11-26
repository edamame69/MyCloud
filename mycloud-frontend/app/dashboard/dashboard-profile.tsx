"use client";

import { useRouter } from "next/navigation";
import Link from "next/link";
import { useEffect, useState } from "react";
import FolderItems from "./folder-items";

type Profile = {
  firstName: string;
  lastName: string;
  email: string;
};

type ProfileState =
  | { status: "loading" | "error" }
  | { status: "ready"; profile: Profile };

export default function DashboardProfile({ folderId }: { folderId: string | null }) {
  const router = useRouter();
  const [state, setState] = useState<ProfileState>({ status: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const request = new AbortController();

    async function loadProfile() {
      try {
        const response = await fetch("/api/users/me", { cache: "no-store", signal: request.signal });
        if (request.signal.aborted) return;

        if (response.status === 401) {
          router.replace("/login?session=expired");
          return;
        }

        if (!response.ok) {
          setState({ status: "error" });
          return;
        }

        const profile: Profile = await response.json();
        if (!request.signal.aborted) setState({ status: "ready", profile });
      } catch {
        if (!request.signal.aborted) setState({ status: "error" });
      }
    }

    void loadProfile();
    return () => request.abort();
  }, [attempt, router]);

  function retry() {
    setState({ status: "loading" });
    setAttempt((current) => current + 1);
  }

  return (
    <div className="dashboard-shell">
      <a className="dashboard-skip" href="#dashboard-main">Đến danh sách tệp</a>
      <aside className="dashboard-sidebar">
        <span className="brand" translate="no">
          <span className="mark" aria-hidden="true">M</span>
          MyCloud
        </span>
        <nav aria-label="Kho tệp">
          <Link href="/dashboard" className="dashboard-nav-link" aria-current={folderId === null ? "page" : undefined}>
            <span className="item-icon item-icon-folder" aria-hidden="true" />
            Tệp của tôi
          </Link>
        </nav>
      </aside>

      <div className="dashboard-workspace">
        <header className="dashboard-topbar">
          {state.status === "ready" && (
            <div className="dashboard-account" aria-label="Tài khoản">
              <span className="dashboard-avatar" aria-hidden="true">
                {`${state.profile.firstName.charAt(0)}${state.profile.lastName.charAt(0)}`.toLocaleUpperCase("vi-VN")}
              </span>
              <div>
                <strong>{state.profile.firstName} {state.profile.lastName}</strong>
                <span>{state.profile.email}</span>
              </div>
            </div>
          )}
        </header>
        <main id="dashboard-main" className="dashboard-main" tabIndex={-1}>
          {state.status === "ready" ? (
            <FolderItems key={folderId ?? "root"} folderId={folderId} />
          ) : (
            <section className="dashboard-panel" aria-labelledby="dashboard-title">
              <h1 id="dashboard-title">Tệp của tôi</h1>
              <p role="status" className={state.status === "error" ? "dashboard-error" : undefined}>
                {state.status === "loading" ? "Đang tải hồ sơ…" : "Vui lòng kiểm tra lại kết nối mạng"}
              </p>
              {state.status === "error" && <button type="button" onClick={retry}>Thử lại</button>}
            </section>
          )}
        </main>
      </div>
    </div>
  );
}
