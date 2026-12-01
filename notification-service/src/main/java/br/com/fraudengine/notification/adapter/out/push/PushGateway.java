package br.com.fraudengine.notification.adapter.out.push;

import br.com.fraudengine.core.application.model.CustomerNotification;
import br.com.fraudengine.core.application.port.out.NotificationGateway;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.faulttolerance.Bulkhead;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Retry;
import org.eclipse.microprofile.faulttolerance.Timeout;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;
import org.eclipse.microprofile.rest.client.inject.RestClient;

/**
 * Envio de push com as proteções de resiliência, na ordem em que o MicroProfile as aplica:
 * retry por fora, depois circuit breaker, depois timeout, e o bulkhead limitando as chamadas
 * simultâneas ao provedor.
 *
 * <ul>
 *   <li>Timeout de 800 ms: um provedor lento não segura threads.</li>
 *   <li>Retry 2x com jitter: absorve falha passageira sem gerar onda sincronizada.</li>
 *   <li>Circuit breaker: com metade das chamadas falhando, para de tentar por 10 s e falha na
 *       hora; não insiste num provedor que está fora.</li>
 *   <li>Bulkhead de 20: o provedor nunca recebe mais que 20 chamadas ao mesmo tempo deste serviço.</li>
 * </ul>
 */
@ApplicationScoped
public class PushGateway implements NotificationGateway {

    @Inject
    @RestClient
    PushProviderClient client;

    @Override
    @Retry(maxRetries = 2, delay = 200, jitter = 100, abortOn = CircuitBreakerOpenException.class)
    @CircuitBreaker(requestVolumeThreshold = 10, failureRatio = 0.5, delay = 10_000, successThreshold = 2)
    @Timeout(800)
    @Bulkhead(20)
    public void send(CustomerNotification n) {
        client.send(n.idempotencyKey(),
                new PushProviderClient.PushRequest(n.accountId(), n.title(), n.body(), n.alertId()));
    }
}
