package org.example.poc.security;

import static org.springframework.security.web.access.IpAddressAuthorizationManager.hasIpAddress;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * Sécurité HTTP, en trois chaînes testées dans l'ordre :
 * <ol>
 *   <li>serveur d'autorisation OAuth ({@link AuthorizationServerConfig}) ;</li>
 *   <li>serveur MCP, qui exige un jeton ({@code org.example.poc.mcp.McpSecurityConfig}) ;</li>
 *   <li>le reste, ci-dessous : l'API du chat et la page de connexion.</li>
 * </ol>
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(PocSecurityProperties.class)
class WebSecurityConfig {

    @Bean
    @Order(3)
    SecurityFilterChain applicationSecurityFilterChain(HttpSecurity http, PocSecurityProperties properties)
            throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        // Le chat de l'appli reste sans compte (POC), donc réservé au réseau local : derrière ngrok
                        // ou un proxy, l'adresse vue est celle du client (X-Forwarded-For) et l'API répond 403.
                        // Seuls /mcp, OAuth et /login sont faits pour être joints depuis Internet.
                        .requestMatchers("/api/**").access(localNetworkOnly())
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                // Refus sur l'API : 403 en JSON, pas de redirection vers la page de connexion.
                .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.FORBIDDEN),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/**")))
                // API JSON sans cookie d'authentification : la protection CSRF n'a rien à protéger.
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/**"));
        if (properties.oauth().embeddedAuthorizationServer()) {
            // Page /login du serveur d'autorisation intégré.
            http.formLogin(Customizer.withDefaults());
        }
        return http.build();
    }

    /** Boucle locale et plages privées (RFC 1918), d'où viennent le front en développement et le réseau local. */
    private static AuthorizationManager<RequestAuthorizationContext> localNetworkOnly() {
        return AuthorizationManagers.anyOf(
                hasIpAddress("127.0.0.0/8"),
                hasIpAddress("::1"),
                hasIpAddress("10.0.0.0/8"),
                hasIpAddress("172.16.0.0/12"),
                hasIpAddress("192.168.0.0/16"));
    }
}
