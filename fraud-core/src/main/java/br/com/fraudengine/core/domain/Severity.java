package br.com.fraudengine.core.domain;

/** Gravidade do alerta. Só {@link #HIGH} gera notificação ao cliente final. */
public enum Severity {
    MEDIUM,
    HIGH
}
