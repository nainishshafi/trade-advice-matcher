package com.bank.trade.audit;

import com.bank.trade.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(EvalTelemetryController.class)
@Import(SecurityConfig.class)
@ActiveProfiles("dev")
class EvalTelemetryControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private EvalRunMetricRepository metricRepository;

    @Test
    void devProfileAllowsEvalTelemetryWithoutKeycloakJwt() throws Exception {
        when(metricRepository.findTop50ByOrderByCreatedAtDesc()).thenReturn(List.of());

        mockMvc.perform(get("/api/v1/evals/telemetry").header("X-Actor-Id", "dev-ops-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRuns").value(0))
                .andExpect(jsonPath("$.runs").isArray());
    }
}
