package com.bank.trade.workflow;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.ingestion.InstrumentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Gateway encapsulating standalone Flowable BPMN 2.0 REST API lifecycle operations for tradeValidationProcess.
 * Provides idempotent process start by tradeCaseId business key, Maker/Checker task completion,
 * and fail-closed error handling.
 */
@Service
public class TradeWorkflowGateway {

    private static final Logger log = LoggerFactory.getLogger(TradeWorkflowGateway.class);

    public static final String PROCESS_DEFINITION_KEY = "tradeValidationProcess";
    public static final String TASK_OPS_MAKER = "opsMakerTask";
    public static final String TASK_OPS_CHECKER = "opsCheckerTask";

    private final RestClient restClient;
    private final HashChainAuditService auditService;
    private final TransactionTemplate requiresNewTxTemplate;

    public TradeWorkflowGateway(
            RestClient.Builder restClientBuilder,
            @Value("${trade.flowable.rest-url:http://127.0.0.1:8082/flowable-rest/process-api}") String flowableRestUrl,
            HashChainAuditService auditService) {
        this(restClientBuilder, flowableRestUrl, auditService, null);
    }

    @Autowired
    public TradeWorkflowGateway(
            RestClient.Builder restClientBuilder,
            @Value("${trade.flowable.rest-url:http://127.0.0.1:8082/flowable-rest/process-api}") String flowableRestUrl,
            HashChainAuditService auditService,
            @Autowired(required = false) PlatformTransactionManager transactionManager) {
        this.restClient = restClientBuilder
                .baseUrl(flowableRestUrl.replaceAll("/+$", ""))
                .build();
        this.auditService = auditService;
        if (transactionManager != null) {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTxTemplate = template;
        } else {
            this.requiresNewTxTemplate = null;
        }
    }

    /**
     * Starts tradeValidationProcess idempotently using tradeCaseId as the BPMN business key.
     * If an active process instance already exists for the tradeCaseId, returns its ID without starting a duplicate.
     */
    @SuppressWarnings("unchecked")
    public String startValidationProcess(
            UUID tradeCaseId,
            InstrumentType instrumentType,
            String issuerTemplateId,
            String documentSha256) {
        return startValidationProcess(
                tradeCaseId,
                instrumentType,
                issuerTemplateId,
                documentSha256,
                null,
                null,
                null);
    }

