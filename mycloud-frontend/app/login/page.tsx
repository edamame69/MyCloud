import type { Metadata } from "next";
import LoginForm from "./login-form";

export const metadata: Metadata = { title: "Đăng nhập" };

export default async function LoginPage({ searchParams }: { searchParams: Promise<{ session?: string }> }) {
  const { session } = await searchParams;

  return (
    <>
      <header className="site-header">
        <span className="brand">
          <span className="mark" aria-hidden="true">M</span>
          MyCloud
        </span>
      </header>

      <main className="login-main">
        <section className="login" aria-labelledby="login-title">
          <h1 id="login-title">Đăng nhập MyCloud</h1>
          <p>Mở kho tệp cá nhân của bạn.</p>
          <LoginForm sessionExpired={session === "expired"} />
        </section>
      </main>
    </>
  );
}
