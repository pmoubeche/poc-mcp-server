package org.example.poc.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Map;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.example.poc.SecuredServerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Le serveur MCP vu par un vrai client MCP (SDK Java) muni d'un jeton OAuth. */
class McpServerTest extends SecuredServerTestSupport {

    McpSyncClient client;

    @BeforeEach
    void connect() {
        client = mcpClient(validAccessToken());
    }

    @AfterEach
    void disconnect() {
        client.closeGracefully();
    }

    private static String text(CallToolResult result) {
        return ((McpSchema.TextContent) result.content().getFirst()).text();
    }

    @Test
    void exposesOnlyTheReadOnlySearchTool() {
        var tools = client.listTools().tools();

        // Les outils de proposition (création, modification, suppression) restent réservés au chat.
        assertThat(tools).extracting(Tool::name).containsExactly("searchEvents");
        Tool search = tools.getFirst();
        assertThat(search.annotations().readOnlyHint()).isTrue();
        assertThat(search.annotations().destructiveHint()).isFalse();
        assertThat(search.description()).contains("yyyy-MM-dd", "Lecture seule");
    }

    @Test
    void searchesTheMockedServiceThroughMcp() {
        CallToolResult result = client.callTool(new CallToolRequest("searchEvents", Map.of("city", "nantes")));

        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(text(result)).contains("Katorza", "Le Ferrailleur").doesNotContain("Rennes", "Paris");
    }

    @Test
    void reportsInvalidArgumentsToTheModel() {
        CallToolResult result = client.callTool(new CallToolRequest("searchEvents", Map.of("dateFrom", "samedi")));

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).contains("format attendu yyyy-MM-dd");
    }

    @Test
    void rejectsRequestsWithoutAValidToken() throws Exception {
        HttpResponse<String> anonymous = postInitialize(null, null);
        assertThat(anonymous.statusCode()).isEqualTo(401);
        // Le client apprend où trouver le serveur d'autorisation (RFC 9728).
        assertThat(anonymous.headers().firstValue("WWW-Authenticate"))
                .hasValue("Bearer resource_metadata=\"" + BASE_URL + "/.well-known/oauth-protected-resource/mcp\"");

        String forAnotherServer = accessToken(jwkSource, "https://autre-serveur.example/mcp");
        HttpResponse<String> wrongAudience = postInitialize(forAnotherServer, null);
        assertThat(wrongAudience.statusCode()).isEqualTo(401);
        assertThat(wrongAudience.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(header -> assertThat(header)
                .startsWith("Bearer error=\"invalid_token\"")
                .endsWith(", resource_metadata=\"" + BASE_URL + "/.well-known/oauth-protected-resource/mcp\""));

        String signedByAnotherKey = accessToken(new ImmutableJWKSet<>(new JWKSet(otherRsaKey())), MCP_RESOURCE);
        assertThat(postInitialize(signedByAnotherKey, null).statusCode()).isEqualTo(401);

        assertThat(postInitialize("pas-un-jwt", null).statusCode()).isEqualTo(401);
    }

    @Test
    void publishesWhereToGetAToken() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL + "/.well-known/oauth-protected-resource/mcp"))
                .GET()
                .build();
        HttpResponse<String> response;
        try (HttpClient http = HttpClient.newHttpClient()) {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        }

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body().replace(" ", ""))
                .contains("\"resource\":\"" + MCP_RESOURCE + "\"")
                .contains("\"authorization_servers\":[\"" + BASE_URL + "\"]");
    }

    @Test
    void rejectsBrowserCallsFromAnotherOrigin() throws Exception {
        String token = validAccessToken();
        assertThat(postInitialize(token, "https://site-malveillant.example").statusCode()).isEqualTo(403);
        assertThat(postInitialize(token, "http://localhost:6274").statusCode()).isEqualTo(200);
    }

    private static HttpResponse<String> postInitialize(String token, String origin) throws Exception {
        String body = """
                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",
                "capabilities":{},"clientInfo":{"name":"test","version":"1"}}}""";
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(MCP_RESOURCE))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (origin != null) {
            request.header("Origin", origin);
        }
        try (HttpClient http = HttpClient.newHttpClient()) {
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static RSAKey otherRsaKey() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keyPair = generator.generateKeyPair();
        return new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                .privateKey((RSAPrivateKey) keyPair.getPrivate())
                .keyID("cle-inconnue")
                .build();
    }
}
