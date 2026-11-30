# Hermes Mobile: source audit and client comparison

Research date: 10 November 2026. This document separates upstream capabilities, local implementation, and unverified device behavior.

## Recommendation

Use **Kyllene** as the primary native-client architecture and UX reference. Keep Hermes Mobile's phone automation, macros and Mola integration while repairing its session transport. A wholesale replacement is not yet justified: Kyllene's browser/PKCE authentication and modern build stack have not been proven compatible with this installation's existing Dashboard address and token.

Current published Hermes Mobile main: `9afea4cec07d08ca1dd8f6219a12329eaf26db21` (7.6.1). Work remains isolated on `feature/bots-studio-8`; no automatic main merge or production gateway replacement.

## Candidates examined

| Project | Fit | Limitation / decision |
|---|---|---|
| [Kyllene](https://github.com/Giton22/kyllene), MIT, v0.16.0 | Kotlin/Compose; canonical Hermes conversations, bot roster, rooms, offline cache and subagents. Source reviewed at `5672c4190b17dff946e392398842c1ad665c1a46`. | Best reference. Browser authentication, connection tickets and current toolchain require compatibility work. Turkish is not among its documented seven translations. No verified Mola replacement. |
| [Hermes Console](https://github.com/xP3ta/hermes-console), GPL-3.0, v1.3.1 | Native Android distribution built with Flutter; Hermes conversations, bots, rooms, voice, tasks and model management. | Useful comparison; switching stacks would discard native integrations. No GPL source copied into our MIT project. |
| [Hermes Mobile Client](https://github.com/darth-modder/hermes-mobile-client), MIT, v0.1.0 | Expo/React Native thin client, explicit upstream protocol and recovery handling. | Early release, different stack. Protocol/state separation is useful; not a drop-in native base. |
| [Mono Hermes](https://github.com/Monoperro0207/mono-hermes), MIT | Preserves desktop renderer and shared conversations; tablet/foldable emphasis. | Desktop parity does not resolve the request for a simple phone interface. Its documented media and credential-storage limits need separate evaluation. |
| [RikkaHub](https://github.com/rikkahub/rikkahub), AGPL-3.0 | Mature Kotlin/Compose Material UI and generic model/MCP workflows. | Generic provider conversations do not automatically become Hermes canonical sessions. No AGPL source copied. |
| [Kelivo](https://github.com/Chevey339/kelivo), AGPL-3.0, v1.3.5 | Rich Flutter client, assistants, tools and media. | Same canonical-session and stack/licensing gaps; visual reference only. |

Repository activity and release labels were checked during research; they are snapshots, not reliability guarantees. No external setup helper or production installation script was run.

## Defects identified in existing Hermes Mobile

1. Continue-session could send activation before the new WebSocket had opened.
2. Failed history requests and malformed history responses could be converted into an empty conversation.
3. Cancelled JSON-RPC requests could remain in the pending map until a late reply or timeout.
4. The home feed existed but was not the initial screen. The old default filter displayed running/pinned items and hid completed conversations.
5. The bot workspace initially emphasized a large template catalogue instead of the user's existing Hermes identities.

## Local changes applied

- Wait for transport readiness before attaching a conversation, preserving runtime/stored session mapping and legacy server compatibility.
- Keep failed history distinct from confirmed empty history; recover via durable history and display an actionable error.
- Remove pending requests on success, timeout, send failure and cancellation.
- Open the searchable conversation list by default, with completed chats included, explicit Running filter, refresh and new-chat actions. Back from a conversation returns to the list.
- Open the canonical Hermes bot roster first. Compact avatar cards offer Continue and full conversation history. Templates remain under New Bot; existing custom bots and teams remain accessible.
- Bot continuation uses the existing server/profile and actual returned session. A failed list request does not silently create a replacement conversation.

These are local improvements informed by the comparison, **not an assertion that Kyllene has been integrated wholesale**. No third-party source was copied for these fixes.

## Android Auto

[Android's official overview](https://developer.android.com/training/cars/platforms/android-auto) distinguishes templated, messaging, media and parked activities. A phone launcher icon is not evidence that the correct car service has launched. The existing project has both a templated car service and a legacy Mola projection service; the exact host-selected path still needs a connected-device/vehicle trace.

Video and unrestricted projection must remain parked-only. Driving-state protections are not disabled or falsified. Driving use should expose supported voice/audio controls. None of the candidate clients was verified to solve the vehicle launch problem by itself.

## Verification boundaries

Unit tests cover recovery and transport state; build/lint results are recorded in the local delivery report. The earlier November 6 controlled phone screenshots belong to an older preview. On November 10 the physical phone did not enumerate in ADB, despite the user's connection confirmation. New source changes therefore require a fresh physical phone and parked-vehicle test; emulator checks are labeled separately. No WhatsApp/private conversation was used as a test fixture.

The Studio 8 backend contract and team synchronization remain separate compatibility work. A client-only APK does not deploy missing server endpoints. Existing server configuration, tokens, services and data were preserved.
