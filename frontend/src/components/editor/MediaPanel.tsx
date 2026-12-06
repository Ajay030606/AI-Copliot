import { AudioLines, Film, Plus, Trash2, Upload as UploadIcon } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Tip } from "@/components/common/Tip";
import type { Upload } from "@/components/editor/useEditorData";
import { bytes, shortTime } from "@/lib/format";
import type { Media } from "@/lib/types";

export const MEDIA_DRAG_TYPE = "application/x-avc-media";

interface Props {
  media: Media[];
  uploads: Upload[];
  selectedId: string | null;
  streamUrl: (id: string) => Promise<string>;
  onSelect: (m: Media) => void;
  onUpload: (files: File[]) => void;
  onAddToTimeline: (m: Media) => void;
  onDelete: (m: Media) => void;
}

function Thumb({ m, streamUrl }: { m: Media; streamUrl: Props["streamUrl"] }) {
  const [src, setSrc] = useState<string | null>(null);
  const isVideo = m.contentType.startsWith("video/");
  useEffect(() => {
    if (isVideo) streamUrl(m.id).then(setSrc).catch(() => setSrc(null));
  }, [m.id, isVideo, streamUrl]);
  return (
    <span className="relative flex h-[38px] w-[64px] shrink-0 items-center justify-center overflow-hidden rounded-[3px] border border-gs-line bg-black">
      {isVideo && src ? (
        <video src={`${src}#t=0.5`} preload="metadata" muted playsInline className="h-full w-full object-cover" />
      ) : isVideo ? <Film size={14} className="text-gs-faint" /> : <AudioLines size={14} className="text-gs-teal" />}
    </span>
  );
}

export default function MediaPanel({ media, uploads, selectedId, streamUrl, onSelect, onUpload, onAddToTimeline, onDelete }: Props) {
  const inputRef = useRef<HTMLInputElement>(null);
  const [dragOver, setDragOver] = useState(false);

  return (
    <div
      data-testid="media-library-panel"
      className={`flex h-full flex-col ${dragOver ? "bg-gs-raised/40" : ""}`}
      onDragOver={(e) => { if (e.dataTransfer.types.includes("Files")) { e.preventDefault(); setDragOver(true); } }}
      onDragLeave={() => setDragOver(false)}
      onDrop={(e) => {
        if (!e.dataTransfer.files.length) return;
        e.preventDefault();
        setDragOver(false);
        onUpload(Array.from(e.dataTransfer.files));
      }}
    >
      <div className="flex items-center justify-between px-3 py-2">
        <span className="text-[11.5px] text-gs-faint"><span data-testid="media-count">{media.length}</span> items</span>
        <button data-testid="media-import-button" className="gs-btn h-[26px]" onClick={() => inputRef.current?.click()}>
          <UploadIcon size={13} /> Import
        </button>
        <input
          ref={inputRef}
          data-testid="media-file-input"
          type="file"
          accept="video/*,audio/*"
          multiple
          hidden
          onChange={(e) => { onUpload(Array.from(e.target.files ?? [])); e.target.value = ""; }}
        />
      </div>

      <div className="min-h-0 flex-1 overflow-auto px-1.5 pb-2">
        {uploads.map((u) => (
          <div key={u.key} data-testid="media-upload-progress" className="mx-1.5 mb-1 rounded-[4px] border border-gs-line bg-gs-bg px-2.5 py-2">
            <div className="flex justify-between text-[11.5px]"><span className="truncate text-gs-muted">{u.name}</span><span className="font-mono text-gs-faint">{u.progress}%</span></div>
            <div className="mt-1.5 h-[3px] rounded bg-gs-line"><div className="h-full rounded bg-gs-teal transition-[width] duration-200" style={{ width: `${u.progress}%` }} /></div>
          </div>
        ))}

        {media.length === 0 && uploads.length === 0 && (
          <button
            data-testid="media-empty-dropzone"
            onClick={() => inputRef.current?.click()}
            className="mx-1.5 mt-1 flex w-[calc(100%-12px)] flex-col items-center gap-2 rounded-[4px] border border-dashed border-gs-line px-3 py-8 text-center transition-colors hover:border-[#454c55]"
          >
            <UploadIcon size={16} className="text-gs-faint" />
            <span className="text-[12px] text-gs-muted">Drop video or audio files here</span>
            <span className="text-[11px] text-gs-faint">or click to browse</span>
          </button>
        )}

        {media.map((m) => (
          <div
            key={m.id}
            data-testid={`media-item-${m.id}`}
            draggable
            onDragStart={(e) => { e.dataTransfer.setData(MEDIA_DRAG_TYPE, m.id); e.dataTransfer.effectAllowed = "copy"; }}
            onClick={() => onSelect(m)}
            onDoubleClick={() => onAddToTimeline(m)}
            className={`group flex cursor-pointer items-center gap-2.5 rounded-[4px] border px-1.5 py-1.5 transition-colors ${
              selectedId === m.id ? "border-gs-sage/50 bg-gs-raised" : "border-transparent hover:bg-gs-raised/60"
            }`}
          >
            <Thumb m={m} streamUrl={streamUrl} />
            <div className="min-w-0 flex-1">
              <div className="truncate text-[12.5px] text-gs-text">{m.originalFilename}</div>
              <div className="truncate font-mono text-[10.5px] text-gs-faint">
                {m.durationMs != null ? shortTime(m.durationMs) : "--:--"}
                {m.width ? ` · ${m.width}×${m.height}` : ""} · {bytes(m.sizeBytes)}
              </div>
            </div>
            <div className="flex opacity-0 transition-opacity group-hover:opacity-100">
              <Tip label="Append to timeline">
                <button data-testid={`media-add-to-timeline-${m.id}`} className="gs-icon-btn h-6 w-6" onClick={(e) => { e.stopPropagation(); onAddToTimeline(m); }}>
                  <Plus size={13} />
                </button>
              </Tip>
              <Tip label="Remove from project">
                <button
                  data-testid={`media-delete-${m.id}`}
                  className="gs-icon-btn h-6 w-6 hover:!text-gs-err"
                  onClick={(e) => { e.stopPropagation(); if (window.confirm(`Remove ${m.originalFilename}? Clips using it are removed too.`)) onDelete(m); }}
                >
                  <Trash2 size={12} />
                </button>
              </Tip>
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}
