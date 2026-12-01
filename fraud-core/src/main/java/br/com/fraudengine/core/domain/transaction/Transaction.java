package br.com.fraudengine.core.domain.transaction;

import java.time.Instant;
import java.util.Objects;

/**
 * Evento de transação recebido de outros serviços internos.
 *
 * <p>Dados sensíveis já chegam tokenizados: {@code cardToken} nunca é o PAN, e {@code accountId}
 * é um identificador interno, não o CPF. O motor não precisa do dado real para decidir.
 *
 * @param eventId       ID único do evento, usado para idempotência
 * @param transactionId ID de negócio da transação
 * @param accountId     conta do cliente; também é a chave de partição no Kafka
 * @param cardToken     token do cartão (nunca o número real)
 * @param amountCents   valor em centavos, para evitar ponto flutuante em dinheiro
 * @param latitude      pode ser nulo (transação sem geolocalização)
 * @param longitude     pode ser nulo
 * @param deviceId      pode ser nulo (ex.: transação em maquininha)
 * @param occurredAt    quando a transação aconteceu na origem
 */
public record Transaction(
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

    public Transaction {
        requireText(eventId, "eventId");
        requireText(transactionId, "transactionId");
        requireText(accountId, "accountId");
        Objects.requireNonNull(channel, "channel é obrigatório");
        Objects.requireNonNull(occurredAt, "occurredAt é obrigatório");
        if (amountCents < 0) {
            throw new IllegalArgumentException("amountCents não pode ser negativo");
        }
        if ((latitude == null) != (longitude == null)) {
            throw new IllegalArgumentException("latitude e longitude devem vir juntas");
        }
    }

    public boolean hasLocation() {
        return latitude != null;
    }

    public boolean hasDevice() {
        return deviceId != null && !deviceId.isBlank();
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " é obrigatório");
        }
    }
}
