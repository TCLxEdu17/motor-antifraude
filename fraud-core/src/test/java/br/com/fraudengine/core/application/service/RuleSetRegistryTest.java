package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.TestData;
import br.com.fraudengine.core.application.exception.InvalidRuleSetException;
import br.com.fraudengine.core.application.model.RuleSetUpdateResult;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetParser;

import org.junit.jupiter.api.Test;

import java.time.Clock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RuleSetRegistryTest {

    private static final String V2 = """
            {"version":2,"alertThreshold":40,"highSeverityThreshold":80,
             "rules":[{"id":"valor-alto","mode":"ACTIVE","weight":40,"when":{"amount":{"gt":300000}}}]}
            """;

    @Test
    void trocaAsRegrasSemReiniciar() {
        RuleSetRegistry registry = new RuleSetRegistry(new JacksonRuleSetParser(), TestData.defaultRules(), Clock.systemUTC());

        assertEquals(RuleSetUpdateResult.APPLIED, registry.update(V2));
        assertEquals(2, registry.current().version());
        assertEquals(1, registry.current().rules().size());
    }

    @Test
    void ignoraVersaoIgualOuMenor() {
        RuleSetRegistry registry = new RuleSetRegistry(new JacksonRuleSetParser(), V2, Clock.systemUTC());

        assertEquals(RuleSetUpdateResult.IGNORED_NOT_NEWER, registry.update(V2));
        assertEquals(RuleSetUpdateResult.IGNORED_NOT_NEWER, registry.update(TestData.defaultRules()));
        assertEquals(2, registry.current().version());
    }

    @Test
    void conjuntoInvalidoNaoSubstituiOAtual() {
        RuleSetRegistry registry = new RuleSetRegistry(new JacksonRuleSetParser(), TestData.defaultRules(), Clock.systemUTC());

        assertThrows(InvalidRuleSetException.class, () -> registry.update("{\"version\":9}"));
        assertEquals(1, registry.current().version());
    }
}
