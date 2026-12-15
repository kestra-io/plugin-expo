package io.kestra.plugin.expo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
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
import io.kestra.core.models.executions.Execution;
import io.kestra.core.models.executions.TaskRun;
import io.kestra.core.models.executions.Variables;
import io.kestra.core.models.flows.State;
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

    /** Mirrors what ExecutionService#executionMap puts in the map: `execution` as a serialized map, `lastTask`/`firstFailed` as TaskRun. */
    private static Map<String, Object> realExecutionMap(Execution execution, String link) {
        var map = new HashMap<String, Object>();
        map.put("duration", "PT1S");
        map.put("link", link);
        map.put("execution", JacksonMapper.toMap(execution));
        var last = execution.getTaskRunList().getLast();
        map.put("firstFailed", State.Type.FAILED.equals(last.getState().getCurrent()) ? last : false);
        map.put("lastTask", last);
        return map;
    }

    private static TaskRun taskRun(String id, String taskId, State.Type state, String parentId) {
        return TaskRun.builder().id(id).taskId(taskId).state(new State(state)).parentTaskRunId(parentId)
            .outputs(Variables.inMemory(Map.of("secret", "do-not-forward"))).build();
    }

    private static Execution execution(State.Type state, TaskRun... taskRuns) {
        return Execution.builder()
            .id("exec-123").namespace("company.team").flowId("my-flow")
            .state(new State(state))
            .taskRunList(List.of(taskRuns))
            .build();
    }

    private Map<?, ?> run(Map<String, Object> executionMap) throws Exception {
        try (var mocked = Mockito.mockStatic(ExecutionService.class)) {
            mocked.when(() -> ExecutionService.executionMap(any(), any())).thenReturn(executionMap);
            var task = ExpoExecution.builder()
                .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
                .endpoint(Property.ofValue(endpoint))
                .build();
            task.run(runContextFactory.of());
        }
        return (Map<?, ?>) JacksonMapper.ofJson().readValue(capturedBody.get(), List.class).getFirst();
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldReportFailedTaskOfFailedExecution() throws Exception {
        var execution = execution(State.Type.FAILED,
            taskRun("1", "hello", State.Type.SUCCESS, null), taskRun("2", "boom", State.Type.FAILED, null));
        var executionMap = realExecutionMap(execution, "http://localhost:8080/ui/executions/company.team/my-flow/exec-123");
        executionMap.put("customMessage", "Check the prod runbook");
        executionMap.put("customFields", Map.of("env", "prod"));

        var sent = run(executionMap);

        assertThat(sent.get("title")).isEqualTo("[Kestra] company.team.my-flow (FAILED)");
        assertThat(sent.get("body")).isEqualTo(
            "Execution exec-123 finished with state FAILED. Failed task: boom\nCheck the prod runbook");
        assertThat((Map<String, Object>) sent.get("data")).containsOnlyKeys("executionId", "namespace", "flowId", "state", "link", "taskId", "env")
            .containsEntry("taskId", "boom")
            .containsEntry("state", "FAILED")
            .containsEntry("link", "http://localhost:8080/ui/executions/company.team/my-flow/exec-123");
        assertThat(capturedBody.get()).doesNotContain("do-not-forward");
        assertThat(capturedBody.get().getBytes(StandardCharsets.UTF_8).length).isLessThan(4096);
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldOmitLinkWhenNull() throws Exception {
        var execution = execution(State.Type.FAILED, taskRun("1", "boom", State.Type.FAILED, null));

        var sent = run(realExecutionMap(execution, null));

        assertThat((Map<String, Object>) sent.get("data")).doesNotContainKey("link");
        assertThat(capturedBody.get()).doesNotContain("\"null\"");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldReportFailedWhenRunningInErrorsBranch() throws Exception {
        // In an `errors` branch the execution is RUNNING, the failed task run is followed by the notification task itself.
        var execution = execution(State.Type.RUNNING,
            taskRun("1", "boom", State.Type.FAILED, null), taskRun("2", "send_alert", State.Type.RUNNING, null));

        var sent = run(realExecutionMap(execution, null));

        assertThat(sent.get("title")).isEqualTo("[Kestra] company.team.my-flow (FAILED)");
        assertThat(sent.get("body")).isEqualTo("Execution exec-123 finished with state FAILED. Failed task: boom");
        assertThat((Map<String, Object>) sent.get("data")).containsEntry("state", "FAILED").containsEntry("taskId", "boom");
    }

    @Test
    void shouldNotSayFinishedForRunningExecutionWithoutFailure() throws Exception {
        var execution = execution(State.Type.RUNNING, taskRun("1", "hello", State.Type.RUNNING, null));

        var sent = run(realExecutionMap(execution, null));

        assertThat(sent.get("body")).isEqualTo("Execution exec-123 is in state RUNNING.");
    }

    @Test
    void shouldPreferInnermostFailedTask() throws Exception {
        var execution = execution(State.Type.FAILED,
            taskRun("1", "group", State.Type.FAILED, null), taskRun("2", "child", State.Type.FAILED, "1"));

        var sent = run(realExecutionMap(execution, null));

        assertThat((String) sent.get("body")).contains("Failed task: child");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldDetectFailedTaskWithKestra2xShape() throws Exception {
        // 2.x: `execution` is a serialized ExecutionContext without taskRunList, firstFailed is a record.
        var executionMap = new HashMap<String, Object>();
        executionMap.put("execution", Map.of(
            "id", "exec-123", "namespace", "company.team", "flowId", "my-flow",
            "state", Map.of("current", "RUNNING"),
            "firstFailed", Map.of("taskId", "boom")));
        executionMap.put("firstFailed", Map.of("taskId", "boom"));
        executionMap.put("lastTask", Map.of("taskId", "send_alert"));

        var sent = run(executionMap);

        assertThat(sent.get("title")).isEqualTo("[Kestra] company.team.my-flow (FAILED)");
        assertThat(sent.get("body")).isEqualTo("Execution exec-123 finished with state FAILED. Failed task: boom");
        assertThat((Map<String, Object>) sent.get("data")).containsEntry("taskId", "boom");
    }

    @Test
    void shouldDetectFailedTaskFromTopLevelRecordOnly() throws Exception {
        record Task(String taskId) {
        }
        var executionMap = new HashMap<String, Object>();
        executionMap.put("execution", Map.of(
            "id", "exec-123", "namespace", "company.team", "flowId", "my-flow",
            "state", Map.of("current", "FAILED")));
        executionMap.put("firstFailed", new Task("boom"));

        var sent = run(executionMap);

        assertThat((String) sent.get("body")).contains("Failed task: boom");
    }
}
