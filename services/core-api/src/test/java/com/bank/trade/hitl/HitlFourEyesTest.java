package com.bank.trade.hitl;

import com.bank.trade.audit.FourEyesMemoryGatePublisher;
import com.bank.trade.audit.HashChainAuditService;
import com.bank.trade.ingestion.InstrumentType;
import com.bank.trade.ingestion.TradeCaseEntity;
import com.bank.trade.ingestion.TradeCaseRepository;
import com.bank.trade.ingestion.TradeStatus;
import com.bank.trade.routing.QuarantineWindowService;
import com.bank.trade.temenos.TemenosT24Client;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HitlFourEyesTest {

    private TradeCaseRepository tradeCaseRepository;
    private HitlCorrectionDiffRepository diffRepository;
    private MistakeLedgerEntryRepository mistakeRepository;
    private TemenosT24Client temenosClient;
    private HashChainAuditService auditService;
    private FourEyesMemoryGatePublisher memoryGatePublisher;
    private QuarantineWindowService quarantineService;
    private HitlWorkflowService service;

    @BeforeEach
    void setUp() {
        tradeCaseRepository = mock(TradeCaseRepository.class);
        diffRepository = mock(HitlCorrectionDiffRepository.class);
        mistakeRepository = mock(MistakeLedgerEntryRepository.class);
        temenosClient = mock(TemenosT24Client.class);
        auditService = mock(HashChainAuditService.class);
        memoryGatePublisher = mock(FourEyesMemoryGatePublisher.class);
        quarantineService = mock(QuarantineWindowService.class);

        service = new HitlWorkflowService(
                tradeCaseRepository,
                diffRepository,
                mistakeRepository,
                temenosClient,
                auditService,
                memoryGatePublisher,
                quarantineService,
                new ObjectMapper(),
                5000);
    }

    @Test
    void enforcesFourEyesSeparationAgainstSameMakerAndSystem() {
        assertThatThrownBy(() -> HitlWorkflowService.enforceFourEyes("maker_alice", "maker_alice"))
                .isInstanceOf(FourEyesViolationException.class);
        assertThatThrownBy(() -> HitlWorkflowService.enforceFourEyes("SYSTEM", "maker_alice"))
                .isInstanceOf(FourEyesViolationException.class);
        assertThatThrownBy(() -> HitlWorkflowService.enforceFourEyes(" ", "maker_alice"))
                .isInstanceOf(FourEyesViolationException.class);
    }

    @Test
    void checkerReleaseBooksInT24AndPublishesVerifiedDiffsToMemoryGate() {
        UUID caseId = UUID.randomUUID();
        TradeCaseEntity tradeCase = new TradeCaseEntity(
                "a".repeat(64), "thread-1", "PF-1", "RM-1",
                InstrumentType.STRUCTURED_NOTE, "AUTOCALL", "UBS_AUTOCALL_V3");
        tradeCase.setId(caseId);
        tradeCase.transitionTo(TradeStatus.PII_MASKED);
        tradeCase.transitionTo(TradeStatus.EXTRACTED);
        tradeCase.transitionTo(TradeStatus.VALIDATED);
        tradeCase.transitionTo(TradeStatus.EXCEPTION_QUEUE);
        tradeCase.transitionTo(TradeStatus.MAKER_STAGED);
        tradeCase.setMakerId("maker_alice");

        when(tradeCaseRepository.findById(caseId)).thenReturn(Optional.of(tradeCase));
        when(tradeCaseRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(temenosClient.bookTrade(caseId, "checker_bob")).thenReturn("T24-BK-12345678");

        var diff = new HitlCorrectionDiffEntity(
                caseId, "isin", "XS000", "US0378331005",
                new float[]{0.1f, 0.1f, 0.2f, 0.2f}, "OCR_ERROR", "maker_alice", "MAKER", 12000);
        when(diffRepository.findByTradeCaseId(caseId)).thenReturn(List.of(diff));

        TradeCaseEntity released = service.checkerRelease(caseId, "checker_bob", new CheckerReleaseRequest(8500, "Looks good"));

        assertThat(released.getStatus()).isEqualTo(TradeStatus.CHECKER_RELEASED);
        assertThat(released.getCheckerId()).isEqualTo("checker_bob");
        assertThat(released.getT24BookingRef()).isEqualTo("T24-BK-12345678");
        verify(memoryGatePublisher).publishVerifiedDiff(
                caseId, "UBS_AUTOCALL_V3", "isin", "OCR_ERROR", "checker_bob");
        verify(quarantineService).recordOutcome("UBS_AUTOCALL_V3", true, false);
    }

    @Test
    void checkerRejectLogsMistakeLedgerAndTriggersRubberStampAlertOnLowDwell() {
        UUID caseId = UUID.randomUUID();
        TradeCaseEntity tradeCase = new TradeCaseEntity(
                "b".repeat(64), "thread-2", "PF-2", "RM-2",
                InstrumentType.STRUCTURED_NOTE, "AUTOCALL", "UBS_AUTOCALL_V3");
        tradeCase.setId(caseId);
        tradeCase.transitionTo(TradeStatus.PII_MASKED);
        tradeCase.transitionTo(TradeStatus.EXTRACTED);
        tradeCase.transitionTo(TradeStatus.VALIDATED);
        tradeCase.transitionTo(TradeStatus.AUTO_STAGED);
        tradeCase.setMakerId("SYSTEM");

        when(tradeCaseRepository.findById(caseId)).thenReturn(Optional.of(tradeCase));
        when(tradeCaseRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var lowDwellDiff = new HitlCorrectionDiffEntity(
                caseId, "knock_in_barrier", "65%", "65%", null, "OCR_ERROR", "maker_alice", "MAKER", 1200);
        when(diffRepository.findByTradeCaseId(caseId)).thenReturn(List.of(lowDwellDiff));

        TradeCaseEntity rejected = service.checkerReject(
                caseId,
                "checker_bob",
                new CheckerRejectRequest(6000, "knock_in_barrier", "LAYOUT_MISINTERPRETATION", "Wrong barrier", true));

        assertThat(rejected.getStatus()).isEqualTo(TradeStatus.CHECKER_REJECTED);
        verify(mistakeRepository).save(any(MistakeLedgerEntryEntity.class));
        verify(auditService).recordEvent(eq(caseId), eq("RUBBER_STAMP_ALERT"), eq("checker_bob"), any());
        verify(quarantineService).recordOutcome("UBS_AUTOCALL_V3", false, true);
    }
}
