import React, { useState } from 'react';
import { X, ZoomIn, ZoomOut } from 'lucide-react';

interface ImageViewerModalProps {
  imageUrl: string;
  onClose: () => void;
}

export function ImageViewerModal({ imageUrl, onClose }: ImageViewerModalProps) {
  const [scale, setScale] = useState(1);

  const zoomIn = (e: React.MouseEvent) => {
    e.stopPropagation();
    setScale((s) => Math.min(5, Number((s * 1.25).toFixed(2))));
  };

  const zoomOut = (e: React.MouseEvent) => {
    e.stopPropagation();
    setScale((s) => Math.max(1, Number((s / 1.25).toFixed(2))));
  };

  const toggleDouble = (e: React.MouseEvent) => {
    e.stopPropagation();
    setScale((s) => (s > 1 ? 1 : 2.5));
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Foto nota"
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/95 select-none"
    >
      <button
        type="button"
        onClick={(e) => {
          e.stopPropagation();
          onClose();
        }}
        aria-label="Tutup"
        className="absolute right-4 top-4 z-10 flex h-11 w-11 items-center justify-center rounded-full bg-black/50 text-white hover:bg-black/70"
      >
        <X className="h-6 w-6" />
      </button>

      <div className="flex max-h-full max-w-full items-center justify-center overflow-auto p-6">
        <img
          src={imageUrl}
          alt="Foto nota"
          onClick={(e) => e.stopPropagation()}
          onDoubleClick={toggleDouble}
          style={{ transform: `scale(${scale})` }}
          className="max-h-[85vh] max-w-[92vw] object-contain transition-transform duration-150 cursor-zoom-in"
        />
      </div>

      <div className="absolute bottom-6 left-1/2 -translate-x-1/2 flex items-center gap-4">
        <button
          type="button"
          onClick={zoomIn}
          aria-label="Perbesar"
          className="flex h-12 w-12 items-center justify-center rounded-full bg-black/55 text-white hover:bg-black/75"
        >
          <ZoomIn className="h-5 w-5" />
        </button>
        <span className="rounded-full bg-black/55 px-3 py-1 text-xs font-mono font-semibold text-white tabular-nums">
          {Math.round(scale * 100)}%
        </span>
        <button
          type="button"
          onClick={zoomOut}
          aria-label="Perkecil"
          className="flex h-12 w-12 items-center justify-center rounded-full bg-black/55 text-white hover:bg-black/75"
        >
          <ZoomOut className="h-5 w-5" />
        </button>
      </div>
    </div>
  );
}
