package com.bank.trade.flowable;

import org.flowable.engine.delegate.DelegateExecution;
import org.flowable.engine.delegate.ExecutionListener;
import org.flowable.engine.delegate.JavaDelegate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Proxies Flowable BPMN JavaDelegate and ExecutionListener invocations to core-api
 * over internal REST so Flowable can run as a standalone process engine.
 */
@Configuration
public class FlowableDelegateConfig {

    private final RestClient restClient;
    private final String internalTokenHeader;
    private final String internalToken;

    public FlowableDelegateConfig(
            @Value("${trade.core-api.base-url:http://127.0.0.1:8080}") String coreApiBaseUrl,
            @Value("${trade.security.internal-service-token-header:X-Internal-Service-Token}") String internalTokenHeader,
            @Value("${trade.security.internal-service-token:dev-internal-mtls-token}") String internalToken) {
        this.restClient = RestClient.builder()
                .baseUrl(coreApiBaseUrl.replaceAll("/+$", ""))
                .build();
        this.internalTokenHeader = internalTokenHeader;
        this.internalToken = internalToken;
    }

    @Bean("deterministicValidationDelegate")
    public JavaDelegate deterministicValidationDelegate() {
        return execution -> invokeCoreDelegate("deterministicValidationDelegate", execution);
    }

    @Bean("temenosReconciliationDelegate")
    public JavaDelegate temenosReconciliationDelegate() {
        return execution -> invokeCoreDelegate("temenosReconciliationDelegate", execution);
    }

    @Bean("riskRoutingDelegate")
    public JavaDelegate riskRoutingDelegate() {
        return execution -> invokeCoreDelegate("riskRoutingDelegate", execution);
    }

    @Bean("temenosBookingDelegate")
    public JavaDelegate temenosBookingDelegate() {
        return execution -> invokeCoreDelegate("temenosBookingDelegate", execution);
    }

    @Bean("weeklyClusteringDelegate")
    public JavaDelegate weeklyClusteringDelegate() {
        return execution -> invokeCoreDelegate("weeklyClusteringDelegate", execution);
    }

    @Bean("errorBoundaryExceptionListener")
    public ExecutionListener errorBoundaryExceptionListener() {
        return execution -> invokeCoreDelegate("errorBoundaryExceptionListener", execution);
    }

    @SuppressWarnings("unchecked")
    private void invokeCoreDelegate(String delegateName, DelegateExecution execution) {
        Map<String, Object> requestBody = Map.of(
                "activityId", execution.getCurrentActivityId() != null ? execution.getCurrentActivityId() : "",
                "variables", execution.getVariables()
        );

        Map<String, Object> response = restClient.post()
                .uri("/internal/v1/workflow/delegates/{name}", delegateName)
                .contentType(MediaType.APPLICATION_JSON)
                .header(internalTokenHeader, internalToken)
                .body(requestBody)
                .retrieve()
                .body(Map.class);

        if (response != null && response.get("variables") instanceof Map<?, ?> updatedVars) {
            for (Map.Entry<?, ?> entry : updatedVars.entrySet()) {
                if (entry.getKey() != null) {
                    execution.setVariable(String.valueOf(entry.getKey()), entry.getValue());
                }
            }
        }
    }
}
