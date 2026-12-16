# How to use the Expo plugin

Send push notifications to iOS and Android apps through the [Expo Push Service](https://docs.expo.dev/push-notifications/sending-notifications/).

## Authentication

Notifications are addressed to Expo push tokens (`ExponentPushToken[...]`), which each app registers on the device. No account credentials are needed unless the Expo project enables Push Security.

- `accessToken` (optional, secret): the Expo access token, required only when Push Security is enabled. Store it with [secrets](https://kestra.io/docs/concepts/secret), for example `"{{ secret('EXPO_ACCESS_TOKEN') }}"`.
- `endpoint` (optional): defaults to `https://exp.host/--/api/v2/push/send`.
- `requestTimeout` (optional): maximum wait for the Expo API, defaults to `PT30S`.

Set these once for all Expo tasks with [plugin defaults](https://kestra.io/docs/workflow-components/plugin-defaults).

## Tasks

Both tasks send recipients in batches of 100 messages, the Expo per-request limit, and share the connection properties above.

Expo answers HTTP 200 even when it rejects a notification, with an `error` ticket whose code is in `details.error` (for example `DeviceNotRegistered`). The tasks log a warning for each error ticket and expose `okCount` and `errorCount` as the totals. The `errorTickets` output holds only the error tickets, so it stays small for large recipient lists. They fail only when every ticket is in error.

An HTTP 401 or 403 means the `accessToken` is missing or wrong for a project with Push Security; an HTTP 429 means Expo rate limited the request.

- `ExpoSend`: sends a notification to one or more tokens.
  - Required: `to`.
  - Optional: `title`, `body`, `subtitle`, `data`, `sound`, `badge`, `ttl`, `priority` (`DEFAULT`, `NORMAL`, `HIGH`), `channelId`.
- `ExpoExecution`: sends a notification summarizing a flow execution, for use in an `errors` handler or a Flow trigger.
  - Required: `to`.
  - Optional: `executionId` (defaults to the current execution), `customMessage` (appended to the body), `customFields` (added to `data`).
  - The `data` payload only carries the execution ID, namespace, flow ID, state and link, because Expo rejects payloads over 4096 bytes.
