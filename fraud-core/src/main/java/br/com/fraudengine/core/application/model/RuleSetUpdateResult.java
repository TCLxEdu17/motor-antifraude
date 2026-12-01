package br.com.fraudengine.core.application.model;

/** O que aconteceu ao aplicar uma versão de regras recebida. */
public enum RuleSetUpdateResult {
    APPLIED,
    /** A versão não é maior que a em uso; ignorada (atualização idempotente, tolera mensagem fora de ordem). */
    IGNORED_NOT_NEWER
}
