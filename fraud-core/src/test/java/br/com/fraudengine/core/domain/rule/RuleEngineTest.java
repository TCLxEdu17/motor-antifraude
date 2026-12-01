package br.com.fraudengine.core.domain.rule;

import br.com.fraudengine.core.TestData;
import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.core.domain.transaction.Channel;
import br.com.fraudengine.core.domain.transaction.Features;
import br.com.fraudengine.core.domain.transaction.Transaction;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetParser;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleEngineTest {

    private final RuleEngine engine = new RuleEngine(TestData.SP);
    private final RuleSet defaults = new JacksonRuleSetParser().parse(TestData.defaultRules());
    private final Features.CustomerProfile profileBR = new Features.CustomerProfile(20_000, "BR");

    @Test
    void transacaoComumNaoGeraAlerta() {
        Evaluation ev = engine.evaluate(defaults, TestData.tx().amount(15_000).build(),
                TestData.features(1, profileBR));

        assertEquals(0, ev.score());
        assertFalse(ev.shouldAlert());
        assertTrue(ev.hits().isEmpty());
    }

    @Test
    void rajadaNoMesmoMinutoGeraAlertaMedio() {
        Evaluation ev = engine.evaluate(defaults, TestData.tx().build(), TestData.features(6, profileBR));

        assertEquals(50, ev.score());
        assertEquals(Severity.MEDIUM, ev.severity());
        assertEquals("rajada-1m", ev.hits().get(0).ruleId());
    }

    @Test
    void thresholdDinamicoUsaOTicketMedioDoCliente() {
        // R$ 1.500 é comum para muita gente, mas 7,5x o ticket médio deste cliente (R$ 200)
        Transaction tx = TestData.tx().amount(150_000).build();

        Evaluation ev = engine.evaluate(defaults, tx, TestData.features(1, profileBR));

        assertTrue(ev.hits().stream().anyMatch(h -> h.ruleId().equals("valor-acima-do-perfil")));
    }

    @Test
    void deslocamentoImpossivelGeraAlertaGrave() {
        Instant compraEmSaoPaulo = TestData.AFTERNOON;
        Instant compraEmLisboa = compraEmSaoPaulo.plusSeconds(30 * 60); // 30 minutos depois
        Features withPrevious = new Features(TestData.features(1, profileBR).txCountByWindow(),
                TestData.features(1, profileBR).amountSumByWindow(),
                new Features.PreviousLocation(TestData.SAO_PAULO_LAT, TestData.SAO_PAULO_LON, compraEmSaoPaulo),
                true, profileBR, true);
        Transaction tx = TestData.tx().at(compraEmLisboa).country("PT")
                .location(TestData.LISBOA_LAT, TestData.LISBOA_LON).build();

        Evaluation ev = engine.evaluate(defaults, tx, withPrevious);

        assertEquals(70, ev.score());
        assertEquals(Severity.MEDIUM, ev.severity());
    }

    @Test
    void regraCompostaDispositivoNovoNaMadrugada() {
        Features newDevice = new Features(TestData.features(1, profileBR).txCountByWindow(),
                TestData.features(1, profileBR).amountSumByWindow(), null, false, profileBR, true);
        Transaction tx = TestData.tx().at(TestData.NIGHT).amount(120_000).device("dev-novo").build();

        Evaluation ev = engine.evaluate(defaults, tx, newDevice);

        assertTrue(ev.hits().stream().anyMatch(h -> h.ruleId().equals("dispositivo-novo-madrugada")));
        // 60 (madrugada) + 30 (5x o ticket de R$ 200) = 90
        assertEquals(90, ev.score());
        assertEquals(Severity.HIGH, ev.severity());
    }

    @Test
    void regraEmModoSombraNaoContaNoScore() {
        Transaction pixNight = TestData.tx().channel(Channel.PIX).at(TestData.NIGHT).amount(350_000).build();
        Features.CustomerProfile rich = new Features.CustomerProfile(500_000, "BR");

        Evaluation ev = engine.evaluate(defaults, pixNight, TestData.features(1, rich));

        assertEquals(List.of("pix-madrugada"), ev.shadowHits());
        assertEquals(0, ev.score());
        assertFalse(ev.shouldAlert());
    }

    @Test
    void modoDegradadoDeixaRegrasComEstadoIndeterminadasESemAlertaFalso() {
        Evaluation ev = engine.evaluate(defaults, TestData.tx().build(), Features.unavailable());

        assertTrue(ev.degraded());
        assertTrue(ev.undetermined().contains("rajada-1m"));
        assertTrue(ev.undetermined().contains("valor-acima-do-perfil"));
        assertFalse(ev.shouldAlert());
    }

    @Test
    void modoDegradadoAindaAplicaRegrasSemEstado() {
        Transaction alto = TestData.tx().amount(900_000).country("XA").build();

        Evaluation ev = engine.evaluate(defaults, alto, Features.unavailable());

        // valor-alto (30) + pais-de-risco (40) = 70, mesmo sem o Redis
        assertEquals(70, ev.score());
        assertTrue(ev.shouldAlert());
        assertTrue(ev.degraded());
    }

    @Test
    void regraDesligadaNaoEAvaliada() {
        RuleSet set = new RuleSet(2, 10, 50, List.of(
                new Rule("sempre", "sempre dispara", RuleMode.DISABLED, 100,
                        new Condition.NumericCompare(Condition.NumericField.AMOUNT, Operator.GTE,
                                new Condition.NumericOperand.Literal(0)))));

        Evaluation ev = engine.evaluate(set, TestData.tx().build(), TestData.features(1, profileBR));

        assertEquals(0, ev.score());
        assertTrue(ev.undetermined().isEmpty());
    }

    @Test
    void scoreELimitadoACem() {
        Transaction tx = TestData.tx().amount(900_000).country("XA").build();
        Features many = TestData.features(10, profileBR);

        Evaluation ev = engine.evaluate(defaults, tx, many);

        assertEquals(100, ev.score());
        assertEquals(Severity.HIGH, ev.severity());
    }

    @Test
    void horarioQueViraAMeiaNoite() {
        Condition night = new Condition.HourBetween(23, 5);
        Features f = TestData.features(1, profileBR);

        assertEquals(Truth.TRUE, night.test(ctx(TestData.tx().at(TestData.NIGHT).build(), f)));
        assertEquals(Truth.FALSE, night.test(ctx(TestData.tx().at(TestData.AFTERNOON).build(), f)));
    }

    @Test
    void logicaDeTresValores() {
        assertEquals(Truth.FALSE, Truth.UNKNOWN.and(Truth.FALSE));
        assertEquals(Truth.UNKNOWN, Truth.UNKNOWN.and(Truth.TRUE));
        assertEquals(Truth.TRUE, Truth.UNKNOWN.or(Truth.TRUE));
        assertEquals(Truth.UNKNOWN, Truth.UNKNOWN.or(Truth.FALSE));
        assertEquals(Truth.UNKNOWN, Truth.UNKNOWN.not());
    }

    @Test
    void contagemAusenteNaJanelaFicaIndeterminada() {
        Features semJanela = new Features(Map.of(), Map.of(), null, true, profileBR, true);
        Condition rajada = new Condition.TxCount(br.com.fraudengine.core.domain.transaction.TimeWindow.ONE_MINUTE,
                Operator.GT, 5);

        assertEquals(Truth.UNKNOWN, rajada.test(ctx(TestData.tx().build(), semJanela)));
    }

    private EvaluationContext ctx(Transaction tx, Features f) {
        return new EvaluationContext(tx, f, TestData.SP);
    }
}
