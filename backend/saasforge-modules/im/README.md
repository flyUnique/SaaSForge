# IM conversation and durable transport foundation

The module owns scoped channel configuration, identity bindings, membership, immutable message payloads,
FIFO execution, human takeover, one-use action references and delivery outbox persistence. It has no Agent,
IAM, file or business-module dependency. HTTP ingress, current identity resolution, concrete Agent execution,
channel transport and scheduled scanning are supplied by the app integration.

## Required app boundaries

- `ImIdentityPort.capture(SecurityContext)` captures the real SYS_USER/BEARER principal and active session.
  `validate(ImExecutionIdentity)` must rehydrate current authorization and reject revoked identity; it may not
  invent a principal or session. Both methods run outside IM transactions.
- `ImAuthorizationPort` separates configuration/membership administration from handler authority. Administration
  alone never grants message access. Current active membership, handler capability and assignment as the HUMAN handler are required for privileged
  read/publication. Eligibility alone permits claim/transfer; it never exposes private messages or drafts.
- `ImAttachmentPort.authorize(...)` rechecks file/citation/action references on receive, content read and delivery.
  Files use `fileCode + bizType + bizId`; `fileId` and filename are metadata. No fetch URL is accepted.
- `ImContentCodec` encodes bounded message content as direct JSON and computes stable request fingerprints.
  Use `JsonImContentCodec`; message storage requires no content encryption key. Repositories and services
  enforce App, tenant, membership, handler authority, attachment authorization and retention.
- `ImAgentPort` provides idempotent submit, trusted result/status lookup and authorized cancel.
  `findByExecutionKey` returning empty **must mean the durable submission is known absent**, not an unavailable
  lookup. Unavailable/ambiguous lookup must throw; recovery keeps the active slot and retries the same key.
- `ImDeliveryPort` returns `ACCEPTED`, `RETRYABLE`, `REJECTED` or `UNKNOWN`; it must honor the frozen channel,
  external conversation key, recipient and external binding ID. Receipt is bounded metadata, never a body.

Channels pin definition/alias, secret reference and delivery destination when created. Only status can change;
route changes create a new channel and new conversation. Secret material can rotate behind its reference.
The per-sender Agent thread remains pinned after its first Run. The Agent adapter must keep repeated
`im:{messageId}` submission requests deterministic and use durable authoritative lookup after an uncertain submit.

## Entry points and modes

`ImMessageService.Receive` accepts an internal `externalBindingId`; public native DTOs must not expose that
field. Signed ingress supplies the binding resolved from its authenticated channel. The service checks App,
tenant, channel, principal, session and ACTIVE binding; dispatch and delivery recheck the same persisted ID.
Revoking and replacing a binding never redirects a queued message to the replacement.

Normal receive atomically stores direct JSON message content, inbox fingerprint and dispatch under a scoped conversation
lock. Duplicate identical keys replay acceptance; changed sender, binding, content, routing, visibility or reply
conflicts. Acceptance includes message ID, dispatch ID/state, mode and `automaticExecutionPaused`.
Inputs accepted in WAIT_HUMAN/HUMAN stay visibly queued until BOT resumes or a handler cancels/handles them.

`HumanReply` is a separate assigned-handler operation during HUMAN. It records a HUMAN message, dedupe fact
and delivery atomically, without starting Agent. Its target input supplies the frozen recipient identity and route.
A queued target is cancelled as `IM_HANDLED_BY_HUMAN`; an in-flight target gets a cancellation request with the
actual handler identity. Cancelling never treats an unconfirmed Agent Run as terminal.

BOT -> WAIT_HUMAN -> HUMAN -> BOT and handler transfer use conversation version CAS and append action history.
Late Agent answers in human mode, with removed membership or revoked authorization are restricted drafts and
HELD deliveries. `publishHeld` requires current HUMAN assignment, active membership and handler capability, and leaves explicit publication facts.
Default bot answers are recipient-specific; PUBLIC human/group visibility is an explicit command choice.
Read cursors are monotonic and can target only a visible message sequence. Callers must not derive unread
counts by subtracting the cursor from the global conversation sequence, because private messages create gaps.

