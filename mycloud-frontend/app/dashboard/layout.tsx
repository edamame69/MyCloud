import type { ReactNode } from "react";
import { DashboardUploads } from "./dashboard-uploads";

export default function DashboardLayout({ children }: { children: ReactNode }) {
  return <DashboardUploads>{children}</DashboardUploads>;
}
