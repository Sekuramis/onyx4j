# Scoped REST rate limits

Onyx4J tracks the app-wide, server, non-server and route buckets reported by the API. It honors Retry-After (including JSON retry_after as fallback) and waits before dispatch when a reported bucket is exhausted. Existing bounded retries and interaction deadline safeguards remain in place.

`client.getRestClient().getRateLimit()` exposes the latest reported scope, limit, remaining budget and estimated reset. `getRateLimitRemainingMillis(method, path)` reports the currently known delay for a specific request.

Server IDs are derived from server paths or learned from successful resource responses. If an application already knows a mapping, it can call `associateServerResource("channels", channelId, serverId)`. Unknown ownership uses conservative fallback buckets. Route groups deliberately share capacity across resource IDs; Onyx does not return a route bucket identifier. Headers identify only the tightest bucket, so the server remains authoritative. The tracker is per REST client, not shared between processes or independent clients. This is reactive throttling with local reservations of known remaining capacity, not a guarantee of zero HTTP 429 responses.

Official specification: https://onyx-clips.de/docs/openapi.json
