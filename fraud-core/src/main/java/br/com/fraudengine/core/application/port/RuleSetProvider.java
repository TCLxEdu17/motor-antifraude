package br.com.fraudengine.core.application.port;

import br.com.fraudengine.core.rules.RuleSet;

/** Fornece o conjunto de regras em uso no momento. */
public interface RuleSetProvider {
    RuleSet current();
}
