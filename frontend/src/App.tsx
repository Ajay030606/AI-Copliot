import type React from "react";
import { BrowserRouter, Navigate, Route, Routes } from "react-router-dom";
import { Toaster } from "sonner";
import { AuthProvider, useAuth } from "@/lib/auth";
import AuthPage from "@/pages/AuthPage";
import Dashboard from "@/pages/Dashboard";
import Editor from "@/pages/Editor";
import AppShell from "@/components/layout/AppShell";
import { TITLE_FONT_URL } from "@/lib/api";

function Protected({ children }: { children: React.ReactElement }) {
  const { user, loading } = useAuth();
  if (loading) return <div className="gs-boot" data-testid="app-loading">Loading workspace…</div>;
  return user ? children : <Navigate to="/login" replace />;
}

function PublicOnly({ children }: { children: React.ReactElement }) {
  const { user, loading } = useAuth();
  if (loading) return null;
  return user ? <Navigate to="/" replace /> : children;
}

export default function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <style>{`@font-face{font-family:"Copilot Title";src:url("${TITLE_FONT_URL}") format("truetype");font-style:normal;font-weight:700;font-display:swap;}`}</style>
        <Routes>
          <Route path="/login" element={<PublicOnly><AuthPage mode="login" /></PublicOnly>} />
          <Route path="/register" element={<PublicOnly><AuthPage mode="register" /></PublicOnly>} />
          <Route element={<Protected><AppShell /></Protected>}>
            <Route path="/" element={<Dashboard />} />
            <Route path="/projects/:projectId" element={<Editor />} />
          </Route>
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
        <Toaster
          position="bottom-right"
          toastOptions={{ style: { background: "#292E34", border: "1px solid #30363D", color: "#D6D9DE", borderRadius: 6, fontFamily: "var(--font-ui)", fontSize: 13 } }}
        />
      </AuthProvider>
    </BrowserRouter>
  );
}
