package br.com.fraudengine.detection.rules;

import br.com.fraudengine.core.rules.RuleMode;
import br.com.fraudengine.core.rules.RuleSet;
import br.com.fraudengine.core.rules.RuleSetRegistry;
import br.com.fraudengine.core.rules.dsl.InvalidRuleSetException;
import br.com.fraudengine.detection.kafka.KafkaClients;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Administração das regras, sem redeploy.
 *
 * <p>Fluxo: valida o JSON aqui → publica no tópico compactado de regras → todas as instâncias
 * (inclusive esta) leem e aplicam em segundos. A API nunca altera o estado local direto, assim
 * todas as instâncias passam pelo mesmo caminho e ficam na mesma versão.
 *
 * <p>Segurança desta demonstração: uma chave no header. Em produção: OIDC com papel
 * {@code fraud-rules-admin}, aprovação em duas etapas (quem escreve não aprova) e trilha de
 * auditoria de quem mudou o quê.
 */
@Path("/admin/rules")
@Produces(MediaType.APPLICATION_JSON)
public class RulesAdminResource {

    private static final Logger LOG = Logger.getLogger(RulesAdminResource.class);

    @Inject
    RuleSetRegistry registry;

    @Inject
    KafkaClients kafka;

    @Inject
    ObjectMapper json;

    @ConfigProperty(name = "fraud.topics.rules")
    String topic;

    @ConfigProperty(name = "fraud.admin.api-key")
    String apiKey;

    /** Versão em uso nesta instância e o JSON de origem. */
    @GET
    public Map<String, Object> current() throws Exception {
        RuleSetRegistry.Loaded loaded = registry.loaded();
        return Map.of(
                "version", loaded.ruleSet().version(),
                "loadedAt", loaded.loadedAt().toString(),
                "ruleSet", json.readTree(loaded.source()));
    }

    /** Valida sem publicar. Útil no pipeline de CI das regras. */
    @POST
    @Path("/validate")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response validate(String body) {
        try {
            RuleSet set = registry.validate(body);
            return Response.ok(Map.of("valid", true, "version", set.version(), "rules", set.rules().size())).build();
        } catch (InvalidRuleSetException e) {
            return Response.status(400).entity(Map.of("valid", false, "error", e.getMessage())).build();
        }
    }

    /** Publica um conjunto novo. A versão precisa ser maior que a atual. */
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    public Response publish(@HeaderParam("X-Admin-Key") String key, String body) {
        if (!authorized(key)) {
            return Response.status(401).build();
        }
        RuleSet candidate;
        try {
            candidate = registry.validate(body);
        } catch (InvalidRuleSetException e) {
            return Response.status(400).entity(Map.of("error", e.getMessage())).build();
        }
        long current = registry.current().version();
        if (candidate.version() <= current) {
            return Response.status(409)
                    .entity(Map.of("error", "versão " + candidate.version() + " não é maior que a atual " + current))
                    .build();
        }
        send(body);
        LOG.infof("Regras v%d publicadas", candidate.version());
        return Response.accepted(Map.of("version", candidate.version(), "status", "publicado; aplicação em segundos"))
                .build();
    }

    /**
     * Kill switch de uma regra: muda só o modo (ACTIVE, SHADOW, DISABLED) e publica uma versão nova.
     * É a primeira resposta a um pico de falso positivo: desliga a regra culpada em segundos,
     * sem mexer nas outras e sem deploy.
     */
    @POST
    @Path("/{id}/mode")
    public Response changeMode(@HeaderParam("X-Admin-Key") String key, @PathParam("id") String ruleId,
                               @QueryParam("mode") String mode) throws Exception {
        if (!authorized(key)) {
            return Response.status(401).build();
        }
        RuleMode newMode;
        try {
            newMode = RuleMode.valueOf(String.valueOf(mode).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Response.status(400).entity(Map.of("error", "mode deve ser ACTIVE, SHADOW ou DISABLED")).build();
        }
        ObjectNode root = (ObjectNode) json.readTree(registry.loaded().source());
        boolean found = false;
        for (JsonNode rule : root.path("rules")) {
            if (ruleId.equals(rule.path("id").asText())) {
                ((ObjectNode) rule).put("mode", newMode.name());
                found = true;
            }
        }
        if (!found) {
            return Response.status(404).entity(Map.of("error", "regra não encontrada: " + ruleId)).build();
        }
        long next = registry.current().version() + 1;
        root.put("version", next);
        String body = json.writeValueAsString(root);
        registry.validate(body);
        send(body);
        LOG.warnf("Regra %s alterada para %s (v%d)", ruleId, newMode, next);
        return Response.accepted(Map.of("rule", ruleId, "mode", newMode.name(), "version", next)).build();
    }

    private void send(String body) {
        try {
            kafka.producer().send(new ProducerRecord<>(topic, "ruleset", body)).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao publicar regras", e);
        }
    }

    private boolean authorized(String key) {
        if (key == null) {
            return false;
        }
        // comparação em tempo constante, para não vazar a chave por tempo de resposta
        return MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), apiKey.getBytes(StandardCharsets.UTF_8));
    }
}
