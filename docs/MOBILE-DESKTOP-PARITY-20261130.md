# Hermes Mobile ↔ Desktop chat parity (30.11.2026)

The desktop/web chat UI is not in this repository: the phone opens it from the Hermes
server in `HermesWebAppActivity` (web tab). Parity below is for the **native** mobile chat
(`ChatScreen` / `MessageViews` / `Markdown`), measured against what the gateway sends.

| Capability | Desktop | Mobile before | Mobile now | Where |
|---|---|---|---|---|
| Image in message | inline | inline (auto) | inline (auto) + **Download** | `Markdown.kt` `MarkdownImage` |
| Video in message | inline player | row → dialog | **inline 16:9 player**, first frame, no autoplay, **Download** | `Markdown.kt` `MarkdownVideo` |
| Audio in message | inline player | "Dinle" button | inline player + **Download** | `ConversationMedia.kt` `ConversationAudio` |
| Server media (Bearer) | inline | image auto; others behind "aç" | **all kinds auto ≤ 25 MB**; larger shows size + tap | `ServerConversationMedia.kt` |
| HTML block / file | live preview | dialog, static | **inline preview**, full screen, opt-in **interactive** (JS, no network) | `ConversationMedia.kt` `HtmlDocumentPreview` |
| Links (bare + markdown) | clickable | clickable | clickable (unchanged) | `Markdown.kt` `interactiveLinks` |
| File download | browser | server files: Save dialog | + public links/media via DownloadManager → `Downloads/Hermes` | `ConversationDownloadButton` |
| Approval / sudo | card | card (`/approve`, `/deny`) | unchanged | `ApprovalCard` |
| Multiple-choice question (`clarify.request`) | card | plain text notice | **question card**: radio / checkbox / "Other", `clarify.respond` | `ClarifyCard.kt`, `data/ClarifyPrompt.kt` |
| Secret request | masked input | notice | notice (unchanged, by design) | `ChatViewModel` |
| Bot model | per bot | inherit / custom | **Nous free (auto failover)** / inherit / custom | `BotFrameworkScreen.kt`, backend `model_policy.py` |

## Security notes
- HTML previews: `blockNetworkLoads`, every non-`data:` request answered 403, no file/content
  access, no JS bridge, no new windows; JavaScript only after an explicit tap, per preview.
- Downloads attach no cookies or tokens. Authenticated server media keeps the in-app Save path.
- Clarify answers go only to the open session's own prompt id and generation.

## Not done (needs the desktop source or a live server change)
- Desktop artifact/tour/preview server requests (`preview.*`, `tour`, `theme.*`) — desktop-only.
- `secret.request` masked input on mobile (kept as a notice to avoid handling secrets on the phone).
