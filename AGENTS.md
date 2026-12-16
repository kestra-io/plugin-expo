# Kestra Expo Plugin

## What

- Provides plugin components under `io.kestra.plugin.expo`.
- Includes `ExpoSend` and `ExpoExecution`, both built on `AbstractExpoConnection`.
- Integrates with the Expo Push Service to deliver push notifications to iOS and Android apps.

## Why

- Flows often need to alert people on their phones, for example when a production flow fails or a deployment finishes.
- This plugin sends those alerts to Expo push tokens straight from a flow, without hand-writing HTTP calls, batching or ticket handling.
- It enables mobile failure alerts and notifications for apps built with Expo.

## How

### Architecture

Single-module plugin. Source package under `io.kestra.plugin`:

- `expo`

External API: the Expo Push API (`https://exp.host/--/api/v2/push/send`, configurable through `endpoint`). Messages are sent in batches of 100, the Expo per-request limit. No infrastructure is needed to run it.

Credentials: an Expo access token (`accessToken`, optional, secret) is only required when the Expo project enables Push Security. Use `{{ secret('EXPO_ACCESS_TOKEN') }}`.

Expo answers HTTP 200 even for rejected notifications, with an `error` ticket. Tasks log a warning per error ticket, output only the error tickets plus `okCount` and `errorCount`, and fail when every ticket is in error or when the API returns a non-2xx status.

### Key Plugin Classes

- `io.kestra.plugin.expo.AbstractExpoConnection`: shared connection properties (`accessToken`, `endpoint`, `requestTimeout`), batching, ticket handling and HTTP error translation.
- `io.kestra.plugin.expo.ExpoSend`: sends push notifications to Expo push tokens.
- `io.kestra.plugin.expo.ExpoExecution`: sends a push notification summarizing a flow execution, for `errors` handlers or Flow triggers.

### Project Structure

```
plugin-expo/
├── src/main/java/io/kestra/plugin/expo/
├── src/main/resources/
│   ├── doc/io.kestra.plugin.expo.md
│   ├── icons/
│   └── metadata/
├── src/test/java/io/kestra/plugin/expo/
├── build.gradle
└── README.md
```

### Important Commands

```bash
./gradlew check
./gradlew test
```

## Local rules

- Base the wording on the implemented packages and classes, not on template README text.
- The `@PluginSubGroup` category in `package-info.java` must stay `BUSINESS`.

## References

- https://kestra.io/docs/plugin-developer-guide
- https://kestra.io/docs/plugin-developer-guide/contribution-guidelines

## Agents

This is a Kestra plugin repository (prefixed `plugin-`). Delegate coding tasks to the `kestra-plugins:developer` agent.
