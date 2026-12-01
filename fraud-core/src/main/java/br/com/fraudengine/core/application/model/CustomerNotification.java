package br.com.fraudengine.core.application.model;

/** Notificação para o cliente final, pronta para o provedor. */
public record CustomerNotification(String idempotencyKey, String alertId, String accountId,
                                   String channel, String title, String body) {

    public static final String PUSH = "PUSH";
}
