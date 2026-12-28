# JaWa: Java WhatsApp Library

[![build](https://github.com/jochris/JaWa/actions/workflows/build.yml/badge.svg)](https://github.com/jochris/JaWa/actions/workflows/build.yml)
[![license](https://img.shields.io/badge/license-GPL--3.0--or--later-blue)](LICENSE)
[![java](https://img.shields.io/badge/java-compatible-orange)](https://openjdk.org/)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.jochris/JaWa)](https://central.sonatype.com/artifact/io.github.jochris/JaWa)

> **Java** library for WhatsApp Web Multi-Device protocol.
> Connects backend services, bots, and applications to WhatsApp Web features (Signal E2EE encryption, binary node codecs, QR & Phone pairing, CTA buttons, carousels, lists, and group management).

---

## 📦 Installation

Import `JaWa` as a dependency into your Java project:

### Maven

```xml
<dependency>
    <groupId>io.github.jochris</groupId>
    <artifactId>JaWa</artifactId>
    <version>0.0.8</version>
</dependency>
```

### Gradle

```groovy
implementation 'io.github.jochris:JaWa:0.0.8'
```

---

## 🏗️ Architecture Layout

`JaWa` is structured into clean, domain-driven packages:

```text
id.jawa
├── client/                     Primary Client Facade & Modular Sub-Services
├── protocol/                   Wire Protocol, Codecs & Cryptography
│   ├── connection/             WebSocket, Noise XX Handshake & Transport
│   ├── codec/                  Binary XML Node Encoder / Decoder
│   └── crypto/                 Cryptography & Byte Utilities
├── domain/                     Core Domain Models & Store Interfaces
│   ├── model/                  JID, Auth Credentials, Receipt & Protocol Models
│   └── store/                  File & In-Memory Persistence Stores
└── feature/                    Feature Subsystems
    ├── pairing/                QR, Phone-Code & Passkey Pairing Handshake
    ├── messaging/              E2EE Messaging, Group Actions & USync Query
    ├── media/                  Media Encrypt/Decrypt & Upload/Download
    ├── appstate/               Multi-Device AppState Sync & LtHash
    ├── identity/               LID/PN Mapping & Privacy Tokens (tctoken)
    ├── history/                History Sync Download & State Extraction
    ├── newsletter/             Channels, Admin, Polls & Plaintext Media
    ├── community/              Communities & Hidden Subgroups
    ├── status/                 Personal/Group Status, Mentions & Privacy
    ├── business/               Catalog MEX, Business Profile, Greeting/Away Automation
    ├── payment/                Payment Messages & Checkout Native Flows
    ├── interactive/            Templates, Poll V6, Quiz, Image Polls & Events
    ├── bot/                    Meta AI Prompts, Rich Messages & Reporting Tokens
    └── signal/                 E2EE Session Bootstrap & PreKey Management
```

---

## 🧩 Modular Sub-Services

`JaWaClient` organizes functionality into clean, domain-scoped sub-services for clearer and more discoverable API access:

```java
client.messages().sendText(chatJid, "Hello from JaWa!");
client.messages().sendReaction(chatJid, msgId, null, false, "👍");
String nextId = client.messages().generateMessageId();

client.groups().createGroup("Developers Chat", List.of("628123456789"));
client.groups().getGroupInviteLink(groupJid);
client.groups().joinGroupWithLink("https://chat.whatsapp.com/Code123");
client.groups().setGroupLocked(groupJid, true);
client.groups().setGroupAnnounce(groupJid, true);
client.groups().setDisappearingTimer(groupJid, 604800);

client.media().sendImage(chatJid, imageBytes, "image/jpeg", "Check this out!");

client.newsletters().sendText(newsletterJid, "New update published!");

client.profile().updateStatus("Building with JaWa ☕");

client.chats().subscribePresence(targetJid);
client.chats().sendChatPresence(chatJid, ChatPresence.COMPOSING);
client.chats().setDisappearingTimer(chatJid, 86400);
```

> [!NOTE]
> All legacy top-level methods on `JaWaClient` (e.g. `client.sendText(...)`, `client.createGroup(...)`) remain fully supported for 100% backward compatibility.

---

## ✅ Live-Verified Message Patterns

The patterns below were verified against a real WhatsApp account in both a
private chat and a group. A server ACK alone does not prove a message
renders, so prefer the high-level `client.messages()` / `client.media()`
send APIs: they apply the wrapping and addressing current WhatsApp clients
require, which raw `MessageEncoder` output sent through `sendMessage(...)`
does not.

| Message | Live-verified pattern |
| :--- | :--- |
| Text & quote reply | `sendText(...)` in DM and group. DM encryption uses the recipient LID identity while routing stays on the PN JID; the own current device is excluded from pre-key bundle fetches. |
| Reaction | `sendReaction(...)`. For own group messages the reaction key omits `participant`; for other people's messages in LID-addressed groups the participant is the author LID. |
| CTA buttons | `sendCtaButtons(...)`. In DM the interactive message is wrapped in `viewOnceMessage` automatically; unwrapped interactive messages are ACKed by the server but silently dropped by clients. |
| Reply buttons | `sendButtonsMessage(...)` sends native-flow `quick_reply` buttons. The legacy `buttonsMessage` proto no longer renders. |
| Button list (dropdown) | `sendListMessage(...)` sends a native-flow `single_select` button in DM (view-once wrapped) and group. The legacy `listMessage` proto does not render on the phone apps and is rejected by the server in groups. |
| Poll, quiz, poll V6, image poll | `sendPoll(...)`, `sendQuiz(...)`, `sendAdvancedPoll(...)`, `sendImagePoll(...)` in DM and group. |
| Image, HD image, album, sticker, sticker pack | `client.media().sendImage/sendImageHd/sendAlbum/sendSticker/sendStickerPack(...)`. Uploads fall back across all media-connection CDN hosts when the first host is unreachable. |
| Rich message | `sendRichResponse(...)` with text, code, and table submessages in DM and group. |
| Template, event, carousel | `sendTemplate(...)`, `sendEvent(...)`, `sendCarousel(...)` in DM and group. |
| Personal Status | `sendStatusText(...)` with an explicit audience; PN audience JIDs are converted to LID when a mapping is known, and the Status stanza carries no `addressing_mode` attribute (the server rejects it with error 479). |
| Group Status | `sendGroupStatusText(...)` in the target group. |
| Payment request & checkout | `requestPayment(...)` followed by `cancelPaymentRequest(...)`, and `reviewAndPay(...)`, delivered to a private chat. Rendering and money movement still depend on market and business payment configuration. |
| Catalog read | `client.business().getCatalog(...)` / `getCollections(...)` against an account without a catalog return empty results; a non-business profile reads as `null`. |
| Meta AI prompt | `sendMetaAiPrompt(...)` is accepted and ACKed; a streamed reply was not observed in the live test window, so treat reply handling as unit-verified only. |

Phone pairing-code linking is also live-verified, including ignoring
non-`primary_hello` link-code notifications (such as `refresh_code`) that
arrive after `companion_finish` is sent.

---

## 🎛️ Client Configuration

`JaWaClient` provides fluent, chainable configuration options to customize bot and connection behavior:

```java
JaWaClient client = new JaWaClient(store)
    .autoReconnect(true)
    .autoReadReceipt(true)
    .autoComposingPresence(true)
    .autoPreKeyUpload(true);
```

### Configuration Options Reference

| Method | Default | Description |
| :--- | :--- | :--- |
| `.autoReconnect(boolean)` | `true` | Automatically reconnects with exponential backoff on transient socket disconnects. |
| `.autoReadReceipt(boolean)` | `false` | Sends an automatic `receipt type=read` (blue ticks) to the sender upon receiving inbound messages. |
| `.autoComposingPresence(boolean)` | `false` | Sends a `composing` presence status (typing...) prior to dispatching outgoing messages. |
| `.autoPreKeyUpload(boolean)` | `true` | Automatically uploads 30 fresh Signal One-Time PreKeys when server inventory falls below 5. |
| `.autoRetryResend(boolean)` | `true` | Answers retry receipts by re-encrypting recent sent messages for the requesting device. |
| `.autoPlaceholderResend(boolean)` | `true` | Asks the primary phone to resend unavailable/undecryptable messages. |
| `.maxIncomingRetryRequests(int)` | `10` | Caps answered retry requests per requester and message id. |
| `.placeholderResendMaxAgeDays(int)` | `14` | Oldest message age eligible for placeholder resend; `0` disables the age check. |
| `.placeholderResendDelaySeconds(int)` | `5` | Delay before placeholder request after a decrypt failure, cancelled if the sender resends first. |
| `.autoHistorySyncDownload(boolean)` | `true` | Downloads, decodes, and extracts history-sync chunks pushed by the primary phone. |
| `.passkeyAssertionSigner(AssertionSigner)` | `null` | WebAuthn assertion signer for Shortcake passkey-gated linking; the assertion must come from the account owner's authenticator. |
| `.autoPasskeyConfirmation(boolean)` | `true` | Auto-confirms Shortcake linking when a pairing handoff proof skips the code-matching UX. |
| `.sendReportingTokens(boolean)` | `true` | Stamps reporting tokens on eligible outgoing messages; required for delivery in groups containing Meta AI. |

---

<a id="feature-directory"></a><a id="daftar-panduan"></a>
## 📖 Quickstart Guide & Feature Directory

Use the interactive directory below to learn the basic workflow and quickly jump to working code examples and technical explanations for any feature:

### 🔄 Application Lifecycle Guide

1. **Auth & Signal Storage**: Initialize credential storage using `FileAuthStore` (`.session` file) or `SqliteAuthStore` (SQLite database).
2. **Client Initialization**: Create a `JaWaClient` instance with storage paths and configure connection options (auto-reconnect, auto-receipts, presence).
3. **Session Pairing**: Link your companion bot to WhatsApp on your primary phone using an 8-character pairing code (`requestPairingCode`) or ASCII terminal QR code scan.
4. **Event Listener**: Register a listener via `client.listener(...)` to handle incoming messages (`onMessage`), QR updates (`onQr`), connection state (`onConnected`), and other events.
5. **Sub-Services Access**: Send text messages, interactive buttons, media, stickers, manage groups, and configure privacy using structured sub-services (`client.messages()`, `client.groups()`, `client.media()`, `client.privacy()`, `client.chats()`, `client.newsletters()`, `client.profile()`).

---

### 📑 Feature Directory & Direct Links

#### 🔐 1. Authentication & Session Persistence
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 1 | **Phone Pairing Code** | Pair companion device with an 8-character code sent to your phone | [View Guide & Code](docs/features.md#phone-pairing) |
| 2 | **Terminal QR Code Pairing** | Scan ASCII QR matrix directly from the terminal console | [View Guide & Code](docs/features.md#qr-pairing) |
| 3 | **SQLite Database Session Storage** | Store sessions, keys, and credentials in SQLite with automatic vacuum | [View Guide & Code](docs/features.md#sqlite-store) |
| 4 | **Logout & Session Unlinking** | Safely terminate companion session and clear stored tokens | [View Guide & Code](docs/features.md#logout-session) |

#### 💬 2. Messaging & Interactive Features
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 5 | **LID to Phone Number Resolver** | Resolve LID-formatted sender JID to real phone number with persistent, anti-poisoning mapping | [View Guide & Code](docs/features.md#lid-pn) |
| 6 | **Interactive CTA Buttons & Lists** | Send interactive CTA buttons (URL, Copy Code, Quick Reply) & Dropdowns | [View Guide & Code](docs/features.md#buttons-list) |
| 7 | **Carousel Cards Slider** | Interactive horizontal scrolling card carousel with images and buttons | [View Guide & Code](docs/features.md#carousel) |
| 8 | **Message Starring & Chat Cleanup** | Star important messages, delete individual chats, or clear history | [View Guide & Code](docs/features.md#star-cleanup) |
| 9 | **Offline Sync Message Filtering** | Filter out historical offline messages received during reconnection | [View Guide & Code](docs/features.md#offline-sync) |
| 10 | **Companion Privacy Receipts** | Mark read locally without sending blue ticks (read-self and played-self) | [View Guide & Code](docs/features.md#privacy-receipts) |
| 32 | **Polls, Votes & Encrypted Add-ons** | Persistent message secrets, send/decrypt poll votes, enc reactions/comments, event responses, secret edits | [View Guide & Code](docs/features.md#poll-votes) |
| 33 | **Retry Receipts & Placeholder Resend** | Automatic re-encryption for devices that failed to decrypt, sender-key recovery, and unavailable-message recovery from the primary phone | [View Guide & Code](docs/features.md#retry-resend) |
| 34 | **History Sync & On-Demand History** | Bootstrap/recent/full/on-demand chat history chunks with LID, tctoken, and message-secret extraction | [View Guide & Code](docs/features.md#history-sync) |
| 35 | **Passkey (Shortcake) Linking** | WebAuthn-gated companion linking with assertion signer callback, handoff proof, and verification code | [View Guide & Code](docs/features.md#passkey-linking) |

#### 📸 3. Media, Documents & Stickers
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 11 | **Automatic Media Downloader** | Download and decrypt images, video, audio PTT, documents, and view-once | [View Guide & Code](docs/features.md#media-downloader) |
| 12 | **WebP Stickers (Static & Animated)** | Send static WebP stickers and animated stickers | [View Guide & Code](docs/features.md#stickers) |
| 13 | **Media Deletion from WhatsApp CDN** | Delete uploaded attachments directly from WhatsApp MMS CDN servers | [View Guide & Code](docs/features.md#media-delete) |
| 14 | **Media Retry Requests (404/410)** | Request phone re-upload for expired media and decrypt responses | [View Guide & Code](docs/features.md#media-retry) |

#### 👥 4. Groups & Communities
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 15 | **Advanced Group Administration** | Create groups, manage participants/admins, lock settings, invite links | [View Guide & Code](docs/features.md#group-admin) |
| 16 | **Group Invite Message Acceptance** | Accept and join WhatsApp groups from private invite messages | [View Guide & Code](docs/features.md#group-invite) |
| 17 | **Community Management** | Create communities, announcement group, hidden subgroups, membership settings, link/unlink groups | [View Guide & Code](docs/features.md#community) |

#### 📢 5. Channels & Newsletters
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 18 | **Newsletter & Channel Management** | Create/edit/delete channels, admin invites, followers, polls, plaintext media, follow, mute, reactions, live updates, message history | [View Guide & Code](docs/features.md#newsletter-channel) |

#### 🔒 6. Privacy & Security Settings
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 19 | **Privacy Settings & Ephemeral** | Configure last seen, online status, avatar, blue ticks, disappearing timers | [View Guide & Code](docs/features.md#privacy-settings) |
| 20 | **Blocklist Management** | Query blocked contacts, block and unblock users | [View Guide & Code](docs/features.md#blocklist) |
| 21 | **Status Updates & Privacy** | Personal/group Status, mentions, deletion, top-level `<status>` receiving, audience privacy | [View Guide & Code](docs/features.md#status-privacy) |
| 22 | **Profile, Privacy & Blocklist API** | Unified API for about status, profile picture, and blocklist actions | [View Guide & Code](docs/features.md#profile-privacy-api) |

#### 👤 7. Profile, Contacts & WhatsApp Business
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 23 | **Profile Text Status (About / Bio)** | Update user About bio text status via WhatsApp MEX GraphQL mutation | [View Guide & Code](docs/features.md#about-bio) |
| 24 | **High-Resolution Profile Pictures** | Fetch high-resolution (HD) profile photos and thumbnail previews | [View Guide & Code](docs/features.md#profile-picture) |
| 25 | **Contact QR & Business Short Links** | Generate contact QR links and resolve wa.me/message short links | [View Guide & Code](docs/features.md#qr-shortlinks) |
| 26 | **Business Profiles & USync Info** | Query operating hours, address, email, categories, and multi-field USync | [View Guide & Code](docs/features.md#biz-usync) |
| 27 | **Order Details (Business Commerce)** | Parse checkout order details, items, currency, and total amount | [View Guide & Code](docs/features.md#order-details) |
| 36 | **Catalog & Business Tools** | Browse catalog/collections/products via MEX, edit business profile and cover photo, quick replies, greeting/away automation, SMB agent and chat assignment sync | [View Guide & Code](docs/features.md#catalog-business) |
| 37 | **Payments & Checkout** | Payment request/send/decline/cancel, incoming PaymentInfo status, invoice, order card, review-and-pay and payment-info native flows, order status | [View Guide & Code](docs/features.md#payments-checkout) |
| 38 | **Interactive Templates, Poll V6, Quiz, Image Polls & Events** | Hydrated templates, catalog native-flow buttons, extended/quiz/image polls, add-option, calendar events with encrypted RSVP | [View Guide & Code](docs/features.md#interactive-polls-events) |
| 39 | **Albums, HD Media, Sticker Packs & Media Retry** | Album association, HD image/video dual upload, sticker pack/sound, expired-CDN re-upload retry, channel media metadata | [View Guide & Code](docs/features.md#advanced-media) |
| 28 | **Updating Push Name** | Update companion device display name broadcasted to contacts | [View Guide & Code](docs/features.md#push-name) |
| 29 | **Meta AI Bot Discovery** | Discover WhatsApp Meta AI personas and bot accounts registered on server | [View Guide & Code](docs/features.md#bot-discovery) |

#### ⚙️ 8. Chat & Call Management
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 30 | **Chat Management (Pin, Mute, Archive)** | Pin chats, archive, mute notifications, and configure disappearing messages | [View Guide & Code](docs/features.md#chat-management) |
| 31 | **Call Management** | Detect incoming calls and reject voice or video calls programmatically | [View Guide & Code](docs/features.md#call-management) |

---

## 🚀 Code Examples & Detailed Guides

Full per-feature guides live in [docs/features.md](docs/features.md). Runnable topic examples live in `examples/id/jawa/`.

## 📄 License

This project is licensed under the terms of the **GNU General Public License v3.0** (GPL-3.0-or-later). See [LICENSE](LICENSE) for details.

