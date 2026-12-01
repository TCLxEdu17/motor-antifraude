package br.com.fraudengine.core.application;

import br.com.fraudengine.core.domain.Alert;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * Notificação para o cliente final.
 *
 * <p>O texto não leva dado sensível: nada de número de cartão, CPF ou localização. Só o valor e
 * o estabelecimento, o suficiente para o cliente reconhecer a compra.
 */
public record CustomerNotification(String idempotencyKey, String alertId, String accountId,
                                   String channel, String title, String body) {

    public static final String PUSH = "PUSH";

    public static CustomerNotification pushFor(Alert alert) {
        NumberFormat brl = NumberFormat.getCurrencyInstance(Locale.of("pt", "BR"));
        String value = brl.format(alert.amountCents() / 100.0);
        String merchant = alert.merchantId() == null ? "um estabelecimento" : alert.merchantId();
        return new CustomerNotification(
                alert.alertId() + ":" + PUSH,
                alert.alertId(),
                alert.accountId(),
                PUSH,
                "Foi você?",
                "Identificamos uma compra de " + value + " em " + merchant
                        + ". Se não reconhece, bloqueie o cartão pelo app.");
    }
}
