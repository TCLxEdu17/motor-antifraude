package br.com.fraudengine.notification.config;

import br.com.fraudengine.core.application.port.in.NotifyCustomerUseCase;
import br.com.fraudengine.core.application.port.out.NotificationGateway;
import br.com.fraudengine.core.application.port.out.NotificationLog;
import br.com.fraudengine.core.application.service.NotifyCustomerService;

import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

/** Composition root: liga o caso de uso do núcleo aos adaptadores deste serviço. */
public class NotificationWiring {

    @Produces
    @Singleton
    NotifyCustomerUseCase notifyCustomer(NotificationGateway gateway, NotificationLog log) {
        return new NotifyCustomerService(gateway, log);
    }
}
