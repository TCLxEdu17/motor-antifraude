package br.com.fraudengine.core.application.port.out;

import br.com.fraudengine.core.domain.rule.Evaluation;

import java.time.Instant;

/**
 * Registra a decisão de todos os eventos, alertados ou não.
 *
 * <p>Serve para auditoria e explicabilidade, para medir falso positivo e para backtesting de
 * regras novas. É assíncrono e best-effort: nunca bloqueia nem falha o caminho de detecção.
 */
public interface DecisionLog {

    void record(Evaluation evaluation, Instant receivedAt);
}
