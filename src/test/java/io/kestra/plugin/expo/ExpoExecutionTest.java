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
            var response = JacksonMapper.ofJson().writeValueAsBytes(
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
    @SuppressWarnings("unchecked")
    void shouldSendExecutionNotification() throws Exception {
        var runContext = runContextFactory.of();

        try (var mocked = Mockito.mockStatic(ExecutionService.class)) {
            mocked.when(() -> ExecutionService.executionMap(any(), any())).thenReturn(
                Map.of(
                    "duration", "PT1S",
                    "startDate", "2026-01-01T00:00:00Z",
                    "link", "http://localhost:8080/ui/executions/company.team/my-flow/exec-123",
                    "execution", Map.of(
                        "id", "exec-123",
                        "namespace", "company.team",
                        "flowId", "my-flow",
                        "state", Map.of("current", "FAILED"),
                        "taskRunList", List.of(Map.of("outputs", Map.of("secret", "x".repeat(5000))))
                    ),
                    "lastTask", Map.of("taskId", "failing-task", "outputs", Map.of("secret", "do-not-forward")),
                    "firstFailed", Map.of("taskId", "failing-task"),
                    "customMessage", "Check the prod runbook",
                    "customFields", Map.of("env", "prod")
                )
            );

            var task = ExpoExecution.builder()
                .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
                .endpoint(Property.ofValue(endpoint))
                .build();

            var output = task.run(runContext);

            assertThat(output.getOkCount()).isEqualTo(1);
            assertThat(output.getErrorCount()).isZero();
            assertThat(output.getTickets().getFirst().getId()).isEqualTo("exec-ticket-1");

            var sent = (Map<?, ?>) JacksonMapper.ofJson().readValue(capturedBody.get(), List.class).getFirst();
            assertThat(sent.get("to")).isEqualTo("ExponentPushToken[abc]");
            assertThat(sent.get("title")).isEqualTo("[Kestra] company.team.my-flow (FAILED)");
            assertThat(sent.get("body")).isEqualTo(
                "Execution exec-123 finished with state FAILED. Last task: failing-task\nCheck the prod runbook"
            );
            assertThat((Map<String, Object>) sent.get("data")).containsOnlyKeys("executionId", "namespace", "flowId", "state", "link", "env")
                .containsEntry("executionId", "exec-123")
                .containsEntry("namespace", "company.team")
                .containsEntry("flowId", "my-flow")
                .containsEntry("state", "FAILED")
                .containsEntry("env", "prod");
            assertThat(capturedBody.get()).doesNotContain("do-not-forward");
            assertThat(capturedBody.get().getBytes(StandardCharsets.UTF_8).length).isLessThan(4096);
        }
    }
}
