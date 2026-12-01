package br.com.fraudengine.detection.adapter.out.kafka;

import br.com.fraudengine.core.application.port.out.DecisionLog;
import br.com.fraudengine.core.domain.rule.Evaluation;
import br.com.fraudengine.core.domain.rule.RuleHit;
import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.detection.infrastructure.KafkaClients;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Instant;
import java.util.List;

/**
 * Publica a decisão de cada evento no tópico de decisões, de forma assíncrona.
 *
 * <p>O registro não leva dado pessoal: só IDs, score e regras. Ele alimenta o lake (auditoria,
 * medição de falso positivo, backtesting). Se a publicação falhar, conta numa métrica e segue:
 * a detecção nunca espera nem falha por causa dele.
 */
@ApplicationScoped
public class KafkaDecisionLog implements DecisionLog {

    public record DecisionRecord(String eventId, String transactionId, String accountId, long ruleSetVersion,
                                 int score, Severity severity, List<String> hits, List<String> shadowHits,
                                 List<String> undetermined, boolean degraded, Instant receivedAt,
                                 Instant decidedAt) {
    }

    @Inject
    KafkaClients kafka;

    @Inject
    ObjectMapper json;

    @Inject
    MeterRegistry meters;

    @ConfigProperty(name = "fraud.topics.decisions")
    String topic;

    private Counter failures;

    @PostConstruct
    void init() {
        failures = Counter.builder("fraud_decision_log_failures_total")
                .description("Decisões que não puderam ser registradas (não afeta a detecção)")
                .register(meters);
    }

    @Override
    public void record(Evaluation ev, Instant receivedAt) {
        try {
            DecisionRecord r = new DecisionRecord(ev.transaction().eventId(), ev.transaction().transactionId(),
                    ev.transaction().accountId(), ev.ruleSetVersion(), ev.score(), ev.severity(),
                    ev.hits().stream().map(RuleHit::ruleId).toList(), ev.shadowHits(), ev.undetermined(),
                    ev.degraded(), receivedAt, Instant.now());
            String value = json.writeValueAsString(r);
            kafka.producer().send(new ProducerRecord<>(topic, r.accountId(), value), (meta, error) -> {
                if (error != null) {
                    failures.increment();
                }
            });
        } catch (Exception e) {
            failures.increment();
        }
    }
}
