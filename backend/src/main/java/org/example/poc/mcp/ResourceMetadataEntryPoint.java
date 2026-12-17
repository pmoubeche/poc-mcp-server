package org.example.poc.mcp;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.util.UrlUtils;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Réponse 401 de {@code /mcp} : {@code WWW-Authenticate: Bearer [error=…, ]resource_metadata="…"}.
 * <p>
 * Le client MCP y lit l'adresse des métadonnées de la ressource (RFC 9728), puis celle du serveur
 * d'autorisation. On remplace le point d'entrée de mcp-server-security 0.1.15, qui écrit l'URL sans
 * guillemets (syntaxe HTTP invalide pour une URL) et perd le nom du paramètre quand le jeton est refusé.
 */
final class ResourceMetadataEntryPoint implements AuthenticationEntryPoint {

    private static final String METADATA_PATH = "/.well-known/oauth-protected-resource/mcp";

    private final AuthenticationEntryPoint delegate = new BearerTokenAuthenticationEntryPoint();

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException, ServletException {
        delegate.commence(request, response, authException);
        String header = response.getHeader(HttpHeaders.WWW_AUTHENTICATE);
        String challenge = (header == null ? "Bearer" : header)
                .replaceAll(",?\\s*resource_metadata=\"[^\"]*\"", "")
                .trim();
        String separator = challenge.equalsIgnoreCase("Bearer") ? " " : ", ";
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE,
                challenge + separator + "resource_metadata=\"" + metadataUrl(request) + "\"");
    }

    private static String metadataUrl(HttpServletRequest request) {
        return UriComponentsBuilder.fromUriString(UrlUtils.buildFullRequestUrl(request))
                .replacePath(request.getContextPath() + METADATA_PATH)
                .replaceQuery(null)
                .fragment(null)
                .toUriString();
    }
}
