package br.com.fraudengine.core.infrastructure.memory;

import br.com.fraudengine.core.application.model.Outcome;
import br.com.fraudengine.core.application.port.out.DetectionMetrics;
import br.com.fraudengine.core.domain.rule.Severity;

import java.time.Duration;

/** Adaptador que descarta as métricas. Para testes e benchmark. */
public final class NoOpDetectionMetrics implements DetectionMetrics {

    public static final NoOpDetectionMetrics INSTANCE = new NoOpDetectionMetrics();

    private NoOpDetectionMetrics() {
    }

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
}
