package br.com.fraudengine.detection.adapter.out.metrics;

import br.com.fraudengine.core.application.model.Outcome;
import br.com.fraudengine.core.application.port.out.DetectionMetrics;
import br.com.fraudengine.core.domain.rule.Severity;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Duration;

/**
 * Métricas de negócio, expostas em /q/metrics (Prometheus) e aceitas por Datadog e Dynatrace.
 *
 * <p>Cardinalidade controlada: as tags são o resultado, a gravidade e o ID da regra (algumas
 * dezenas). Nunca o ID do evento, da conta ou do cartão, que vão no trace e no log.
 */
@ApplicationScoped
public class MicrometerDetectionMetrics implements DetectionMetrics {

    @Inject
    MeterRegistry meters;

    private Timer latencyAlerted;
    private Timer latencyClean;

    @PostConstruct
    void init() {
        latencyAlerted = latencyTimer("true");
        latencyClean = latencyTimer("false");
    }

    private Timer latencyTimer(String alerted) {
        return Timer.builder("fraud_detection_latency")
                .description("Do recebimento do evento até a decisão (e o alerta publicado, se houver)")
                .tag("alerted", alerted)
                .publishPercentileHistogram()
                .serviceLevelObjectives(Duration.ofMillis(100), Duration.ofMillis(250), Duration.ofMillis(500))
                .register(meters);
    }

    @Override
    public void outcome(Outcome outcome) {
        meters.counter("fraud_events_total", "outcome", outcome.name().toLowerCase()).increment();
    }

    @Override
    public void latency(Duration latency, boolean alerted) {
        (alerted ? latencyAlerted : latencyClean).record(latency);
    }

    @Override
    public void alert(Severity severity, boolean degraded) {
        meters.counter("fraud_alerts_total", "severity", severity.name().toLowerCase(),
                "degraded", String.valueOf(degraded)).increment();
    }

    @Override
    public void ruleHit(String ruleId, boolean shadow) {
        meters.counter("fraud_rule_hits_total", "rule", ruleId, "mode", shadow ? "shadow" : "active").increment();
    }

    @Override
    public void degraded(String reason) {
        meters.counter("fraud_degraded_total", "dependency", reason).increment();
    }
}
