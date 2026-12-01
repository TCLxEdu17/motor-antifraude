package br.com.fraudengine.core.application.port.out;

/**
 * Registro de eventos já processados por completo (avaliados e, se for o caso, alertados).
 *
 * <p>A marcação acontece depois da publicação do alerta, nunca antes. Se o processo cair no meio,
 * o evento é reprocessado em vez de perdido; a duplicata eventual é absorvida pelo ID
 * determinístico do alerta.
 */
public interface IdempotencyStore {

    boolean alreadyProcessed(String eventId);

    void markProcessed(String eventId);
}
