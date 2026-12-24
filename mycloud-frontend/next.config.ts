import type { NextConfig } from "next";

const backendOrigin = new URL(process.env.MYCLOUD_BACKEND_URL ?? "http://127.0.0.1:8080").origin;

const config: NextConfig = {
  agentRules: false,
  async rewrites() {
    const paths = [
      "/api/auth/web/csrf", "/api/auth/web/login", "/api/users/me", "/api/files",
      "/api/folders", "/api/folders/:folderId/breadcrumbs",
      "/api/files/multipart-upload-request", "/api/files/:fileId/parts/:partNumber/upload-url",
      "/api/files/:fileId/multipart-complete", "/api/files/:fileId/download",
    ];
    return paths.map((path) => ({
      source: path,
      destination: `${backendOrigin}${path}`,
    }));
  },
};

export default config;
