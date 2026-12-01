package br.com.fraudengine.detection.infrastructure;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.kafka.KafkaClientMetrics;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.CooperativeStickyAssignor;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Properties;

/**
 * Fábrica dos clientes Kafka. Usamos o kafka-clients direto, e não uma camada reativa, para
 * controlar três coisas que importam aqui: o commit manual depois do lote, o paralelismo por
 * conta dentro do lote e o tamanho do lote.
 */
@ApplicationScoped
public class KafkaClients {

    @ConfigProperty(name = "fraud.kafka.bootstrap")
    String bootstrap;

    @ConfigProperty(name = "fraud.kafka.group")
    String group;

    @ConfigProperty(name = "fraud.consumer.max-poll-records")
    int maxPollRecords;

    @Inject
    MeterRegistry meters;

    private volatile Producer<String, String> producer;

    /**
     * Produtor compartilhado (é thread-safe). Idempotente e com acks=all: o broker não duplica
     * mensagens em retentativas do próprio produtor, e o alerta só é confirmado quando gravado
     * nas réplicas sincronizadas.
     */
    public Producer<String, String> producer() {
        if (producer == null) {
            synchronized (this) {
                if (producer == null) {
                    Properties p = new Properties();
                    p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
                    p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
                    p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
                    p.put(ProducerConfig.ACKS_CONFIG, "all");
                    p.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
                    p.put(ProducerConfig.LINGER_MS_CONFIG, "2");
                    p.put(ProducerConfig.BATCH_SIZE_CONFIG, String.valueOf(64 * 1024));
                    p.put(ProducerConfig.COMPRESSION_TYPE_CONFIG, "lz4");
                    p.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "5000");
                    p.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "2000");
                    p.put(ProducerConfig.CLIENT_ID_CONFIG, "detection-producer");
                    KafkaProducer<String, String> created = new KafkaProducer<>(p);
                    new KafkaClientMetrics(created).bindTo(meters);
                    producer = created;
                }
            }
        }
        return producer;
    }

    /** Consumidor do tópico de transações: commit manual, partições estáveis em rebalance. */
    public KafkaConsumer<String, String> transactionConsumer(String clientId) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(ConsumerConfig.GROUP_ID_CONFIG, group);
        p.put(ConsumerConfig.CLIENT_ID_CONFIG, clientId);
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, String.valueOf(maxPollRecords));
        p.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, "60000");
        p.put(ConsumerConfig.PARTITION_ASSIGNMENT_STRATEGY_CONFIG, CooperativeStickyAssignor.class.getName());
        p.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(p);
        new KafkaClientMetrics(consumer).bindTo(meters);
        return consumer;
    }

    /** Consumidor sem grupo, para ler o tópico compactado de regras inteiro em toda instância. */
    public KafkaConsumer<String, String> broadcastConsumer(String clientId) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(ConsumerConfig.CLIENT_ID_CONFIG, clientId);
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        return new KafkaConsumer<>(p);
    }

    @PreDestroy
    void close() {
        if (producer != null) {
            producer.close();
        }
    }
}
