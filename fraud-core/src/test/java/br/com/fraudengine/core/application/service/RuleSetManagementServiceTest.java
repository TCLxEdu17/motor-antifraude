package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.TestData;
import br.com.fraudengine.core.application.exception.InvalidRuleSetException;
import br.com.fraudengine.core.application.exception.RuleNotFoundException;
import br.com.fraudengine.core.application.exception.StaleRuleSetVersionException;
import br.com.fraudengine.core.application.model.RuleSetUpdateResult;
import br.com.fraudengine.core.application.port.out.RuleSetPublisher;
import br.com.fraudengine.core.domain.rule.RuleMode;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetDocumentEditor;
import br.com.fraudengine.core.infrastructure.json.JacksonRuleSetParser;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleSetManagementServiceTest {

    private final List<String> published = new ArrayList<>();
    private RuleSetRegistry registry;
    private RuleSetManagementService service;

    @BeforeEach
    void setUp() {
        RuleSetPublisher publisher = published::add;
        registry = new RuleSetRegistry(new JacksonRuleSetParser(), TestData.defaultRules(), Clock.systemUTC());
        service = new RuleSetManagementService(registry, publisher, new JacksonRuleSetDocumentEditor());
    }

    @Test
    void killSwitchPublicaAMesmaRegraEmOutroModoComAVersaoSeguinte() {
        long version = service.changeMode("valor-alto", RuleMode.DISABLED);

        assertEquals(2, version);
        assertEquals(1, published.size());
        // publicar não altera o estado local: ele só muda quando a versão volta pelo canal
        assertEquals(1, registry.current().version());
        assertEquals(RuleSetUpdateResult.APPLIED, service.applyPublished(published.get(0)));
        assertEquals(RuleMode.DISABLED, registry.current().rules().stream()
                .filter(r -> r.id().equals("valor-alto")).findFirst().orElseThrow().mode());
    }

    @Test
    void killSwitchEmRegraInexistenteNaoPublicaNada() {
        assertThrows(RuleNotFoundException.class, () -> service.changeMode("nao-existe", RuleMode.DISABLED));
        assertTrue(published.isEmpty());
    }

    @Test
    void publicarVersaoQueNaoCresceERecusado() {
        assertThrows(StaleRuleSetVersionException.class, () -> service.publish(TestData.defaultRules()));
        assertTrue(published.isEmpty());
    }

    @Test
    void publicarDocumentoInvalidoERecusadoAntesDeDistribuir() {
        assertThrows(InvalidRuleSetException.class, () -> service.publish("{ nao e json"));
        assertTrue(published.isEmpty());
    }

    @Test
    void publicarVersaoMaiorDistribuiOsMesmosBytes() {
        String v2 = TestData.defaultRules().replace("\"version\": 1", "\"version\": 2");

        assertEquals(2, service.publish(v2).version());
        assertEquals(List.of(v2), published);
    }
}
