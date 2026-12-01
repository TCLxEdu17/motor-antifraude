package br.com.fraudengine.core.infrastructure.contract;

import br.com.fraudengine.core.domain.alert.Alert;
import br.com.fraudengine.core.domain.rule.RuleHit;
import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.core.domain.transaction.Channel;

import java.time.Instant;
import java.util.List;

/**
 * Contrato do tópico de alertas ({@code fraud.alert.v1}), compartilhado pelo serviço que publica
 * e pelo que consome. Não carrega dado pessoal: só tokens e IDs.
 */
public record AlertMessage(
        String alertId,
        String eventId,
        String transactionId,
        String accountId,
        String cardToken,
        long amountCents,
        String currency,
        String merchantId,
        Channel channel,
        int score,
        Severity severity,
        List<Hit> hits,
        long ruleSetVersion,
        boolean degraded,
        boolean notifyCustomer,
        Instant occurredAt,
        Instant createdAt,
        long detectionLatencyMs) {

    /** Uma regra que disparou: a explicação da decisão. */
    public record Hit(String ruleId, String description, int weight) {
    }

    public static AlertMessage from(Alert a) {
        return new AlertMessage(a.alertId(), a.eventId(), a.transactionId(), a.accountId(), a.cardToken(),
                a.amountCents(), a.currency(), a.merchantId(), a.channel(), a.score(), a.severity(),
                a.hits().stream().map(h -> new Hit(h.ruleId(), h.description(), h.weight())).toList(),
                a.ruleSetVersion(), a.degraded(), a.notifyCustomer(), a.occurredAt(), a.createdAt(),
                a.detectionLatencyMs());
    }

    public Alert toDomain() {
        return new Alert(alertId, eventId, transactionId, accountId, cardToken, amountCents, currency,
                merchantId, channel, score, severity,
                hits.stream().map(h -> new RuleHit(h.ruleId(), h.description(), h.weight())).toList(),
                ruleSetVersion, degraded, notifyCustomer, occurredAt, createdAt, detectionLatencyMs);
    }
}
