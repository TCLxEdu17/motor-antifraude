package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.application.model.CustomerNotification;
import br.com.fraudengine.core.application.model.NotificationStatus;
import br.com.fraudengine.core.application.port.in.NotifyCustomerUseCase;
import br.com.fraudengine.core.application.port.out.NotificationGateway;
import br.com.fraudengine.core.application.port.out.NotificationLog;
import br.com.fraudengine.core.domain.alert.Alert;

/**
 * Notifica o cliente sobre um alerta grave.
 *
 * <p>Fica num serviço separado da detecção (bulkhead): se o provedor de push cair, os alertas
 * continuam sendo gerados e chegam à equipe antifraude normalmente.
 */
public final class NotifyCustomerService implements NotifyCustomerUseCase {

    private final NotificationGateway gateway;
    private final NotificationLog log;
    private final PushMessageFactory messages = new PushMessageFactory();

    public NotifyCustomerService(NotificationGateway gateway, NotificationLog log) {
        this.gateway = gateway;
        this.log = log;
    }

    @Override
    public NotificationStatus handle(Alert alert) {
        if (!alert.notifyCustomer()) {
            return NotificationStatus.SKIPPED;
        }
        CustomerNotification notification = messages.pushFor(alert);
        if (log.alreadySent(notification.idempotencyKey())) {
            return NotificationStatus.DUPLICATE;
        }
        if (log.inCooldown(alert.accountId())) {
            // O alerta continua valendo para a equipe antifraude; só o cliente não é incomodado de novo.
            return NotificationStatus.COOLDOWN;
        }
        gateway.send(notification);
        log.markSent(notification.idempotencyKey());
        log.startCooldown(alert.accountId());
        return NotificationStatus.SENT;
    }
}
