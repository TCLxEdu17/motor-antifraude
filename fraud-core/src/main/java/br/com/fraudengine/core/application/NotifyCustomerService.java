package br.com.fraudengine.core.application;

import br.com.fraudengine.core.application.port.NotificationGateway;
import br.com.fraudengine.core.application.port.NotificationLog;
import br.com.fraudengine.core.domain.Alert;

/**
 * Notifica o cliente sobre um alerta grave.
 *
 * <p>Fica num serviço separado da detecção (bulkhead): se o provedor de push cair, os alertas
 * continuam sendo gerados e chegam à equipe antifraude normalmente.
 */
public final class NotifyCustomerService {

    public enum Status { SKIPPED, DUPLICATE, COOLDOWN, SENT }

    private final NotificationGateway gateway;
    private final NotificationLog log;

    public NotifyCustomerService(NotificationGateway gateway, NotificationLog log) {
        this.gateway = gateway;
        this.log = log;
    }

    /** Falhas do provedor propagam, para o consumidor decidir entre nova tentativa e DLQ. */
    public Status handle(Alert alert) {
        if (!alert.notifyCustomer()) {
            return Status.SKIPPED;
        }
        CustomerNotification notification = CustomerNotification.pushFor(alert);
        if (log.alreadySent(notification.idempotencyKey())) {
            return Status.DUPLICATE;
        }
        if (log.inCooldown(alert.accountId())) {
            // O alerta continua valendo para a equipe antifraude; só o cliente não é incomodado de novo.
            return Status.COOLDOWN;
        }
        gateway.send(notification);
        log.markSent(notification.idempotencyKey());
        log.startCooldown(alert.accountId());
        return Status.SENT;
    }
}
