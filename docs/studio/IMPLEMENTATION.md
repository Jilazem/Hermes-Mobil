# Bots Studio 8.0 development status

Base: `9afea4cec07d08ca1dd8f6219a12329eaf26db21` (7.6.1). Branch: `feature/bots-studio-8`. No automatic main merge or production deployment.

## Implemented

- Pinned YAML importer with upstream JSON Schema validation. Identical offline Android/backend catalogs: 49 templates, 47 skills, 10 teams, 8 routines, 12 patterns. Original contracts, versions, hashes, source paths and MIT license retained. Skills/plugins are inert references, not granted capabilities.
- Existing `/api/bots/from-template` extended; creation never asks for a model or starts work. User edits are independent of the bundled catalog. Server-owned team members are explicitly created without running tasks.
- Schema 2 adds policy metadata to the existing SQLite bots table without replacing IDs or histories. Empty legacy model means inherit. Named legacy models become unresolved overrides; no provider is guessed. The editor supports inherit/override/reset.
- Call-time model resolver, explicit fallback policy, server runtime confirmation before prompt submission. No invented `local` model. Standalone production entry point fails visibly without a real runtime instead of replying with `LocalResponder` test data.
- Durable routines and attempt journal, pause/resume/cancel, claim-before-execution, unique time/event trigger keys, restart review of ambiguous work, and separate in-app notification acknowledgement. No automatic retry of uncertain remote work. UI supports once and 24-hour intervals; the backend supports arbitrary bounded intervals and named idempotent events.
- Studio library search/categories/previews; original bot, Hermes profile, workflow and phone surfaces preserved. Navigation: Assistant, Bots, Tasks, Phone, Settings; rail at 840dp+. Phone includes a macro entry.
- Original Canvas companions extended with nine state inputs, touch gaze, blinking, work motion and speaking level. Battery saver/system reduced motion stop animation. Active motion targets 30Hz. Actual chat loading drives thinking; unconnected states are not presented as live telemetry.
- A real regression run exposed a voice-loop shutdown race: Kotlin `toList()` can throw while the last concurrent job completes. A safe array snapshot fixes the observed production path. Host tests also pin the JVM locale to avoid Conscrypt requesting a nonexistent `wındows` library under Turkish Windows.

## Gateway compatibility and permission boundary

The current live 7.6.1 server does not expose the Studio catalog. It has not been modified or restarted. The read-only probe confirmed a configured model/provider, but this is not proof of a generated answer or of successful model switching.

`gateway_studio_policy.install(server, database_path)` is an opt-in source adapter for a separately staged compatible gateway after RPC registration. It persists policy ownership by canonical session key, checks each prompt and reapplies enforcement when an agent is rebuilt. Version 1 accepts **zero executable tools**: schemas are hidden and tool execution paths are blocked independently of prompt text. Nonzero capability requests are rejected; natural-language approval exceptions are not interpreted as secure ACLs. Unsupported gateways fail closed and Android explains the server upgrade requirement.

This adapter has controlled seam tests, not live deployment acceptance. Do not install it by modifying the live gateway registry, Python environment, plugins or startup script automatically.

## Acceptance still required

Actual local/cloud model calls and runtime switching on the upgraded gateway; concurrent live bot isolation; scoped capability/approval mapping; external event producers/file watchers; cron/timezone UI; push/OS notification delivery; per-bot voice/accessory customization; canonical legacy local-roster reconciliation; server-backed drag-and-drop team edits; full TalkBack/font-scale/landscape/car regression. Current notifications are the authenticated in-app journal, not push delivery. Arbitrary injected job executors must enforce their own timeout; the built-in Dashboard RPC executor uses network deadlines.

The controlled test count, phone evidence, APK hash and exact commit belong in the delivery report. Do not claim that all T01–T10 acceptance cases have passed merely because the build or controlled tests pass.
