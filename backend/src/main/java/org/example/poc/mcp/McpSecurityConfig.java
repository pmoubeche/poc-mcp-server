package org.example.poc.mcp;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.example.poc.security.PocSecurityProperties;
import org.springaicommunity.mcp.security.server.config.McpServerOAuth2Configurer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

/**
 * {@code /mcp} en « resource server » OAuth 2.1, comme le demande la spécification MCP :
 * <ul>
 *   <li>sans jeton valide : 401 avec {@code WWW-Authenticate: Bearer resource_metadata="…"}, qui indique au
 *       client où trouver le serveur d'autorisation ;</li>
 *   <li>métadonnées de la ressource protégée (RFC 9728) sur {@code /.well-known/oauth-protected-resource/mcp} ;</li>
 *   <li>jeton JWT vérifié : signature, émetteur, expiration et audience ({@code aud} = URL de {@code /mcp}) ;</li>
 *   <li>en-têtes Origin et Host contrôlés avant tout, contre le DNS rebinding (403 et 421).</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class McpSecurityConfig {

    @Bean
    @Order(2)
    SecurityFilterChain mcpSecurityFilterChain(HttpSecurity http, PocSecurityProperties properties,
                                               ObjectProvider<JWKSource<SecurityContext>> jwkSource) throws Exception {
        var oauth = properties.oauth();
        return http
                .securityMatcher("/mcp", "/mcp/**",
                        "/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                // Jeton Bearer, sans cookie ni session : pas de CSRF possible.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .with(McpServerOAuth2Configurer.mcpServerOAuth2(), mcp -> {
                    mcp.authorizationServer(oauth.issuer());
                    mcp.resourceName("Catalogue d'événements (POC)");
                    mcp.validateAudienceClaim(true);
                    mcp.oauth2ResourceServer(resourceServer ->
                            resourceServer.authenticationEntryPoint(new ResourceMetadataEntryPoint()));
                    if (oauth.embeddedAuthorizationServer()) {
                        // Serveur intégré : on vérifie avec sa clé, sans appel HTTP à soi-même.
                        mcp.jwtDecoder(localDecoder(jwkSource.getObject(), oauth.issuer()));
                    }
                    // Sinon, découverte de l'émetteur externe au premier jeton (clés JWKS, contrôle de « iss »).
                    mcp.allowedOrigins(properties.mcp().allowedOrigins());
                    mcp.allowedHosts(properties.allowedHosts());
                })
                .build();
    }

    private static JwtDecoder localDecoder(JWKSource<SecurityContext> jwkSource, String issuer) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(jwkSource).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        return decoder;
    }
}
