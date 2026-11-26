"use client";

import { type FormEvent, useState } from "react";
import { useRouter } from "next/navigation";

type Feedback = {
    kind: "credentials" | "error";
    message: string;
};

export default function LoginForm({ sessionExpired }: { sessionExpired: boolean }) {
    const router = useRouter();
    const [feedback, setFeedback] = useState<Feedback | null>(sessionExpired
        ? { kind: "error", message: "Phiên đăng nhập không còn hiệu lực. Vui lòng đăng nhập lại." }
        : null);
    const invalidCredentials = feedback?.kind === "credentials";

    async function handleSubmit(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        setFeedback(null);

        const formData = new FormData(event.currentTarget);
        const email = String(formData.get("email") ?? "");
        const password = String(formData.get("password") ?? "");

        try {
            const csrfResponse = await fetch("/api/auth/web/csrf");

            if (!csrfResponse.ok) {
                setFeedback({ kind: "error", message: "Không thể bắt đầu đăng nhập. Vui lòng thử lại." });
                return;
            }

            const { headerName, token } = await csrfResponse.json();

            const loginResponse = await fetch("/api/auth/web/login", {
                method: "POST",
                headers: {
                    "Content-Type": "application/json",
                    [headerName]: token,
                },
                body: JSON.stringify({ email, password }),
            });

            if (loginResponse.status === 401) {
                setFeedback({ kind: "credentials", message: "Kiểm tra lại email hoặc mật khẩu" });
                return;
            }

            if (!loginResponse.ok) {
                setFeedback({ kind: "error", message: "Không thể đăng nhập. Vui lòng thử lại." });
                return;
            }

            router.replace("/dashboard");
        } catch {
            setFeedback({ kind: "error", message: "Vui lòng kiểm tra lại kết nối mạng" });
        }
    }

  return (
    <form
      className="fields"
      method="post"
      onSubmit={handleSubmit}
      onChange={() => {
        if (invalidCredentials) setFeedback(null);
      }}
    >
      <label htmlFor="email">
        Email
        <input
          id="email"
          name="email"
          type="email"
          autoComplete="username"
          spellCheck={false}
          aria-invalid={invalidCredentials || undefined}
          aria-describedby={invalidCredentials ? "login-feedback" : undefined}
          placeholder="ban@example.com"
          maxLength={254}
          required
        />
      </label>
      <div>
        <label htmlFor="password">
          Mật khẩu
          <input
            id="password"
            name="password"
            type="password"
            autoComplete="current-password"
            maxLength={256}
            aria-invalid={invalidCredentials || undefined}
            aria-describedby={invalidCredentials ? "login-feedback" : undefined}
            required
          />
        </label>
        <p id="login-feedback" className="login-feedback" data-kind={feedback?.kind} role="status">
          {feedback?.message}
        </p>
      </div>
      <button type="submit">Đăng nhập</button>
    </form>
  );
}
