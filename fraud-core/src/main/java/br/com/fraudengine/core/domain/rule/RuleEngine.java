package br.com.fraudengine.core.domain.rule;

import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.Transaction;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Avalia um evento contra um conjunto de regras e calcula o score de risco.
 *
 * <p>É uma função pura: não faz I/O, não guarda estado e não depende de framework. Por isso é
 * fácil de testar, roda em microssegundos e pode ser reaproveitada fora do fluxo em tempo real,
 * por exemplo para reavaliar eventos passados com uma regra nova (backtesting).
 *
 * <p>Score = soma dos pesos das regras ativas que dispararam, limitada a 100.
 */
public final class RuleEngine {

    private final ZoneId zone;

    public RuleEngine(ZoneId zone) {
        this.zone = zone;
    }

    public Evaluation evaluate(RuleSet ruleSet, Transaction tx, Features features) {
        EvaluationContext ctx = new EvaluationContext(tx, features, zone);
        List<RuleHit> hits = new ArrayList<>();
        List<String> shadowHits = new ArrayList<>();
        List<String> undetermined = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        int score = 0;

        for (Rule rule : ruleSet.rules()) {
            if (rule.mode() == RuleMode.DISABLED) {
                continue;
            }
            Truth result;
            try {
                result = rule.when().test(ctx);
            } catch (RuntimeException e) {
                // Uma regra com defeito não pode derrubar a avaliação das outras.
                failed.add(rule.id());
                result = Truth.UNKNOWN;
            }
            switch (result) {
                case TRUE -> {
                    if (rule.mode() == RuleMode.ACTIVE) {
                        hits.add(new RuleHit(rule.id(), rule.description(), rule.weight()));
                        score += rule.weight();
                    } else {
                        shadowHits.add(rule.id());
                    }
                }
                case UNKNOWN -> undetermined.add(rule.id());
                case FALSE -> { }
            }
        }

        score = Math.min(score, 100);
        Severity severity = null;
        if (score >= ruleSet.highSeverityThreshold()) {
            severity = Severity.HIGH;
        } else if (score >= ruleSet.alertThreshold()) {
            severity = Severity.MEDIUM;
        }

        return new Evaluation(tx, ruleSet.version(), score, severity, hits, shadowHits,
                undetermined, failed, !features.available());
    }
}
