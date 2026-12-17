package org.example.poc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Le back démarré sur un vrai port HTTP, avec son serveur d'autorisation intégré.
 * <p>
 * Le port est choisi d'avance pour que l'URL publique (émetteur des jetons, ressource {@code /mcp})
 * corresponde exactement à l'adresse appelée par les tests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = {
        "spring.ai.model.chat=none",
        "poc.accounts.user-name=" + SecuredServerTestSupport.USER,
        "poc.accounts.user-password=" + SecuredServerTestSupport.PASSWORD,
        "poc.accounts.admin-password=" + SecuredServerTestSupport.PASSWORD})
@Import({SecuredServerTestSupport.UnusedChatModel.class, PostgresTestConfig.class})
public abstract class SecuredServerTestSupport {

    protected static final String USER = "demo";
    protected static final String PASSWORD = "mot-de-passe-de-test";
    protected static final int PORT = freePort();
    protected static final String BASE_URL = "http://localhost:" + PORT;
    protected static final String MCP_RESOURCE = BASE_URL + "/mcp";

    @DynamicPropertySource
    static void serverUrl(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> PORT);
        registry.add("poc.public-url", () -> BASE_URL);
    }

    /** Le chat de l'application ne sert pas ici, mais le contexte a besoin d'un modèle. */
    @TestConfiguration
    static class UnusedChatModel {
        @Bean
        ChatModel unusedChatModel() {
            return new ChatModel() {
                @Override
                public ChatResponse call(Prompt prompt) {
                    throw new UnsupportedOperationException("Pas de LLM dans ce test");
                }

                @Override
                public ChatOptions getOptions() {
                    return ToolCallingChatOptions.builder().build();
                }
            };
        }
    }

    @Autowired
    protected JWKSource<SecurityContext> jwkSource;

    /** Un jeton comme en délivre le serveur d'autorisation intégré, signé avec la clé donnée. */
    protected static String accessToken(JWKSource<SecurityContext> signingKeys, String audience) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(BASE_URL)
                .subject(USER)
                .audience(List.of(audience))
                .issuedAt(now)
                .expiresAt(now.plus(Duration.ofMinutes(5)))
                .build();
        return new NimbusJwtEncoder(signingKeys)
                .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
    }

    protected String validAccessToken() {
        return accessToken(jwkSource, MCP_RESOURCE);
    }

    /** Un client MCP (SDK Java) qui présente le jeton à chaque requête. */
    protected static McpSyncClient mcpClient(String accessToken) {
        McpSyncClient client = McpClient.sync(HttpClientStreamableHttpTransport.builder(BASE_URL)
                        .endpoint("/mcp")
                        .requestBuilder(HttpRequest.newBuilder().header("Authorization", "Bearer " + accessToken))
                        .build())
                .requestTimeout(Duration.ofSeconds(10))
                .build();
        client.initialize();
        return client;
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
