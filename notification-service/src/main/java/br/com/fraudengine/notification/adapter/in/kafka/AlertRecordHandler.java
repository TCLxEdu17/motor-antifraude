package br.com.fraudengine.notification.adapter.in.kafka;

import br.com.fraudengine.core.application.model.NotificationStatus;
import br.com.fraudengine.core.application.port.in.NotifyCustomerUseCase;
import br.com.fraudengine.core.infrastructure.contract.AlertMessage;
import br.com.fraudengine.notification.adapter.out.kafka.NotificationDlq;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jboss.logging.Logger;

import java.util.Locale;

/**
 * Trata um registro do tópico de alertas: converte o contrato, chama o caso de uso e decide o
 * destino. Falhou (JSON ruim ou provedor fora): DLQ. É usado pelo consumo normal e pelo
 * reprocessamento da DLQ, então os dois se comportam igual.
 */
@ApplicationScoped
public class AlertRecordHandler {

    private static final Logger LOG = Logger.getLogger(AlertRecordHandler.class);

    @Inject
    NotifyCustomerUseCase notifyCustomer;

    @Inject
    NotificationDlq dlq;

    @Inject
    ObjectMapper json;

    @Inject
    MeterRegistry meters;

    public void handle(ConsumerRecord<String, String> record) {
        try {
            AlertMessage message = json.readValue(record.value(), AlertMessage.class);
            NotificationStatus status = notifyCustomer.handle(message.toDomain());
            count(status.name().toLowerCase(Locale.ROOT));
        } catch (Exception e) {
            count("dlq");
            LOG.warnf("Notificação enviada para a DLQ (%s): %s", e.getClass().getSimpleName(), e.getMessage());
            dlq.send(record, e);
        }
    }

    private void count(String result) {
        meters.counter("fraud_notifications_total", "result", result).increment();
    }
}
