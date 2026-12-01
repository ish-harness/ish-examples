# Code Review Audit Checklist

- [ ] Security: No exposed credentials, secrets, or unbounded buffers.
- [ ] Concurrency: Thread safety and proper lock management where state is shared.
- [ ] Error Handling: Graceful recovery and typed domain exceptions.
- [ ] Persistence: Invariant preservation across state snapshots and restarts.
