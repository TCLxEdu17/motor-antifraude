package br.com.fraudengine.detection.adapter.in.health;

import br.com.fraudengine.core.application.service.RuleSetRegistry;
import br.com.fraudengine.detection.adapter.in.kafka.TransactionConsumerRunner;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.HealthCheckResponseBuilder;
import org.eclipse.microprofile.health.Liveness;
import org.eclipse.microprofile.health.Readiness;
import redis.clients.jedis.JedisPooled;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Health checks.
 *
 * <p>Decisão importante: o Redis fora do ar NÃO tira a instância do ar. O motor continua
 * avaliando em modo degradado; derrubar todas as instâncias por causa de uma dependência
 * auxiliar transformaria uma degradação em indisponibilidade total.
 */
public class HealthChecks {

    @Liveness
    @ApplicationScoped
    public static class ConsumersAlive implements HealthCheck {

        @Inject
        TransactionConsumerRunner runner;

        @ConfigProperty(name = "fraud.consumer.threads")
        int expected;

        @Override
        public HealthCheckResponse call() {
            Map<String, Instant> polls = runner.lastPollByConsumer();
            Instant limit = Instant.now().minus(Duration.ofSeconds(60));
            long alive = polls.values().stream().filter(t -> t.isAfter(limit)).count();
            return HealthCheckResponse.named("kafka-consumers")
                    .status(alive == expected || polls.isEmpty())
                    .withData("alive", alive)
                    .withData("expected", expected)
                    .build();
        }
    }

    @Readiness
    @ApplicationScoped
    public static class Dependencies implements HealthCheck {

        @Inject
        JedisPooled jedis;

        @Inject
        RuleSetRegistry rules;

        @Override
        public HealthCheckResponse call() {
            HealthCheckResponseBuilder b = HealthCheckResponse.named("dependencies").up()
                    .withData("ruleSetVersion", rules.current().version());
            try {
                jedis.ping();
                b.withData("redis", "up");
            } catch (RuntimeException e) {
                b.withData("redis", "down (modo degradado)");
            }
            return b.build();
        }
    }
}
