# Kestra Expo Plugin

## What

- Provides plugin components under `io.kestra.plugin.expo`.
- Includes `ExpoSend` and `ExpoExecution`, both built on `AbstractExpoConnection`.

## Why

- What user problem does this solve? Teams need a concrete starting point for building and validating new Kestra plugins without recreating the same project scaffolding from scratch.
- Why would a team adopt this plugin in a workflow? It gives plugin authors a ready-made reference repo they can adapt alongside their own build, test, and publishing workflow.
- What operational/business outcome does it enable? It shortens plugin delivery time, reduces setup mistakes, and makes internal or partner plugin development more repeatable.

## How

### Architecture

Single-module plugin. Source packages under `io.kestra.plugin`:

- `expo`

Infrastructure dependencies (Docker Compose services):

- `app`

### Key Plugin Classes

- `io.kestra.plugin.expo.AbstractExpoConnection`: shared connection properties (`accessToken`, `endpoint`, `requestTimeout`), batching and ticket handling.
- `io.kestra.plugin.expo.ExpoSend`: sends push notifications to Expo push tokens.
- `io.kestra.plugin.expo.ExpoExecution`: sends a push notification summarizing a flow execution.

### Project Structure

```
plugin-expo/
├── src/main/java/io.kestra.plugin.expo/
├── src/test/java/io.kestra.plugin.expo/
├── build.gradle
└── README.md
```

## Local rules

- Base the wording on the implemented packages and classes, not on template README text.

## References

- https://kestra.io/docs/plugin-developer-guide
- https://kestra.io/docs/plugin-developer-guide/contribution-guidelines
