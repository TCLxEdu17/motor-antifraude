package br.com.fraudengine.core.domain.rule;

/** Gravidade do alerta. Só {@link #HIGH} gera notificação ao cliente final. */
public enum Severity {
    MEDIUM,
    HIGH
}
