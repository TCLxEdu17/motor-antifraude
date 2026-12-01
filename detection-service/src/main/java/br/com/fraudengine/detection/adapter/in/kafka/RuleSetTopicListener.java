package br.com.fraudengine.detection.adapter.in.kafka;

import br.com.fraudengine.core.application.exception.InvalidRuleSetException;
import br.com.fraudengine.core.application.model.RuleSetUpdateResult;
import br.com.fraudengine.core.application.port.in.ManageRuleSetUseCase;
import br.com.fraudengine.detection.infrastructure.KafkaClients;

import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.List;

/**
 * Mantém as regras atualizadas em todas as instâncias, sem redeploy.
 *
 * <p>O tópico de regras é compactado: o Kafka guarda só a última versão de cada chave. Toda
 * instância lê o tópico inteiro desde o começo, sem grupo de consumo (todas precisam de todas as
 * mensagens), e aplica as versões novas no {@link ManageRuleSetUseCase}. Uma instância que sobe agora
 * recebe a versão mais recente em segundos.
 */
@ApplicationScoped
public class RuleSetTopicListener {

    private static final Logger LOG = Logger.getLogger(RuleSetTopicListener.class);

    @Inject
    KafkaClients kafka;

    @Inject
    ManageRuleSetUseCase rules;

    @Inject
    MeterRegistry meters;

    @ConfigProperty(name = "fraud.topics.rules")
    String topic;

    private volatile boolean running;
    private volatile KafkaConsumer<String, String> consumer;

    void onStart(@Observes StartupEvent event) {
        running = true;
        Thread.ofPlatform().name("rules-listener").start(this::loop);
    }

    void onStop(@Observes ShutdownEvent event) {
        running = false;
        if (consumer != null) {
            consumer.wakeup();
        }
    }

    private void loop() {
        consumer = kafka.broadcastConsumer("rules-listener");
        try {
            List<PartitionInfo> partitions = waitForTopic();
            if (partitions.isEmpty()) {
                return;
            }
            List<TopicPartition> tps = partitions.stream()
                    .map(p -> new TopicPartition(p.topic(), p.partition()))
                    .toList();
            consumer.assign(tps);
            consumer.seekToBeginning(tps);
            while (running) {
                for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofSeconds(1))) {
                    apply(r.value());
                }
            }
        } catch (WakeupException e) {
            if (running) {
                throw e;
            }
        } finally {
            consumer.close();
        }
    }

    private void apply(String json) {
        if (json == null) {
            return; // tombstone
        }
        try {
            RuleSetUpdateResult result = rules.applyPublished(json);
            if (result == RuleSetUpdateResult.APPLIED) {
                LOG.infof("Regras atualizadas para a versão %d", rules.current().ruleSet().version());
                meters.counter("fraud_ruleset_updates_total", "result", "applied").increment();
            }
        } catch (InvalidRuleSetException e) {
            // Não deveria acontecer: o admin valida antes de publicar. Se acontecer, mantém a versão atual.
            LOG.errorf("Conjunto de regras inválido ignorado: %s", e.getMessage());
            meters.counter("fraud_ruleset_updates_total", "result", "invalid").increment();
        }
    }

    private List<PartitionInfo> waitForTopic() {
        while (running) {
            List<PartitionInfo> partitions = consumer.partitionsFor(topic, Duration.ofSeconds(5));
            if (partitions != null && !partitions.isEmpty()) {
                return partitions;
            }
            LOG.warnf("Tópico de regras %s ainda não existe; usando a versão empacotada", topic);
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return List.of();
            }
        }
        return List.of();
    }
}
