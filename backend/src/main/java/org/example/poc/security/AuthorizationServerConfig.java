package org.example.poc.security;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.springaicommunity.mcp.security.authorizationserver.config.McpAuthorizationServerConfigurer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.server.authorization.OAuth2ClientRegistration;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationValidator;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.converter.OAuth2ClientRegistrationRegisteredClientConverter;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;

/*
 * MOCK-CIBLE:oauth — Serveur d'autorisation OAuth intégré : clients, autorisations et clé de signature en mémoire
 *
 * AUJOURD'HUI    : ce serveur sert uniquement aux clients MCP externes (Claude, ChatGPT, Mistral…). Il garde en mémoire
 *                  les clients enregistrés dynamiquement (registeredClientRepository() ci-dessous), les autorisations et
 *                  jetons émis (OAuth2AuthorizationService par défaut) et la clé de signature des jetons (générée au
 *                  démarrage). Au redémarrage, les clients MCP doivent se réenregistrer et se reconnecter.
 * CIBLE          : DÉCISION HUMAINE entre l'option A et l'option B.
 *   Option A (recommandée) — le fournisseur d'identité de l'entreprise émet les jetons :
 *     backend/.env : POC_OAUTH_EMBEDDED=false et POC_OAUTH_ISSUER=https://… ; cette classe n'est alors plus chargée
 *     (@ConditionalOnProperty). Vérifier que le fournisseur accepte l'enregistrement dynamique des clients (RFC 7591)
 *     et le paramètre resource (RFC 8707), dont les clients MCP ont besoin.
 *   Option B — garder ce serveur, sur PostgreSQL (classes et scripts du jar
 *   org.springframework.security:spring-security-oauth2-authorization-server) :
 *     1. Créer backend/src/main/resources/db/migration/V6__oauth2.sql : copier ces 3 scripts du jar, en remplaçant
 *        le type blob par text (PostgreSQL) :
 *          org/springframework/security/oauth2/server/authorization/client/oauth2-registered-client-schema.sql
 *          org/springframework/security/oauth2/server/authorization/oauth2-authorization-schema.sql
 *          org/springframework/security/oauth2/server/authorization/oauth2-authorization-consent-schema.sql
 *     2. registeredClientRepository() → new JdbcRegisteredClientRepository(jdbcOperations), sans le client témoin.
 *     3. Nouveau bean OAuth2AuthorizationService → new JdbcOAuth2AuthorizationService(jdbcOperations, clients).
 *     4. Nouveau bean OAuth2AuthorizationConsentService → new JdbcOAuth2AuthorizationConsentService(jdbcOperations, clients).
 *     5. Nouveau bean JWKSource<SecurityContext> chargé depuis un keystore ou un coffre (chemin et mot de passe dans
 *        backend/.env), pour que les jetons restent valides après un redémarrage.
 * NE PAS CHANGER : le serveur MCP reste en lecture seule (seul outil : searchEvents) ; les redirections acceptées
 *                  restent filtrées par RedirectUriAllowlist ; l'audience des jetons reste la ressource /mcp.
 * VÉRIFIER       : ./mvnw test (OAuthFlowTest.mcpClientGetsATokenThroughRegistrationLoginAndPkce, McpServerTest).
 *                  Option B, à la main : redémarrer le back ; le jeton d'un client MCP déjà connecté reste accepté.
 * PLAN           : docs/migration-cible.md, étape 6.
 * QUAND C'EST FAIT : supprimer ce bloc et le renvoi « MOCK-CIBLE:oauth » de registeredClientRepository().
 */
