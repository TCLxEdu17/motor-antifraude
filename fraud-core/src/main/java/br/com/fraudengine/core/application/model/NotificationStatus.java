package br.com.fraudengine.core.application.model;

/** O que aconteceu com a tentativa de notificar o cliente. */
public enum NotificationStatus {
    /** Alerta não grave: o cliente não é notificado. */
    SKIPPED,
    /** Este alerta já gerou notificação. */
    DUPLICATE,
    /** Conta já notificada há pouco; o cliente não é incomodado de novo. */
    COOLDOWN,
    SENT
}
