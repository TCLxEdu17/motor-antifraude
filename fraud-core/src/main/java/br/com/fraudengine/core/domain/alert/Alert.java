package br.com.fraudengine.core.domain.alert;

import br.com.fraudengine.core.domain.rule.Evaluation;
import br.com.fraudengine.core.domain.rule.RuleHit;
import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.core.domain.transaction.Channel;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Alerta gerado para a equipe antifraude e, se grave, para o cliente.
 *
 * <p>O {@code alertId} é derivado do {@code eventId}. Reprocessar o mesmo evento gera o mesmo ID,
 * e quem consome consegue descartar a duplicata sem consultar nada.
 *
 * <p>{@code hits} registra quais regras dispararam e com que peso. É a explicação da decisão,
 * exigida para auditoria e útil para responder ao cliente.
 */
public record Alert(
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
        List<RuleHit> hits,
        long ruleSetVersion,
        boolean degraded,
        boolean notifyCustomer,
        Instant occurredAt,
        Instant createdAt,
        long detectionLatencyMs) {

    public Alert {
        hits = List.copyOf(hits);
    }

    public static String idFor(String eventId) {
        return "alr-" + eventId;
    }

    public static Alert from(Evaluation evaluation, Instant receivedAt, Instant now) {
        Transaction tx = evaluation.transaction();
        Severity severity = evaluation.severity();
        return new Alert(
                idFor(tx.eventId()),
                tx.eventId(),
                tx.transactionId(),
                tx.accountId(),
                tx.cardToken(),
                tx.amountCents(),
                tx.currency(),
                tx.merchantId(),
                tx.channel(),
                evaluation.score(),
                severity,
                evaluation.hits(),
                evaluation.ruleSetVersion(),
                evaluation.degraded(),
                severity == Severity.HIGH,
                tx.occurredAt(),
                now,
                Math.max(0, Duration.between(receivedAt, now).toMillis()));
    }
}
