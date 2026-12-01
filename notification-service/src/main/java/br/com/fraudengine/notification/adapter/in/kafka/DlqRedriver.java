package br.com.fraudengine.notification.adapter.in.kafka;

import br.com.fraudengine.notification.adapter.out.kafka.NotificationDlq;
import br.com.fraudengine.notification.infrastructure.NotificationKafkaClients;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Reprocessa a DLQ de notificações depois que o provedor voltou. É seguro rodar mais de uma
 * vez: a notificação é idempotente por {@code alertId}, então um alerta já entregue não vira um
 * segundo push. Se falhar de novo, o próprio handler devolve o registro para a DLQ.
 */
@ApplicationScoped
public class DlqRedriver {

    private static final String GROUP = "fraud-notification-redrive";
    private static final Duration POLL = Duration.ofSeconds(2);
    /** Tempo máximo para o consumidor entrar no grupo e receber partições. */
    private static final Duration JOIN_TIMEOUT = Duration.ofSeconds(20);
    /** Depois de atribuído, duas leituras vazias seguidas significam que a DLQ esvaziou. */
    private static final int EMPTY_POLLS_TO_STOP = 2;

    @Inject
    NotificationKafkaClients kafka;

    @Inject
    NotificationDlq dlq;

    @Inject
    AlertRecordHandler handler;

    /** @return quantos registros foram tratados, no máximo {@code limit} */
    public int redrive(int limit) {
        int processed = 0;
        int emptyPolls = 0;
        Instant joinDeadline = Instant.now().plus(JOIN_TIMEOUT);
        try (KafkaConsumer<String, String> consumer = kafka.consumer(GROUP)) {
            consumer.subscribe(List.of(dlq.topic()));
            while (processed < limit) {
                ConsumerRecords<String, String> records = consumer.poll(POLL);
                if (records.isEmpty()) {
                    // Um poll vazio logo após o subscribe só quer dizer que o rebalance ainda não
                    // terminou. Parar aqui devolveria "0 reprocessadas" com a DLQ cheia.
                    boolean stillJoining = consumer.assignment().isEmpty() && Instant.now().isBefore(joinDeadline);
                    if (!stillJoining && ++emptyPolls >= EMPTY_POLLS_TO_STOP) {
                        break;
                    }
                    continue;
                }
                emptyPolls = 0;
                for (ConsumerRecord<String, String> r : records) {
                    handler.handle(r);
                    processed++;
                }
                consumer.commitSync();
            }
        }
        return processed;
    }
}
