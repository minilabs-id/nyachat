import React from 'react';
import { AlertCircle, AlertTriangle, Sparkles, X } from 'lucide-react';
import { useNyaChat } from '../context/NyaChatContext';
import { isOfflineFallbackReply } from '../services/aiService';

const HEADING_EMOJIS = ['📌', '💡', '📅', '⚠️', '🚨', '💰', '✅', '📊'];

function renderInlineBold(text: string): React.ReactNode[] {
  const parts = text.split(/(\*\*[^*]+\*\*)/g);
  return parts.map((p, idx) => {
    if (p.startsWith('**') && p.endsWith('**') && p.length > 4) {
      return (
        <strong key={idx} className="font-bold text-on-surface">
          {p.slice(2, -2)}
        </strong>
      );
    }
    return <React.Fragment key={idx}>{p}</React.Fragment>;
  });
}

function FormattedReportBody({ text }: { text: string }) {
  const lines = text.split('\n');
  return (
    <div className="space-y-1.5 text-sm leading-relaxed text-on-surface">
      {lines.map((line, idx) => {
        const trimmed = line.trimStart();
        if (!trimmed) return <div key={idx} className="h-2" />;
        const isHeading =
          trimmed.startsWith('# ') || HEADING_EMOJIS.some((emoji) => trimmed.startsWith(emoji));
        if (isHeading) {
          const clean = trimmed.startsWith('# ') ? trimmed.slice(2) : trimmed;
          return (
            <p key={idx} className="pt-1 text-[15px] font-bold text-on-surface">
              {renderInlineBold(clean)}
            </p>
          );
        }
        return <p key={idx}>{renderInlineBold(trimmed)}</p>;
      })}
    </div>
  );
}

export function AiReportModal() {
  const { aiReportState, isLoadingReport, closeSheet, retryReport } = useNyaChat();

  const reportText = aiReportState?.text ?? '';
  const isError = Boolean(aiReportState?.isError);
  const isOffline = !isError && isOfflineFallbackReply(reportText);

  return (
    <div
      role="dialog"
      aria-modal="true"
      className="fixed inset-0 z-50 flex items-end sm:items-center justify-center bg-black/50 p-0 sm:p-4"
    >
      <div className="flex w-full max-w-lg flex-col rounded-t-3xl sm:rounded-3xl border border-outline-variant/50 bg-surface shadow-2xl max-h-[85vh]">
        {/* Header */}
        <div className="flex items-center justify-between gap-3 border-b border-outline-variant/60 px-5 py-4">
          <div className="flex items-center gap-3 min-w-0">
            <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-ai/12 text-ai">
              <Sparkles className="h-5 w-5" />
            </div>
            <div className="min-w-0">
              <h2 className="truncate text-base font-bold text-on-surface">
                Laporan Evaluasi Keuangan AI
              </h2>
              <p className="truncate text-xs text-on-surface-variant">
                {aiReportState?.kind === 'monthly'
                  ? 'Analisis keuangan bulanan'
                  : 'Analisis keuangan oleh AI'}
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={closeSheet}
            aria-label="Tutup"
            className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full text-on-surface-variant hover:bg-surface-variant/60"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Scrollable body */}
        <div className="flex-1 overflow-y-auto px-5 py-4">
          {isLoadingReport ? (
            <div className="flex flex-col items-center justify-center py-12 text-center">
              <Sparkles className="h-8 w-8 animate-spin text-ai" />
              <p className="mt-3 text-sm font-medium text-on-surface-variant">
                Menyiapkan jawaban AI…
              </p>
            </div>
          ) : (
            <>
              {isOffline && (
                <div className="mb-4 flex items-center gap-2.5 rounded-xl bg-error/12 px-3.5 py-2.5 text-xs font-semibold text-error">
                  <AlertTriangle className="h-4 w-4 shrink-0" />
                  <span>Mode AI sedang offline — laporan ini dihitung dari data lokal.</span>
                </div>
              )}

              {isError ? (
                <div className="flex flex-col items-center py-6 text-center">
                  <AlertCircle className="h-11 w-11 text-error" />
                  <p className="mt-3 text-sm font-medium text-error">{reportText}</p>
                </div>
              ) : (
                <FormattedReportBody text={reportText} />
              )}
            </>
          )}
        </div>

        {/* Footer actions */}
        <div className="border-t border-outline-variant/60 px-5 py-4 space-y-2.5">
          {isError && !isLoadingReport && (
            <button
              type="button"
              onClick={() => void retryReport()}
              className="w-full rounded-2xl bg-ai-accent py-3 text-sm font-bold text-ai-on-container"
            >
              Coba Lagi
            </button>
          )}
          <button
            type="button"
            onClick={closeSheet}
            className={`w-full rounded-2xl py-3 text-sm font-bold ${
              isError
                ? 'border border-ai text-ai-text hover:bg-ai/10'
                : 'bg-ai-accent text-ai-on-container'
            }`}
          >
            Tutup Laporan
          </button>
        </div>
      </div>
    </div>
  );
}
