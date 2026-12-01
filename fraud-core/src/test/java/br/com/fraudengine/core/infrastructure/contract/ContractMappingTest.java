package br.com.fraudengine.core.infrastructure.contract;

import br.com.fraudengine.core.domain.alert.Alert;
import br.com.fraudengine.core.domain.rule.RuleHit;
import br.com.fraudengine.core.domain.rule.Severity;
import br.com.fraudengine.core.domain.transaction.Channel;
import br.com.fraudengine.core.domain.transaction.Transaction;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Garante que o contrato no fio e o domínio se convertem sem perda, nos dois sentidos. */
class ContractMappingTest {

    private static final Instant T = Instant.parse("2026-01-01T12:00:00Z");
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void transacaoSobreviveAIdaEVoltaPeloJson() throws Exception {
        Transaction tx = new Transaction("e1", "t1", "c-1", "tok", 1500, "BRL", "loja", "5411",
                Channel.POS, "BR", -23.5, -46.6, null, T);

        String wire = json.writeValueAsString(TransactionMessage.from(tx));

        assertEquals(tx, json.readValue(wire, TransactionMessage.class).toDomain());
    }

    @Test
    void alertaSobreviveAIdaEVoltaPeloJson() throws Exception {
        Alert alert = new Alert("alr-e1", "e1", "t1", "c-1", "tok", 1500, "BRL", "loja", Channel.APP, 80,
                Severity.HIGH, List.of(new RuleHit("valor-alto", "Valor alto", 80)), 3, false, true, T, T, 12);

        String wire = json.writeValueAsString(AlertMessage.from(alert));

        assertEquals(alert, json.readValue(wire, AlertMessage.class).toDomain());
    }

    @Test
    void invarianteDoDominioContinuaValendoParaMensagemMalFormada() {
        TransactionMessage semConta = new TransactionMessage("e1", "t1", " ", "tok", 1, "BRL", null, null,
                Channel.POS, "BR", null, null, null, T);

        assertThrows(IllegalArgumentException.class, semConta::toDomain);
    }
}
