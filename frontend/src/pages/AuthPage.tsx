import React, { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import BrandMark from "@/components/common/BrandMark";
import { errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";

export default function AuthPage({ mode }: { mode: "login" | "register" }) {
  const { login, register } = useAuth();
  const navigate = useNavigate();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [name, setName] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const isLogin = mode === "login";

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!isLogin && password.length < 8) { setError("Password must be at least 8 characters"); return; }
    setBusy(true);
    try {
      if (isLogin) await login(email, password);
      else await register(email, password, name);
      navigate("/");
    } catch (err) {
      setError(errorMessage(err, isLogin ? "Sign-in failed" : "Registration failed"));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="flex h-full overflow-auto">
      <div className="flex flex-1 items-center justify-center px-6">
        <form onSubmit={submit} data-testid={`${mode}-form`} className="gs-fade-in w-full max-w-[360px]">
          <div className="mb-8 flex items-center gap-2.5">
            <BrandMark size={26} />
            <div>
              <div className="text-[14px] font-semibold tracking-tight text-gs-text">AI Video Editing Copilot</div>
              <div className="text-[11.5px] text-gs-faint">Graphite Studio workspace</div>
            </div>
          </div>
          <h1 className="text-[18px] font-semibold text-gs-text">{isLogin ? "Sign in" : "Create your account"}</h1>
          <p className="mb-6 mt-1 text-[12.5px] text-gs-muted">
            {isLogin ? "Open your projects and continue editing." : "Projects, media and timelines are private to your account."}
          </p>

          {!isLogin && (
            <label className="mb-3 block">
              <span className="gs-label mb-1.5 block">Display name</span>
              <input data-testid="register-name-input" className="gs-input h-[34px]" value={name} onChange={(e) => setName(e.target.value)} required maxLength={120} />
            </label>
          )}
          <label className="mb-3 block">
            <span className="gs-label mb-1.5 block">Email</span>
            <input data-testid={`${mode}-email-input`} type="email" className="gs-input h-[34px]" value={email} onChange={(e) => setEmail(e.target.value)} required autoComplete="email" />
          </label>
          <label className="mb-4 block">
            <span className="gs-label mb-1.5 block">Password</span>
            <input data-testid={`${mode}-password-input`} type="password" className="gs-input h-[34px]" value={password} onChange={(e) => setPassword(e.target.value)} required autoComplete={isLogin ? "current-password" : "new-password"} />
          </label>

          {error && (
            <div data-testid={`${mode}-error`} className="mb-4 rounded-[4px] border border-gs-err/40 bg-gs-err/10 px-3 py-2 text-[12px] text-[#e0a29d]">
              {error}
            </div>
          )}

          <button data-testid={`${mode}-submit-button`} type="submit" disabled={busy} className="gs-btn gs-btn-primary h-[34px] w-full">
            {busy ? "Please wait…" : isLogin ? "Sign in" : "Create account"}
          </button>

          <div className="mt-5 text-[12px] text-gs-muted">
            {isLogin ? "No account yet? " : "Already registered? "}
            <Link data-testid={isLogin ? "login-register-link" : "register-login-link"} to={isLogin ? "/register" : "/login"} className="text-gs-sage hover:underline">
              {isLogin ? "Create one" : "Sign in"}
            </Link>
          </div>
        </form>
      </div>
      <AuthAside />
    </div>
  );
}

function AuthAside() {
  const tracks = [
    { name: "V2", clips: [[38, 18]], tone: "bg-gs-sage/25 border-gs-sage/40" },
    { name: "V1", clips: [[4, 30], [36, 26], [64, 22]], tone: "bg-gs-tealdeep border-gs-teal/60" },
    { name: "A1", clips: [[4, 58], [64, 22]], tone: "bg-[#2a3138] border-[#3c444d]" },
  ];
  return (
    <div className="hidden w-[46%] max-w-[720px] flex-col justify-end border-l border-gs-line bg-gs-panel p-10 lg:flex">
      <div className="gs-label mb-3">Timeline · 00:00:24:12</div>
      <div className="rounded-[6px] border border-gs-line bg-gs-bg p-3">
        {tracks.map((t) => (
          <div key={t.name} className="flex h-9 items-center gap-3 border-b border-gs-line/60 last:border-0">
            <span className="w-6 font-mono text-[11px] text-gs-faint">{t.name}</span>
            <div className="relative h-6 flex-1">
              {t.clips.map(([l, w]) => (
                <span key={l} className={`absolute top-0 h-6 rounded-[3px] border ${t.tone}`} style={{ left: `${l}%`, width: `${w}%` }} />
              ))}
            </div>
          </div>
        ))}
      </div>
      <p className="mt-6 max-w-[420px] text-[13px] leading-relaxed text-gs-muted">
        A multi-track editor with a command assistant. Describe an edit in plain language; the copilot will translate it into timeline operations once the AI engine is connected.
      </p>
    </div>
  );
}
