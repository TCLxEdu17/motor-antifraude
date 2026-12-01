package br.com.fraudengine.detection.adapter.in.rest;

import br.com.fraudengine.core.application.exception.InvalidRuleSetException;
import br.com.fraudengine.core.application.exception.RuleNotFoundException;
import br.com.fraudengine.core.application.exception.StaleRuleSetVersionException;
import br.com.fraudengine.core.application.model.RuleSetSnapshot;
import br.com.fraudengine.core.application.port.in.ManageRuleSetUseCase;
import br.com.fraudengine.core.domain.rule.RuleMode;
import br.com.fraudengine.core.domain.rule.RuleSet;
import br.com.fraudengine.core.infrastructure.security.AdminKey;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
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
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.util.Locale;
import java.util.Map;

/**
 * Adaptador REST da administração das regras. Só traduz HTTP: autentica, chama o caso de uso e
 * mapeia as exceções de aplicação para status. As decisões (a versão precisa crescer, o que é um
 * kill switch) vivem em {@link ManageRuleSetUseCase}.
 *
 * <p>Fluxo: valida → publica no tópico compactado → todas as instâncias (inclusive esta) leem e
 * aplicam em segundos. A API nunca altera o estado local direto, assim todas passam pelo mesmo
 * caminho e ficam na mesma versão.
 *
 * <p>Segurança desta demonstração: uma chave no header. Em produção: OIDC com papel
 * {@code fraud-rules-admin}, aprovação em duas etapas e trilha de auditoria.
 */
@Path("/admin/rules")
@Produces(MediaType.APPLICATION_JSON)
public class RulesAdminResource {

    private static final Logger LOG = Logger.getLogger(RulesAdminResource.class);

    @Inject
    ManageRuleSetUseCase rules;

    @Inject
    ObjectMapper json;

    @ConfigProperty(name = "fraud.admin.api-key")
    String apiKeyValue;

    private AdminKey adminKey;

    @PostConstruct
    void init() {
        adminKey = new AdminKey(apiKeyValue);
    }

    /** Versão em uso nesta instância e o JSON de origem. */
    @GET
    public Map<String, Object> current() throws Exception {
        RuleSetSnapshot snapshot = rules.current();
        return Map.of(
                "version", snapshot.ruleSet().version(),
                "loadedAt", snapshot.loadedAt().toString(),
                "ruleSet", json.readTree(snapshot.source()));
    }

    /** Valida sem publicar. Útil no pipeline de CI das regras. */
    @POST
    @Path("/validate")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response validate(String body) {
        try {
            RuleSet set = rules.validate(body);
            return Response.ok(Map.of("valid", true, "version", set.version(), "rules", set.rules().size())).build();
        } catch (InvalidRuleSetException e) {
            return Response.status(400).entity(Map.of("valid", false, "error", e.getMessage())).build();
        }
    }

    /** Publica um conjunto novo. A versão precisa ser maior que a atual. */
    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    public Response publish(@HeaderParam("X-Admin-Key") String key, String body) {
        if (!adminKey.accepts(key)) {
            return Response.status(401).build();
        }
        try {
            RuleSet published = rules.publish(body);
            LOG.infof("Regras v%d publicadas", published.version());
            return Response.accepted(Map.of("version", published.version(),
                    "status", "publicado; aplicação em segundos")).build();
        } catch (InvalidRuleSetException e) {
            return Response.status(400).entity(Map.of("error", e.getMessage())).build();
        } catch (StaleRuleSetVersionException e) {
            return Response.status(409).entity(Map.of("error", e.getMessage())).build();
        }
    }

    /**
     * Kill switch de uma regra: muda só o modo (ACTIVE, SHADOW, DISABLED) e publica uma versão nova.
     * É a primeira resposta a um pico de falso positivo: desliga a regra culpada em segundos,
     * sem mexer nas outras e sem deploy.
     */
    @POST
    @Path("/{id}/mode")
    public Response changeMode(@HeaderParam("X-Admin-Key") String key, @PathParam("id") String ruleId,
                               @QueryParam("mode") String mode) {
        if (!adminKey.accepts(key)) {
            return Response.status(401).build();
        }
        RuleMode newMode;
        try {
            newMode = RuleMode.valueOf(String.valueOf(mode).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Response.status(400).entity(Map.of("error", "mode deve ser ACTIVE, SHADOW ou DISABLED")).build();
        }
        try {
            long version = rules.changeMode(ruleId, newMode);
            LOG.warnf("Regra %s alterada para %s (v%d)", ruleId, newMode, version);
            return Response.accepted(Map.of("rule", ruleId, "mode", newMode.name(), "version", version)).build();
        } catch (RuleNotFoundException e) {
            return Response.status(404).entity(Map.of("error", e.getMessage())).build();
        }
    }
}
