package br.com.fraudengine.core.application.model;

/** O que aconteceu com um evento. */
public enum Outcome {
    /** Evento já processado antes; descartado sem avaliar de novo. */
    DUPLICATE,
    /** Avaliado, sem alerta. */
    CLEAN,
    /** Avaliado, com alerta publicado. */
    ALERTED
}
