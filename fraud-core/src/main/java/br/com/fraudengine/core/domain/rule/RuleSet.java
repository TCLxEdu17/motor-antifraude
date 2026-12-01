package br.com.fraudengine.core.domain.rule;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Conjunto versionado de regras. É imutável: uma mudança de regra é sempre um conjunto novo,
 * com versão maior, trocado de forma atômica no motor.
 *
 * @param alertThreshold        score mínimo para gerar alerta
 * @param highSeverityThreshold score a partir do qual o alerta é grave e o cliente é notificado
 */
public record RuleSet(long version, int alertThreshold, int highSeverityThreshold, List<Rule> rules) {

    public RuleSet {
        rules = List.copyOf(rules);
        if (version < 1) {
            throw new IllegalArgumentException("version deve ser maior que zero");
        }
        if (alertThreshold < 1 || alertThreshold > 100) {
            throw new IllegalArgumentException("alertThreshold deve ficar entre 1 e 100");
        }
        if (highSeverityThreshold < alertThreshold || highSeverityThreshold > 100) {
            throw new IllegalArgumentException("highSeverityThreshold deve ficar entre alertThreshold e 100");
        }
        Set<String> ids = new HashSet<>();
        for (Rule rule : rules) {
            if (!ids.add(rule.id())) {
                throw new IllegalArgumentException("id de regra repetido: " + rule.id());
            }
        }
    }
}
