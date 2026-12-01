package br.com.fraudengine.detection.adapter.out.kafka;

import br.com.fraudengine.core.application.port.out.AlertPublisher;
import br.com.fraudengine.core.domain.alert.Alert;
import br.com.fraudengine.core.infrastructure.contract.AlertMessage;
import br.com.fraudengine.detection.infrastructure.KafkaClients;
import br.com.fraudengine.detection.infrastructure.TraceHeaders;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.context.Context;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publica o alerta no tópico interno, que é consumido pela equipe antifraude, pelos sistemas
 * antifraude existentes e pelo serviço de notificação.
 *
 * <p>A chave é a conta, então todos os alertas de um cliente ficam em ordem na mesma partição.
 * O header {@code alert-id} permite deduplicar sem abrir o JSON.
 */
@ApplicationScoped
public class KafkaAlertPublisher implements AlertPublisher {

    @Inject
    KafkaClients kafka;

    @Inject
    ObjectMapper json;

    @Inject
    OpenTelemetry otel;

    @ConfigProperty(name = "fraud.topics.alerts")
    String topic;

    @ConfigProperty(name = "fraud.alerts.publish-timeout-ms")
    long timeoutMs;

    @Override
    public void publish(Alert alert) {
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, alert.accountId(), toJson(alert));
        record.headers().add("alert-id", alert.alertId().getBytes(StandardCharsets.UTF_8));
        record.headers().add("schema", "fraud.alert.v1".getBytes(StandardCharsets.UTF_8));
        otel.getPropagators().getTextMapPropagator().inject(Context.current(), record.headers(), TraceHeaders.SETTER);
        try {
            kafka.producer().send(record).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrompido ao publicar alerta " + alert.alertId(), e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Falha ao publicar alerta " + alert.alertId(), e);
        }
    }

    private String toJson(Alert alert) {
        try {
            return json.writeValueAsString(AlertMessage.from(alert));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