/**
 * Serveur d'autorisation OAuth 2.1 intégré au back, tel que l'attend la spécification MCP : métadonnées
 * (RFC 8414), enregistrement dynamique des clients (RFC 7591), code d'autorisation avec PKCE, audience issue
 * du paramètre {@code resource} (RFC 8707).
 * <p>
 * Pratique pour un POC exposé derrière une seule URL. L'utilisateur se connecte avec un des comptes de
 * {@link AccountsConfig}, sur la même page /login que le chat. Simulé en mémoire : voir le bloc MOCK-CIBLE ci-dessus.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "poc.oauth.embedded-authorization-server", havingValue = "true", matchIfMissing = true)
class AuthorizationServerConfig {

    /** Points d'entrée OAuth : /oauth2/authorize, /oauth2/token, /oauth2/register, /oauth2/jwks, métadonnées. */
    @Bean
    @Order(1)
    SecurityFilterChain authorizationServerSecurityFilterChain(HttpSecurity http, PocSecurityProperties properties)
            throws Exception {
        var oauth = properties.oauth();
        var redirectAllowlist = new RedirectUriAllowlist(oauth.allowedRedirectOrigins());
        return http
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .with(McpAuthorizationServerConfigurer.mcpAuthorizationServer(), mcp -> {
                    mcp.dynamicClientRegistrationValidator(
                            new OAuth2ClientRegistrationAuthenticationValidator().andThen(redirectAllowlist));
                    mcp.authorizationServer(authorizationServer -> {
                        http.securityMatcher(new OrRequestMatcher(authorizationServer.getEndpointsMatcher(),
                                PathPatternRequestMatcher.withDefaults().matcher("/.well-known/openid-configuration")));
                        authorizationServer.clientRegistrationEndpoint(registration -> registration
                                .authenticationProviders(providers -> providers.forEach(provider -> {
                                    if (provider instanceof OAuth2ClientRegistrationAuthenticationProvider dcr) {
                                        dcr.setRegisteredClientConverter(withAccessTokenTtl(oauth.accessTokenTtl()));
                                    }
                                })));
                    });
                })
                // Un navigateur non connecté est envoyé vers la page de connexion ; un client OAuth reçoit une erreur.
                .exceptionHandling(exceptions -> exceptions.defaultAuthenticationEntryPointFor(
                        new LoginUrlAuthenticationEntryPoint("/login"), htmlRequests()))
                .build();
    }

    /**
     * Clients enregistrés dynamiquement, en mémoire. Le dépôt ne peut pas démarrer vide : ce client témoin
     * n'a ni secret ni redirection, il ne peut rien obtenir.
     */
    // MOCK-CIBLE:oauth — option B : remplacer par new JdbcRegisteredClientRepository(jdbcOperations), sans le client
    // témoin. Bloc principal : en tête de ce fichier (backend/src/main/java/org/example/poc/security/AuthorizationServerConfig.java)
    @Bean
    RegisteredClientRepository registeredClientRepository() {
        RegisteredClient placeholder = RegisteredClient.withId("placeholder")
                .clientId("placeholder")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .build();
        return new InMemoryRegisteredClientRepository(placeholder);
    }

    /**
     * Audience par défaut : un client qui n'envoie pas le paramètre {@code resource} reçoit quand même un jeton
     * destiné à {@code /mcp}, la seule ressource que protège ce serveur.
     */
    @Bean
    OAuth2TokenCustomizer<JwtEncodingContext> defaultMcpAudience(PocSecurityProperties properties) {
        return context -> {
            if (OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())
                    && context.getAuthorizationGrant() instanceof OAuth2AuthorizationGrantAuthenticationToken grant
                    && grant.getAdditionalParameters().get("resource") == null) {
                context.getClaims().audience(List.of(properties.mcpResource()));
            }
        };
    }

    /** Par défaut, un jeton d'accès ne vit que 5 minutes ; les clients publics (PKCE) n'ont pas de jeton de rafraîchissement. */
    private static Converter<OAuth2ClientRegistration, RegisteredClient> withAccessTokenTtl(Duration ttl) {
        var defaults = new OAuth2ClientRegistrationRegisteredClientConverter();
        return registration -> {
            RegisteredClient client = defaults.convert(registration);
            return RegisteredClient.from(client)
                    .tokenSettings(TokenSettings.withSettings(client.getTokenSettings().getSettings())
                            .accessTokenTimeToLive(ttl)
                            .build())
                    .build();
        };
    }

    private static MediaTypeRequestMatcher htmlRequests() {
        var matcher = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
        matcher.setIgnoredMediaTypes(Set.of(MediaType.ALL));
        return matcher;
    }
}
