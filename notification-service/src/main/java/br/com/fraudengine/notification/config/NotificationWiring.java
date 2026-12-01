package br.com.fraudengine.notification.config;

import br.com.fraudengine.core.application.NotifyCustomerService;
import br.com.fraudengine.core.application.port.NotificationGateway;
import br.com.fraudengine.core.application.port.NotificationLog;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

/** Liga o caso de uso do núcleo aos adaptadores deste serviço. */
public class NotificationWiring {

    @Produces
    @Singleton
    NotifyCustomerService notifyCustomerService(NotificationGateway gateway, NotificationLog log) {
        return new NotifyCustomerService(gateway, log);
    }
}
