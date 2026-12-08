package io.kestra.plugin.expo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContext;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.serializers.JacksonMapper;

import jakarta.inject.Inject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@KestraTest
class ExpoSendTest {
    @Inject
    private RunContextFactory runContextFactory;

    private HttpServer server;
    private String endpoint;
    private final AtomicInteger requestCount = new AtomicInteger(0);
    private final AtomicReference<String> capturedAuth = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        requestCount.set(0);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/push", exchange -> {
            requestCount.incrementAndGet();
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            List<?> batch = JacksonMapper.ofJson().readValue(reqBody, List.class);

            List<Map<String, String>> tickets = new ArrayList<>();
            for (int i = 0; i < batch.size(); i++) {
                tickets.add(Map.of("id", "ticket-" + i, "status", "ok"));
            }
            byte[] response = JacksonMapper.ofJson().writeValueAsBytes(Map.of("data", tickets));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        endpoint = "http://localhost:" + server.getAddress().getPort() + "/push";
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldThrowWhenNoRecipients() {
        RunContext runContext = runContextFactory.of();
        ExpoSend task = ExpoSend.builder()
            .to(Property.ofValue(List.of()))
            .title(Property.ofValue("Hello"))
            .endpoint(Property.ofValue(endpoint))
            .build();

        assertThatThrownBy(() -> task.run(runContext))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("At least one recipient");
    }

    @Test
    void shouldSendSingleNotificationWithAccessToken() throws Exception {
        RunContext runContext = runContextFactory.of();
        ExpoSend task = ExpoSend.builder()
            .accessToken(Property.ofValue("expo-secret-token"))
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .title(Property.ofValue("Deploy"))
            .body(Property.ofValue("Release v1.0"))
            .data(Property.ofValue(Map.of("env", "prod")))
            .endpoint(Property.ofValue(endpoint))
            .build();

        ExpoSend.Output output = task.run(runContext);

        assertThat(output.getStatusCode()).isEqualTo(200);
        assertThat(output.getTicketCount()).isEqualTo(1);
        assertThat(output.getTickets()).hasSize(1);
        assertThat(output.getTickets().get(0).getStatus()).isEqualTo("ok");
        assertThat(capturedAuth.get()).isEqualTo("Bearer expo-secret-token");
        assertThat(requestCount.get()).isEqualTo(1);
    }

    @Test
    void shouldChunkBatchesOver100Messages() throws Exception {
        RunContext runContext = runContextFactory.of();
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            tokens.add("ExponentPushToken[token-" + i + "]");
        }

        ExpoSend task = ExpoSend.builder()
            .to(Property.ofValue(tokens))
            .title(Property.ofValue("Batch"))
            .body(Property.ofValue("Chunked"))
            .endpoint(Property.ofValue(endpoint))
            .build();

        ExpoSend.Output output = task.run(runContext);

        assertThat(requestCount.get()).isEqualTo(2);
        assertThat(output.getTicketCount()).isEqualTo(150);
        assertThat(output.getTickets()).hasSize(150);
    }
}
