package br.com.fraudengine.core.rules;

import br.com.fraudengine.core.TestData;
import br.com.fraudengine.core.rules.dsl.InvalidRuleSetException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RuleSetRegistryTest {

    private static final String V2 = """
            {"version":2,"alertThreshold":40,"highSeverityThreshold":80,
             "rules":[{"id":"valor-alto","mode":"ACTIVE","weight":40,"when":{"amount":{"gt":300000}}}]}
            """;

    @Test
    void trocaAsRegrasSemReiniciar() {
        RuleSetRegistry registry = new RuleSetRegistry(TestData.defaultRules());

        assertEquals(RuleSetRegistry.UpdateResult.APPLIED, registry.update(V2));
        assertEquals(2, registry.current().version());
        assertEquals(1, registry.current().rules().size());
    }

    @Test
    void ignoraVersaoIgualOuMenor() {
        RuleSetRegistry registry = new RuleSetRegistry(V2);

        assertEquals(RuleSetRegistry.UpdateResult.IGNORED_NOT_NEWER, registry.update(V2));
        assertEquals(RuleSetRegistry.UpdateResult.IGNORED_NOT_NEWER, registry.update(TestData.defaultRules()));
        assertEquals(2, registry.current().version());
    }

    @Test
    void conjuntoInvalidoNaoSubstituiOAtual() {
        RuleSetRegistry registry = new RuleSetRegistry(TestData.defaultRules());

        assertThrows(InvalidRuleSetException.class, () -> registry.update("{\"version\":9}"));
        assertEquals(1, registry.current().version());
    }
}
