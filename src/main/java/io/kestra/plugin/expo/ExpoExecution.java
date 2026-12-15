package io.kestra.plugin.expo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.plugins.notifications.ExecutionInterface;
import io.kestra.core.plugins.notifications.ExecutionService;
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
    title = "Notify Expo about execution result",
    description = "Sends an Expo push notification with execution identifiers, status, and failing task details when applicable. Usable in `errors` handlers or Flow triggers."
)
@Plugin(
    examples = {
        @Example(
            title = "Send an Expo push notification on a failed flow execution",
            full = true,
            code = """
                id: failure_alert
                namespace: company.team

                tasks:
                  - id: send_alert
                    type: io.kestra.plugin.expo.ExpoExecution
                    accessToken: "{{ secret('EXPO_ACCESS_TOKEN') }}"
                    to:
                      - "ExponentPushToken[xxxxxxxxxxxxxxxxxxxxxx]"
                    executionId: "{{ trigger.executionId }}"

                triggers:
                  - id: failed_prod_workflows
                    type: io.kestra.plugin.core.trigger.Flow
                    states:
                      - FAILED
                      - WARNING
                """
        )
    }
)
public class ExpoExecution extends AbstractExpoConnection implements RunnableTask<ExpoSend.Output>, ExecutionInterface {

    @Schema(title = "Recipient Expo push tokens (e.g. `ExponentPushToken[...]`)")
    @NotNull
    @PluginProperty(group = "main")
    private Property<List<String>> to;

    @Schema(
        title = "Execution ID",
        description = """
            ID of the execution to report on. Defaults to the current execution; \
            use `{{ trigger.executionId }}` when the task runs from a Flow trigger."""
    )
    @Builder.Default
    @PluginProperty(group = "advanced")
    private final Property<String> executionId = Property.ofExpression("{{ execution.id }}");

    @Schema(
        title = "Custom fields",
        description = """
            Extra key-value pairs added to the notification `data` payload, next to the execution ID, namespace, flow ID, state and link. \
            Expo rejects a payload larger than 4096 bytes, so keep values short."""
    )
    @PluginProperty(group = "advanced")
    private Property<Map<String, Object>> customFields;

    @Schema(
        title = "Custom message",
        description = "Text appended to the notification body, on a new line after the execution summary."
    )
    @PluginProperty(group = "advanced")
    private Property<String> customMessage;

    @Override
    @SuppressWarnings("unchecked")
    public ExpoSend.Output run(RunContext runContext) throws Exception {
        var rTo = runContext.render(this.to).asList(String.class);
        if (rTo.isEmpty()) {
            throw new IllegalArgumentException("At least one recipient token must be specified in 'to'.");
        }

        var executionData = ExecutionService.executionMap(runContext, this);
        var execution = executionData.get("execution") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.<String, Object>of();
        var executionState = execution.get("state") instanceof Map<?, ?> map ? map.get("current") : null;

        var execId = String.valueOf(execution.getOrDefault("id", ""));
        var namespace = String.valueOf(execution.getOrDefault("namespace", "unknown"));
        var flowId = String.valueOf(execution.getOrDefault("flowId", "unknown"));
        var state = String.valueOf(executionState != null ? executionState : "UNKNOWN");
        var link = String.valueOf(executionData.getOrDefault("link", ""));

        var title = "[Kestra] " + namespace + "." + flowId + " (" + state + ")";
        var body = new StringBuilder("Execution " + execId + " finished with state " + state + ".");
        if (executionData.get("lastTask") instanceof Map<?, ?> lastTask && lastTask.get("taskId") != null) {
            body.append(" Last task: ").append(lastTask.get("taskId"));
        }
        if (executionData.get("customMessage") instanceof String customMessage && !customMessage.isBlank()) {
            body.append("\n").append(customMessage);
        }

        // Expo rejects payloads over 4096 bytes: only forward identifiers, never the execution or task outputs.
        var data = new LinkedHashMap<String, Object>();
        if (executionData.get("customFields") instanceof Map<?, ?> customFields) {
            customFields.forEach((key, value) -> data.put(String.valueOf(key), value));
        }
        data.put("executionId", execId);
        data.put("namespace", namespace);
        data.put("flowId", flowId);
        data.put("state", state);
        data.put("link", link);

        var messages = new ArrayList<Map<String, Object>>(rTo.size());
        for (var token : rTo) {
            var msg = new HashMap<String, Object>();
            msg.put("to", token);
            msg.put("title", title);
            msg.put("body", body.toString());
            msg.put("data", data);
            messages.add(msg);
        }

        var result = this.sendMessages(runContext, messages);

        return ExpoSend.Output.builder()
            .tickets(result.tickets())
            .okCount(result.okCount())
            .errorCount(result.errorCount())
            .build();
    }
}
