package br.com.fraudengine.core.infrastructure.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Confere a chave de administração em tempo constante, para não vazar a chave pelo tempo de
 * resposta. Na demonstração é uma chave no header; em produção, OIDC com papel e aprovação.
 */
public final class AdminKey {

    private final byte[] expected;

    public AdminKey(String expected) {
        this.expected = expected.getBytes(StandardCharsets.UTF_8);
    }

    public boolean accepts(String provided) {
        return provided != null && MessageDigest.isEqual(provided.getBytes(StandardCharsets.UTF_8), expected);
    }
}
