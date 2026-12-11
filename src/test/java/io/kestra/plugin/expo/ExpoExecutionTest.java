package io.kestra.plugin.expo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.sun.net.httpserver.HttpServer;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.plugins.notifications.ExecutionService;
import io.kestra.core.runners.RunContext;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.serializers.JacksonMapper;

import jakarta.inject.Inject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

@KestraTest
class ExpoExecutionTest {
    @Inject
    private RunContextFactory runContextFactory;

    private HttpServer server;
    private String endpoint;
    private final AtomicReference<String> capturedBody = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/push", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = JacksonMapper.ofJson().writeValueAsBytes(
                Map.of("data", List.of(Map.of("id", "exec-ticket-1", "status", "ok")))
            );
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
    void shouldSendExecutionNotification() throws Exception {
        RunContext runContext = runContextFactory.of();

        try (MockedStatic<ExecutionService> mocked = Mockito.mockStatic(ExecutionService.class)) {
            mocked.when(() -> ExecutionService.executionMap(any(), any())).thenReturn(
                Map.of(
                    "executionId", "exec-123",
                    "flow", "my-flow",
                    "namespace", "company.team",
                    "state", "FAILED",
                    "task", "failing-task"
                )
            );

            ExpoExecution task = ExpoExecution.builder()
                .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
                .endpoint(Property.ofValue(endpoint))
                .build();

            ExpoSend.Output output = task.run(runContext);

            assertThat(output.getTicketCount()).isEqualTo(1);
            assertThat(output.getTickets().get(0).getId()).isEqualTo("exec-ticket-1");
            assertThat(capturedBody.get()).contains("ExponentPushToken[abc]");
            assertThat(capturedBody.get()).contains("my-flow");
            assertThat(capturedBody.get()).contains("failing-task");
        }
    }
}
