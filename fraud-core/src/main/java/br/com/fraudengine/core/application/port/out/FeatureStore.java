package br.com.fraudengine.core.application.port.out;

import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.Transaction;

/**
 * Calcula o contexto do cliente (velocidade, última localização, dispositivos, perfil) e
 * registra a transação nesse histórico.
 *
 * <p>Contrato de idempotência: chamar duas vezes com o mesmo {@code eventId} não conta a transação
 * de novo e devolve o mesmo retrato da primeira chamada. Sem isso, um evento reentregue inflaria
 * a contagem de velocidade e poderia gerar um alerta que a primeira entrega não gerou.
 *
 * <p>Pode lançar exceção quando o store estiver indisponível. O caso de uso trata isso como
 * modo degradado, e não como falha do evento.
 */
public interface FeatureStore {
    Features enrich(Transaction transaction);
}
