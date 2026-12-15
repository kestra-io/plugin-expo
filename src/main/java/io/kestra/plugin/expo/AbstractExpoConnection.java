package io.kestra.plugin.expo;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestra.core.http.HttpRequest;
import io.kestra.core.http.HttpResponse;
import io.kestra.core.http.client.HttpClient;
import io.kestra.core.http.client.HttpClientResponseException;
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
    private static final String DEFAULT_ENDPOINT = "https://exp.host/--/api/v2/push/send";
    private static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(30);

    @Schema(
        title = "Expo Access Token",
        description = """
            Optional access token for Expo projects configured with Push Security."""
    )
    @PluginProperty(group = "connection", secret = true)
    @ToString.Exclude
    protected Property<String> accessToken;

    @Schema(
        title = "Expo Push Endpoint",
        description = """
            Expo Push API endpoint URL. Defaults to `https://exp.host/--/api/v2/push/send`."""
    )
    @PluginProperty(group = "connection")
    @Builder.Default
    protected Property<String> endpoint = Property.ofValue(DEFAULT_ENDPOINT);

    @Schema(
        title = "HTTP request timeout",
        description = """
            Maximum duration to wait for the Expo Push API before the request fails, as an ISO-8601 duration. \
            Defaults to `PT30S`."""
    )
    @PluginProperty(group = "connection")
    @Builder.Default
    protected Property<Duration> requestTimeout = Property.ofValue(DEFAULT_REQUEST_TIMEOUT);

    protected SendResult sendMessages(RunContext runContext, List<Map<String, Object>> messages) throws Exception {
        var logger = runContext.logger();
        var rEndpoint = runContext.render(this.endpoint).as(String.class).orElse(DEFAULT_ENDPOINT);
        var rAccessToken = runContext.render(this.accessToken).as(String.class).orElse(null);
        var rRequestTimeout = runContext.render(this.requestTimeout).as(Duration.class).orElse(DEFAULT_REQUEST_TIMEOUT);

        var allTickets = new ArrayList<ExpoTicket>();

        try (
            var client = new HttpClient(
                runContext,
                HttpConfiguration.builder()
                    .timeout(TimeoutConfiguration.builder().readIdleTimeout(Property.ofValue(rRequestTimeout)).build())
                    .build()
            )
        ) {
            for (var i = 0; i < messages.size(); i += MAX_BATCH_SIZE) {
                var batch = messages.subList(i, Math.min(i + MAX_BATCH_SIZE, messages.size()));

                var requestBuilder = HttpRequest.builder()
                    .uri(new URI(rEndpoint))
                    .method("POST")
                    .addHeader("Accept", "application/json")
                    .addHeader("Content-Type", "application/json")
                    .body(HttpRequest.JsonRequestBody.builder().content(batch).build());

                if (rAccessToken != null && !rAccessToken.isBlank()) {
                    requestBuilder.addHeader("Authorization", "Bearer " + rAccessToken);
                }

                HttpResponse<String> response;
                try {
                    response = client.request(requestBuilder.build(), String.class);
                } catch (HttpClientResponseException e) {
                    throw toActionableException(e);
                } catch (Exception e) {
                    if (isTimeout(e)) {
                        throw new IllegalStateException(
                            "Expo Push API did not answer within " + rRequestTimeout
                                + " (requestTimeout); increase requestTimeout or retry.", e);
                    }
                    throw e;
                }

                var responseBody = response.getBody();
                if (responseBody == null || responseBody.isBlank()) {
                    throw new IllegalStateException("Empty response from the Expo Push API");
                }

                var dataObj = JacksonMapper.toMap(responseBody).get("data");
                if (dataObj instanceof List<?> dataList) {
                    for (var item : dataList) {
                        if (item instanceof Map<?, ?> ticketMap) {
                            allTickets.add(toTicket(ticketMap));
                        }
                    }
                }
            }
        }

        var errorTickets = allTickets.stream().filter(ExpoTicket::hasError).toList();
        errorTickets.forEach(ticket -> logger.warn(
            "Expo rejected a push notification: ticket id={}, error={}, message={}",
            ticket.getId(), ticket.errorCode(), ticket.getMessage()
        ));

        if (!allTickets.isEmpty() && errorTickets.size() == allTickets.size()) {
            var first = errorTickets.getFirst();
            throw new IllegalStateException(
                "Expo returned an error for all " + allTickets.size() + " push tickets (first error: "
                    + first.errorCode() + " - " + first.getMessage() + "). "
                    + "Check that the recipient tokens are valid and registered, and that the access token and Expo project credentials are correct."
            );
        }

        return new SendResult(errorTickets, allTickets.size() - errorTickets.size(), errorTickets.size());
    }

    private static IllegalStateException toActionableException(HttpClientResponseException e) {
        var status = e.getResponse() != null && e.getResponse().getStatus() != null ? e.getResponse().getStatus().getCode() : 0;
        var hint = switch (status) {
            case 401, 403 -> "Check the accessToken and whether the Expo project has Push Security enabled.";
            case 429 -> "Expo rate limited the request; retry later or send fewer notifications per second.";
            default -> "Check the Expo Push API response for details.";
        };
        var body = e.getResponse() != null && e.getResponse().getBody() != null ? " Response: " + e.getResponse().getBody() : "";
        return new IllegalStateException("Expo Push API returned HTTP " + status + ". " + hint + body, e);
    }

    private static boolean isTimeout(Throwable e) {
        for (var cause = e; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static ExpoTicket toTicket(Map<?, ?> ticketMap) {
        var details = new LinkedHashMap<String, Object>();
        if (ticketMap.get("details") instanceof Map<?, ?> detailsMap) {
            detailsMap.forEach((key, value) -> details.put(String.valueOf(key), value));
        }

        return ExpoTicket.builder()
            .id(ticketMap.get("id") != null ? String.valueOf(ticketMap.get("id")) : null)
            .status(ticketMap.get("status") != null ? String.valueOf(ticketMap.get("status")) : null)
            .message(ticketMap.get("message") != null ? String.valueOf(ticketMap.get("message")) : null)
            .details(details)
            .build();
    }

    protected record SendResult(List<ExpoTicket> errorTickets, int okCount, int errorCount) {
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

        @Schema(
            title = "Ticket details",
            description = """
                Extra information returned by Expo. For an error ticket, `details.error` holds the error code, \
                for example `DeviceNotRegistered` or `MessageRateExceeded`."""
        )
        private final Map<String, Object> details;

        boolean hasError() {
            return "error".equalsIgnoreCase(status);
        }

        String errorCode() {
            return details != null && details.get("error") != null ? String.valueOf(details.get("error")) : "unknown";
        }
    }
}
