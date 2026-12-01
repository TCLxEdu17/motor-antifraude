package br.com.fraudengine.core.infrastructure.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminKeyTest {

    private final AdminKey key = new AdminKey("segredo");

    @Test
    void aceitaSoAChaveCerta() {
        assertTrue(key.accepts("segredo"));
        assertFalse(key.accepts("segredO"));
        assertFalse(key.accepts(""));
        assertFalse(key.accepts(null));
    }
}
