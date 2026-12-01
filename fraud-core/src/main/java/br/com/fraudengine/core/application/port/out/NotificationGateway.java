package br.com.fraudengine.core.application.port.out;

import br.com.fraudengine.core.application.model.CustomerNotification;

/**
 * Envia a notificação ao cliente por um provedor externo (push, e-mail).
 *
 * <p>A implementação real fica atrás de timeout, retry e circuit breaker. O provedor recebe a
 * chave de idempotência, para que um reenvio não vire duas notificações no celular do cliente.
 */
public interface NotificationGateway {
    void send(CustomerNotification notification);
}
