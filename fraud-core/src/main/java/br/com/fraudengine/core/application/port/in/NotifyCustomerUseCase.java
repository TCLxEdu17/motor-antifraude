package br.com.fraudengine.core.application.port.in;

import br.com.fraudengine.core.application.model.NotificationStatus;
import br.com.fraudengine.core.domain.alert.Alert;

/** Porta de entrada: notificar o cliente sobre um alerta. */
public interface NotifyCustomerUseCase {

    /** Falhas do provedor propagam, para o chamador decidir entre nova tentativa e DLQ. */
    NotificationStatus handle(Alert alert);
}
