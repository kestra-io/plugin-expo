package io.kestra.plugin.expo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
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
    description = """
        Dispatches push notifications to one or more Expo push tokens, \
        automatically chunking batches to respect Expo's 100-message per-request limit."""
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
                    priority: HIGH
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

    @Schema(
        title = "Badge count",
        description = """
            Number to display on the app icon (iOS). Must be `0` or greater; `0` clears the badge."""
    )
    @PluginProperty(group = "advanced")
    private Property<@Min(0) Integer> badge;

    @Schema(
        title = "Time to live in seconds",
        description = """
            How long Expo keeps the notification for a device that is offline. Must be `0` or greater. \
            When unset, Expo applies its own default (4 weeks)."""
    )
    @PluginProperty(group = "advanced")
    private Property<@Min(0) Integer> ttl;

    @Schema(
        title = "Delivery priority",
        allowableValues = {"DEFAULT", "NORMAL", "HIGH"},
        description = """
            One of `DEFAULT`, `NORMAL` or `HIGH`. Sent to Expo in lowercase. \
            When unset, Expo uses `default`, which maps to `normal` on Android and iOS."""
    )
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
        var rPriority = renderPriority(runContext);
        var rChannelId = runContext.render(this.channelId).as(String.class).orElse(null);

        var messages = new ArrayList<Map<String, Object>>(rTo.size());
        for (var token : rTo) {
            var msg = new HashMap<String, Object>();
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
                msg.put("priority", rPriority.name().toLowerCase(Locale.ROOT));
            }
            if (rChannelId != null) {
                msg.put("channelId", rChannelId);
            }
            messages.add(msg);
        }

        var result = this.sendMessages(runContext, messages);

        return Output.builder()
            .errorTickets(result.errorTickets())
            .okCount(result.okCount())
            .errorCount(result.errorCount())
            .build();
    }

    // Rendered as a String: the enum mapper would surface a raw Jackson error on an unknown value and reject lowercase input.
    private Priority renderPriority(RunContext runContext) throws Exception {
        var raw = runContext.render(this.priority).as(String.class).orElse(null);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        for (var candidate : Priority.values()) {
            if (candidate.name().equalsIgnoreCase(raw.trim())) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("Invalid priority '" + raw + "'. Valid values are: DEFAULT, NORMAL, HIGH.");
    }

    public enum Priority {
        DEFAULT,
        NORMAL,
        HIGH
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(
            title = "Error tickets returned by Expo",
            description = """
                Only the tickets Expo rejected (`status` is `error`), so the output stays small for large recipient lists. \
                Use `okCount` and `errorCount` for the totals."""
        )
        private final List<ExpoTicket> errorTickets;

        @Schema(title = "Number of tickets accepted by Expo (`ok`)")
        private final Integer okCount;

        @Schema(title = "Number of tickets rejected by Expo (`error`)")
        private final Integer errorCount;
    }
}
