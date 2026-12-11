package com.xhlcli.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecretRedactorTest {

    @Test
    void removesKnownKeyBearerTokensAndCredentialValues() {
        String key = "real-deepseek-secret-123";
        String input = """
                key=real-deepseek-secret-123 Authorization: Bearer real-deepseek-secret-123
                {"api_key":"api-secret","apiKey":"camel-secret","authorization":"Bearer auth-secret",
                 "token":"token-secret","password":"password-secret"}
                """;

        String redacted = SecretRedactor.redact(input, key);

        assertFalse(redacted.contains(key));
        assertFalse(redacted.contains("api-secret"));
        assertFalse(redacted.contains("camel-secret"));
        assertFalse(redacted.contains("auth-secret"));
        assertFalse(redacted.contains("token-secret"));
        assertFalse(redacted.contains("password-secret"));
        assertTrue(redacted.contains("***"));
    }

    @Test
    void preservesSafeDiagnostics() {
        String input = "provider=deepseek model=deepseek-v4-flash status=429 "
                + "{\"totalTokens\":1234,\"inputTokens\":500,\"outputTokens\":200,\"max_tokens\":4096}";

        String redacted = SecretRedactor.redact(input, null);
        assertTrue(redacted.contains(input));
    }

    @Test
    void redactsUrlQueryAndHeaderCredentialsWithoutOverRedactingCounters() {
        String input = "url=https://api.example.com/v1?api_key=qs-secret-1&token=qs-secret-2 "
                + "headers={\"x-api-key\":\"hdr-secret-3\",\"Authorization\":\"Bearer hdr-secret-4\"} "
                + "usage={\"totalTokens\":99}";
        String redacted = SecretRedactor.redact(input, null);
        assertFalse(redacted.contains("qs-secret-1"));
        assertFalse(redacted.contains("qs-secret-2"));
        assertFalse(redacted.contains("hdr-secret-3"));
        assertFalse(redacted.contains("hdr-secret-4"));
        assertTrue(redacted.contains("\"totalTokens\":99"));
    }
}
