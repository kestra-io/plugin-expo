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

    @Builder.Default
    @PluginProperty(group = "advanced")
    private final Property<String> executionId = Property.ofExpression("{{ execution.id }}");

    @PluginProperty(group = "advanced")
    private Property<Map<String, Object>> customFields;

    @PluginProperty(group = "advanced")
    private Property<String> customMessage;

    @Override
    public ExpoSend.Output run(RunContext runContext) throws Exception {
        var rTo = runContext.render(this.to).asList(String.class);
        if (rTo.isEmpty()) {
            throw new IllegalArgumentException("At least one recipient token must be specified in 'to'.");
        }

        Map<String, Object> executionData = ExecutionService.executionMap(runContext, this);
        String flowId = String.valueOf(executionData.getOrDefault("flow", "unknown"));
        String namespace = String.valueOf(executionData.getOrDefault("namespace", "unknown"));
        String state = String.valueOf(executionData.getOrDefault("state", "UNKNOWN"));
        String execId = String.valueOf(executionData.getOrDefault("executionId", ""));

        String title = "[Kestra] " + namespace + "." + flowId + " (" + state + ")";
        String body = "Execution " + execId + " finished with state " + state + ".";
        if (executionData.containsKey("task")) {
            body += " Failing task: " + executionData.get("task");
        }

        List<Map<String, Object>> messages = new ArrayList<>(rTo.size());
        for (String token : rTo) {
            Map<String, Object> msg = new HashMap<>();
            msg.put("to", token);
            msg.put("title", title);
            msg.put("body", body);
            msg.put("data", executionData);
            messages.add(msg);
        }

        SendResult result = this.sendMessages(runContext, messages);

        return ExpoSend.Output.builder()
            .tickets(result.tickets())
            .ticketCount(result.tickets().size())
            .statusCode(result.statusCode())
            .build();
    }
}
