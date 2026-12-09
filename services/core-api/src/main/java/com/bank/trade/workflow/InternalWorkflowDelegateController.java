package com.bank.trade.workflow;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Internal endpoint called by standalone flowable-engine to execute domain delegates.
 */
@RestController
@RequestMapping("/internal/v1/workflow/delegates")
public class InternalWorkflowDelegateController {

    private final Map<String, WorkflowDelegateHandler> handlers;

    public InternalWorkflowDelegateController(Map<String, WorkflowDelegateHandler> handlers) {
        this.handlers = handlers;
    }

    @PostMapping("/{delegateName}")
    public ResponseEntity<DelegateInvocationResponse> invokeDelegate(
            @PathVariable String delegateName,
            @RequestBody DelegateInvocationRequest request) {
        WorkflowDelegateHandler handler = handlers.get(delegateName);
        if (handler == null) {
            throw new IllegalArgumentException("Unknown workflow delegate: " + delegateName);
        }
        Map<String, Object> inputVars = request.variables() != null ? request.variables() : Map.of();
        Map<String, Object> outputVars = handler.execute(inputVars, request.activityId());
        return ResponseEntity.ok(new DelegateInvocationResponse(outputVars != null ? outputVars : Map.of()));
    }

    public record DelegateInvocationRequest(String activityId, Map<String, Object> variables) {
    }

    public record DelegateInvocationResponse(Map<String, Object> variables) {
    }
}
