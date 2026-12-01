package br.com.fraudengine.detection.adapter.out.redis;

import br.com.fraudengine.core.application.port.out.IdempotencyStore;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import redis.clients.jedis.JedisPooled;

/**
 * Eventos já processados, com TTL de 2 h (configurável). A janela precisa ser maior que o
 * maior atraso esperado de reentrega (queda do consumidor, rebalance). Reenvios mais antigos
 * são absorvidos pelo alertId determinístico nos consumidores de alerta.
 */
@ApplicationScoped
public class RedisIdempotencyStore implements IdempotencyStore {

    private static final String PREFIX = "evt:done:";

    @Inject
    JedisPooled jedis;

    @ConfigProperty(name = "fraud.idempotency.ttl-seconds")
    long ttlSeconds;

    @Override
    @CircuitBreaker(requestVolumeThreshold = 50, failureRatio = 0.5, delay = 5000, successThreshold = 3)
    public boolean alreadyProcessed(String eventId) {
        return jedis.exists(PREFIX + eventId);
    }

    @Override
    @CircuitBreaker(requestVolumeThreshold = 50, failureRatio = 0.5, delay = 5000, successThreshold = 3)
    public void markProcessed(String eventId) {
        jedis.setex(PREFIX + eventId, ttlSeconds, "1");
    }
}
