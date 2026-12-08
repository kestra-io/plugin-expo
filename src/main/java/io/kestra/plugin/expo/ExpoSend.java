package io.kestra.plugin.expo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.*;
import lombok.experimental.SuperBuilder;

@SuperBuilder
@ToString
@EqualsAndHashCode(callSuper = true)
@Getter
@NoArgsConstructor
@Schema(
    title = "Send push notifications via Expo Push Service",
    description = "Dispatches push notifications to one or more Expo push tokens, automatically chunking batches to respect Expo's 100-message per-request limit."
)
@Plugin(
    examples = {
        @Example(
            title = "Send a push notification to an Expo device token",
            full = true,
            code = """
                id: expo_send_notification
                namespace: company.team

                tasks:
                  - id: send_push
                    type: io.kestra.plugin.expo.ExpoSend
                    accessToken: "{{ secret('EXPO_ACCESS_TOKEN') }}"
                    to:
                      - "ExponentPushToken[xxxxxxxxxxxxxxxxxxxxxx]"
                    title: "Order Shipped"
                    body: "Your package is on its way."
                    data:
                      orderId: "ORD-98765"
                    sound: "default"
                    badge: 1
                    priority: "high"
                """
        )
    }
)
public class ExpoSend extends AbstractExpoConnection implements RunnableTask<ExpoSend.Output> {

    @Schema(title = "Recipient Expo push tokens (e.g. `ExponentPushToken[...]`)")
    @NotNull
    @PluginProperty(group = "main")
    private Property<List<String>> to;

    @Schema(title = "Notification title")
    @PluginProperty(group = "main")
    private Property<String> title;

    @Schema(title = "Notification body text")
    @PluginProperty(group = "main")
    private Property<String> body;

    @Schema(title = "Notification subtitle (iOS)")
    @PluginProperty(group = "advanced")
    private Property<String> subtitle;

    @Schema(title = "Custom JSON data payload delivered to the app")
    @PluginProperty(group = "advanced")
    private Property<Map<String, Object>> data;

    @Schema(title = "Sound to play when the notification is received (e.g. `default`)")
    @PluginProperty(group = "advanced")
    private Property<String> sound;

    @Schema(title = "Badge count to display on the app icon (iOS)")
    @PluginProperty(group = "advanced")
    private Property<Integer> badge;

    @Schema(title = "Time to live in seconds")
    @PluginProperty(group = "advanced")
    private Property<Integer> ttl;

    @Schema(title = "Delivery priority (`default`, `normal`, or `high`)")
    @PluginProperty(group = "advanced")
    private Property<String> priority;

    @Schema(title = "Android notification channel ID")
    @PluginProperty(group = "advanced")
    private Property<String> channelId;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rTo = runContext.render(this.to).asList(String.class);
        if (rTo.isEmpty()) {
            throw new IllegalArgumentException("At least one recipient token must be specified in 'to'.");
        }

        var rTitle = runContext.render(this.title).as(String.class).orElse(null);
        var rBody = runContext.render(this.body).as(String.class).orElse(null);
        var rSubtitle = runContext.render(this.subtitle).as(String.class).orElse(null);
        var rData = runContext.render(this.data).asMap(String.class, Object.class);
        var rSound = runContext.render(this.sound).as(String.class).orElse(null);
        var rBadge = runContext.render(this.badge).as(Integer.class).orElse(null);
        var rTtl = runContext.render(this.ttl).as(Integer.class).orElse(null);
        var rPriority = runContext.render(this.priority).as(String.class).orElse(null);
        var rChannelId = runContext.render(this.channelId).as(String.class).orElse(null);

        List<Map<String, Object>> messages = new ArrayList<>(rTo.size());
        for (String token : rTo) {
            Map<String, Object> msg = new HashMap<>();
            msg.put("to", token);
            if (rTitle != null) {
                msg.put("title", rTitle);
            }
            if (rBody != null) {
                msg.put("body", rBody);
            }
            if (rSubtitle != null) {
                msg.put("subtitle", rSubtitle);
            }
            if (!rData.isEmpty()) {
                msg.put("data", rData);
            }
            if (rSound != null) {
                msg.put("sound", rSound);
            }
            if (rBadge != null) {
                msg.put("badge", rBadge);
            }
            if (rTtl != null) {
                msg.put("ttl", rTtl);
            }
            if (rPriority != null) {
                msg.put("priority", rPriority);
            }
            if (rChannelId != null) {
                msg.put("channelId", rChannelId);
            }
            messages.add(msg);
        }

        SendResult result = this.sendMessages(runContext, messages);

        return Output.builder()
            .tickets(result.tickets())
            .ticketCount(result.tickets().size())
            .statusCode(result.statusCode())
            .build();
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "List of Expo push tickets returned by the API")
        private final List<ExpoTicket> tickets;

        @Schema(title = "Total number of push tickets returned")
        private final Integer ticketCount;

        @Schema(title = "HTTP status code from the Expo Push API")
        private final Integer statusCode;
    }
}
