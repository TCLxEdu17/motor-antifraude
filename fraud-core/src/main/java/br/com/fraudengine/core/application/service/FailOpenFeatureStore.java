package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.application.port.out.DetectionMetrics;
import br.com.fraudengine.core.application.port.out.FeatureStore;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.lang.System.Logger;
import java.lang.System.Logger.Level;

/**
 * Decorador que aplica a política de falha do contexto do cliente: sem contexto, avalia em modo
 * degradado. As regras com estado ficam "indeterminadas" e o alerta sai marcado como parcial.
 */
final class FailOpenFeatureStore implements FeatureStore {

    private static final Logger LOG = System.getLogger(FailOpenFeatureStore.class.getName());

    private final FeatureStore delegate;
    private final DetectionMetrics metrics;

    FailOpenFeatureStore(FeatureStore delegate, DetectionMetrics metrics) {
        this.delegate = delegate;
        this.metrics = metrics;
    }

    @Override
    public Features enrich(Transaction transaction) {
        try {
            return delegate.enrich(transaction);
        } catch (RuntimeException e) {
            metrics.degraded("feature-store");
            LOG.log(Level.WARNING, "Feature store indisponível; avaliando em modo degradado. eventId="
                    + transaction.eventId() + " erro=" + e.getMessage());
            return Features.unavailable();
        }
    }
}
