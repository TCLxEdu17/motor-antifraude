package br.com.fraudengine.notification.kafka;

import br.com.fraudengine.core.application.NotifyCustomerService;
import br.com.fraudengine.core.domain.Alert;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * Consome o tópico de alertas e notifica o cliente nos alertas graves.
 *
 * <p>Este serviço é o bulkhead entre a detecção e o mundo externo: o provedor de push pode ficar
 * lento ou cair sem afetar a geração de alertas. Quando o envio falha depois das tentativas (ou o
 * circuito está aberto), o alerta vai para a DLQ de notificações e é reprocessado depois por
 * {@code POST /admin/notifications/dlq/redrive}.
 */
@ApplicationScoped
public class AlertConsumerRunner {

    private static final Logger LOG = Logger.getLogger(AlertConsumerRunner.class);

    @Inject
    NotifyCustomerService service;

    @Inject
    ObjectMapper json;

    @Inject
    MeterRegistry meters;

    @ConfigProperty(name = "fraud.kafka.bootstrap")
    String bootstrap;

    @ConfigProperty(name = "fraud.kafka.group")
    String group;

    @ConfigProperty(name = "fraud.topics.alerts")
    String alertsTopic;

    @ConfigProperty(name = "fraud.topics.dlq")
    String dlqTopic;

    private volatile boolean running;
    private volatile KafkaConsumer<String, String> consumer;
    private KafkaProducer<String, String> producer;

    void onStart(@Observes StartupEvent event) {
        producer = new KafkaProducer<>(producerProps());
        running = true;
        Thread.ofPlatform().name("alert-consumer").start(this::loop);
    }

    void onStop(@Observes ShutdownEvent event) {
        running = false;
        if (consumer != null) {
            consumer.wakeup();
        }
        if (producer != null) {
            producer.close();
        }
    }

    /** Processa um alerta. Usado pelo loop principal e pelo reprocessamento da DLQ. */
    public void handle(ConsumerRecord<String, String> record) {
        try {
            Alert alert = json.readValue(record.value(), Alert.class);
            NotifyCustomerService.Status status = service.handle(alert);
            meters.counter("fraud_notifications_total", "result", status.name().toLowerCase()).increment();
        } catch (Exception e) {
            meters.counter("fraud_notifications_total", "result", "dlq").increment();
            LOG.warnf("Notificação enviada para a DLQ (%s): %s", e.getClass().getSimpleName(), e.getMessage());
            toDlq(record, e);
        }
    }

    private void loop() {
        consumer = new KafkaConsumer<>(consumerProps(group));
        try {
            consumer.subscribe(List.of(alertsTopic));
            while (running) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(500))) {
                    handle(r);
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

    private void toDlq(ConsumerRecord<String, String> original, Exception error) {
        ProducerRecord<String, String> r = new ProducerRecord<>(dlqTopic, original.key(), original.value());
        r.headers().add("dlq.error.class", error.getClass().getName().getBytes(StandardCharsets.UTF_8));
        try {
            producer.send(r).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("DLQ de notificações indisponível", e);
        }
    }

    Properties consumerProps(String groupId) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, "100");
        return p;
    }

    private Properties producerProps() {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        p.put(ProducerConfig.ACKS_CONFIG, "all");
        p.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        return p;
    }

    String dlqTopic() {
        return dlqTopic;
    }
}
