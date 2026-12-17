package org.example.poc.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class RedirectUriAllowlistTest {

    private final RedirectUriAllowlist allowlist = new RedirectUriAllowlist(List.of(
            "http://localhost:*", "https://claude.ai", "https://*.mistral.ai"));

    @Test
    void acceptsKnownOrigins() {
        assertThat(allowlist.isAllowed("http://localhost:6274/oauth/callback")).isTrue();
        assertThat(allowlist.isAllowed("http://localhost:53120/callback")).isTrue();
        assertThat(allowlist.isAllowed("https://claude.ai/api/mcp/auth_callback")).isTrue();
        assertThat(allowlist.isAllowed("https://console.mistral.ai/oauth/callback")).isTrue();
    }

    @Test
    void refusesEverythingElse() {
        assertThat(allowlist.isAllowed("https://site-malveillant.example/callback")).isFalse();
        // Mêmes noms, autre schéma, autre port ou faux sous-domaine.
        assertThat(allowlist.isAllowed("http://claude.ai/api/mcp/auth_callback")).isFalse();
        assertThat(allowlist.isAllowed("https://claude.ai:8443/callback")).isFalse();
        assertThat(allowlist.isAllowed("https://mistral.ai.site-malveillant.example/callback")).isFalse();
        assertThat(allowlist.isAllowed("https://faux-mistral.ai/callback")).isFalse();
        // L'hôte réel est après le « @ ».
        assertThat(allowlist.isAllowed("https://claude.ai@site-malveillant.example/callback")).isFalse();
        assertThat(allowlist.isAllowed("pas une url")).isFalse();
    }
}
