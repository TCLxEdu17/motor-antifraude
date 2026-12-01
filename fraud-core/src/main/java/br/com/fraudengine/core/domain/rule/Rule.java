package br.com.fraudengine.core.domain.rule;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Uma regra de detecção: condição, peso no score e modo.
 *
 * @param weight quanto a regra soma ao score de risco (0 a 100) quando dispara
 */
public record Rule(String id, String description, RuleMode mode, int weight, Condition when) {

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{1,63}");

    public Rule {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException(
                    "id de regra inválido: '" + id + "'. Use minúsculas, números e hífen (2 a 64)");
        }
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(when, "when");
        if (weight < 0 || weight > 100) {
            throw new IllegalArgumentException("weight da regra " + id + " deve ficar entre 0 e 100");
        }
        description = description == null ? id : description;
    }
}
