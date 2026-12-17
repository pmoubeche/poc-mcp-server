package org.example.poc.security;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationContext;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientRegistrationAuthenticationToken;

/**
 * Enregistrement dynamique des clients (DCR) : n'accepte que des redirections vers des origines connues.
 * <p>
 * L'enregistrement est ouvert à tous, comme l'attendent les clients MCP (Claude, ChatGPT, Le Chat…). Sans cette
 * liste, n'importe qui pourrait déclarer un client qui renvoie le code d'autorisation vers son propre site, puis
 * piéger un utilisateur déjà connecté.
 * <p>
 * Formats : {@code https://claude.ai} (origine exacte, port par défaut), {@code http://localhost:*} (tout port),
 * {@code https://*.mistral.ai} (tout sous-domaine).
 */
final class RedirectUriAllowlist implements Consumer<OAuth2ClientRegistrationAuthenticationContext> {

    private static final Logger log = LoggerFactory.getLogger(RedirectUriAllowlist.class);

    private final List<String> allowedOrigins;

    RedirectUriAllowlist(List<String> allowedOrigins) {
        this.allowedOrigins = List.copyOf(allowedOrigins);
    }

    @Override
    public void accept(OAuth2ClientRegistrationAuthenticationContext context) {
        OAuth2ClientRegistrationAuthenticationToken token = context.getAuthentication();
        List<String> redirectUris = token.getClientRegistration().getRedirectUris();
        if (redirectUris == null) {
            return;
        }
        for (String redirectUri : redirectUris) {
            if (!isAllowed(redirectUri)) {
                log.warn("Client OAuth refusé : redirection {} hors de la liste POC_OAUTH_REDIRECT_ORIGINS", redirectUri);
                throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_REDIRECT_URI,
                        "Redirection non autorisée : " + redirectUri, null));
            }
        }
    }

    boolean isAllowed(String redirectUri) {
        URI uri;
        try {
            uri = URI.create(redirectUri);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (uri.getScheme() == null || uri.getHost() == null) {
            return false;
        }
        return allowedOrigins.stream().anyMatch(pattern -> matches(pattern, uri));
    }

    private static boolean matches(String pattern, URI uri) {
        int separator = pattern.indexOf("://");
        if (separator < 0) {
            return false;
        }
        String scheme = pattern.substring(0, separator);
        String hostAndPort = pattern.substring(separator + 3);
        String host = hostAndPort;
        String port = null;
        int colon = hostAndPort.lastIndexOf(':');
        if (colon > 0) {
            host = hostAndPort.substring(0, colon);
            port = hostAndPort.substring(colon + 1);
        }
        if (!scheme.equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        String actualHost = uri.getHost().toLowerCase(Locale.ROOT);
        host = host.toLowerCase(Locale.ROOT);
        boolean hostMatches = host.startsWith("*.")
                ? actualHost.endsWith(host.substring(1)) && actualHost.length() > host.length() - 1
                : actualHost.equals(host);
        boolean portMatches = "*".equals(port) || (port == null ? uri.getPort() == -1 : port.equals(String.valueOf(uri.getPort())));
        return hostMatches && portMatches;
    }
}
