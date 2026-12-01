package br.com.fraudengine.notification.adapter.in.kafka;

import br.com.fraudengine.notification.infrastructure.NotificationKafkaClients;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.errors.WakeupException;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.util.List;

/**
 * Consome o tópico de alertas e entrega cada registro ao {@link AlertRecordHandler}.
 *
 * <p>Este serviço é o bulkhead entre a detecção e o mundo externo: o provedor de push pode ficar
 * lento ou cair sem afetar a geração de alertas. Quando o envio falha, o alerta vai para a DLQ de
 * notificações e é reprocessado depois por {@code POST /admin/notifications/dlq/redrive}.
 */
@ApplicationScoped
public class AlertConsumerRunner {

    @Inject
    NotificationKafkaClients kafka;

    @Inject
    AlertRecordHandler handler;

    @ConfigProperty(name = "fraud.kafka.group")
    String group;

    @ConfigProperty(name = "fraud.topics.alerts")
    String alertsTopic;

    private volatile boolean running;
    private volatile KafkaConsumer<String, String> consumer;

    void onStart(@Observes StartupEvent event) {
        running = true;
        Thread.ofPlatform().name("alert-consumer").start(this::loop);
    }

    void onStop(@Observes ShutdownEvent event) {
        running = false;
        if (consumer != null) {
            consumer.wakeup();
        }
    }

    private void loop() {
        consumer = kafka.consumer(group);
        try {
            consumer.subscribe(List.of(alertsTopic));
            while (running) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(500))) {
                    handler.handle(r);
                }
                consumer.commitSync();
            }
        } catch (WakeupException e) {
            if (running) {
                throw e;
            }
        } finally {
            consumer.close();
        }
    }
}
