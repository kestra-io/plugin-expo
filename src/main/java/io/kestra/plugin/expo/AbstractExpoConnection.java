package io.kestra.plugin.expo;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.kestra.core.exceptions.KestraRuntimeException;
import io.kestra.core.http.HttpRequest;
import io.kestra.core.http.client.HttpClient;
import io.kestra.core.http.client.configurations.HttpConfiguration;
import io.kestra.core.http.client.configurations.TimeoutConfiguration;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.runners.RunContext;
import io.kestra.core.serializers.JacksonMapper;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.*;
import lombok.experimental.SuperBuilder;

@SuperBuilder
@ToString
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
public abstract class AbstractExpoConnection extends Task {
    protected static final int MAX_BATCH_SIZE = 100;

    @Schema(
        title = "Expo Access Token",
        description = "Optional access token for Expo projects configured with Push Security."
    )
    @PluginProperty(group = "connection", secret = true)
    @ToString.Exclude
    protected Property<String> accessToken;

    @Schema(
        title = "Expo Push Endpoint",
        description = "Expo Push API endpoint URL. Defaults to `https://exp.host/--/api/v2/push/send`."
    )
    @PluginProperty(group = "connection")
    @Builder.Default
    protected Property<String> endpoint = Property.ofValue("https://exp.host/--/api/v2/push/send");

    @Schema(
        title = "HTTP Request Timeout",
        description = "Maximum duration to wait for the push notification request to complete."
    )
    @PluginProperty(group = "connection")
    @Builder.Default
    protected Property<Duration> timeout = Property.ofValue(Duration.ofSeconds(30));

    @SuppressWarnings("unchecked")
    protected SendResult sendMessages(RunContext runContext, List<Map<String, Object>> messages) throws Exception {
        var rEndpoint = runContext.render(this.endpoint).as(String.class).orElse("https://exp.host/--/api/v2/push/send");
        var rAccessToken = runContext.render(this.accessToken).as(String.class).orElse(null);
        var rTimeout = runContext.render(this.timeout).as(Duration.class).orElse(Duration.ofSeconds(30));

        List<ExpoTicket> allTickets = new ArrayList<>();
        int lastStatusCode = 200;

        try (
            var client = new HttpClient(
                runContext,
                HttpConfiguration.builder()
                    .timeout(TimeoutConfiguration.builder().readIdleTimeout(Property.ofValue(rTimeout)).build())
                    .build()
            )
        ) {
            for (int i = 0; i < messages.size(); i += MAX_BATCH_SIZE) {
                List<Map<String, Object>> batch = messages.subList(i, Math.min(i + MAX_BATCH_SIZE, messages.size()));

                var requestBuilder = HttpRequest.builder()
                    .uri(new URI(rEndpoint))
                    .method("POST")
                    .addHeader("Accept", "application/json")
                    .addHeader("Content-Type", "application/json")
                    .body(HttpRequest.JsonRequestBody.builder().content(batch).build());

                if (rAccessToken != null && !rAccessToken.isBlank()) {
                    requestBuilder.addHeader("Authorization", "Bearer " + rAccessToken);
                }

                var response = client.request(requestBuilder.build(), String.class);
                lastStatusCode = response.getStatus().getCode();
                if (lastStatusCode < 200 || lastStatusCode >= 300) {
                    throw new KestraRuntimeException("Expo Push API returned HTTP " + lastStatusCode + ": " + response.getBody());
                }

                var responseMap = JacksonMapper.toMap(response.getBody());
                Object dataObj = responseMap.get("data");
                if (dataObj instanceof List<?> dataList) {
                    for (Object item : dataList) {
                        if (item instanceof Map<?, ?> ticketMap) {
                            allTickets.add(
                                ExpoTicket.builder()
                                    .id(ticketMap.get("id") != null ? String.valueOf(ticketMap.get("id")) : null)
                                    .status(ticketMap.get("status") != null ? String.valueOf(ticketMap.get("status")) : null)
                                    .message(ticketMap.get("message") != null ? String.valueOf(ticketMap.get("message")) : null)
                                    .build()
                            );
                        }
                    }
                }
            }
        }

        return new SendResult(allTickets, lastStatusCode);
    }

    protected record SendResult(List<ExpoTicket> tickets, int statusCode) {
    }

    @Builder
    @Getter
    public static class ExpoTicket {
        @Schema(title = "Expo push ticket ID")
        private final String id;

        @Schema(title = "Ticket status (`ok` or `error`)")
        private final String status;

        @Schema(title = "Error message if status is `error`")
        private final String message;
    }
}
