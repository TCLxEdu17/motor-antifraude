package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.TestData;
import br.com.fraudengine.core.application.model.DetectionResult;
import br.com.fraudengine.core.application.model.Outcome;
import br.com.fraudengine.core.application.service.RuleSetRegistry;
import br.com.fraudengine.core.domain.alert.Alert;
import br.com.fraudengine.core.domain.rule.RuleEngine;
import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.Transaction;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetParser;
import br.com.fraudengine.core.infrastructure.memory.InMemoryFeatureStore;
import br.com.fraudengine.core.infrastructure.memory.InMemoryStores;
import br.com.fraudengine.core.infrastructure.memory.NoOpDecisionLog;
import br.com.fraudengine.core.infrastructure.memory.NoOpDetectionMetrics;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DetectTransactionServiceTest {

    private InMemoryFeatureStore features;
    private InMemoryStores.Idempotency idempotency;
    private InMemoryStores.RecordingAlertPublisher alerts;
    private DetectTransactionService service;

    @BeforeEach
    void setUp() {
        features = new InMemoryFeatureStore();
        features.putProfile("acc-1", new Features.CustomerProfile(20_000, "BR"));
        idempotency = new InMemoryStores.Idempotency();
        alerts = new InMemoryStores.RecordingAlertPublisher();
        service = new DetectTransactionService(idempotency, features, new RuleSetRegistry(new JacksonRuleSetParser(), TestData.defaultRules(), Clock.systemUTC()),
                new RuleEngine(TestData.SP), alerts, NoOpDecisionLog.INSTANCE, NoOpDetectionMetrics.INSTANCE,
                Clock.fixed(TestData.AFTERNOON.plusMillis(40), ZoneOffset.UTC));
    }

    @Test
    void rajadaDeTransacoesGeraUmAlerta() {
        DetectionResult last = null;
        for (int i = 0; i < 6; i++) {
            last = service.process(tx("evt-" + i, i), TestData.AFTERNOON);
        }

        assertEquals(Outcome.ALERTED, last.outcome());
        assertEquals(1, alerts.published().size());
        Alert alert = alerts.published().get(0);
        assertEquals("alr-evt-5", alert.alertId());
        assertEquals(Severity.MEDIUM, alert.severity());
        assertEquals(40, alert.detectionLatencyMs());
    }

    @Test
    void eventoRepetidoNaoGeraAlertaDuplicado() {
        for (int i = 0; i < 6; i++) {
            service.process(tx("evt-" + i, i), TestData.AFTERNOON);
        }

        DetectionResult again = service.process(tx("evt-5", 5), TestData.AFTERNOON);

        assertEquals(Outcome.DUPLICATE, again.outcome());
        assertEquals(1, alerts.published().size());
    }

    @Test
    void reentregaAposFalhaNaPublicacaoNaoContaATransacaoDuasVezes() {
        for (int i = 0; i < 5; i++) {
            service.process(tx("evt-" + i, i), TestData.AFTERNOON);
        }
        alerts.failNext(1);

        // 6ª transação: o broker falha, o evento volta para o consumidor
        assertThrows(IllegalStateException.class, () -> service.process(tx("evt-5", 5), TestData.AFTERNOON));
        // reentrega: o retrato é o mesmo (6 no minuto), e não 7
        DetectionResult retry = service.process(tx("evt-5", 5), TestData.AFTERNOON);

        assertEquals(Outcome.ALERTED, retry.outcome());
        assertEquals(1, alerts.published().size());
        assertEquals(50, retry.evaluation().orElseThrow().score());
    }

    @Test
    void redisForaDoArNaoParaODetector() {
        features.setAvailable(false);
        Transaction alto = TestData.tx().eventId("evt-x").amount(900_000).country("XA").build();

        DetectionResult result = service.process(alto, TestData.AFTERNOON);

        assertEquals(Outcome.ALERTED, result.outcome());
        assertTrue(result.alert().orElseThrow().degraded());
    }

    @Test
    void storeDeIdempotenciaForaDoArProcessaMesmoAssim() {
        idempotency.setAvailable(false);

        DetectionResult result = service.process(tx("evt-1", 0), TestData.AFTERNOON);

        assertEquals(Outcome.CLEAN, result.outcome());
    }

    private Transaction tx(String eventId, int secondsOffset) {
        return TestData.tx().eventId(eventId).at(TestData.AFTERNOON.plusSeconds(secondsOffset)).build();
    }
}
