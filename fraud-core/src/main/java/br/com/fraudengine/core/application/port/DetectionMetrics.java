package br.com.fraudengine.core.application.port;

import br.com.fraudengine.core.application.Outcome;
import br.com.fraudengine.core.domain.Severity;

import java.time.Duration;

/** Métricas de negócio do caminho de detecção. A implementação real usa Micrometer. */
public interface DetectionMetrics {

    void outcome(Outcome outcome);

    /** Do recebimento do evento até o alerta publicado (ou até a decisão, se não houver alerta). */
    void latency(Duration latency, boolean alerted);

    void alert(Severity severity, boolean degraded);

    void ruleHit(String ruleId, boolean shadow);

    void degraded(String reason);

    DetectionMetrics NOOP = new DetectionMetrics() {
        @Override
        public void outcome(Outcome outcome) {
        }

        @Override
        public void latency(Duration latency, boolean alerted) {
        }

        @Override
        public void alert(Severity severity, boolean degraded) {
        }

        @Override
        public void ruleHit(String ruleId, boolean shadow) {
        }

        @Override
        public void degraded(String reason) {
        }
    };
}
