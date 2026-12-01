package br.com.fraudengine.core.application.service;

import br.com.fraudengine.core.TestData;
import br.com.fraudengine.core.application.model.NotificationStatus;
import br.com.fraudengine.core.domain.alert.Alert;
import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.core.domain.transaction.Channel;
import br.com.fraudengine.core.infrastructure.memory.InMemoryStores;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NotifyCustomerServiceTest {

    private final InMemoryStores.RecordingGateway gateway = new InMemoryStores.RecordingGateway();
    private final NotifyCustomerService service =
            new NotifyCustomerService(gateway, new InMemoryStores.NotificationLogImpl());

    @Test
    void alertaGraveNotificaOCliente() {
        assertEquals(NotificationStatus.SENT, service.handle(alert(Severity.HIGH)));
        assertEquals(1, gateway.sent().size());
    }

    @Test
    void alertaMedioNaoIncomodaOCliente() {
        assertEquals(NotificationStatus.SKIPPED, service.handle(alert(Severity.MEDIUM)));
        assertTrue(gateway.sent().isEmpty());
    }

    @Test
    void alertaRepetidoNaoNotificaDuasVezes() {
        service.handle(alert(Severity.HIGH));

        assertEquals(NotificationStatus.DUPLICATE, service.handle(alert(Severity.HIGH)));
        assertEquals(1, gateway.sent().size());
    }

    @Test
    void rajadaDeAlertasDaMesmaContaGeraUmPushSo() {
        service.handle(alert(Severity.HIGH));

        Alert outro = new Alert("alr-evt-2", "evt-2", "trx-2", "acc-1", "tok-acc-1", 99_000, "BRL", "loja-9",
                Channel.ECOMMERCE, 90, Severity.HIGH, List.of(), 1, false, true, TestData.AFTERNOON,
                Instant.now(), 10);

        assertEquals(NotificationStatus.COOLDOWN, service.handle(outro));
        assertEquals(1, gateway.sent().size());
    }

    @Test
    void falhaDoProvedorPropagaENaoMarcaComoEnviado() {
        gateway.setDown(true);
        assertThrows(IllegalStateException.class, () -> service.handle(alert(Severity.HIGH)));

        gateway.setDown(false);
        assertEquals(NotificationStatus.SENT, service.handle(alert(Severity.HIGH)));
    }

    @Test
    void textoNaoExpoeDadoSensivel() {
        service.handle(alert(Severity.HIGH));
        String body = gateway.sent().get(0).body();

        assertFalse(body.contains("tok-"));
        assertTrue(body.contains("R$"), body);
    }

    private Alert alert(Severity severity) {
        return new Alert("alr-evt-1", "evt-1", "trx-1", "acc-1", "tok-acc-1", 123_456, "BRL", "loja-123",
                Channel.ECOMMERCE, severity == Severity.HIGH ? 90 : 60, severity, List.of(), 1, false,
                severity == Severity.HIGH, TestData.AFTERNOON, Instant.now(), 12);
    }
}
