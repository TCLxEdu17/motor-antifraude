package br.com.fraudengine.detection.adapter.in.kafka;

import br.com.fraudengine.core.application.model.DetectionResult;
import br.com.fraudengine.core.application.port.in.DetectTransactionUseCase;
import br.com.fraudengine.core.infrastructure.concurrent.RetryWithBackoff;
import br.com.fraudengine.detection.infrastructure.TraceHeaders;

import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Processa uma transação dentro de um span, continuando o trace de quem publicou o evento, e
 * repete com backoff em caso de falha. Só o que esgotar as tentativas propaga a exceção, e aí o
 * consumidor manda o evento para a DLQ.
 */
@ApplicationScoped
class TracedDetection {

    @Inject
    DetectTransactionUseCase detection;

    @Inject
    MeterRegistry meters;

    @Inject
    OpenTelemetry otel;

    @Inject
    Tracer tracer;

    @ConfigProperty(name = "fraud.consumer.max-attempts")
    int maxAttempts;

    @ConfigProperty(name = "fraud.consumer.backoff-ms")
    long backoffMs;

    private RetryWithBackoff retry;

    @PostConstruct
    void init() {
        retry = new RetryWithBackoff(maxAttempts, backoffMs);
    }

    void process(IncomingTransaction incoming) {
        Context parent = otel.getPropagators().getTextMapPropagator()
                .extract(Context.current(), incoming.record().headers(), TraceHeaders.GETTER);
        Span span = tracer.spanBuilder("fraud.detect")
                .setParent(parent)
                .setSpanKind(SpanKind.CONSUMER)
                .setAttribute("fraud.event_id", incoming.eventId())
                .setAttribute("messaging.kafka.partition", incoming.record().partition())
                .startSpan();
        try (Scope ignored = span.makeCurrent()) {
            retry.run(() -> {
                DetectionResult result = detection.process(incoming.transaction(), incoming.receivedAt());
                span.setAttribute("fraud.outcome", result.outcome().name());
            }, e -> meters.counter("fraud_event_retries_total").increment());
        } catch (RuntimeException e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR);
            throw e;
        } finally {
            span.end();
        }
    }
}
