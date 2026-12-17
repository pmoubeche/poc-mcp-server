package org.example.poc.security;

import static org.springframework.security.authorization.AuthenticatedAuthorizationManager.authenticated;
import static org.springframework.security.web.access.IpAddressAuthorizationManager.hasIpAddress;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.IpAddressMatcher;

/**
 * Sécurité HTTP, en trois chaînes testées dans l'ordre :
 * <ol>
 *   <li>serveur d'autorisation OAuth ({@link AuthorizationServerConfig}) ;</li>
 *   <li>serveur MCP, qui exige un jeton ({@code org.example.poc.mcp.McpSecurityConfig}) ;</li>
 *   <li>le reste, ci-dessous : l'API du chat, la page de connexion et la déconnexion.</li>
 * </ol>
 * Les droits métier (qui peut créer, modifier, supprimer) ne sont pas ici mais dans les services
 * ({@link EventPermissions}, {@code @PreAuthorize}), d'où {@link EnableMethodSecurity}.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(PocSecurityProperties.class)
class WebSecurityConfig {

    /** Boucle locale et plages privées (RFC 1918), d'où viennent le front en développement et le réseau local. */
    private static final List<String> LOCAL_NETWORK =
            List.of("127.0.0.0/8", "::1", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16");

    @Bean
    @Order(3)
    SecurityFilterChain applicationSecurityFilterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        // L'API de l'application reste réservée au réseau local : derrière ngrok ou un proxy, l'adresse
                        // vue est celle du client (X-Forwarded-For). Seuls /mcp, OAuth et /login sont faits pour
                        // être joints depuis Internet.
                        .requestMatchers(HttpMethod.GET, "/api/events").access(localNetworkOnly())
                        .requestMatchers("/api/**").access(AuthorizationManagers.allOf(localNetworkOnly(), authenticated()))
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                // Sur l'API : 401 en local (le front propose de se connecter), 403 depuis Internet. Jamais de
                // redirection vers /login, que le JavaScript ne saurait pas suivre.
                .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                        apiEntryPoint(), PathPatternRequestMatcher.withDefaults().matcher("/api/**")))
                // Session par cookie, donc protection CSRF : le jeton est posé dans le cookie XSRF-TOKEN et Angular
                // le renvoie de lui-même dans l'en-tête X-XSRF-TOKEN (HttpClient, requêtes relatives).
                .csrf(csrf -> csrf.spa())
                // Page de connexion de Spring Security, commune au chat et au serveur d'autorisation MCP.
                // Après connexion, retour à la page demandée, ou à la racine (le front, via le proxy d'ng serve).
                // MOCK-CIBLE:spring-session — RIEN À CHANGER ici avec Spring Session JDBC : formLogin, logout (qui
                // supprime alors la ligne SPRING_SESSION) et CSRF restent identiques. Bloc principal : backend/src/main/java/org/example/poc/security/AccountsConfig.java
                // MOCK-CIBLE:comptes — option B seulement (fournisseur d'identité) : remplacer formLogin par
                // oauth2Login. Bloc principal : backend/src/main/java/org/example/poc/security/AccountsConfig.java
                .formLogin(Customizer.withDefaults())
                // POST /logout depuis le front : réponse 204, sans redirection.
                .logout(logout -> logout.logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT)));
        return http.build();
    }

    @SuppressWarnings("unchecked")
    private static AuthorizationManager<RequestAuthorizationContext> localNetworkOnly() {
        return AuthorizationManagers.anyOf(LOCAL_NETWORK.stream()
                .map(range -> hasIpAddress(range))
                .toArray(AuthorizationManager[]::new));
    }

    private static AuthenticationEntryPoint apiEntryPoint() {
        List<IpAddressMatcher> local = LOCAL_NETWORK.stream().map(IpAddressMatcher::new).toList();
        return (request, response, exception) -> response.sendError(
                isFrom(local, request) ? HttpStatus.UNAUTHORIZED.value() : HttpStatus.FORBIDDEN.value());
    }

    private static boolean isFrom(List<IpAddressMatcher> ranges, HttpServletRequest request) {
        return ranges.stream().anyMatch(range -> range.matches(request));
    }
}
