package br.com.fraudengine.detection.adapter.out.kafka;

import br.com.fraudengine.detection.infrastructure.KafkaClients;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Manda para a DLQ o evento que esgotou as tentativas, com o motivo nos headers.
 *
 * <p>O evento original vai intacto, para poder ser reprocessado depois da correção. Cada envio
 * à DLQ gera métrica e alerta operacional: DLQ com mensagem é sempre ação humana.
 */
@ApplicationScoped
public class DlqPublisher {

    @Inject
    KafkaClients kafka;

    @Inject
    MeterRegistry meters;

    @ConfigProperty(name = "fraud.topics.dlq")
    String topic;

    public void send(ConsumerRecord<String, String> original, Throwable error) {
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, original.key(), original.value());
        original.headers().forEach(h -> record.headers().add(h));
        record.headers().add("dlq.error.class", bytes(error.getClass().getName()));
        record.headers().add("dlq.error.message", bytes(String.valueOf(error.getMessage())));
        record.headers().add("dlq.source", bytes(original.topic() + "/" + original.partition() + "/" + original.offset()));
        try {
            kafka.producer().send(record).get(5, TimeUnit.SECONDS);
            meters.counter("fraud_dlq_total", "reason", error.getClass().getSimpleName()).increment();
        } catch (Exception e) {
            // Se nem a DLQ aceita, o lote não é confirmado e o Kafka entrega de novo: nada se perde.
            throw new IllegalStateException("Falha ao enviar para a DLQ: " + original.topic()
                    + "/" + original.partition() + "/" + original.offset(), e);
        }
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
