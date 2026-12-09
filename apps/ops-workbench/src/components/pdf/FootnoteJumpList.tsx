"use client";

import React from "react";
import type { FootnoteSpan } from "@/lib/types";

export interface FootnoteJumpListProps {
  footnotes: FootnoteSpan[];
  activeFootnoteIndex: number | null;
  onSelectFootnote: (span: FootnoteSpan, index: number) => void;
}

/**
 * Renders interactive chips for multi-span footnote/appendix citations (FR-4.8, SP3-04).
 * Clicking a chip jumps the PdfBboxViewer to that footnote's page and bounding box.
 */
export function FootnoteJumpList({
  footnotes,
  activeFootnoteIndex,
  onSelectFootnote,
}: FootnoteJumpListProps) {
  if (footnotes.length === 0) {
    return null;
  }

  return (
    <div
      data-testid="footnote-jump-list"
      style={{
        display: "flex",
        flexWrap: "wrap",
        gap: "6px",
        marginTop: "6px",
      }}
    >
      {footnotes.map((span, idx) => {
        const isActive = activeFootnoteIndex === idx;
        return (
          <button
            key={`${span.page}-${idx}`}
            type="button"
            onClick={() => onSelectFootnote(span, idx)}
            title={span.verbatim_text_span}
            style={{
              padding: "3px 8px",
              borderRadius: "9999px",
              border: isActive ? "1px solid #1d4ed8" : "1px solid #cbd5e1",
              backgroundColor: isActive ? "#dbeafe" : "#f8fafc",
              color: isActive ? "#1e3a8a" : "#334155",
              fontSize: "11px",
              fontWeight: 500,
              cursor: "pointer",
            }}
          >
            Footnote p.{span.page}: &ldquo;{span.verbatim_text_span.slice(0, 32)}
            {span.verbatim_text_span.length > 32 ? "..." : ""}&rdquo;
          </button>
        );
      })}
    </div>
  );
}
