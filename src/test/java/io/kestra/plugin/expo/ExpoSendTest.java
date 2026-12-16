package io.kestra.plugin.expo;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

import com.sun.net.httpserver.HttpServer;

import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.executions.LogEntry;
import io.kestra.core.models.property.Property;
import io.kestra.core.queues.QueueFactoryInterface;
import io.kestra.core.queues.QueueInterface;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.serializers.JacksonMapper;
import io.kestra.core.utils.IdUtils;
import io.kestra.core.utils.TestsUtils;

import jakarta.inject.Inject;
import jakarta.inject.Named;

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
    private final AtomicReference<String> capturedBody = new AtomicReference<>();
    private final AtomicBoolean emptyBody = new AtomicBoolean(false);

    @Inject
    @Named(QueueFactoryInterface.WORKERTASKLOG_NAMED)
    private QueueInterface<LogEntry> logQueue;

    @BeforeEach
    void setUp() throws IOException {
        requestCount.set(0);
        emptyBody.set(false);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/push", exchange -> {
            requestCount.incrementAndGet();
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            var reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBody.set(reqBody);
            var batch = JacksonMapper.ofJson().readValue(reqBody, List.class);

            var tickets = new ArrayList<Map<String, Object>>();
            for (var i = 0; i < batch.size(); i++) {
                var message = (Map<?, ?>) batch.get(i);
                if (String.valueOf(message.get("to")).contains("invalid")) {
                    tickets.add(Map.of(
                        "status", "error",
                        "message", "The recipient device is not registered",
                        "details", Map.of("error", "DeviceNotRegistered")
                    ));
                } else {
                    tickets.add(Map.of("id", "ticket-" + i, "status", "ok"));
                }
            }
            var response = emptyBody.get() ? new byte[0] : JacksonMapper.ofJson().writeValueAsBytes(Map.of("data", tickets));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length == 0 ? -1 : response.length);
            if (response.length > 0) {
                exchange.getResponseBody().write(response);
            }
            exchange.close();
        });
        server.createContext("/unauthorized", exchange -> {
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.createContext("/rate-limited", exchange -> {
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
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
        var runContext = runContextFactory.of();
        var task = ExpoSend.builder()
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
        var runContext = runContextFactory.of();
        var task = ExpoSend.builder()
            .accessToken(Property.ofValue("expo-secret-token"))
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .title(Property.ofValue("Deploy"))
            .body(Property.ofValue("Release v1.0"))
            .data(Property.ofValue(Map.of("env", "prod")))
            .endpoint(Property.ofValue(endpoint))
            .build();

        var output = task.run(runContext);

        assertThat(output.getOkCount()).isEqualTo(1);
        assertThat(output.getErrorCount()).isZero();
        assertThat(output.getErrorTickets()).isEmpty();
        assertThat(capturedAuth.get()).isEqualTo("Bearer expo-secret-token");
        assertThat(requestCount.get()).isEqualTo(1);
    }

    @Test
    void shouldChunkBatchesOver100Messages() throws Exception {
        var runContext = runContextFactory.of();
        var tokens = new ArrayList<String>();
        for (var i = 0; i < 150; i++) {
            tokens.add("ExponentPushToken[token-" + i + "]");
        }

        var task = ExpoSend.builder()
            .to(Property.ofValue(tokens))
            .title(Property.ofValue("Batch"))
            .body(Property.ofValue("Chunked"))
            .endpoint(Property.ofValue(endpoint))
            .build();

        var output = task.run(runContext);

        assertThat(requestCount.get()).isEqualTo(2);
        assertThat(output.getOkCount()).isEqualTo(150);
        assertThat(output.getErrorTickets()).isEmpty();
    }

    @Test
    void shouldSerializePriorityInLowercase() throws Exception {
        var task = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .priority(Property.ofValue("HIGH"))
            .endpoint(Property.ofValue(endpoint))
            .build();

        task.run(runContextFactory.of());

        var sent = (Map<?, ?>) JacksonMapper.ofJson().readValue(capturedBody.get(), List.class).getFirst();
        assertThat(sent.get("priority")).isEqualTo("high");
    }

    @Test
    void shouldRenderPriorityFromString() throws Exception {
        var task = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .priority(Property.ofExpression("{{ 'NORMAL' }}"))
            .endpoint(Property.ofValue(endpoint))
            .build();

        task.run(runContextFactory.of());

        var sent = (Map<?, ?>) JacksonMapper.ofJson().readValue(capturedBody.get(), List.class).getFirst();
        assertThat(sent.get("priority")).isEqualTo("normal");
    }

    @Test
    void shouldCountErrorTicketsAndWarnWhenMixed() throws Exception {
        var logs = new CopyOnWriteArrayList<LogEntry>();
        TestsUtils.receive(logQueue, l -> logs.add(l.getLeft()));

        var task = ExpoSend.builder()
            .id(IdUtils.create())
            .type(ExpoSend.class.getName())
            .to(Property.ofValue(List.of("ExponentPushToken[good]", "ExponentPushToken[invalid]")))
            .endpoint(Property.ofValue(endpoint))
            .build();

        var output = task.run(TestsUtils.mockRunContext(runContextFactory, task, Map.of()));

        assertThat(output.getOkCount()).isEqualTo(1);
        assertThat(output.getErrorCount()).isEqualTo(1);
        assertThat(output.getErrorTickets()).hasSize(1);
        var errorTicket = output.getErrorTickets().getFirst();
        assertThat(errorTicket.getStatus()).isEqualTo("error");
        assertThat(errorTicket.getDetails()).containsEntry("error", "DeviceNotRegistered");

        Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
            assertThat(logs).anyMatch(l -> l.getLevel() == Level.WARN && l.getMessage().contains("DeviceNotRegistered"))
        );
    }

    @Test
    void shouldFailWhenAllTicketsAreInError() {
        var task = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[invalid1]", "ExponentPushToken[invalid2]")))
            .endpoint(Property.ofValue(endpoint))
            .build();

        assertThatThrownBy(() -> task.run(runContextFactory.of()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("error for all 2 push tickets")
            .hasMessageContaining("DeviceNotRegistered");
    }

    @Test
    void shouldFailOnEmptyResponseBody() {
        emptyBody.set(true);
        var task = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .endpoint(Property.ofValue(endpoint))
            .build();

        assertThatThrownBy(() -> task.run(runContextFactory.of()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Empty response from the Expo Push API");
    }

    @Test
    void shouldFailWithActionableMessageOnInvalidPriority() {
        var invalid = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .priority(Property.ofValue("URGENT"))
            .endpoint(Property.ofValue(endpoint))
            .build();

        assertThatThrownBy(() -> invalid.run(runContextFactory.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("URGENT")
            .hasMessageContaining("DEFAULT, NORMAL, HIGH");
    }

    @Test
    void shouldAcceptLowercasePriority() throws Exception {
        var task = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .priority(Property.ofValue("high"))
            .endpoint(Property.ofValue(endpoint))
            .build();

        task.run(runContextFactory.of());

        var sent = (Map<?, ?>) JacksonMapper.ofJson().readValue(capturedBody.get(), List.class).getFirst();
        assertThat(sent.get("priority")).isEqualTo("high");
    }

    @Test
    void shouldHintAtAccessTokenOnUnauthorized() {
        var task = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .endpoint(Property.ofValue(endpoint.replace("/push", "/unauthorized")))
            .build();

        assertThatThrownBy(() -> task.run(runContextFactory.of()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("HTTP 401")
            .hasMessageContaining("accessToken")
            .hasMessageContaining("Push Security");
    }

    @Test
    void shouldHintToRetryLaterWhenRateLimited() {
        var task = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .endpoint(Property.ofValue(endpoint.replace("/push", "/rate-limited")))
            .build();

        assertThatThrownBy(() -> task.run(runContextFactory.of()))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("HTTP 429")
            .hasMessageContaining("rate limited")
            .hasMessageContaining("retry later");
    }

    @Test
    void shouldMentionRequestTimeoutOnReadTimeout() {
        var task = ExpoSend.builder()
            .to(Property.ofValue(List.of("ExponentPushToken[abc]")))
            .endpoint(Property.ofValue(endpoint.replace("/push", "/slow")))
            .requestTimeout(Property.ofValue(Duration.ofSeconds(1)))
            .build();

        assertThatThrownBy(() -> task.run(runContextFactory.of()))
            .hasMessageContaining("PT1S")
            .hasMessageContaining("requestTimeout");
    }
}
