package br.com.fraudengine.core.infrastructure.json;

import br.com.fraudengine.core.application.exception.InvalidRuleSetException;
import br.com.fraudengine.core.application.port.out.RuleSetDocumentEditor;
import br.com.fraudengine.core.domain.rule.RuleMode;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Optional;

/** Edita o documento JSON das regras preservando todo o resto (descrições, condições, pesos). */
public final class JacksonRuleSetDocumentEditor implements RuleSetDocumentEditor {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public Optional<String> withRuleMode(String document, String ruleId, RuleMode mode, long newVersion) {
        try {
            ObjectNode root = (ObjectNode) MAPPER.readTree(document);
            boolean found = false;
            for (JsonNode rule : root.path("rules")) {
                if (ruleId.equals(rule.path("id").asText())) {
                    ((ObjectNode) rule).put("mode", mode.name());
                    found = true;
                }
            }
            if (!found) {
                return Optional.empty();
            }
            root.put("version", newVersion);
            return Optional.of(MAPPER.writeValueAsString(root));
        } catch (JsonProcessingException | ClassCastException e) {
            throw new InvalidRuleSetException("documento de regras ilegível", e);
        }
    }
}
