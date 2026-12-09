package com.bank.trade.template;

import com.bank.trade.ingestion.InstrumentType;
import com.bank.trade.routing.QuarantineWindowService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/templates")
public class TemplateController {

    private final TemplateRegistryService registryService;
    private final QuarantineWindowService quarantineService;

    public TemplateController(TemplateRegistryService registryService) {
        this(registryService, null);
    }

    @Autowired
    public TemplateController(TemplateRegistryService registryService, QuarantineWindowService quarantineService) {
        this.registryService = registryService;
        this.quarantineService = quarantineService;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('OPS_MAKER','OPS_CHECKER','OPS_LEAD','PLATFORM_ENG')")
    public ResponseEntity<List<TemplateRegistryService.TemplateProfileDto>> listTemplates() {
        return ResponseEntity.ok(registryService.listLatestProfiles());
    }

    @GetMapping("/{issuerTemplateId}")
    @PreAuthorize("hasAnyRole('OPS_MAKER','OPS_CHECKER','OPS_LEAD','PLATFORM_ENG')")
    public ResponseEntity<TemplateRegistryService.TemplateProfileDto> getActiveTemplate(
            @PathVariable String issuerTemplateId) {
        return registryService.getActiveProfile(issuerTemplateId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PutMapping("/{issuerTemplateId}")
    @PreAuthorize("hasAnyRole('OPS_LEAD','PLATFORM_ENG')")
    public ResponseEntity<TemplateRegistryService.TemplateProfileDto> saveDraft(
            @PathVariable String issuerTemplateId,
            @Valid @RequestBody PublishTemplateRequest request,
            Authentication auth) {
        String actor = auth != null ? auth.getName() : "OPS_LEAD";
        return ResponseEntity.ok(registryService.saveDraft(
                issuerTemplateId,
                request.instrumentType(),
                request.subProductType(),
                request.mappingRules(),
                request.confidenceThresholds(),
                actor));
    }

    @PostMapping("/{issuerTemplateId}/dry-run")
    @PreAuthorize("hasAnyRole('OPS_MAKER','OPS_CHECKER','OPS_LEAD','PLATFORM_ENG')")
    public ResponseEntity<TemplateRegistryService.DryRunResult> dryRunTemplate(
            @PathVariable String issuerTemplateId,
            @Valid @RequestBody DryRunRequest request) {
        return ResponseEntity.ok(registryService.dryRun(
                issuerTemplateId,
                request.mappingRules(),
                request.confidenceThresholds()));
    }

    @PostMapping("/{issuerTemplateId}/publish")
    @PreAuthorize("hasAnyRole('OPS_LEAD','PLATFORM_ENG')")
    public ResponseEntity<TemplateRegistryService.TemplateProfileDto> publishTemplate(
            @PathVariable String issuerTemplateId,
            @Valid @RequestBody PublishTemplateRequest request,
            Authentication auth) {
        String actor = auth != null ? auth.getName() : "OPS_LEAD";
        return ResponseEntity.ok(registryService.publishVersion(
                issuerTemplateId,
                request.instrumentType(),
                request.subProductType(),
                request.mappingRules(),
                request.confidenceThresholds(),
                actor));
    }

    @PostMapping("/{issuerTemplateId}/rollback/{version}")
    @PreAuthorize("hasAnyRole('OPS_LEAD','PLATFORM_ENG')")
    public ResponseEntity<TemplateRegistryService.TemplateProfileDto> rollbackTemplate(
            @PathVariable String issuerTemplateId,
            @PathVariable int version,
            Authentication auth) {
        String actor = auth != null ? auth.getName() : "OPS_LEAD";
        return ResponseEntity.ok(registryService.rollbackToVersion(issuerTemplateId, version, actor));
    }

    @PostMapping("/{issuerTemplateId}/rollback")
    @PreAuthorize("hasAnyRole('OPS_LEAD','PLATFORM_ENG')")
    public ResponseEntity<TemplateRegistryService.TemplateProfileDto> rollbackToPrevious(
            @PathVariable String issuerTemplateId,
            Authentication auth) {
        String actor = auth != null ? auth.getName() : "OPS_LEAD";
        return ResponseEntity.ok(registryService.rollbackToPreviousPublished(issuerTemplateId, actor));
    }

    @PostMapping("/{issuerTemplateId}/re-enable")
    @PreAuthorize("hasAnyRole('OPS_LEAD','PLATFORM_ENG')")
    public ResponseEntity<TemplateRegistryService.TemplateProfileDto> reEnableTemplate(
            @PathVariable String issuerTemplateId) {
        if (quarantineService == null) {
            throw new IllegalStateException("QuarantineWindowService is not configured");
        }
        quarantineService.reEnableWithBurnIn(issuerTemplateId);
        return registryService.getActiveProfile(issuerTemplateId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    public record PublishTemplateRequest(
            @NotNull InstrumentType instrumentType,
            String subProductType,
            @NotNull Map<String, Object> mappingRules,
            @NotNull Map<String, BigDecimal> confidenceThresholds
    ) {
    }

    public record DryRunRequest(
            @NotNull Map<String, Object> mappingRules,
            @NotNull Map<String, BigDecimal> confidenceThresholds
    ) {
    }
}
