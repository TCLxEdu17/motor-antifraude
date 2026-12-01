package br.com.fraudengine.core.application.port.out;

/**
 * Registro de notificações enviadas.
 *
 * <ul>
 *   <li>Por chave de idempotência: o mesmo alerta nunca vira dois pushes.</li>
 *   <li>Por conta, com janela de silêncio: uma rajada de 8 compras gera vários alertas para a
 *       equipe antifraude, mas o cliente recebe um push só.</li>
 * </ul>
 */
public interface NotificationLog {

    boolean alreadySent(String idempotencyKey);

    void markSent(String idempotencyKey);

    boolean inCooldown(String accountId);

    void startCooldown(String accountId);
}
