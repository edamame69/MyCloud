import type { Metadata } from "next";
import type { ReactNode } from "react";
import { GeistSans } from "geist/font/sans";
import "./globals.css";

export const metadata: Metadata = {
  title: { default: "MyCloud", template: "%s · MyCloud" },
  description: "Mở kho tệp cá nhân của bạn.",
};

export default function RootLayout({ children }: { children: ReactNode }) {
  return (
    <html lang="vi" data-type="software" className={GeistSans.variable}>
      <body>{children}</body>
    </html>
  );
}
