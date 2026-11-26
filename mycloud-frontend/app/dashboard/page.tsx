import type { Metadata } from "next";
import DashboardProfile from "./dashboard-profile";

export const metadata: Metadata = { title: "Dashboard" };

export default async function DashboardPage({ searchParams }: { searchParams: Promise<{ folderId?: string | string[] }> }) {
  const { folderId } = await searchParams;
  return <DashboardProfile folderId={Array.isArray(folderId) ? "" : folderId ?? null} />;
}
