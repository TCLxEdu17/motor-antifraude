package br.com.fraudengine.core.application.port.out;

import br.com.fraudengine.core.domain.rule.RuleSet;

/** Fornece o conjunto de regras em uso no momento. */
public interface RuleSetProvider {
    RuleSet current();
}
