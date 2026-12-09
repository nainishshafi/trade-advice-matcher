package com.bank.trade.hitl;

import com.bank.trade.ingestion.TradeCaseEntity;
import com.bank.trade.ingestion.TradeStatus;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/cases")
public class HitlController {

    private final HitlWorkflowService hitlService;
    private final HitlCaseDetailService detailService;

    public HitlController(HitlWorkflowService hitlService) {
        this(hitlService, null);
    }

    @Autowired
    public HitlController(HitlWorkflowService hitlService, HitlCaseDetailService detailService) {
        this.hitlService = hitlService;
        this.detailService = detailService;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('OPS_MAKER','OPS_CHECKER','OPS_LEAD','RM_VIEWER','COMPLIANCE_AUDITOR')")
    public ResponseEntity<List<TradeCaseQueueItem>> listQueue(
            @RequestParam(required = false) List<TradeStatus> status,
            @RequestParam(required = false) String queue) {
        List<TradeStatus> resolvedStatuses = status;
        if ((resolvedStatuses == null || resolvedStatuses.isEmpty()) && queue != null && !queue.isBlank()) {
            resolvedStatuses = switch (queue.trim().toUpperCase()) {
                case "EXCEPTION" -> List.of(TradeStatus.EXCEPTION_QUEUE, TradeStatus.CHECKER_REJECTED);
                case "AUTO_STAGE" -> List.of(TradeStatus.AUTO_STAGED, TradeStatus.MAKER_STAGED);
                default -> throw new IllegalArgumentException("Invalid queue filter: " + queue);
            };
        }
        return ResponseEntity.ok(hitlService.getQueue(resolvedStatuses));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('OPS_MAKER','OPS_CHECKER','OPS_LEAD','RM_VIEWER','COMPLIANCE_AUDITOR')")
    public ResponseEntity<TradeCaseDetailResponse> getCaseDetail(@PathVariable UUID id) {
        if (detailService == null) {
            throw new IllegalStateException("HitlCaseDetailService is not configured");
        }
        return ResponseEntity.ok(detailService.getCaseDetail(id));
    }

    @GetMapping("/{id}/pdf")
    @PreAuthorize("hasAnyRole('OPS_MAKER','OPS_CHECKER','OPS_LEAD','RM_VIEWER','COMPLIANCE_AUDITOR')")
    public ResponseEntity<byte[]> getCasePdf(@PathVariable UUID id) {
        if (detailService == null) {
            throw new IllegalStateException("HitlCaseDetailService is not configured");
        }
        byte[] pdfBytes = detailService.loadCasePdfBytes(id);
        if (pdfBytes == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdfBytes);
    }

    @PostMapping("/{id}/query-email")
    @PreAuthorize("hasAnyRole('OPS_MAKER','OPS_CHECKER','OPS_LEAD')")
    public ResponseEntity<QueryEmailResponse> sendQueryEmail(
            @PathVariable UUID id,
            @Valid @RequestBody QueryEmailRequest request,
            Authentication auth) {
        if (detailService == null) {
            throw new IllegalStateException("HitlCaseDetailService is not configured");
        }
        return ResponseEntity.ok(detailService.sendQueryEmail(id, auth.getName(), request));
    }

    @PostMapping("/{id}/maker-stage")
    @PreAuthorize("hasRole('OPS_MAKER')")
    public ResponseEntity<TradeCaseQueueItem> makerStage(
            @PathVariable UUID id,
            @Valid @RequestBody MakerStageRequest request,
            Authentication auth) {
        TradeCaseEntity updated = hitlService.makerStage(id, auth.getName(), request);
        return ResponseEntity.ok(toQueueItem(updated));
    }

    @PostMapping("/{id}/checker-release")
    @PreAuthorize("hasRole('OPS_CHECKER')")
    public ResponseEntity<TradeCaseQueueItem> checkerRelease(
            @PathVariable UUID id,
            @Valid @RequestBody CheckerReleaseRequest request,
            Authentication auth) {
        TradeCaseEntity updated = hitlService.checkerRelease(id, auth.getName(), request);
        return ResponseEntity.ok(toQueueItem(updated));
    }

    @PostMapping("/{id}/checker-reject")
    @PreAuthorize("hasRole('OPS_CHECKER')")
    public ResponseEntity<TradeCaseQueueItem> checkerReject(
            @PathVariable UUID id,
            @Valid @RequestBody CheckerRejectRequest request,
            Authentication auth) {
        TradeCaseEntity updated = hitlService.checkerReject(id, auth.getName(), request);
        return ResponseEntity.ok(toQueueItem(updated));
    }

    private static TradeCaseQueueItem toQueueItem(TradeCaseEntity tc) {
        return new TradeCaseQueueItem(
                tc.getId(),
                tc.getThreadId(),
                tc.getInstrumentType(),
                tc.getIssuerTemplateId(),
                tc.getStatus(),
                tc.getRoutingDecision(),
                tc.getMakerId(),
                tc.getCheckerId(),
                tc.getT24BookingRef(),
                tc.getCreatedAt(),
                tc.getUpdatedAt());
    }
}
