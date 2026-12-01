package br.com.fraudengine.core.infrastructure.contract;

import br.com.fraudengine.core.domain.transaction.Channel;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.time.Instant;

/**
 * Contrato de entrada ({@code fraud.transactions.v1}). É o formato no fio: pode evoluir (campos
 * novos, nomes antigos) sem mexer no modelo de domínio, que valida as próprias invariantes.
 */
public record TransactionMessage(
        String eventId,
        String transactionId,
        String accountId,
        String cardToken,
        long amountCents,
        String currency,
        String merchantId,
        String mcc,
        Channel channel,
        String country,
        Double latitude,
        Double longitude,
        String deviceId,
        Instant occurredAt) {

    public Transaction toDomain() {
        return new Transaction(eventId, transactionId, accountId, cardToken, amountCents, currency,
                merchantId, mcc, channel, country, latitude, longitude, deviceId, occurredAt);
    }

    public static TransactionMessage from(Transaction t) {
        return new TransactionMessage(t.eventId(), t.transactionId(), t.accountId(), t.cardToken(),
                t.amountCents(), t.currency(), t.merchantId(), t.mcc(), t.channel(), t.country(),
                t.latitude(), t.longitude(), t.deviceId(), t.occurredAt());
    }
}
