package br.com.fraudengine.notification.adapter.out.push;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

/** Cliente HTTP do provedor de push. O header Idempotency-Key evita push duplicado no provedor. */
@RegisterRestClient(configKey = "push-provider")
@Path("/v1/push")
public interface PushProviderClient {

    record PushRequest(String recipient, String title, String body, String reference) {
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    void send(@HeaderParam("Idempotency-Key") String idempotencyKey, PushRequest request);
}
