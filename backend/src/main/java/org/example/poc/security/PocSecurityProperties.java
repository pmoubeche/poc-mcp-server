package org.example.poc.security;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Sécurité du POC : URL publique, contrôles Origin/Host du serveur MCP, OAuth et comptes de départ.
 *
 * @param publicUrl URL du back vue par les clients MCP : {@code http://localhost:8080} en local,
 *                  {@code https://…} derrière ngrok ou un reverse proxy
 * @param mcp       contrôles des en-têtes sur {@code /mcp}
 * @param oauth     serveur d'autorisation
 * @param accounts  comptes du chat et de la page de connexion, créés au premier démarrage
 */
@Validated
@ConfigurationProperties("poc")
public record PocSecurityProperties(@NotNull URI publicUrl, @Valid @NotNull Mcp mcp, @Valid @NotNull OAuth oauth,
                                    @Valid @NotNull Accounts accounts) {

    /**
     * @param allowedOrigins origines de navigateur acceptées ({@code :*} = tout port), contre le DNS rebinding
     * @param allowedHosts   valeurs acceptées pour l'en-tête Host ; l'hôte de {@code publicUrl} est ajouté d'office
     */
    public record Mcp(@NotEmpty List<String> allowedOrigins, @NotEmpty List<String> allowedHosts) {
    }

    /**
     * @param embeddedAuthorizationServer {@code true} : le back sert aussi de serveur d'autorisation ;
     *                                    {@code false} : serveur externe (Keycloak, Entra ID…) désigné par {@code issuer}
     * @param issuer                      émetteur des jetons (claim {@code iss}) et URL de découverte OAuth
     * @param allowedRedirectOrigins      origines de redirection acceptées à l'enregistrement dynamique d'un client
     *                                    ({@code :*} = tout port, {@code *.} = tout sous-domaine)
     * @param accessTokenTtl              durée de vie des jetons d'accès délivrés aux clients enregistrés
     * @param signingKeyPassword          chiffre la clé de signature des jetons en base ; vide : clé temporaire
     */
    public record OAuth(boolean embeddedAuthorizationServer, @NotBlank String issuer,
                        @NotEmpty List<String> allowedRedirectOrigins, @NotNull Duration accessTokenTtl,
                        String signingKeyPassword) {
    }

    /**
     * Comptes créés au démarrage s'ils manquent dans {@code app_user} (voir {@link AccountsConfig}) ;
     * les mots de passe viennent de backend/.env.
     *
     * @param userName      compte « utilisateur » : lit, et crée des événements
     * @param userPassword  son mot de passe, obligatoire tant que le compte n'existe pas
     * @param adminName     compte « administrateur » : peut aussi modifier et supprimer
     * @param adminPassword son mot de passe, obligatoire tant que le compte n'existe pas
     */
    public record Accounts(@NotBlank String userName, String userPassword,
                           @NotBlank String adminName, String adminPassword) {
    }

    /** Identifiant de la ressource protégée (RFC 8707), attendu dans le claim {@code aud} des jetons. */
    public String mcpResource() {
        return publicUrl.toString().replaceAll("/+$", "") + "/mcp";
    }

    /** Hôtes acceptés : ceux de la configuration, plus celui de l'URL publique (avec ou sans port). */
    public List<String> allowedHosts() {
        List<String> hosts = new ArrayList<>(mcp.allowedHosts());
        String host = publicUrl.getHost();
        if (host != null) {
            hosts.add(host);
            hosts.add(host + ":*");
        }
        return hosts.stream().distinct().toList();
    }
}
