package br.com.fraudengine.core.application.model;

import br.com.fraudengine.core.domain.rule.RuleSet;

import java.time.Instant;

/** Conjunto de regras em uso, com o documento de origem e o momento em que foi carregado. */
public record RuleSetSnapshot(RuleSet ruleSet, String source, Instant loadedAt) {
}
