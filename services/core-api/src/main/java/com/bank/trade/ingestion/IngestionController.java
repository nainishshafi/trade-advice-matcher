package com.bank.trade.ingestion;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal ingestion endpoint invoked by Zone A mailbox poller / worker.
 */
@RestController
@RequestMapping("/internal/v1/cases")
public class IngestionController {

    private final IdempotencyService idempotencyService;

    public IngestionController(IdempotencyService idempotencyService) {
        this.idempotencyService = idempotencyService;
    }

    @PostMapping("/ingest")
    public ResponseEntity<IngestCaseResponse> ingestCase(@Valid @RequestBody IngestCaseRequest request) {
        IngestCaseResponse response = idempotencyService.ingest(request);
        HttpStatus status = response.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }
}
