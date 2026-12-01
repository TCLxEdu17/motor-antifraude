package br.com.fraudengine.detection.kafka;

import br.com.fraudengine.core.application.DetectTransactionService;
import br.com.fraudengine.core.concurrent.KeyOrderedBatchExecutor;
import br.com.fraudengine.core.domain.Transaction;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.errors.WakeupException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Loop de consumo das transações.
 *
 * <p>Cada thread tem o seu {@link KafkaConsumer} e recebe um conjunto de partições. Para cada lote:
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

    record Envelope(ConsumerRecord<String, String> record, Transaction tx, Instant receivedAt) {
    }

    @Inject
    KafkaClients kafka;

    @Inject
    DetectTransactionService service;

    @Inject
    DlqPublisher dlq;

    @Inject
    ObjectMapper json;

    @Inject
    MeterRegistry meters;

    @Inject
    OpenTelemetry otel;

    @Inject
    Tracer tracer;

    @ConfigProperty(name = "fraud.topics.transactions")
    String topic;

    @ConfigProperty(name = "fraud.consumer.threads")
    int threads;

    @ConfigProperty(name = "fraud.consumer.max-concurrent-keys")
    int maxConcurrentKeys;

    @ConfigProperty(name = "fraud.consumer.max-attempts")
    int maxAttempts;

    @ConfigProperty(name = "fraud.consumer.backoff-ms")
    long backoffMs;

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
                List<Envelope> batch = decode(records);
                List<KeyOrderedBatchExecutor.Failure<Envelope>> failures =
                        executor.run(batch, e -> e.tx().accountId(), this::processWithRetry);
                for (KeyOrderedBatchExecutor.Failure<Envelope> f : failures) {
                    LOG.errorf(f.error(), "Evento enviado para a DLQ: %s", f.item().tx().eventId());
                    dlq.send(f.item().record(), f.error());
                }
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

    private List<Envelope> decode(ConsumerRecords<String, String> records) {
        List<Envelope> batch = new ArrayList<>(records.count());
        for (ConsumerRecord<String, String> r : records) {
            try {
                Transaction tx = json.readValue(r.value(), Transaction.class);
                batch.add(new Envelope(r, tx, Instant.ofEpochMilli(r.timestamp())));
            } catch (Exception e) {
                meters.counter("fraud_events_invalid_total").increment();
                dlq.send(r, e);
            }
        }
        return batch;
    }

    private void processWithRetry(Envelope e) {
        Context parent = otel.getPropagators().getTextMapPropagator()
                .extract(Context.current(), e.record().headers(), TraceHeaders.GETTER);
        Span span = tracer.spanBuilder("fraud.detect")
                .setParent(parent)
                .setSpanKind(SpanKind.CONSUMER)
                .setAttribute("fraud.event_id", e.tx().eventId())
                .setAttribute("messaging.kafka.partition", e.record().partition())
                .startSpan();
        try (Scope ignored = span.makeCurrent()) {
            int attempt = 0;
            while (true) {
                try {
                    DetectTransactionService.Result result = service.process(e.tx(), e.receivedAt());
                    span.setAttribute("fraud.outcome", result.outcome().name());
                    return;
                } catch (RuntimeException ex) {
                    attempt++;
                    if (attempt >= maxAttempts) {
                        span.recordException(ex);
                        span.setStatus(StatusCode.ERROR);
                        throw ex;
                    }
                    meters.counter("fraud_event_retries_total").increment();
                    sleepBackoff(attempt);
                }
            }
        } finally {
            span.end();
        }
    }

    private void sleepBackoff(int attempt) {
        long base = backoffMs * (1L << (attempt - 1));
        long jitter = ThreadLocalRandom.current().nextLong(base / 2 + 1);
        try {
            Thread.sleep(base + jitter);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrompido", ie);
        }
    }
}
