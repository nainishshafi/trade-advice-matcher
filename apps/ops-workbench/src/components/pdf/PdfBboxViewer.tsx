"use client";

import React, { useEffect, useRef, useState } from "react";
import { normalizeViewportRectToBbox, scaleBboxToViewport, type ViewportRect } from "@/lib/triage";
import type { DrawnBboxEntry, FieldCitation, FootnoteSpan, NormalizedBbox } from "@/lib/types";
import { FootnoteJumpList } from "./FootnoteJumpList";

export interface PdfBboxViewerProps {
  pdfUrl: string;
  pageCount: number;
  selectedCitation: FieldCitation | null;
  userDrawnBbox?: DrawnBboxEntry | null;
  onBboxDrawn?: (bbox: NormalizedBbox, pageNumber: number) => void;
}

const DEFAULT_VIEWPORT = { width: 612, height: 792 };

type PdfJsModule = typeof import("pdfjs-dist");
type PdfLoadingTask = ReturnType<PdfJsModule["getDocument"]>;
type PdfDocument = Awaited<PdfLoadingTask["promise"]>;
type PdfPage = Awaited<ReturnType<PdfDocument["getPage"]>>;
type PdfRenderTask = ReturnType<PdfPage["render"]>;

/**
 * Interactive PDF.js canvas + SVG bounding-box overlay (SP3-04, SP4-03).
 * Converts normalized 0..1 [x1, y1, x2, y2] coordinates to viewport pixels and
 * supports user-drawn box capture for Maker overrides.
 */
