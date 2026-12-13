# Gateway resume and subscriptions

Onyx4J remembers the most recent gateway session and event sequence in memory and sends the resume cursor on reconnection. Duplicate sequence numbers are ignored; gaps are allowed because permissions and subscriptions can filter events. Existing disconnect cache invalidation is deliberately retained. When Onyx reports lost events the caches are cleared again; applications should reload any external state.

```java
OnyxClient client = OnyxClientBuilder.createDefault(token)
        .addEventListeners(new OnyxListenerAdapter() {
            @Override
            public void onResumed(ResumedEvent event) {
                if (event.isLost()) {
                    System.out.println("Reload application state");
                }
            }
        })
        .build();
```

`setGatewayEvents("message.created", "member.*")` optionally selects server-side subscriptions. This is separate from the existing local event filter. Subscriptions are fixed for the client lifetime, and interactions are unaffected. Restricting subscriptions can omit cache invalidation events; applications that use cached roles, members or voice states should leave subscriptions unrestricted or include the relevant lifecycle events.

The cursor is not persisted across process restarts. Replay does not guarantee application-level exactly-once processing. Older gateways without session metadata continue to work without resume.

Protocol reference: https://onyx-clips.de/docs#resume
