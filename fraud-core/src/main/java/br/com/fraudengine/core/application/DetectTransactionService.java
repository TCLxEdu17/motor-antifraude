package br.com.fraudengine.core.application;

import br.com.fraudengine.core.application.port.AlertPublisher;
import br.com.fraudengine.core.application.port.DecisionLog;
import br.com.fraudengine.core.application.port.DetectionMetrics;
import br.com.fraudengine.core.application.port.FeatureStore;
import br.com.fraudengine.core.application.port.IdempotencyStore;
import br.com.fraudengine.core.application.port.RuleSetProvider;
import br.com.fraudengine.core.domain.Alert;
import br.com.fraudengine.core.domain.Features;
import br.com.fraudengine.core.domain.Transaction;
import br.com.fraudengine.core.rules.Evaluation;
import br.com.fraudengine.core.rules.RuleEngine;
import br.com.fraudengine.core.rules.RuleHit;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Caso de uso principal: processar um evento de transação.
 *
 * <ol>
 *   <li>Descarta o evento se ele já foi processado por completo.</li>
 *   <li>Busca o contexto do cliente. Se o store falhar, segue em modo degradado.</li>
 *   <li>Avalia as regras da versão em uso.</li>
 *   <li>Se houver alerta, publica e espera a confirmação.</li>
 *   <li>Registra a decisão (assíncrono) e marca o evento como processado.</li>
 * </ol>
 *
 * <p>Princípio de falha: o motor nunca perde evento e nunca para por causa de uma dependência
 * auxiliar. Falha no contexto vira modo degradado; falha na publicação do alerta volta para o
 * consumidor, que tenta de novo e, esgotadas as tentativas, manda o evento para a DLQ.
 */
public final class DetectTransactionService {

    private static final Logger LOG = System.getLogger(DetectTransactionService.class.getName());

    public record Result(Outcome outcome, Optional<Alert> alert, Evaluation evaluation) {
    }

    private final IdempotencyStore idempotency;
    private final FeatureStore features;
    private final RuleSetProvider rules;
    private final RuleEngine engine;
    private final AlertPublisher alerts;
    private final DecisionLog decisions;
    private final DetectionMetrics metrics;
    private final Clock clock;

    public DetectTransactionService(IdempotencyStore idempotency, FeatureStore features, RuleSetProvider rules,
                                    RuleEngine engine, AlertPublisher alerts, DecisionLog decisions,
                                    DetectionMetrics metrics, Clock clock) {
        this.idempotency = idempotency;
        this.features = features;
        this.rules = rules;
        this.engine = engine;
        this.alerts = alerts;
        this.decisions = decisions;
        this.metrics = metrics;
        this.clock = clock;
    }

    /**
     * @param receivedAt quando o evento entrou na plataforma (timestamp do registro no Kafka);
     *                   é a referência para o SLO de 500 ms
     */
    public Result process(Transaction tx, Instant receivedAt) {
        if (isDuplicate(tx.eventId())) {
            metrics.outcome(Outcome.DUPLICATE);
            return new Result(Outcome.DUPLICATE, Optional.empty(), null);
        }

        Features context = loadFeatures(tx);
        Evaluation evaluation = engine.evaluate(rules.current(), tx, context);
        recordRuleMetrics(evaluation);

        Optional<Alert> alert = Optional.empty();
        if (evaluation.shouldAlert()) {
            Alert a = Alert.from(evaluation, receivedAt, clock.instant());
            alerts.publish(a); // síncrono: se falhar, propaga e o evento é tentado de novo
            metrics.alert(a.severity(), a.degraded());
            alert = Optional.of(a);
        }

        decisions.record(evaluation, receivedAt);
        markProcessed(tx.eventId());

        Outcome outcome = alert.isPresent() ? Outcome.ALERTED : Outcome.CLEAN;
        metrics.outcome(outcome);
        metrics.latency(Duration.between(receivedAt, clock.instant()), alert.isPresent());
        return new Result(outcome, alert, evaluation);
    }

    private boolean isDuplicate(String eventId) {
        try {
            return idempotency.alreadyProcessed(eventId);
        } catch (RuntimeException e) {
            // Fail-open: na dúvida, processa. A duplicata eventual é absorvida pelo ID
            // determinístico do alerta, e o FeatureStore é idempotente por evento.
            metrics.degraded("idempotency-store");
            LOG.log(Level.WARNING, "Falha ao consultar idempotência; seguindo. eventId=" + eventId, e);
            return false;
        }
    }

    private Features loadFeatures(Transaction tx) {
        try {
            return features.enrich(tx);
        } catch (RuntimeException e) {
            metrics.degraded("feature-store");
            LOG.log(Level.WARNING, "Feature store indisponível; avaliando em modo degradado. eventId="
                    + tx.eventId() + " erro=" + e.getMessage());
            return Features.unavailable();
        }
    }

    private void markProcessed(String eventId) {
        try {
            idempotency.markProcessed(eventId);
        } catch (RuntimeException e) {
            metrics.degraded("idempotency-store");
            LOG.log(Level.WARNING, "Falha ao marcar evento como processado. eventId=" + eventId, e);
        }
    }

    private void recordRuleMetrics(Evaluation evaluation) {
        for (RuleHit hit : evaluation.hits()) {
            metrics.ruleHit(hit.ruleId(), false);
        }
        for (String shadow : evaluation.shadowHits()) {
            metrics.ruleHit(shadow, true);
        }
    }
}
