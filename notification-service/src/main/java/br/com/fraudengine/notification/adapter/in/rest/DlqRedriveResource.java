package br.com.fraudengine.notification.adapter.in.rest;

import br.com.fraudengine.core.infrastructure.security.AdminKey;
import br.com.fraudengine.notification.adapter.in.kafka.DlqRedriver;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Map;

/**
 * Adaptador REST do reprocessamento da DLQ de notificações. Num cenário real seria um job com
 * aprovação e limite de vazão; aqui é um endpoint para a demonstração.
 */
@Path("/admin/notifications/dlq")
@Produces(MediaType.APPLICATION_JSON)
public class DlqRedriveResource {

    private static final int DEFAULT_LIMIT = 1_000;
    private static final int MAX_LIMIT = 10_000;

    @Inject
    DlqRedriver redriver;

    @ConfigProperty(name = "fraud.admin.api-key")
    String apiKeyValue;

    private AdminKey adminKey;

    @PostConstruct
    void init() {
        adminKey = new AdminKey(apiKeyValue);
    }

    @POST
    @Path("/redrive")
    public Response redrive(@HeaderParam("X-Admin-Key") String key, @QueryParam("max") Integer max) {
        if (!adminKey.accepts(key)) {
            return Response.status(401).build();
        }
        int limit = max == null ? DEFAULT_LIMIT : Math.min(max, MAX_LIMIT);
        return Response.ok(Map.of("reprocessed", redriver.redrive(limit))).build();
    }
}
