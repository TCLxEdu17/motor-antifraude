package br.com.fraudengine.detection.adapter.in.kafka;

import br.com.fraudengine.core.infrastructure.contract.TransactionMessage;
import br.com.fraudengine.detection.adapter.out.kafka.DlqPublisher;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Converte o lote do Kafka (JSON) em transações de domínio. Mensagem que não converte, ou que
 * viola uma invariante do domínio, é envenenada: vai direto para a DLQ e não trava o lote.
 */
@ApplicationScoped
class TransactionDecoder {

    @Inject
    ObjectMapper json;

    @Inject
    DlqPublisher dlq;

    @Inject
    MeterRegistry meters;

    List<IncomingTransaction> decode(ConsumerRecords<String, String> records) {
        List<IncomingTransaction> batch = new ArrayList<>(records.count());
        for (ConsumerRecord<String, String> r : records) {
            try {
                var transaction = json.readValue(r.value(), TransactionMessage.class).toDomain();
                batch.add(new IncomingTransaction(r, transaction, Instant.ofEpochMilli(r.timestamp())));
            } catch (Exception e) {
                meters.counter("fraud_events_invalid_total").increment();
                dlq.send(r, e);
            }
        }
        return batch;
    }
}
