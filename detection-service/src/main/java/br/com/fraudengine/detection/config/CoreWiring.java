package br.com.fraudengine.detection.config;

import br.com.fraudengine.core.application.DetectTransactionService;
import br.com.fraudengine.core.application.port.AlertPublisher;
import br.com.fraudengine.core.application.port.DecisionLog;
import br.com.fraudengine.core.application.port.DetectionMetrics;
import br.com.fraudengine.core.application.port.FeatureStore;
import br.com.fraudengine.core.application.port.IdempotencyStore;
import br.com.fraudengine.core.rules.RuleEngine;
import br.com.fraudengine.core.rules.RuleSetRegistry;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;

/**
 * Liga o núcleo (sem framework) aos adaptadores do Quarkus. É o único lugar que conhece as duas
 * pontas: o núcleo não sabe que existe Kafka, Redis ou CDI.
 */
public class CoreWiring {

    @Produces
    @Singleton
    Clock clock() {
        return Clock.systemUTC();
    }

    @Produces
    @Singleton
    RuleEngine ruleEngine(@ConfigProperty(name = "fraud.zone") String zone) {
        return new RuleEngine(ZoneId.of(zone));
    }

    /**
     * Começa com o conjunto padrão empacotado. Em seguida, o {@code RuleSetTopicListener} lê o
     * tópico compactado de regras e aplica a versão mais recente publicada.
     */
    @Produces
    @Singleton
    RuleSetRegistry ruleSetRegistry(MeterRegistry meters) {
        RuleSetRegistry registry = new RuleSetRegistry(readDefaultRules());
        Gauge.builder("fraud_ruleset_version", registry, r -> r.current().version())
                .description("Versão do conjunto de regras em uso nesta instância")
                .register(meters);
        return registry;
    }

    @Produces
    @Singleton
    DetectTransactionService detectTransactionService(IdempotencyStore idempotency, FeatureStore features,
                                                      RuleSetRegistry rules, RuleEngine engine,
                                                      AlertPublisher alerts, DecisionLog decisions,
                                                      DetectionMetrics metrics, Clock clock) {
        return new DetectTransactionService(idempotency, features, rules, engine, alerts, decisions, metrics, clock);
    }

    private static String readDefaultRules() {
        try (InputStream in = CoreWiring.class.getResourceAsStream("/rules/default-ruleset.json")) {
            if (in == null) {
                throw new IllegalStateException("rules/default-ruleset.json não encontrado no classpath");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
