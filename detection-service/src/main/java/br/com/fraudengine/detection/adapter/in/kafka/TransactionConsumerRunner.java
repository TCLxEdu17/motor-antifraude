package br.com.fraudengine.detection.adapter.in.kafka;

import br.com.fraudengine.core.infrastructure.concurrent.KeyOrderedBatchExecutor;
import br.com.fraudengine.detection.adapter.out.kafka.DlqPublisher;
import br.com.fraudengine.detection.infrastructure.KafkaClients;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.errors.WakeupException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Loop de consumo das transações.
 *
 * <p>É o adaptador de entrada do Kafka: cuida só do ciclo de vida e do loop. Converter
 * ({@link TransactionDecoder}), traçar e repetir ({@link TracedDetection}) e mandar para a DLQ
 * ({@link DlqPublisher}) são colaboradores. Cada thread tem o seu {@link KafkaConsumer} e recebe
 * um conjunto de partições. Para cada lote:
 * <ol>
 *   <li>converte os registros; JSON inválido vai direto para a DLQ (mensagem envenenada);</li>
 *   <li>processa em paralelo por conta, mantendo a ordem dentro de cada conta;</li>
 *   <li>tenta de novo, com backoff, o que falhar; o que esgotar as tentativas vai para a DLQ;</li>
 *   <li>só então confirma o offset do lote (at-least-once).</li>
 * </ol>
 *
 * <p>Se o processo cair no meio do lote, o Kafka entrega o lote de novo. O caso de uso é
 * idempotente, então isso não vira alerta duplicado nem contagem dobrada.
 */
@ApplicationScoped
public class TransactionConsumerRunner {

    private static final Logger LOG = Logger.getLogger(TransactionConsumerRunner.class);

    @Inject
    KafkaClients kafka;

    @Inject
    TransactionDecoder decoder;

    @Inject
    TracedDetection detection;

    @Inject
    DlqPublisher dlq;

    @ConfigProperty(name = "fraud.topics.transactions")
    String topic;

    @ConfigProperty(name = "fraud.consumer.threads")
    int threads;

    @ConfigProperty(name = "fraud.consumer.max-concurrent-keys")
    int maxConcurrentKeys;

    private volatile boolean running;
    private final List<KafkaConsumer<String, String>> consumers = new CopyOnWriteArrayList<>();
    private final List<Thread> workers = new CopyOnWriteArrayList<>();
    private final Map<String, Instant> lastPoll = new ConcurrentHashMap<>();

    void onStart(@Observes StartupEvent event) {
        running = true;
        for (int i = 0; i < threads; i++) {
            int index = i;
            workers.add(Thread.ofPlatform().name("tx-consumer-" + i).start(() -> loop(index)));
        }
        LOG.infof("Consumindo %s com %d consumidores", topic, threads);
    }

    void onStop(@Observes ShutdownEvent event) {
        running = false;
        consumers.forEach(KafkaConsumer::wakeup);
        for (Thread t : workers) {
            try {
                t.join(Duration.ofSeconds(10));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Usado pelo health check: um consumidor que não faz poll há muito tempo está travado. */
    public Map<String, Instant> lastPollByConsumer() {
        return Map.copyOf(lastPoll);
    }

    private void loop(int index) {
        String name = "detection-" + index;
        KafkaConsumer<String, String> consumer = kafka.transactionConsumer(name);
        consumers.add(consumer);
        try (KeyOrderedBatchExecutor executor = new KeyOrderedBatchExecutor(maxConcurrentKeys)) {
            consumer.subscribe(List.of(topic));
            while (running) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
                lastPoll.put(name, Instant.now());
                if (records.isEmpty()) {
                    continue;
                }
                processBatch(executor, decoder.decode(records));
                consumer.commitSync();
            }
        } catch (WakeupException e) {
            if (running) {
                throw e;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // Falha grave (ex.: DLQ indisponível): não confirma o lote, encerra o consumidor
            // e deixa o health check derrubar a instância. O Kafka reentrega para outra instância.
            LOG.error("Consumidor " + name + " parou", e);
        } finally {
            lastPoll.remove(name);
            consumer.close();
        }
    }

    private void processBatch(KeyOrderedBatchExecutor executor, List<IncomingTransaction> batch)
            throws InterruptedException {
        var failures = executor.run(batch, IncomingTransaction::accountId, detection::process);
        for (var failure : failures) {
            LOG.errorf(failure.error(), "Evento enviado para a DLQ: %s", failure.item().eventId());
            dlq.send(failure.item().record(), failure.error());
        }
    }
}
