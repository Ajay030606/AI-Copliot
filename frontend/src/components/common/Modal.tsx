import * as DialogPrimitive from "@radix-ui/react-dialog";
import { X } from "lucide-react";
import React from "react";

interface Props {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  description?: string;
  children: React.ReactNode;
  testId: string;
}

export default function Modal({ open, onOpenChange, title, description, children, testId }: Props) {
  return (
    <DialogPrimitive.Root open={open} onOpenChange={onOpenChange}>
      <DialogPrimitive.Portal>
        <DialogPrimitive.Overlay className="fixed inset-0 z-40 bg-black/55" />
        <DialogPrimitive.Content
          data-testid={testId}
          className="gs-fade-in fixed left-1/2 top-1/2 z-50 w-[440px] -translate-x-1/2 -translate-y-1/2 rounded-[6px] border border-gs-line bg-gs-panel shadow-[0_18px_48px_rgba(0,0,0,0.5)]"
        >
          <div className="flex items-start justify-between border-b border-gs-line px-4 py-3">
            <div>
              <DialogPrimitive.Title className="text-[14px] font-semibold text-gs-text">{title}</DialogPrimitive.Title>
              {description && <DialogPrimitive.Description className="mt-0.5 text-[12px] text-gs-muted">{description}</DialogPrimitive.Description>}
            </div>
            <DialogPrimitive.Close className="gs-icon-btn" data-testid={`${testId}-close`} aria-label="Close">
              <X size={15} />
            </DialogPrimitive.Close>
          </div>
          <div className="p-4">{children}</div>
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}
