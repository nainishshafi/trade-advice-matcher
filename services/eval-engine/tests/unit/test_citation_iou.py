"""Unit tests for Spatial IoU geometry and citation fidelity metrics."""

import unittest

from evals.metrics.citation_metrics import compute_spatial_iou, evaluate_citation_fidelity


class TestCitationIoU(unittest.TestCase):
    def test_identical_boxes_have_iou_one(self) -> None:
        self.assertAlmostEqual(compute_spatial_iou([10, 20, 50, 60], [10, 20, 50, 60]), 1.0)

    def test_disjoint_boxes_have_iou_zero(self) -> None:
        self.assertEqual(compute_spatial_iou([0, 0, 10, 10], [20, 20, 30, 30]), 0.0)

    def test_partial_overlap_iou_geometry(self) -> None:
        # Box A: [0,0,10,10] area=100; Box B: [5,0,15,10] area=100; inter=[5,0,10,10]=50; union=150 -> 1/3
        iou = compute_spatial_iou([0, 0, 10, 10], [5, 0, 15, 10])
        self.assertAlmostEqual(iou, 1.0 / 3.0, places=6)

    def test_evaluate_citation_fidelity_flags_missing_and_ignored(self) -> None:
        records = [
            {
                "field_name": "isin",
                "emitted_value": "XS1234567890",
                "verbatim_text_span": "XS1234567890",
                "pred_bbox": [10, 10, 100, 30],
                "gold_bbox": [10, 10, 100, 30],
                "is_footnote": True,
            },
            {
                "field_name": "notional",
                "emitted_value": "1000000",
                "verbatim_text_span": None,
                "pred_bbox": None,
                "gold_bbox": [10, 40, 100, 60],
                "citation_status": "IGNORED",
            },
        ]
        report = evaluate_citation_fidelity(records, iou_threshold=0.5)
        self.assertEqual(report.total_citations, 2)
        self.assertEqual(report.tasks_missing_citation, 1)
        self.assertEqual(report.tasks_ignoring_citation, 1)
        self.assertEqual(report.footnote_recall, 1.0)
        self.assertAlmostEqual(report.citation_to_value_rate, 0.5)


if __name__ == "__main__":
    unittest.main()