`ImActionService.claim` joins a caller transaction. The concrete approval bridge must revalidate the real
Agent approval/Run/current authorization and commit its approval mutation and the one-use card claim in that
same transaction; the IM card is not a duplicate approval state machine.

## Recovery and delivery

`ImDispatchService.scanDue(limit)` and `ImDeliveryService.scanDue(limit)` are bounded system scans (1..100).
The app should invoke them using the existing scheduled-task infrastructure. Each row restores its own scope.
Claims have a 60-second deadline, token and version CAS; model/network calls run outside the database transaction.
FIFO uses the persisted input message sequence, never generated ID ordering. Only the first eligible input can occupy a conversation's active slot; WAITING_APPROVAL and CANCEL_REQUESTED
remain active. A recovered accepted-but-unrecorded Run is found by the identical execution key before another submit.
Terminal answer and delivery are persisted atomically, once per Run/result key. Delivery retries never submit Agent.

Every concrete Agent submit bridge must call:

```java
ImAgentPort.Run ImSubmissionGuard.register(
    ImAgentPort.Submission submission,
    TransactionOperations actualAgentTransactions,
    Supplier<ImAgentPort.Run> databaseRegistration)
```

`Submission` includes `dispatchId`, `claimToken` and `claimVersion`. Complete IAM/session/file/model preflight
outside transactions, then pass the actual qualified transaction template used by Agent Thread/Run services.
The guard requires inspectable templates using the identical transaction manager and joining REQUIRED/MANDATORY
propagation; independent, read-only, uninspectable or ambient transactions are rejected. The callback is DB-only
and must use that supplied boundary, never construct an independent transaction or perform network I/O.
The guard locks conversation then dispatch, checks the live lease/token/version, BOT mode, cancellation,
scoped membership/binding and immutable route, then registers Agent and records its Run/thread association in
one transaction. Any callback/linkage failure rolls all rows back. Cancellation or lease recovery committed first
fences the delayed callback; registration committed first remains tracked even if the response is lost.
After-commit execution must run only after both sides commit. Task 2 must use the actual Agent service template
and prove this shared transaction with its real bridge. A stable execution key alone is not a submission fence.

NATIVE acceptance means a persisted visible message is available, not that a client read it. External delivery
uses a stable `im-delivery:{messageId}` key, at most five attempts and exponential backoff. A lost no-dedupe
transport claim/response becomes UNKNOWN and is not automatically resent. Manual retry is limited to
RETRYABLE, or UNKNOWN with receiver deduplication, and never resets the attempt budget.
Preflight outages before transport are known-not-sent RETRYABLE attempts, including no-dedupe channels.
`unresolvedAcceptance` preserves uncertainty from every prior transport attempt; later known-not-sent failures,
revocation, takeover or exhausted retry budgets cannot turn that history into definitive rejection. Such terminal
outcomes remain UNKNOWN until authoritative acceptance/reconciliation. ACCEPTED clears the flag. The appended
migration conservatively marks previously attempted non-accepted deliveries unresolved because older rows cannot
prove whether an earlier attempt may have been accepted.

## Assembly and audit

Auto configurations load foundation, persistence, application services, Agent dispatcher and delivery worker in order.
Application services require actual authorization, identity, attachment ports and the content codec plus persistence.
Dispatcher/delivery workers additionally require their concrete ports. No permissive placeholder adapter is registered.
`ImClock` and `ImTransactions` wrappers avoid introducing ambiguous global Clock/TransactionOperations beans;
service constructors still accept ordinary injected Clock and TransactionOperations.

All 12 tables explicitly preserve `tenant_id + source_app_id`, without default App or actor IDs. Channel is a
SYS_USER-maintained configuration. Conversation has trusted creation and typed SYS_USER/SYSTEM last modification;
unregistered SYSTEM updates have null actor ID and explicit dispatch/message execution source. Member/read/binding
rows store named association actors. Binding and conversation histories are immutable SYS_USER action facts.
USER/HUMAN messages have their real sender; BOT messages have null sender and a Run reference. Inbox records the
actual receiver, dispatch records requester and separately the cancel actor/session, and delivery links its causal
dispatch and explicit publication actor. See the migration table comments and AUDIT-ACTOR-001 baseline note.
