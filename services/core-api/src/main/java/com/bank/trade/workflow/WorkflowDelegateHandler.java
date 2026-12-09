package com.bank.trade.workflow;

import java.util.Map;

/**
 * Decoupled handler interface for BPMN service tasks and execution listeners
 * invoked by the standalone Flowable engine over internal REST.
 */
public interface WorkflowDelegateHandler {

    Map<String, Object> execute(Map<String, Object> variables, String activityId);
}
