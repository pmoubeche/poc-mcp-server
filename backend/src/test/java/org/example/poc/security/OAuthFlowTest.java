package org.example.poc.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.example.poc.SecuredServerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Le parcours complet d'un client MCP comme Claude, ChatGPT ou Le Chat : découverte, enregistrement dynamique,
 * connexion de l'utilisateur, code d'autorisation avec PKCE, jeton, puis appel de {@code /mcp}.
 */
class OAuthFlowTest extends SecuredServerTestSupport {

    private static final String CALLBACK = "http://localhost:6274/oauth/callback";

    HttpClient http;
    CookieManager cookies;

    @BeforeEach
    void browser() {
        // Un « navigateur » : garde le cookie de session, ne suit pas les redirections pour pouvoir les vérifier.
        cookies = new CookieManager();
        http = HttpClient.newBuilder()
                .cookieHandler(cookies)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @AfterEach
    void close() {
        http.close();
    }

    @Test
    void mcpClientGetsATokenThroughRegistrationLoginAndPkce() throws Exception {
        // 1. Découverte : /mcp renvoie vers ses métadonnées, qui renvoient vers le serveur d'autorisation.
        String serverMetadata = get(BASE_URL + "/.well-known/oauth-authorization-server", "application/json").body();
        assertThat(field(serverMetadata, "registration_endpoint")).isEqualTo(BASE_URL + "/oauth2/register");
        assertThat(serverMetadata).contains("\"S256\"");

        // 2. Enregistrement dynamique (RFC 7591), sans compte préalable.
        HttpResponse<String> registration = postJson(BASE_URL + "/oauth2/register", """
                {"client_name":"Client MCP de test","redirect_uris":["%s"],
                 "grant_types":["authorization_code"],"response_types":["code"],
                 "token_endpoint_auth_method":"none"}""".formatted(CALLBACK));
        assertThat(registration.statusCode()).isEqualTo(201);
        String clientId = field(registration.body(), "client_id");

        // 3. Demande d'autorisation avec PKCE : l'utilisateur n'est pas connecté, il passe par /login.
        String verifier = randomUrlSafe();
        String challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        String authorize = BASE_URL + "/oauth2/authorize?" + form(Map.of(
                "response_type", "code",
                "client_id", clientId,
                "redirect_uri", CALLBACK,
                "code_challenge", challenge,
                "code_challenge_method", "S256",
                "state", "etat-123",
                "resource", MCP_RESOURCE));
        HttpResponse<String> unauthenticated = get(authorize, "text/html");
        assertThat(unauthenticated.statusCode()).isEqualTo(302);
        assertThat(location(unauthenticated).getPath()).isEqualTo("/login");

        // 4. Connexion avec le compte de démonstration, puis retour sur la demande d'autorisation.
        HttpResponse<String> login = login(PASSWORD);
        assertThat(login.statusCode()).isEqualTo(302);
        HttpResponse<String> authorized = get(location(login).toString(), "text/html");
        assertThat(authorized.statusCode()).isEqualTo(302);
        URI callback = location(authorized);
        assertThat(callback.toString()).startsWith(CALLBACK);
        Map<String, String> callbackParams = query(callback);
        assertThat(callbackParams).containsEntry("state", "etat-123");

        // 5. Échange du code contre un jeton, avec le secret PKCE.
        HttpResponse<String> token = postForm(BASE_URL + "/oauth2/token", Map.of(
                "grant_type", "authorization_code",
                "code", callbackParams.get("code"),
                "redirect_uri", CALLBACK,
                "client_id", clientId,
                "code_verifier", verifier,
                "resource", MCP_RESOURCE));
        assertThat(token.statusCode()).isEqualTo(200);
        String accessToken = field(token.body(), "access_token");
        String claims = new String(Base64.getUrlDecoder().decode(accessToken.split("\\.")[1]), StandardCharsets.UTF_8);
        assertThat(claims).contains("\"iss\":\"" + BASE_URL + "\"", MCP_RESOURCE, "\"sub\":\"" + USER + "\"");
        // Durée de vie portée à 1 h (POC_OAUTH_ACCESS_TOKEN_TTL) au lieu des 5 min par défaut.
        Matcher expiresIn = Pattern.compile("\"expires_in\"\\s*:\\s*(\\d+)").matcher(token.body());
        assertThat(expiresIn.find()).isTrue();
        assertThat(Integer.parseInt(expiresIn.group(1))).isBetween(3500, 3600);

        // 6. Le client MCP appelle /mcp avec ce jeton.
        McpSyncClient client = mcpClient(accessToken);
        try {
            assertThat(client.listTools().tools()).extracting(Tool::name).containsExactly("searchEvents");
        } finally {
            client.closeGracefully();
        }
    }

    @Test
    void refusesAClientThatRedirectsToAnUnknownSite() throws Exception {
        HttpResponse<String> registration = postJson(BASE_URL + "/oauth2/register", """
                {"client_name":"Client piégé","redirect_uris":["https://site-malveillant.example/callback"],
                 "grant_types":["authorization_code"],"response_types":["code"],
                 "token_endpoint_auth_method":"none"}""");

        assertThat(registration.statusCode()).isEqualTo(400);
        assertThat(registration.body()).contains("invalid_redirect_uri");
    }

    @Test
    void refusesAWrongPassword() throws Exception {
        HttpResponse<String> login = login("mauvais-mot-de-passe");

        assertThat(login.statusCode()).isEqualTo(302);
        assertThat(location(login).getQuery()).isEqualTo("error");
    }

    @Test
    void theChatApiNeedsALoginAndTheCsrfToken() throws Exception {
        String cancelUrl = BASE_URL + "/api/assistant/actions/" + UUID.randomUUID() + "/cancel";
        String cancelBody = "{\"conversationId\":\"" + UUID.randomUUID() + "\"}";

        // La liste des événements reste lisible sans compte ; le chat, non : 401, sans redirection.
        assertThat(get(BASE_URL + "/api/events", "application/json").statusCode()).isEqualTo(200);
        assertThat(get(BASE_URL + "/api/me", "application/json").statusCode()).isEqualTo(401);
        // Un POST anonyme est arrêté plus tôt encore, par le contrôle CSRF (403).
        assertThat(postJson(cancelUrl, cancelBody, null).statusCode()).isEqualTo(403);

        // Connecté : /api/me donne le nom et les droits, et pose le cookie XSRF-TOKEN.
        assertThat(login(PASSWORD).statusCode()).isEqualTo(302);
        HttpResponse<String> me = get(BASE_URL + "/api/me", "application/json");
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.body()).contains("\"name\":\"" + USER + "\"", "créer").doesNotContain("supprimer");
        String xsrf = cookies.getCookieStore().getCookies().stream()
                .filter(cookie -> cookie.getName().equals("XSRF-TOKEN"))
                .findFirst().orElseThrow().getValue();

        // Session par cookie : sans le jeton CSRF, un POST est refusé (une autre page ne peut pas l'envoyer).
        assertThat(postJson(cancelUrl, cancelBody, null).statusCode()).isEqualTo(403);
        // Avec le jeton, comme le fait Angular : la réponse métier habituelle (action inconnue, 409).
        assertThat(postJson(cancelUrl, cancelBody, xsrf).statusCode()).isEqualTo(409);

        // Déconnexion depuis le front : 204, puis plus d'accès au chat.
        HttpResponse<String> logout = http.send(HttpRequest.newBuilder(URI.create(BASE_URL + "/logout"))
                .header("X-XSRF-TOKEN", xsrf)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(logout.statusCode()).isEqualTo(204);
        assertThat(get(BASE_URL + "/api/me", "application/json").statusCode()).isEqualTo(401);
    }

    @Test
    void keepsTheChatApiOffTheInternet() throws Exception {
        // Requête relayée par ngrok (proxy local) pour un client sur Internet.
        HttpRequest fromInternet = HttpRequest.newBuilder(URI.create(BASE_URL + "/api/events"))
                .header("X-Forwarded-For", "203.0.113.7")
                .header("X-Forwarded-Proto", "https")
                .GET()
                .build();
        assertThat(http.send(fromInternet, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);

        // Le serveur MCP, lui, reste joignable, et annonce son adresse publique en https.
        HttpRequest mcpFromInternet = HttpRequest.newBuilder(URI.create(MCP_RESOURCE))
                .header("X-Forwarded-For", "203.0.113.7")
                .header("X-Forwarded-Proto", "https")
                .header("X-Forwarded-Host", "localhost")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<String> mcp = http.send(mcpFromInternet, HttpResponse.BodyHandlers.ofString());
        assertThat(mcp.statusCode()).isEqualTo(401);
        assertThat(mcp.headers().firstValue("WWW-Authenticate"))
                .hasValue("Bearer resource_metadata=\"https://localhost/.well-known/oauth-protected-resource/mcp\"");
    }

    private HttpResponse<String> login(String password) throws Exception {
        String page = get(BASE_URL + "/login", "text/html").body();
        Matcher csrf = Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(page);
        assertThat(csrf.find()).as("jeton CSRF de la page de connexion").isTrue();
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("username", USER);
        fields.put("password", password);
        fields.put("_csrf", csrf.group(1));
        return postForm(BASE_URL + "/login", fields);
    }

    private HttpResponse<String> get(String url, String accept) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).header("Accept", accept).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String url, String json) throws Exception {
        return postJson(url, json, null);
    }

    private HttpResponse<String> postJson(String url, String json, String xsrfToken) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (xsrfToken != null) {
            request.header("X-XSRF-TOKEN", xsrfToken);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postForm(String url, Map<String, String> fields) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form(fields)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static URI location(HttpResponse<String> response) {
        String location = response.headers().firstValue("Location").orElseThrow();
        return URI.create(BASE_URL + "/").resolve(location);
    }

    private static String form(Map<String, String> fields) {
        return fields.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static Map<String, String> query(URI uri) {
        return Arrays.stream(uri.getRawQuery().split("&"))
                .map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(p -> p[0], p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
    }

    private static String field(String json, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        assertThat(matcher.find()).as("champ %s dans %s", name, json).isTrue();
        return matcher.group(1);
    }

    private static String randomUrlSafe() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return base64Url(bytes);
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
