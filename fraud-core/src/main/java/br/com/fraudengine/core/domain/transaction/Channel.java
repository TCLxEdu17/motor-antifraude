package br.com.fraudengine.core.domain.transaction;

/** Canal por onde a transação foi feita. */
public enum Channel {
    POS,
    ECOMMERCE,
    PIX,
    ATM,
    APP
}
