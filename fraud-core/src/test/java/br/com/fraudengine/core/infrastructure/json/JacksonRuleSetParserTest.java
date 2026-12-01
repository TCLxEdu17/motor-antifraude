package br.com.fraudengine.core.infrastructure.json;

import br.com.fraudengine.core.TestData;
import br.com.fraudengine.core.application.exception.InvalidRuleSetException;
import br.com.fraudengine.core.domain.rule.RuleMode;
import br.com.fraudengine.core.domain.rule.RuleSet;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetParser;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JacksonRuleSetParserTest {

    private final JacksonRuleSetParser parser = new JacksonRuleSetParser();

    @Test
    void carregaOConjuntoPadrao() {
        RuleSet set = parser.parse(TestData.defaultRules());

        assertEquals(1, set.version());
        assertEquals(9, set.rules().size());
        assertEquals(RuleMode.SHADOW, set.rules().get(8).mode());
    }

    @Test
    void regraSemModoEntraEmSombraPorSeguranca() {
        RuleSet set = parser.parse("""
                {"version":1,"alertThreshold":50,"highSeverityThreshold":80,
                 "rules":[{"id":"nova-regra","weight":10,"when":{"amount":{"gt":1}}}]}
                """);

        assertEquals(RuleMode.SHADOW, set.rules().get(0).mode());
    }

    @Test
    void erroApontaOCaminhoNoJson() {
        InvalidRuleSetException e = assertThrows(InvalidRuleSetException.class, () -> parser.parse("""
                {"version":1,"alertThreshold":50,"highSeverityThreshold":80,
                 "rules":[{"id":"x1","weight":10,"when":{"all":[{"amount":{"gt":1}},{"txCount":{"window":"5m","gt":3}}]}}]}
                """));

        assertTrue(e.getMessage().contains("$.rules[0].when.all[1].txCount.window"), e.getMessage());
    }

    @Test
    void recusaCondicaoDesconhecida() {
        assertThrows(InvalidRuleSetException.class, () -> parser.parse("""
                {"version":1,"alertThreshold":50,"highSeverityThreshold":80,
                 "rules":[{"id":"x1","weight":10,"when":{"script":"System.exit(0)"}}]}
                """));
    }

    @Test
    void recusaDoisOperadoresNaMesmaCondicao() {
        assertThrows(InvalidRuleSetException.class, () -> parser.parse("""
                {"version":1,"alertThreshold":50,"highSeverityThreshold":80,
                 "rules":[{"id":"x1","weight":10,"when":{"amount":{"gt":1,"lt":5}}}]}
                """));
    }

    @Test
    void recusaIdsRepetidos() {
        assertThrows(InvalidRuleSetException.class, () -> parser.parse("""
                {"version":1,"alertThreshold":50,"highSeverityThreshold":80,
                 "rules":[{"id":"x1","weight":10,"when":{"amount":{"gt":1}}},
                          {"id":"x1","weight":10,"when":{"amount":{"gt":2}}}]}
                """));
    }

    @Test
    void recusaThresholdsIncoerentes() {
        assertThrows(InvalidRuleSetException.class, () -> parser.parse("""
                {"version":1,"alertThreshold":90,"highSeverityThreshold":80,"rules":[]}
                """));
    }

    @Test
    void recusaJsonMalformado() {
        assertThrows(InvalidRuleSetException.class, () -> parser.parse("{ nao é json"));
    }

    @Test
    void recusaHorarioInvalido() {
        InvalidRuleSetException e = assertThrows(InvalidRuleSetException.class, () -> parser.parse("""
                {"version":1,"alertThreshold":50,"highSeverityThreshold":80,
                 "rules":[{"id":"x1","weight":10,"when":{"hour":{"between":[25,3]}}}]}
                """));

        assertTrue(e.getMessage().contains("$.rules[0].when.hour"), e.getMessage());
    }
}
