package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.application.model.CustomerNotification;
import br.com.fraudengine.core.domain.alert.Alert;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * Monta o push para o cliente final.
 *
 * <p>O texto não leva dado sensível: nada de número de cartão, CPF ou localização. Só o valor e
 * o estabelecimento, o suficiente para o cliente reconhecer a compra.
 */
final class PushMessageFactory {

    private static final Locale PT_BR = Locale.of("pt", "BR");

    CustomerNotification pushFor(Alert alert) {
        String value = NumberFormat.getCurrencyInstance(PT_BR).format(alert.amountCents() / 100.0);
        String merchant = alert.merchantId() == null ? "um estabelecimento" : alert.merchantId();
        return new CustomerNotification(
                alert.alertId() + ":" + CustomerNotification.PUSH,
                alert.alertId(),
                alert.accountId(),
                CustomerNotification.PUSH,
                "Foi você?",
                "Identificamos uma compra de " + value + " em " + merchant
                        + ". Se não reconhece, bloqueie o cartão pelo app.");
    }
}
