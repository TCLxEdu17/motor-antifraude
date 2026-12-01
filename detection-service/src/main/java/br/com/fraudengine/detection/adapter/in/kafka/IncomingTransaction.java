package br.com.fraudengine.detection.adapter.in.kafka;

import br.com.fraudengine.core.domain.transaction.Transaction;

import org.apache.kafka.clients.consumer.ConsumerRecord;

import java.time.Instant;

/** Um registro do Kafka já convertido: o original (para a DLQ), a transação e o instante de entrada. */
record IncomingTransaction(ConsumerRecord<String, String> record, Transaction transaction, Instant receivedAt) {

    String accountId() {
        return transaction.accountId();
    }

    String eventId() {
        return transaction.eventId();
    }
}
