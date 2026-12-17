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
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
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
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.util.StringUtils;

/**
 * Serveur d'autorisation OAuth 2.1 intégré au back, tel que l'attend la spécification MCP : métadonnées
 * (RFC 8414), enregistrement dynamique des clients (RFC 7591), code d'autorisation avec PKCE, audience issue
 * du paramètre {@code resource} (RFC 8707).
 * <p>
 * Pratique pour un POC exposé derrière une seule URL. En production, on le remplace par le fournisseur
 * d'identité de l'entreprise : {@code POC_OAUTH_EMBEDDED=false} et {@code POC_OAUTH_ISSUER=https://…}.
 * <p>
 * Tout est en mémoire : clés de signature, clients enregistrés et autorisations sont perdus au redémarrage,
 * et les clients MCP doivent alors se reconnecter.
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

    /** Le compte qui se connecte sur /login quand un client MCP demande l'accès. */
    @Bean
    UserDetailsService demoUser(PocSecurityProperties properties) {
        var oauth = properties.oauth();
        if (!StringUtils.hasText(oauth.userPassword())) {
            throw new IllegalStateException("POC_OAUTH_PASSWORD est vide : renseignez-le dans backend/.env "
                    + "(compte de connexion du serveur d'autorisation intégré).");
        }
        PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        return new InMemoryUserDetailsManager(User.withUsername(oauth.userName())
                .password(encoder.encode(oauth.userPassword()))
                .roles("USER")
                .build());
    }

    /**
     * Clients enregistrés dynamiquement, en mémoire. Le dépôt ne peut pas démarrer vide : ce client témoin
     * n'a ni secret ni redirection, il ne peut rien obtenir.
     */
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
