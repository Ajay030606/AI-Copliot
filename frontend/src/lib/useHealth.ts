import { useEffect, useState } from "react";
import { api } from "@/lib/api";
import type { Health } from "@/lib/types";

export function useHealth(intervalMs = 30000) {
  const [health, setHealth] = useState<Health | null>(null);
  const [reachable, setReachable] = useState<boolean | null>(null);

  useEffect(() => {
    let alive = true;
    const load = () =>
      api.health()
        .then((h) => { if (alive) { setHealth(h); setReachable(true); } })
        .catch((e) => {
          if (!alive) return;
          const body = e?.response?.data as Health | undefined;
          setHealth(body?.service ? body : null);
          setReachable(false);
        });
    load();
    const id = setInterval(load, intervalMs);
    return () => { alive = false; clearInterval(id); };
  }, [intervalMs]);

  return { health, reachable };
}
