Send push notifications to iOS and Android apps through the Expo Push Service.

## Prerequisites

- An app built with Expo that registers for push notifications.
- The Expo push token of each device, formatted as `ExponentPushToken[xxxxxxxxxxxxxxxxxxxxxx]`.
- An Expo access token, only if push security is enabled on your Expo account. Store it as a Kestra secret.

## How to use it

1. Add an `io.kestra.plugin.expo.ExpoSend` task to your flow.
2. Set `to` to one or more Expo push tokens. Batches of 100 are sent per request, the Expo limit.
3. Set `title`, `body` and optionally `data` to deliver a custom JSON payload to your app.
4. Set `accessToken` with `{{ secret('EXPO_ACCESS_TOKEN') }}` when push security is enabled.
5. Read `outputs.<task_id>.tickets` to get one ticket per recipient with its status and id.
