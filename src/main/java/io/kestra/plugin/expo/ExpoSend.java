package io.kestra.plugin.expo;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestra.core.http.HttpRequest;
import io.kestra.core.http.HttpResponse;
import io.kestra.core.http.client.HttpClient;
import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.runners.RunContext;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Send an Expo push notification",
    description = "Sends a push notification to iOS and Android devices through the Expo Push Service. Recipients are sent in batches of 100, the Expo limit per request."
)
@Plugin(
    examples = {
        @Example(
            title = "Send a push notification to one device.",
            full = true,
            code = """
                id: expo_push
                namespace: company.team

                tasks:
                  - id: send_push
                    type: io.kestra.plugin.expo.ExpoSend
                    accessToken: "{{ secret('EXPO_ACCESS_TOKEN') }}"
                    to:
                      - "ExponentPushToken[xxxxxxxxxxxxxxxxxxxxxx]"
                    title: "Order processed"
                    body: "Your order #10892 is confirmed."
                    data:
                      orderId: "10892"
                """
        )
    }
)
public class ExpoSend extends Task implements RunnableTask<ExpoSend.Output> {
    private static final int BATCH_SIZE = 100;

    @Schema(title = "Expo push tokens", description = "Recipient tokens such as `ExponentPushToken[xxx]`.")
    @NotNull
    @NotEmpty
    @PluginProperty(group = "main")
    protected Property<List<String>> to;

    @Schema(title = "Title")
    @PluginProperty(group = "main")
    protected Property<String> title;

    @Schema(title = "Body")
    @PluginProperty(group = "main")
    protected Property<String> body;

    @Schema(title = "Custom data", description = "JSON payload delivered to the app.")
    @PluginProperty(group = "advanced")
    protected Property<Map<String, Object>> data;

    @Schema(title = "Access token", description = "Optional, required only when push security is enabled on your Expo account.")
    @PluginProperty(secret = true, group = "connection")
    @ToString.Exclude
    protected Property<String> accessToken;

    @Schema(title = "API URL", description = "Override for tests.")
    @Builder.Default
    @PluginProperty(group = "advanced")
    protected Property<String> url = Property.ofValue("https://exp.host/--/api/v2/push/send");

    @Override
    public Output run(RunContext runContext) throws Exception {
        List<String> rTo = runContext.render(to).asList(String.class);
        String rTitle = runContext.render(title).as(String.class).orElse(null);
        String rBody = runContext.render(body).as(String.class).orElse(null);
        Map<String, Object> rData = runContext.render(data).asMap(String.class, Object.class);
        String rToken = runContext.render(accessToken).as(String.class).orElse(null);
        String rUrl = runContext.render(url).as(String.class).orElseThrow();

        List<Object> tickets = new ArrayList<>();
        try (HttpClient client = new HttpClient(runContext, io.kestra.core.http.client.configurations.HttpConfiguration.builder().build())) {
            for (int i = 0; i < rTo.size(); i += BATCH_SIZE) {
                List<Map<String, Object>> messages = new ArrayList<>();
                for (String token : rTo.subList(i, Math.min(i + BATCH_SIZE, rTo.size()))) {
                    Map<String, Object> message = new LinkedHashMap<>();
                    message.put("to", token);
                    if (rTitle != null) message.put("title", rTitle);
                    if (rBody != null) message.put("body", rBody);
                    if (rData != null && !rData.isEmpty()) message.put("data", rData);
                    messages.add(message);
                }

                HttpRequest.HttpRequestBuilder request = HttpRequest.builder()
                    .uri(URI.create(rUrl))
                    .method("POST")
                    .addHeader("Accept", "application/json")
                    .body(HttpRequest.JsonRequestBody.builder().content(messages).build());
                if (rToken != null) {
                    request.addHeader("Authorization", "Bearer " + rToken);
                }

                HttpResponse<Map<String, Object>> response = client.request(request.build(), (Class<Map<String, Object>>) (Class<?>) Map.class);
                Object result = response.getBody() == null ? null : response.getBody().get("data");
                if (result instanceof List<?> list) {
                    tickets.addAll(list);
                }
            }
        }

        runContext.logger().info("Sent {} Expo push notification(s)", rTo.size());
        return Output.builder().tickets(tickets).build();
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Expo push tickets", description = "One ticket per recipient, with its status and id.")
        private final List<Object> tickets;
    }
}
