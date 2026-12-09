"""Citation fidelity metrics: Spatial IoU, Citation-to-Value, Footnote Recall, and missing/ignored rates."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Iterable, Sequence

from evals.metrics.extraction_metrics import is_exact_match


@dataclass(frozen=True)
class BoundingBox:
    """Axis-aligned 2D bounding box [x1, y1, x2, y2]."""

    x1: float
    y1: float
    x2: float
    y2: float

    @classmethod
    def from_sequence(cls, coords: Sequence[float]) -> BoundingBox:
        if len(coords) != 4:
            raise ValueError(f"Bounding box must have 4 coordinates, got {len(coords)}")
        x1, y1, x2, y2 = (float(c) for c in coords)
        return cls(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2))

    @property
    def area(self) -> float:
        return max(0.0, self.x2 - self.x1) * max(0.0, self.y2 - self.y1)

    def iou(self, other: BoundingBox) -> float:
        """Compute Intersection over Union (IoU) with another bounding box."""
        inter_x1 = max(self.x1, other.x1)
        inter_y1 = max(self.y1, other.y1)
        inter_x2 = min(self.x2, other.x2)
        inter_y2 = min(self.y2, other.y2)

        inter_w = max(0.0, inter_x2 - inter_x1)
        inter_h = max(0.0, inter_y2 - inter_y1)
        inter_area = inter_w * inter_h
        if inter_area == 0.0:
            return 0.0

        union_area = self.area + other.area - inter_area
        if union_area <= 0.0:
            return 0.0
        return inter_area / union_area


def compute_spatial_iou(pred_bbox: Sequence[float], gold_bbox: Sequence[float]) -> float:
    """Compute Spatial IoU between predicted and gold [x1, y1, x2, y2] bounding boxes."""
    return BoundingBox.from_sequence(pred_bbox).iou(BoundingBox.from_sequence(gold_bbox))


@dataclass(frozen=True)
class CitationMetricsReport:
    """Citation fidelity and telemetry metrics across evaluated field citations."""

    total_citations: int
    citation_to_value_rate: float
    spatial_iou_pass_rate: float
    mean_iou: float
    footnote_recall: float
    tasks_missing_citation: int
    tasks_ignoring_citation: int


def evaluate_citation_fidelity(
    records: Iterable[dict[str, Any]],
    iou_threshold: float = 0.5,
) -> CitationMetricsReport:
    """Evaluate Citation-to-Value consistency, Spatial IoU >= 0.5, Footnote Recall, and missing/ignored counts.

    Each record represents a field citation check with keys:
      - ``field_name``: str
      - ``emitted_value``: Any
      - ``verbatim_text_span``: str | None
      - ``pred_bbox``: [x1, y1, x2, y2] | None
      - ``gold_bbox``: [x1, y1, x2, y2] | None
      - ``pred_page`` / ``gold_page``: optional int
      - ``is_footnote``: bool (whether ground truth is a footnote/appendix reference)
      - ``footnote_recalled``: bool (optional; defaults to True if citation present and IoU >= threshold)
      - ``citation_ignored`` / ``citation_status``: optional bool / str (``"IGNORED"``)
    """
    total = 0
    value_matches = 0
    iou_evaluated = 0
    iou_passes = 0
    iou_sum = 0.0
    footnote_total = 0
    footnote_recalled = 0
    tasks_missing_citation = 0
    tasks_ignoring_citation = 0

    for rec in records:
        total += 1
        fname = str(rec.get("field_name", "text"))
        span = rec.get("verbatim_text_span")
        pred_bbox = rec.get("pred_bbox")
        gold_bbox = rec.get("gold_bbox")

        has_citation = bool(span) and pred_bbox is not None
        if not has_citation:
            tasks_missing_citation += 1

        if rec.get("citation_ignored") is True or str(rec.get("citation_status", "")).upper() == "IGNORED":
            tasks_ignoring_citation += 1

        emitted_value = rec.get("emitted_value")
        if bool(span) and emitted_value is not None and is_exact_match(span, emitted_value, fname):
            value_matches += 1

        iou_ok = False
        if gold_bbox is not None:
            iou_evaluated += 1
            if pred_bbox is not None:
                same_page = (
                    rec.get("pred_page") is None
                    or rec.get("gold_page") is None
                    or rec.get("pred_page") == rec.get("gold_page")
                )
                iou_val = compute_spatial_iou(pred_bbox, gold_bbox) if same_page else 0.0
            else:
                iou_val = 0.0
            iou_sum += iou_val
            if iou_val >= iou_threshold:
                iou_passes += 1
                iou_ok = True

        if rec.get("is_footnote"):
            footnote_total += 1
            recalled = rec.get("footnote_recalled")
            if recalled is True or (recalled is None and has_citation and iou_ok):
                footnote_recalled += 1

    return CitationMetricsReport(
        total_citations=total,
        citation_to_value_rate=(value_matches / total) if total > 0 else 0.0,
        spatial_iou_pass_rate=(iou_passes / iou_evaluated) if iou_evaluated > 0 else (0.0 if total == 0 else 1.0),
        mean_iou=(iou_sum / iou_evaluated) if iou_evaluated > 0 else (0.0 if total == 0 else 1.0),
        footnote_recall=(footnote_recalled / footnote_total) if footnote_total > 0 else (0.0 if total == 0 else 1.0),
        tasks_missing_citation=tasks_missing_citation,
        tasks_ignoring_citation=tasks_ignoring_citation,
    )
