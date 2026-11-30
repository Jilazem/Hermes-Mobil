# Hermes Web in the Android application

The 8.0 preview includes the gateway's current web application in a dedicated Android activity. Open **Hermes Web** from the conversation home screen or the chat menu. Native phone controls and macros remain available after returning from the web screen.

## Mobile presentation

The mobile wrapper removes the large top buttons and persistent connection-switch footer. Its own 56 dp header is hidden by default, leaving the web conversation's compact session row as the only heading. **Üst çubuğu göster** restores the optional native header; login and connection errors can also reveal it. Back, appearance and overflow controls have 48 dp touch targets when shown. Loading uses a thin progress indicator. Appearance and actions use themed, scrollable sheets, and the right edge opens a shortcuts drawer.

The default **Hermes** appearance uses an original ink/lavender palette. **Sade** uses dark green, **Sıcak** uses dark cocoa and amber, and **Gece** uses near-black and cool blue. All four mobile choices are dark. The selected appearance is remembered locally. These are presentation presets over the same server data, not separate assistants or branded replicas.

Compact mode hides desktop titlebar controls and the developer status strip on phone-sized viewports. Pull inward from the left 24 dp edge to open conversations/bots, or from the right edge to open the native Hermes shortcuts drawer. A reverse horizontal swipe closes an open panel. The gesture requires 72 dp of mostly horizontal movement; ordinary vertical scrolling, short touches, central code scrolling and multitouch are not claimed. Back closes an open panel before navigating away. The overflow sheet also exposes both panels and server settings. Disabling **Sade web kontrolleri** restores the web buttons. The inspected compact session tab row remains visible while its desktop-only top gap is reduced.

The live gateway's right-sidebar command did not reveal a panel in the tested empty-session state. The mobile right-edge drawer therefore provides local shortcuts to appearance, refresh, browser, connection selection and native app return; it does not claim to display a working server file browser. The left drawer and server-settings action use the existing web controls. Presentation CSS and gestures do not edit messages, authenticate requests or expose native device tools. Future gateway changes may require adapting selectors. Android's system back gestures may take priority at the extreme edge when gesture navigation is enabled; the menu remains a fallback.

## Address selection

- A private-network Dashboard address on port 9120 maps to the web application on port 9150.
- A public HTTPS reverse-proxy origin keeps its existing port. The app does not invent a public `:9150` endpoint or downgrade HTTPS.
- An explicit `webappUrlConfig` takes precedence. The configured remote address is offered as an alternate entry when present.
- No extra launcher icon is created. The activity is not exported.

The **Bağlantı seç** sheet names local and remote entries explicitly, shows the active selection, and remembers it per server/account profile. Known root-level `#/local-…` conversation routes are preserved when changing between these configured origins. Login query parameters and OAuth fragments are never copied to another origin. An unfinished composer draft prompts before changing connections. The last recognized conversation route can resume after reopening; unknown or mounted application routes keep their configured entry instead of guessing.

Web sign-in remains separate for each origin. The regular password-login redirect can drop the conversation fragment; the wrapper retains the validated pending session route and returns to it once the login lands on the matching origin. No password or native token is added to that URL.

## Supported Android interactions

The wrapper provides back navigation, refresh, local/remote switching, a browser fallback, document-picker uploads, user-selected file saving, media playback and a full-screen video surface. Microphone/camera requests are limited to the configured gateway origins, shown to the user and subject to Android permissions. Downloads are streamed, bounded to 256 MiB and do not forward cookies through redirects. Blob downloads and external authentication flows can use the browser fallback.

Normal text selection, links and the current server renderer are supplied by the web application. This avoids rebuilding every desktop content type in the legacy native Markdown renderer. It does not guarantee that every server page already has a good phone layout; those require signed-in visual acceptance.

## Authentication and boundaries

The web page uses its regular cookie sign-in. Native Dashboard/phone tokens are not placed in URLs, local storage or injected JavaScript. A separate sign-in may be required; a working native token is not proof of a working web session. Cookies stay in this application's WebView profile, and changing the selected server/account expires the known origin's root cookies rather than silently reusing another account's web session. OAuth flows requiring an external browser can use the browser button.

Only configured gateway origins can navigate inside the view. Other user-initiated HTTP(S) links open in the browser. File/content access and mixed content are disabled; TLS certificate errors are cancelled. There is no JavaScript-to-native phone-control bridge. These choices follow Android's [WebView guidance](https://developer.android.com/develop/ui/views/layout/webapps/webview) and [native bridge security guidance](https://developer.android.com/privacy-and-security/risks/insecure-webview-native-bridges).

## Current compatibility finding

The live gateway was observed accepting a WebSocket connection and creating a session, then rejecting `session.activate` as unavailable. The native chat now offers an explicit web continuation button for this class of protocol mismatch. It does not pretend that a rejected native message received a model answer. A controlled native message/answer test has not passed on this backend.

The older optional Studio adapter remains separate from the gateway's own web bots and sessions. Team membership synchronization has client/server code and isolated acceptance evidence; this does not mean the adapter has been promoted into production or that its execution policy has been installed in the current gateway.

## Verification status

URL-policy tests cover reverse-proxy port preservation, configured origins, subdomain/port spoofing, credential-bearing origins, unsafe schemes and public cleartext. Native phone, task listing and an authenticated read-only battery call have separate physical-device evidence. Signed-in web chat, uploads, downloads and media require real-device acceptance; wrapper code alone is not that proof. Android Auto vehicle behavior is also a separate acceptance item.

Build 41 completed normal existing-account sign-in on the physical phone. Both authentication and session-list endpoints returned HTTP 200; the cookie session survived force-stop and reopening. This does not establish model-response success or complete desktop-history synchronization.
