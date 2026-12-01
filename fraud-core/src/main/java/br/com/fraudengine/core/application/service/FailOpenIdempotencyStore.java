package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.application.port.out.DetectionMetrics;
import br.com.fraudengine.core.application.port.out.IdempotencyStore;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;

/**
 * Decorador que aplica a política de falha da idempotência: na dúvida, processa.
 *
 * <p>Fail-open é seguro aqui porque a duplicata eventual é absorvida pelo ID determinístico do
 * alerta, e o {@code FeatureStore} é idempotente por evento. Perder um evento seria pior que
 * processá-lo duas vezes.
 */
final class FailOpenIdempotencyStore implements IdempotencyStore {

    private static final Logger LOG = System.getLogger(FailOpenIdempotencyStore.class.getName());
    private static final String DEPENDENCY = "idempotency-store";

    private final IdempotencyStore delegate;
    private final DetectionMetrics metrics;

    FailOpenIdempotencyStore(IdempotencyStore delegate, DetectionMetrics metrics) {
        this.delegate = delegate;
        this.metrics = metrics;
    }

    @Override
    public boolean alreadyProcessed(String eventId) {
        try {
            return delegate.alreadyProcessed(eventId);
        } catch (RuntimeException e) {
            metrics.degraded(DEPENDENCY);
            LOG.log(Level.WARNING, "Falha ao consultar idempotência; seguindo. eventId=" + eventId, e);
            return false;
        }
    }

    @Override
    public void markProcessed(String eventId) {
        try {
            delegate.markProcessed(eventId);
        } catch (RuntimeException e) {
            metrics.degraded(DEPENDENCY);
            LOG.log(Level.WARNING, "Falha ao marcar evento como processado. eventId=" + eventId, e);
        }
    }
}