    /**
     * Starts tradeValidationProcess idempotently using tradeCaseId as the BPMN business key,
     * including source URI and entity references for Zone A/B workers.
     */
    @SuppressWarnings("unchecked")
    public String startValidationProcess(
            UUID tradeCaseId,
            InstrumentType instrumentType,
            String issuerTemplateId,
            String documentSha256,
            String originalS3Uri,
            String clientPortfolioId,
            String rmOrderTicketRef) {
        if (tradeCaseId == null) {
            throw new IllegalArgumentException("tradeCaseId must not be null");
        }
        String businessKey = tradeCaseId.toString();

        try {
            Map<String, Object> queryResponse = restClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/runtime/process-instances")
                            .queryParam("processDefinitionKey", PROCESS_DEFINITION_KEY)
                            .queryParam("businessKey", businessKey)
                            .build())
                    .retrieve()
                    .body(Map.class);

            String existingId = extractFirstId(queryResponse);
            if (existingId != null) {
                log.debug("Found existing Flowable process {} for tradeCaseId={}", existingId, businessKey);
                return existingId;
            }

            Map<String, Object> variables = new HashMap<>();
            variables.put("tradeCaseId", businessKey);
            variables.put("instrumentType", instrumentType != null ? instrumentType.name() : null);
            variables.put("issuerTemplateId", issuerTemplateId);
            variables.put("documentSha256", documentSha256);
            variables.put("originalS3Uri", originalS3Uri);
            variables.put("clientPortfolioId", clientPortfolioId);
            variables.put("rmOrderTicketRef", rmOrderTicketRef);

            Map<String, Object> startBody = Map.of(
                    "processDefinitionKey", PROCESS_DEFINITION_KEY,
                    "businessKey", businessKey,
                    "variables", toFlowableVariables(variables)
            );

            Map<String, Object> started = restClient.post()
                    .uri("/runtime/process-instances")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(startBody)
                    .retrieve()
                    .body(Map.class);

            String processId = started != null && started.get("id") != null ? String.valueOf(started.get("id")) : null;
            if (processId == null) {
                throw new IllegalStateException("Flowable REST returned no process instance id for tradeCaseId=" + businessKey);
            }
            log.info("Started Flowable process {} for tradeCaseId={}", processId, businessKey);
            return processId;
        } catch (RestClientException ex) {
            handleWorkflowError(tradeCaseId, "FLOWABLE_START_FAILED", ex.getMessage());
            throw new IllegalStateException("Failed to start Flowable process for tradeCaseId=" + businessKey, ex);
        }
    }

    /**
     * Claims and completes the active opsMakerTask for the given tradeCaseId.
     */
    public void completeMakerTask(UUID tradeCaseId, String makerId, Map<String, Object> extraVariables) {
        if (tradeCaseId == null || makerId == null || makerId.isBlank()) {
            throw new IllegalArgumentException("tradeCaseId and makerId must be provided");
        }
        String businessKey = tradeCaseId.toString();

        try {
            Map<String, Object> task = findSingleTask(businessKey, TASK_OPS_MAKER);
            if (task == null) {
                throw new IllegalStateException("No active opsMakerTask found for tradeCaseId=" + businessKey);
            }
            String taskId = String.valueOf(task.get("id"));
            String assignee = task.get("assignee") != null ? String.valueOf(task.get("assignee")) : null;

            claimIfNeeded(taskId, assignee, makerId, TASK_OPS_MAKER);

            Map<String, Object> variables = new HashMap<>();
            if (extraVariables != null) {
                variables.putAll(extraVariables);
            }
            variables.put("makerId", makerId);

            completeTask(taskId, variables);
            log.info("Completed opsMakerTask {} for tradeCaseId={} by maker={}", taskId, businessKey, makerId);
        } catch (RestClientException ex) {
            handleWorkflowError(tradeCaseId, "FLOWABLE_MAKER_TASK_FAILED", ex.getMessage());
            throw new IllegalStateException("Failed to complete opsMakerTask for tradeCaseId=" + businessKey, ex);
        }
    }

    /**
     * Claims and completes the active opsCheckerTask with checkerDecision (RELEASED or REJECTED).
     */
    public void completeCheckerTask(
            UUID tradeCaseId,
            String checkerId,
            String checkerDecision,
            Map<String, Object> extraVariables) {
        if (tradeCaseId == null || checkerId == null || checkerId.isBlank()) {
            throw new IllegalArgumentException("tradeCaseId and checkerId must be provided");
        }
        if (!"RELEASED".equals(checkerDecision) && !"REJECTED".equals(checkerDecision)) {
            throw new IllegalArgumentException("checkerDecision must be RELEASED or REJECTED, got: " + checkerDecision);
        }
        String businessKey = tradeCaseId.toString();

        try {
            Map<String, Object> task = findSingleTask(businessKey, TASK_OPS_CHECKER);
            if (task == null) {
                throw new IllegalStateException("No active opsCheckerTask found for tradeCaseId=" + businessKey);
            }
            String taskId = String.valueOf(task.get("id"));
            String assignee = task.get("assignee") != null ? String.valueOf(task.get("assignee")) : null;

            claimIfNeeded(taskId, assignee, checkerId, TASK_OPS_CHECKER);

            Map<String, Object> variables = new HashMap<>();
            if (extraVariables != null) {
                variables.putAll(extraVariables);
            }
            variables.put("checkerId", checkerId);
            variables.put("checkerDecision", checkerDecision);

            completeTask(taskId, variables);
            log.info("Completed opsCheckerTask {} for tradeCaseId={} decision={} checker={}",
                    taskId, businessKey, checkerDecision, checkerId);
        } catch (RestClientException ex) {
            handleWorkflowError(tradeCaseId, "FLOWABLE_CHECKER_TASK_FAILED", ex.getMessage());
            throw new IllegalStateException("Failed to complete opsCheckerTask for tradeCaseId=" + businessKey, ex);
        }
    }

    /**
     * Records workflow execution errors to the immutable audit trail in a new transaction
     * so an outer rollback does not discard WORKFLOW_ERROR.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void handleWorkflowError(UUID tradeCaseId, String errorCode, String reason) {
        log.error("Workflow error for tradeCaseId={} code={} reason={}", tradeCaseId, errorCode, reason);
        if (tradeCaseId != null && auditService != null) {
            Map<String, Object> payload = Map.of(
                    "error_code", errorCode == null ? "UNKNOWN" : errorCode,
                    "reason", reason == null ? "" : reason
            );
            if (requiresNewTxTemplate != null) {
                requiresNewTxTemplate.executeWithoutResult(status ->
                        auditService.recordEvent(tradeCaseId, "WORKFLOW_ERROR", "SYSTEM", payload));
            } else {
                auditService.recordEvent(tradeCaseId, "WORKFLOW_ERROR", "SYSTEM", payload);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> findSingleTask(String businessKey, String taskDefinitionKey) {
        Map<String, Object> response = restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/runtime/tasks")
                        .queryParam("processInstanceBusinessKey", businessKey)
                        .queryParam("taskDefinitionKey", taskDefinitionKey)
                        .build())
                .retrieve()
                .body(Map.class);

        if (response == null || !(response.get("data") instanceof List<?> data) || data.isEmpty()) {
            return null;
        }
        if (data.get(0) instanceof Map<?, ?> first) {
            return (Map<String, Object>) first;
        }
        return null;
    }

    private void claimIfNeeded(String taskId, String currentAssignee, String actorId, String taskDefKey) {
        if (currentAssignee == null) {
            restClient.post()
                    .uri("/runtime/tasks/{taskId}", taskId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("action", "claim", "assignee", actorId))
                    .retrieve()
                    .toBodilessEntity();
        } else if (!currentAssignee.equals(actorId)) {
            throw new IllegalStateException(
                    taskDefKey + " " + taskId + " is already claimed by " + currentAssignee);
        }
    }

    private void completeTask(String taskId, Map<String, Object> variables) {
        restClient.post()
                .uri("/runtime/tasks/{taskId}", taskId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("action", "complete", "variables", toFlowableVariables(variables)))
                .retrieve()
                .toBodilessEntity();
    }

    private static String extractFirstId(Map<String, Object> queryResponse) {
        if (queryResponse != null && queryResponse.get("data") instanceof List<?> data && !data.isEmpty()) {
            if (data.get(0) instanceof Map<?, ?> first && first.get("id") != null) {
                return String.valueOf(first.get("id"));
            }
        }
        return null;
    }

    private static List<Map<String, Object>> toFlowableVariables(Map<String, Object> variables) {
        List<Map<String, Object>> list = new ArrayList<>(variables.size());
        for (Map.Entry<String, Object> entry : variables.entrySet()) {
            Map<String, Object> item = new HashMap<>();
            item.put("name", entry.getKey());
            item.put("value", entry.getValue());
            list.add(item);
        }
        return list;
    }
}
