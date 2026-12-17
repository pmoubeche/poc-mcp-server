package org.example.poc.security;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springaicommunity.mcp.security.authorizationserver.config.McpAuthorizationServerConfigurer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2ClientRegistration;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationProvider;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationValidator;
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository;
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

/**
 * Serveur d'autorisation OAuth 2.1 intégré au back, tel que l'attend la spécification MCP : métadonnées
 * (RFC 8414), enregistrement dynamique des clients (RFC 7591), code d'autorisation avec PKCE, audience issue
 * du paramètre {@code resource} (RFC 8707).
 * <p>
 * Pratique pour un POC exposé derrière une seule URL. L'utilisateur se connecte avec un des comptes de
 * {@link AccountsConfig}, sur la même page /login que le chat.
 * <p>
 * Tout est dans PostgreSQL (changeset 006) : clients enregistrés, autorisations et jetons émis, consentements,
 * clé de signature ({@link SigningKeyStore}). Un client MCP déjà connecté le reste après un redémarrage du back.
 * Pour confier les jetons au fournisseur d'identité de l'entreprise : POC_OAUTH_EMBEDDED=false et
 * POC_OAUTH_ISSUER dans backend/.env ; cette classe n'est alors plus chargée. Le fournisseur doit accepter
 * l'enregistrement dynamique des clients (RFC 7591) et le paramètre {@code resource} (RFC 8707).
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

    /** Clients enregistrés dynamiquement (RFC 7591) par les clients MCP. */
    @Bean
    RegisteredClientRepository registeredClientRepository(JdbcOperations jdbc) {
        return new JdbcRegisteredClientRepository(jdbc);
    }

    /** Autorisations en cours et jetons émis. */
    @Bean
    OAuth2AuthorizationService authorizationService(JdbcOperations jdbc, RegisteredClientRepository clients) {
        return new JdbcOAuth2AuthorizationService(jdbc, clients);
    }

    @Bean
    OAuth2AuthorizationConsentService authorizationConsentService(JdbcOperations jdbc,
                                                                  RegisteredClientRepository clients) {
        return new JdbcOAuth2AuthorizationConsentService(jdbc, clients);
    }

    /** Clé qui signe les jetons, publiée par /oauth2/jwks et utilisée par /mcp pour les vérifier. */
    @Bean
    JWKSource<SecurityContext> jwkSource(JdbcClient jdbc, PocSecurityProperties properties) {
        RSAKey key = new SigningKeyStore(jdbc, properties.oauth().signingKeyPassword()).loadOrCreate();
        return new ImmutableJWKSet<>(new JWKSet(key));
    }

    @Bean
    ExpiredAuthorizationsCleaner expiredAuthorizationsCleaner(JdbcClient jdbc) {
        return new ExpiredAuthorizationsCleaner(jdbc);
    }

    /** Supprime les autorisations dont tous les jetons ont expiré depuis plus d'un jour. */
    static class ExpiredAuthorizationsCleaner {
        private static final Logger log = LoggerFactory.getLogger(ExpiredAuthorizationsCleaner.class);
        private final JdbcClient jdbc;

        ExpiredAuthorizationsCleaner(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
        void purge() {
            int deleted = jdbc.sql("""
                            DELETE FROM oauth2_authorization
                            WHERE GREATEST(authorization_code_expires_at, access_token_expires_at, refresh_token_expires_at)
                                  < :before""")
                    .param("before", OffsetDateTime.now(ZoneOffset.UTC).minusDays(1))
                    .update();
            if (deleted > 0) {
                log.info("{} autorisation(s) OAuth expirée(s) supprimée(s)", deleted);
            }
        }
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