export function PdfBboxViewer({
  pdfUrl,
  pageCount,
  selectedCitation,
  userDrawnBbox,
  onBboxDrawn,
}: PdfBboxViewerProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const overlayRef = useRef<SVGSVGElement | null>(null);

  const [currentPage, setCurrentPage] = useState<number>(1);
  const [pdfDoc, setPdfDoc] = useState<PdfDocument | null>(null);
  const [viewportSize, setViewportSize] = useState(DEFAULT_VIEWPORT);
  const [renderError, setRenderError] = useState<string | null>(null);
  const [drawMode, setDrawMode] = useState(false);
  const [dragStart, setDragStart] = useState<{ x: number; y: number } | null>(null);
  const [dragRect, setDragRect] = useState<ViewportRect | null>(null);
  const [activeFootnoteIdx, setActiveFootnoteIdx] = useState<number | null>(null);

  // Jump to selected citation page when field selection changes
  useEffect(() => {
    if (selectedCitation && selectedCitation.page_number >= 1) {
      setCurrentPage(selectedCitation.page_number);
      setActiveFootnoteIdx(null);
    }
  }, [selectedCitation]);

  // Load and cache PDFDocumentProxy per pdfUrl; destroy on URL change or unmount
  useEffect(() => {
    setPdfDoc(null);
    if (!pdfUrl) return;

    let cancelled = false;
    let loadingTask: PdfLoadingTask | null = null;
    let loadedPdf: PdfDocument | null = null;

    async function loadDocument() {
      setRenderError(null);
      try {
        const pdfjs = await import("pdfjs-dist");
        pdfjs.GlobalWorkerOptions.workerSrc = "/pdf.worker.min.mjs";
        loadingTask = pdfjs.getDocument({ url: pdfUrl, withCredentials: false });
        const pdf = await loadingTask.promise;
        if (cancelled) {
          void pdf.destroy();
          return;
        }
        loadedPdf = pdf;
        setPdfDoc(pdf);
      } catch (err) {
        if (!cancelled) {
          setRenderError(err instanceof Error ? err.message : "Unable to load PDF document.");
        }
      }
    }

    void loadDocument();
    return () => {
      cancelled = true;
      if (loadedPdf) {
        void loadedPdf.destroy();
      } else if (loadingTask) {
        void loadingTask.destroy();
      }
    };
  }, [pdfUrl]);

  // Render the active page from the cached PDFDocumentProxy
  useEffect(() => {
    if (!pdfDoc || !canvasRef.current) return;

    let cancelled = false;
    let renderTask: PdfRenderTask | null = null;

    async function renderPage() {
      if (!pdfDoc || !canvasRef.current) return;
      setRenderError(null);
      try {
        const safePage = Math.min(Math.max(1, currentPage), pdfDoc.numPages);
        const page = await pdfDoc.getPage(safePage);
        if (cancelled) return;

        const viewport = page.getViewport({ scale: 1.25 });
        const canvas = canvasRef.current;
        if (!canvas) return;
        const ctx = canvas.getContext("2d");
        if (!ctx) return;

        canvas.width = viewport.width;
        canvas.height = viewport.height;
        setViewportSize({ width: viewport.width, height: viewport.height });

        renderTask = page.render({ canvasContext: ctx, viewport });
        await renderTask.promise;
      } catch (err) {
        if (err instanceof Error && err.name === "RenderingCancelledException") {
          return;
        }
        if (!cancelled) {
          setRenderError(err instanceof Error ? err.message : "Unable to render PDF page.");
        }
      }
    }

    void renderPage();
    return () => {
      cancelled = true;
      renderTask?.cancel();
    };
  }, [pdfDoc, currentPage]);

  const getRelativePoint = (e: React.MouseEvent<SVGSVGElement>) => {
    const svg = overlayRef.current;
    if (!svg) return { x: 0, y: 0 };
    const rect = svg.getBoundingClientRect();
    const scaleX = rect.width > 0 ? viewportSize.width / rect.width : 1;
    const scaleY = rect.height > 0 ? viewportSize.height / rect.height : 1;
    return {
      x: Math.max(0, Math.min(viewportSize.width, (e.clientX - rect.left) * scaleX)),
      y: Math.max(0, Math.min(viewportSize.height, (e.clientY - rect.top) * scaleY)),
    };
  };

  const handleMouseDown = (e: React.MouseEvent<SVGSVGElement>) => {
    if (!drawMode || !onBboxDrawn) return;
    const pt = getRelativePoint(e);
    setDragStart(pt);
    setDragRect({ left: pt.x, top: pt.y, width: 0, height: 0 });
  };

  const handleMouseMove = (e: React.MouseEvent<SVGSVGElement>) => {
    if (!drawMode || !dragStart) return;
    const pt = getRelativePoint(e);
    setDragRect({
      left: Math.min(dragStart.x, pt.x),
      top: Math.min(dragStart.y, pt.y),
      width: Math.abs(pt.x - dragStart.x),
      height: Math.abs(pt.y - dragStart.y),
    });
  };

  const handleMouseUp = () => {
    if (!drawMode || !dragStart || !dragRect || !onBboxDrawn) {
      setDragStart(null);
      setDragRect(null);
      return;
    }
    if (dragRect.width >= 6 && dragRect.height >= 6) {
      const normalized = normalizeViewportRectToBbox(
        dragRect,
        viewportSize.width,
        viewportSize.height,
      );
      onBboxDrawn(normalized, currentPage);
    }
    setDragStart(null);
    setDragRect(null);
    setDrawMode(false);
  };

  const handleSelectFootnote = (span: FootnoteSpan, idx: number) => {
    setActiveFootnoteIdx(idx);
    setCurrentPage(span.page);
  };

  const primaryRect =
    selectedCitation && selectedCitation.page_number === currentPage
      ? scaleBboxToViewport(selectedCitation.bbox, viewportSize.width, viewportSize.height)
      : null;

  const footnoteRects = (selectedCitation?.footnote_spans ?? [])
    .map((span, idx) => ({ span, idx }))
    .filter(({ span }) => span.page === currentPage)
    .map(({ span, idx }) => ({
      idx,
      rect: scaleBboxToViewport(span.bbox, viewportSize.width, viewportSize.height),
    }));

  const effectivePageCount = pdfDoc?.numPages ?? Math.max(1, pageCount);

  const userRect =
    userDrawnBbox && userDrawnBbox.pageNumber === currentPage
      ? scaleBboxToViewport(userDrawnBbox.bbox, viewportSize.width, viewportSize.height)
      : null;

  return (
    <section
      aria-label="PDF Source Document Viewer"
      style={{
        display: "flex",
        flexDirection: "column",
        gap: "8px",
        backgroundColor: "#f8fafc",
        border: "1px solid #cbd5e1",
        borderRadius: "8px",
        padding: "12px",
      }}
    >
      <div
        style={{
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          gap: "8px",
          flexWrap: "wrap",
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: "8px" }}>
          <button
            type="button"
            disabled={currentPage <= 1}
            onClick={() => setCurrentPage((p) => Math.max(1, p - 1))}
            style={{ padding: "4px 10px", borderRadius: "4px", border: "1px solid #cbd5e1", cursor: "pointer" }}
          >
            Prev
          </button>
          <span style={{ fontSize: "13px", fontWeight: 500, color: "#1e293b" }}>
            Page {currentPage} / {effectivePageCount}
          </span>
          <button
            type="button"
            disabled={currentPage >= effectivePageCount}
            onClick={() => setCurrentPage((p) => Math.min(effectivePageCount, p + 1))}
            style={{ padding: "4px 10px", borderRadius: "4px", border: "1px solid #cbd5e1", cursor: "pointer" }}
          >
            Next
          </button>
        </div>

        {onBboxDrawn && (
          <button
            type="button"
            onClick={() => setDrawMode((prev) => !prev)}
            style={{
              padding: "5px 10px",
              borderRadius: "6px",
              border: drawMode ? "1px solid #16a34a" : "1px solid #cbd5e1",
              backgroundColor: drawMode ? "#dcfce7" : "#ffffff",
              color: drawMode ? "#166534" : "#334155",
              fontSize: "12px",
              fontWeight: 600,
              cursor: "pointer",
            }}
          >
            {drawMode ? "Drawing Mode Active (Drag on PDF)" : "Draw Corrected Box"}
          </button>
        )}
      </div>

      {selectedCitation && (
        <div style={{ fontSize: "12px", color: "#334155", backgroundColor: "#ffffff", padding: "8px", borderRadius: "6px", border: "1px solid #e2e8f0" }}>
          <strong>{selectedCitation.field_name}</strong> — Citation Status:{" "}
          <span
            style={{
              fontWeight: 700,
              color: selectedCitation.citation_status === "VERIFIED" ? "#15803d" : "#b91c1c",
            }}
          >
            {selectedCitation.citation_status}
          </span>{" "}
          (conf {(selectedCitation.confidence_score * 100).toFixed(1)}%)
          <div style={{ marginTop: "4px", color: "#475569", fontStyle: "italic" }}>
            &ldquo;{selectedCitation.verbatim_text_span}&rdquo;
          </div>
          {selectedCitation.footnote_spans && selectedCitation.footnote_spans.length > 0 && (
            <FootnoteJumpList
              footnotes={selectedCitation.footnote_spans}
              activeFootnoteIndex={activeFootnoteIdx}
              onSelectFootnote={handleSelectFootnote}
            />
          )}
        </div>
      )}

      {renderError && (
        <div
          role="alert"
          style={{
            padding: "8px 12px",
            borderRadius: "6px",
            backgroundColor: "#fef2f2",
            border: "1px solid #fecaca",
            color: "#991b1b",
            fontSize: "12px",
          }}
        >
          PDF preview fallback ({renderError}). Bounding-box coordinates remain active below.
        </div>
      )}

      <div
        style={{
          position: "relative",
          width: `${viewportSize.width}px`,
          maxWidth: "100%",
          overflow: "auto",
          border: "1px solid #94a3b8",
          backgroundColor: "#ffffff",
        }}
      >
        <canvas ref={canvasRef} style={{ display: "block" }} />
        <svg
          ref={overlayRef}
          width={viewportSize.width}
          height={viewportSize.height}
          onMouseDown={handleMouseDown}
          onMouseMove={handleMouseMove}
          onMouseUp={handleMouseUp}
          style={{
            position: "absolute",
            top: 0,
            left: 0,
            cursor: drawMode ? "crosshair" : "default",
          }}
        >
          {primaryRect && (
            <rect
              data-testid="primary-citation-bbox"
              x={primaryRect.left}
              y={primaryRect.top}
              width={primaryRect.width}
              height={primaryRect.height}
              fill={selectedCitation?.citation_status === "BAD_CITATION" ? "rgba(220,38,38,0.18)" : "rgba(37,99,235,0.18)"}
              stroke={selectedCitation?.citation_status === "BAD_CITATION" ? "#dc2626" : "#2563eb"}
              strokeWidth={2}
            />
          )}

          {footnoteRects.map(({ idx, rect }) => (
            <rect
              key={`fn-${idx}`}
              data-testid={`footnote-bbox-${idx}`}
              x={rect.left}
              y={rect.top}
              width={rect.width}
              height={rect.height}
              fill="rgba(217,119,6,0.15)"
              stroke={activeFootnoteIdx === idx ? "#b45309" : "#d97706"}
              strokeWidth={activeFootnoteIdx === idx ? 2.5 : 1.5}
              strokeDasharray="4 2"
            />
          ))}

          {userRect && (
            <rect
              data-testid="user-drawn-bbox"
              x={userRect.left}
              y={userRect.top}
              width={userRect.width}
              height={userRect.height}
              fill="rgba(22,163,74,0.18)"
              stroke="#16a34a"
              strokeWidth={2}
            />
          )}

          {dragRect && (
            <rect
              x={dragRect.left}
              y={dragRect.top}
              width={dragRect.width}
              height={dragRect.height}
              fill="rgba(22,163,74,0.22)"
              stroke="#15803d"
              strokeWidth={2}
              strokeDasharray="3 3"
            />
          )}
        </svg>
      </div>
    </section>
  );
}
