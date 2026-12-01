package br.com.fraudengine.notification.kafka;

import jakarta.inject.Inject;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Reprocessa a DLQ de notificações depois que o provedor voltou.
 *
 * <p>É seguro rodar mais de uma vez: a notificação é idempotente por {@code alertId}, então um
 * alerta já entregue não vira um segundo push. Num cenário real, isto seria um job com aprovação
 * e limite de vazão; aqui é um endpoint para a demonstração.
 */
@Path("/admin/notifications/dlq")
@Produces(MediaType.APPLICATION_JSON)
public class DlqRedriveResource {

    @Inject
    AlertConsumerRunner runner;

    @ConfigProperty(name = "fraud.admin.api-key")
    String apiKey;

    @POST
    @Path("/redrive")
    public Response redrive(@HeaderParam("X-Admin-Key") String key, @QueryParam("max") Integer max) {
        if (key == null || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),
                apiKey.getBytes(StandardCharsets.UTF_8))) {
            return Response.status(401).build();
        }
        int limit = max == null ? 1000 : Math.min(max, 10_000);
        int processed = 0;
        try (KafkaConsumer<String, String> consumer =
                     new KafkaConsumer<>(runner.consumerProps("fraud-notification-redrive"))) {
            consumer.subscribe(List.of(runner.dlqTopic()));
            while (processed < limit) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofSeconds(3));
                if (records.isEmpty()) {
                    break;
                }
                for (ConsumerRecord<String, String> r : records) {
                    runner.handle(r); // se falhar de novo, volta para a DLQ
                    processed++;
                }
                consumer.commitSync();
            }
        }
        return Response.ok(Map.of("reprocessed", processed)).build();
    }
}
