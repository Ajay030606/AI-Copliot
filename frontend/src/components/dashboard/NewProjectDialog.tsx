import React, { useState } from "react";
import Modal from "@/components/common/Modal";
import { errorMessage } from "@/lib/api";
import type { ProjectInput } from "@/lib/types";

const PRESETS = [
  { id: "1080p", label: "HD 1080p · 16:9", width: 1920, height: 1080 },
  { id: "4k", label: "UHD 4K · 16:9", width: 3840, height: 2160 },
  { id: "720p", label: "HD 720p · 16:9", width: 1280, height: 720 },
  { id: "vertical", label: "Vertical 1080 × 1920 · 9:16", width: 1080, height: 1920 },
  { id: "square", label: "Square 1080 × 1080 · 1:1", width: 1080, height: 1080 },
];
const FPS = [23.976, 24, 25, 30, 50, 60];

interface Props {
  open: boolean;
  onOpenChange: (o: boolean) => void;
  onCreate: (input: ProjectInput) => Promise<void>;
}

export default function NewProjectDialog({ open, onOpenChange, onCreate }: Props) {
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [preset, setPreset] = useState("1080p");
  const [fps, setFps] = useState(30);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const p = PRESETS.find((x) => x.id === preset)!;
    setBusy(true);
    setError(null);
    try {
      await onCreate({ name: name.trim(), description: description.trim() || undefined, width: p.width, height: p.height, frameRate: fps });
      setName(""); setDescription("");
    } catch (err) {
      setError(errorMessage(err, "Could not create project"));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal open={open} onOpenChange={onOpenChange} title="New project" description="Sequence settings can be changed later." testId="new-project-dialog">
      <form onSubmit={submit} className="space-y-3">
        <label className="block">
          <span className="gs-label mb-1.5 block">Project name</span>
          <input data-testid="new-project-name-input" autoFocus className="gs-input" value={name} onChange={(e) => setName(e.target.value)} required maxLength={160} placeholder="e.g. Product launch teaser" />
        </label>
        <label className="block">
          <span className="gs-label mb-1.5 block">Description</span>
          <input data-testid="new-project-description-input" className="gs-input" value={description} onChange={(e) => setDescription(e.target.value)} maxLength={2000} placeholder="Optional" />
        </label>
        <div className="grid grid-cols-[1fr_120px] gap-3">
          <label className="block">
            <span className="gs-label mb-1.5 block">Resolution</span>
            <select data-testid="new-project-resolution-select" className="gs-input" value={preset} onChange={(e) => setPreset(e.target.value)}>
              {PRESETS.map((p) => <option key={p.id} value={p.id}>{p.label}</option>)}
            </select>
          </label>
          <label className="block">
            <span className="gs-label mb-1.5 block">Frame rate</span>
            <select data-testid="new-project-fps-select" className="gs-input" value={fps} onChange={(e) => setFps(Number(e.target.value))}>
              {FPS.map((f) => <option key={f} value={f}>{f} fps</option>)}
            </select>
          </label>
        </div>
        {error && <div data-testid="new-project-error" className="text-[12px] text-gs-err">{error}</div>}
        <div className="flex justify-end gap-2 pt-2">
          <button type="button" className="gs-btn" data-testid="new-project-cancel-button" onClick={() => onOpenChange(false)}>Cancel</button>
          <button type="submit" className="gs-btn gs-btn-primary" data-testid="new-project-submit-button" disabled={busy || !name.trim()}>
            {busy ? "Creating…" : "Create project"}
          </button>
        </div>
      </form>
    </Modal>
  );
}
