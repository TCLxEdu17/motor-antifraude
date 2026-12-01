package br.com.fraudengine.detection.config;

import br.com.fraudengine.core.application.port.in.DetectTransactionUseCase;
import br.com.fraudengine.core.application.port.in.ManageRuleSetUseCase;
import br.com.fraudengine.core.application.port.out.AlertPublisher;
import br.com.fraudengine.core.application.port.out.DecisionLog;
import br.com.fraudengine.core.application.port.out.DetectionMetrics;
import br.com.fraudengine.core.application.port.out.FeatureStore;
import br.com.fraudengine.core.application.port.out.IdempotencyStore;
import br.com.fraudengine.core.application.port.out.RuleSetDocumentEditor;
import br.com.fraudengine.core.application.port.out.RuleSetParser;
import br.com.fraudengine.core.application.port.out.RuleSetPublisher;
import br.com.fraudengine.core.application.service.DetectTransactionService;
import br.com.fraudengine.core.application.service.RuleSetManagementService;
import br.com.fraudengine.core.application.service.RuleSetRegistry;
import br.com.fraudengine.core.domain.rule.RuleEngine;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetDocumentEditor;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetParser;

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
 * Composition root: o único lugar que conhece as duas pontas. Liga o núcleo (sem framework) aos
 * adaptadores do Quarkus. O núcleo não sabe que existe Kafka, Redis ou CDI, e os adaptadores de
 * entrada recebem as <em>portas de entrada</em> (interfaces), nunca as classes concretas.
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

    @Produces
    @Singleton
    RuleSetParser ruleSetParser() {
        return new JacksonRuleSetParser();
    }

    @Produces
    @Singleton
    RuleSetDocumentEditor ruleSetDocumentEditor() {
        return new JacksonRuleSetDocumentEditor();
    }

    /**
     * Começa com o conjunto padrão empacotado. Em seguida, o {@code RuleSetTopicListener} lê o
     * tópico compactado de regras e aplica a versão mais recente publicada.
     */
    @Produces
    @Singleton
    RuleSetRegistry ruleSetRegistry(RuleSetParser parser, Clock clock, MeterRegistry meters) {
        RuleSetRegistry registry = new RuleSetRegistry(parser, readDefaultRules(), clock);
        Gauge.builder("fraud_ruleset_version", registry, r -> r.current().version())
                .description("Versão do conjunto de regras em uso nesta instância")
                .register(meters);
        return registry;
    }

    @Produces
    @Singleton
    ManageRuleSetUseCase manageRuleSet(RuleSetRegistry registry, RuleSetPublisher publisher,
                                       RuleSetDocumentEditor editor) {
        return new RuleSetManagementService(registry, publisher, editor);
    }

    @Produces
    @Singleton
    DetectTransactionUseCase detectTransaction(IdempotencyStore idempotency, FeatureStore features,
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
