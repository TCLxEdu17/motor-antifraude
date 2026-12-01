package br.com.fraudengine.core.infrastructure.json;

import br.com.fraudengine.core.TestData;
import br.com.fraudengine.core.domain.rule.RuleMode;
import br.com.fraudengine.core.domain.rule.RuleSet;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JacksonRuleSetDocumentEditorTest {

    private final JacksonRuleSetDocumentEditor editor = new JacksonRuleSetDocumentEditor();
    private final JacksonRuleSetParser parser = new JacksonRuleSetParser();

    @Test
    void trocaOModoEAVersaoSemTocarNoRestante() {
        RuleSet before = parser.parse(TestData.defaultRules());

        String edited = editor.withRuleMode(TestData.defaultRules(), "valor-alto", RuleMode.SHADOW, 7).orElseThrow();
        RuleSet after = parser.parse(edited);

        assertEquals(7, after.version());
        assertEquals(before.rules().size(), after.rules().size());
        assertEquals(RuleMode.SHADOW, after.rules().stream().filter(r -> r.id().equals("valor-alto")).findFirst().orElseThrow().mode());
        assertEquals(before.rules().get(1), after.rules().get(1));
    }

    @Test
    void regraInexistenteDevolveVazio() {
        Optional<String> result = editor.withRuleMode(TestData.defaultRules(), "nao-existe", RuleMode.DISABLED, 2);

        assertTrue(result.isEmpty());
    }
}
