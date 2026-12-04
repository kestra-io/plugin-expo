package io.kestra.plugin.expo;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.models.tasks.VoidOutput;
import io.kestra.core.runners.RunContext;

import io.swagger.v3.oas.annotations.media.Schema;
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
    title = "Placeholder task",
    description = "Temporary task that does nothing. It will be replaced by `ExpoSend`."
)
@Plugin(
    examples = {
        @Example(
            title = "Do nothing.",
            full = true,
            code = """
                id: expo_placeholder
                namespace: company.team

                tasks:
                  - id: placeholder
                    type: io.kestra.plugin.expo.Placeholder
                """
        )
    }
)
public class Placeholder extends Task implements RunnableTask<VoidOutput> {
    @Override
    public VoidOutput run(RunContext runContext) {
        return null;
    }
}
