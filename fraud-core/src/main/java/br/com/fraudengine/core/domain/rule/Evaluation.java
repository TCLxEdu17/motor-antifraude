package br.com.fraudengine.core.domain.rule;

import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.util.List;

/**
 * Resultado da avaliação de um evento. É registrado para todos os eventos (não só os alertados),
 * para permitir medir falso positivo, fazer backtesting de regras novas e explicar decisões.
 *
 * @param hits         regras ativas que dispararam (contam no score)
 * @param shadowHits   regras em modo sombra que teriam disparado
 * @param undetermined regras que não puderam ser decididas por falta de dado
 * @param failedRules  regras que lançaram erro e foram tratadas como indeterminadas
 * @param degraded     true quando o contexto do cliente não estava disponível
 * @param severity     nulo quando não há alerta
 */
public record Evaluation(
        Transaction transaction,
        long ruleSetVersion,
        int score,
        Severity severity,
        List<RuleHit> hits,
        List<String> shadowHits,
        List<String> undetermined,
        List<String> failedRules,
        boolean degraded) {

    public Evaluation {
        hits = List.copyOf(hits);
        shadowHits = List.copyOf(shadowHits);
        undetermined = List.copyOf(undetermined);
        failedRules = List.copyOf(failedRules);
    }

    public boolean shouldAlert() {
        return severity != null;
    }
}
