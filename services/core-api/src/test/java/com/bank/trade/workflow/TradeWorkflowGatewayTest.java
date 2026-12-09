package com.bank.trade.workflow;

import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.ingestion.InstrumentType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TradeWorkflowGatewayTest {

    private static final String BASE_URL = "http://127.0.0.1:8082/flowable-rest/process-api";

    private MockRestServiceServer mockServer;
    private HashChainAuditService auditService;
    private TradeWorkflowGateway gateway;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();
        auditService = mock(HashChainAuditService.class);
        gateway = new TradeWorkflowGateway(builder, BASE_URL, auditService);
    }

    @Test
    void startValidationProcessStartsNewInstanceWhenNoneExists() {
        UUID caseId = UUID.randomUUID();

        mockServer.expect(requestTo(BASE_URL + "/runtime/process-instances?processDefinitionKey=tradeValidationProcess&businessKey=" + caseId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[]}", MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo(BASE_URL + "/runtime/process-instances"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.processDefinitionKey").value("tradeValidationProcess"))
                .andExpect(jsonPath("$.businessKey").value(caseId.toString()))
                .andRespond(withSuccess("{\"id\":\"proc-101\"}", MediaType.APPLICATION_JSON));

        String processId = gateway.startValidationProcess(
                caseId, InstrumentType.STRUCTURED_NOTE, "UBS_AUTOCALL_V3", "a".repeat(64));

        assertThat(processId).isEqualTo("proc-101");
        mockServer.verify();
    }

    @Test
    void startValidationProcessIsIdempotentWhenProcessAlreadyExists() {
        UUID caseId = UUID.randomUUID();

        mockServer.expect(requestTo(BASE_URL + "/runtime/process-instances?processDefinitionKey=tradeValidationProcess&businessKey=" + caseId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[{\"id\":\"proc-existing\"}]}", MediaType.APPLICATION_JSON));

        String processId = gateway.startValidationProcess(
                caseId, InstrumentType.OTC_DERIVATIVE, "GS_SWAP_V1", "b".repeat(64));

        assertThat(processId).isEqualTo("proc-existing");
        mockServer.verify();
    }

    @Test
    void completeMakerTaskClaimsAndCompletesTask() {
        UUID caseId = UUID.randomUUID();

        mockServer.expect(requestTo(BASE_URL + "/runtime/tasks?processInstanceBusinessKey=" + caseId + "&taskDefinitionKey=opsMakerTask"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"data\":[{\"id\":\"task-maker-1\",\"assignee\":null}]}", MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo(BASE_URL + "/runtime/tasks/task-maker-1"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.action").value("claim"))
                .andExpect(jsonPath("$.assignee").value("maker-user"))
                .andRespond(withSuccess());

        mockServer.expect(requestTo(BASE_URL + "/runtime/tasks/task-maker-1"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.action").value("complete"))
                .andRespond(withSuccess());

        gateway.completeMakerTask(caseId, "maker-user", Map.of("makerOverrideReason", "Checked"));
        mockServer.verify();
    }

    @Test
    void completeCheckerTaskRejectsInvalidDecision() {
        UUID caseId = UUID.randomUUID();

        assertThatThrownBy(() -> gateway.completeCheckerTask(caseId, "checker-user", "INVALID", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void startValidationProcessRecordsAuditErrorOnRestFailure() {
        UUID caseId = UUID.randomUUID();

        mockServer.expect(requestTo(BASE_URL + "/runtime/process-instances?processDefinitionKey=tradeValidationProcess&businessKey=" + caseId))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatThrownBy(() -> gateway.startValidationProcess(
                caseId, InstrumentType.STRUCTURED_NOTE, "UBS_AUTOCALL_V3", "a".repeat(64)))
                .isInstanceOf(IllegalStateException.class);

        verify(auditService).recordEvent(eq(caseId), eq("WORKFLOW_ERROR"), eq("SYSTEM"), anyMap());
    }
}
