package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.application.model.DetectionResult;
import br.com.fraudengine.core.application.model.Outcome;
import br.com.fraudengine.core.application.port.in.DetectTransactionUseCase;
import br.com.fraudengine.core.application.port.out.AlertPublisher;
import br.com.fraudengine.core.application.port.out.DecisionLog;
import br.com.fraudengine.core.application.port.out.DetectionMetrics;
import br.com.fraudengine.core.application.port.out.FeatureStore;
import br.com.fraudengine.core.application.port.out.IdempotencyStore;
import br.com.fraudengine.core.application.port.out.RuleSetProvider;
import br.com.fraudengine.core.domain.alert.Alert;
import br.com.fraudengine.core.domain.rule.Evaluation;
import br.com.fraudengine.core.domain.rule.RuleEngine;
import br.com.fraudengine.core.domain.rule.RuleHit;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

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
 * auxiliar. A política de falha das dependências de contexto fica nos decoradores
 * {@link FailOpenIdempotencyStore} e {@link FailOpenFeatureStore}, e este serviço só orquestra.
 * Falha na publicação do alerta propaga para o consumidor, que tenta de novo e, esgotadas as
 * tentativas, manda o evento para a DLQ.
 */
public final class DetectTransactionService implements DetectTransactionUseCase {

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
        this.idempotency = new FailOpenIdempotencyStore(idempotency, metrics);
        this.features = new FailOpenFeatureStore(features, metrics);
        this.rules = rules;
        this.engine = engine;
        this.alerts = alerts;
        this.decisions = decisions;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Override
    public DetectionResult process(Transaction tx, Instant receivedAt) {
        if (idempotency.alreadyProcessed(tx.eventId())) {
            metrics.outcome(Outcome.DUPLICATE);
            return DetectionResult.duplicate();
        }

        Features context = features.enrich(tx);
        Evaluation evaluation = engine.evaluate(rules.current(), tx, context);
        recordRuleMetrics(evaluation);

        DetectionResult result = evaluation.shouldAlert()
                ? DetectionResult.alerted(evaluation, publishAlert(evaluation, receivedAt))
                : DetectionResult.clean(evaluation);

        decisions.record(evaluation, receivedAt);
        idempotency.markProcessed(tx.eventId());

        metrics.outcome(result.outcome());
        metrics.latency(Duration.between(receivedAt, clock.instant()), result.alert().isPresent());
        return result;
    }

    /** Síncrono: se falhar, propaga e o evento não é marcado como processado. */
    private Alert publishAlert(Evaluation evaluation, Instant receivedAt) {
        Alert alert = Alert.from(evaluation, receivedAt, clock.instant());
        alerts.publish(alert);
        metrics.alert(alert.severity(), alert.degraded());
        return alert;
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
