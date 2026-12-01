package br.com.fraudengine.core.application.port;

import br.com.fraudengine.core.domain.Alert;

/**
 * Publica o alerta no canal interno (tópico de alertas).
 *
 * <p>É síncrono: só retorna depois da confirmação do broker. Se falhar, lança exceção, e o evento
 * não é marcado como processado, para ser tentado de novo.
 */
public interface AlertPublisher {
    void publish(Alert alert);
}
