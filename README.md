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
| 1 | **Phone Pairing Code** | Pair companion device with an 8-character code sent to your phone | [View Guide & Code](#phone-pairing) |
| 2 | **Terminal QR Code Pairing** | Scan ASCII QR matrix directly from the terminal console | [View Guide & Code](#qr-pairing) |
| 3 | **SQLite Database Session Storage** | Store sessions, keys, and credentials in SQLite with automatic vacuum | [View Guide & Code](#sqlite-store) |
| 4 | **Logout & Session Unlinking** | Safely terminate companion session and clear stored tokens | [View Guide & Code](#logout-session) |

#### 💬 2. Messaging & Interactive Features
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 5 | **LID to Phone Number Resolver** | Resolve LID-formatted sender JID to real phone number with persistent, anti-poisoning mapping | [View Guide & Code](#lid-pn) |
| 6 | **Interactive CTA Buttons & Lists** | Send interactive CTA buttons (URL, Copy Code, Quick Reply) & Dropdowns | [View Guide & Code](#buttons-list) |
| 7 | **Carousel Cards Slider** | Interactive horizontal scrolling card carousel with images and buttons | [View Guide & Code](#carousel) |
| 8 | **Message Starring & Chat Cleanup** | Star important messages, delete individual chats, or clear history | [View Guide & Code](#star-cleanup) |
| 9 | **Offline Sync Message Filtering** | Filter out historical offline messages received during reconnection | [View Guide & Code](#offline-sync) |
| 10 | **Companion Privacy Receipts** | Mark read locally without sending blue ticks (read-self and played-self) | [View Guide & Code](#privacy-receipts) |
| 32 | **Polls, Votes & Encrypted Add-ons** | Persistent message secrets, send/decrypt poll votes, enc reactions/comments, event responses, secret edits | [View Guide & Code](#poll-votes) |
| 33 | **Retry Receipts & Placeholder Resend** | Automatic re-encryption for devices that failed to decrypt, sender-key recovery, and unavailable-message recovery from the primary phone | [View Guide & Code](#retry-resend) |
| 34 | **History Sync & On-Demand History** | Bootstrap/recent/full/on-demand chat history chunks with LID, tctoken, and message-secret extraction | [View Guide & Code](#history-sync) |
| 35 | **Passkey (Shortcake) Linking** | WebAuthn-gated companion linking with assertion signer callback, handoff proof, and verification code | [View Guide & Code](#passkey-linking) |

#### 📸 3. Media, Documents & Stickers
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 11 | **Automatic Media Downloader** | Download and decrypt images, video, audio PTT, documents, and view-once | [View Guide & Code](#media-downloader) |
| 12 | **WebP Stickers (Static & Animated)** | Send static WebP stickers and animated stickers | [View Guide & Code](#stickers) |
| 13 | **Media Deletion from WhatsApp CDN** | Delete uploaded attachments directly from WhatsApp MMS CDN servers | [View Guide & Code](#media-delete) |
| 14 | **Media Retry Requests (404/410)** | Request phone re-upload for expired media and decrypt responses | [View Guide & Code](#media-retry) |

#### 👥 4. Groups & Communities
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 15 | **Advanced Group Administration** | Create groups, manage participants/admins, lock settings, invite links | [View Guide & Code](#group-admin) |
| 16 | **Group Invite Message Acceptance** | Accept and join WhatsApp groups from private invite messages | [View Guide & Code](#group-invite) |
| 17 | **Community Management** | Create communities, announcement group, hidden subgroups, membership settings, link/unlink groups | [View Guide & Code](#community) |

#### 📢 5. Channels & Newsletters
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 18 | **Newsletter & Channel Management** | Create/edit/delete channels, admin invites, followers, polls, plaintext media, follow, mute, reactions, live updates, message history | [View Guide & Code](#newsletter-channel) |

#### 🔒 6. Privacy & Security Settings
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 19 | **Privacy Settings & Ephemeral** | Configure last seen, online status, avatar, blue ticks, disappearing timers | [View Guide & Code](#privacy-settings) |
| 20 | **Blocklist Management** | Query blocked contacts, block and unblock users | [View Guide & Code](#blocklist) |
| 21 | **Status Updates & Privacy** | Personal/group Status, mentions, deletion, top-level `<status>` receiving, audience privacy | [View Guide & Code](#status-privacy) |
| 22 | **Profile, Privacy & Blocklist API** | Unified API for about status, profile picture, and blocklist actions | [View Guide & Code](#profile-privacy-api) |

#### 👤 7. Profile, Contacts & WhatsApp Business
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 23 | **Profile Text Status (About / Bio)** | Update user About bio text status via WhatsApp MEX GraphQL mutation | [View Guide & Code](#about-bio) |
| 24 | **High-Resolution Profile Pictures** | Fetch high-resolution (HD) profile photos and thumbnail previews | [View Guide & Code](#profile-picture) |
| 25 | **Contact QR & Business Short Links** | Generate contact QR links and resolve wa.me/message short links | [View Guide & Code](#qr-shortlinks) |
| 26 | **Business Profiles & USync Info** | Query operating hours, address, email, categories, and multi-field USync | [View Guide & Code](#biz-usync) |
| 27 | **Order Details (Business Commerce)** | Parse checkout order details, items, currency, and total amount | [View Guide & Code](#order-details) |
| 36 | **Catalog & Business Tools** | Browse catalog/collections/products via MEX, edit business profile and cover photo, quick replies, greeting/away automation, SMB agent and chat assignment sync | [View Guide & Code](#catalog-business) |
| 37 | **Payments & Checkout** | Payment request/send/decline/cancel, incoming PaymentInfo status, invoice, order card, review-and-pay and payment-info native flows, order status | [View Guide & Code](#payments-checkout) |
| 38 | **Interactive Templates, Poll V6, Quiz, Image Polls & Events** | Hydrated templates, catalog native-flow buttons, extended/quiz/image polls, add-option, calendar events with encrypted RSVP | [View Guide & Code](#interactive-polls-events) |
| 39 | **Albums, HD Media, Sticker Packs & Media Retry** | Album association, HD image/video dual upload, sticker pack/sound, expired-CDN re-upload retry, channel media metadata | [View Guide & Code](#advanced-media) |
| 28 | **Updating Push Name** | Update companion device display name broadcasted to contacts | [View Guide & Code](#push-name) |
| 29 | **Meta AI Bot Discovery** | Discover WhatsApp Meta AI personas and bot accounts registered on server | [View Guide & Code](#bot-discovery) |

#### ⚙️ 8. Chat & Call Management
| No | Feature & Topic | Description | Direct Navigation |
| :--- | :--- | :--- | :--- |
| 30 | **Chat Management (Pin, Mute, Archive)** | Pin chats, archive, mute notifications, and configure disappearing messages | [View Guide & Code](#chat-management) |
| 31 | **Call Management** | Detect incoming calls and reject voice or video calls programmatically | [View Guide & Code](#call-management) |

---

## 🚀 Code Examples & Detailed Guides

<a id="sec-1"></a><a id="lid-pn"></a>
### 1. Extract & Resolve Phone Number (PN)

Extract clean phone number digits from incoming sender JID, with automatic persistent LID-to-PN resolution via `client.pnForLid(...)`:

JaWa persists LID/PN mappings and trusted-contact privacy tokens (`tctoken`) in `FileAuthStore`, `SqliteAuthStore`, or `identity.kv` under the Signal directory. Mappings are learned from USync, blocklist, own identity, server privacy-token notifications, and successfully decrypted messages. Unauthenticated `sender_pn` / `participant_pn` attributes are never trusted by themselves, and authenticated-message hints cannot overwrite an existing mapping, which prevents LID poisoning. Valid tctokens are attached automatically to 1:1 messages, profile-picture queries, presence subscriptions, and USync user-info queries; issuance is deduplicated by 7-day bucket and expired tokens are pruned after the 4-bucket window.

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.store.FileAuthStore;
import id.jawa.feature.messaging.MessageReceiver;

import java.nio.file.Path;

public class PhoneNumberResolverExample {

    public static void main(String[] args) throws Exception {
        FileAuthStore store = new FileAuthStore(Path.of("sessions/bot.session"));
        JaWaClient client = new JaWaClient(store, Path.of("sessions/bot.signal")).autoReconnect(true);

        client.listener(new JaWaClient.Listener() {
            @Override
            public void onConnected() {
                System.out.println("Bot connected!");
            }

            @Override
            public void onMessage(MessageReceiver.Decoded d) {
                String senderJid = d.senderJid();
                String phoneNumber = extractPhoneNumber(client, senderJid);

                System.out.println("Message from Phone Number: +" + phoneNumber);
                System.out.println("Raw Sender JID     : " + senderJid);
            }
        });

        client.connect();
        client.join();
    }

    public static String extractPhoneNumber(JaWaClient client, String senderJid) {
        if (senderJid == null) return "";

        String userPart = senderJid.split("@")[0].split(":")[0];

        String mappedPn = client.pnForLid(userPart + "@lid").orElse(null);
        if (mappedPn != null) {
            return mappedPn.split("@")[0].split(":")[0].replaceAll("[^0-9]", "");
        }

        return userPart.replaceAll("[^0-9]", "");
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="poll-votes"></a>
### Polls, Votes & Encrypted Add-ons (Message Secrets)

JaWa persists the 32-byte `messageSecret` of every sent/received message that carries one, plus poll name/options, in `FileAuthStore`, `SqliteAuthStore` (`message_secrets` table), or `message-secrets.kv` under the Signal directory. Lookup resolves LID/PN sender forms. Secrets are deleted on revoke and on chat delete/clear. Poll and event creations without a secret get one automatically before sending.

Incoming encrypted add-ons are decrypted automatically when the parent secret is known and attached to `decoded.addon()`: poll votes (`selectedOptions` resolved from stored poll metadata, plus raw hashes), encrypted reactions, encrypted comments, event responses, and secret-encrypted message/event edits.

```java
// Create a poll (secret generated and stored automatically)
client.messages().sendPoll(groupJid, "Makan apa?",
    List.of("Nasi", "Mie", "Sate"), 1);

// Vote on a received poll creation message
client.messages().sendPollVote(pollDecoded, List.of("Mie"));

// Or vote by ids
client.messages().sendPollVote(groupJid, pollMsgId, pollSenderJid,
    List.of("Mie"));

// Read decrypted add-ons in the listener
client.listener(new JaWaClient.Listener() {
    @Override
    public void onMessage(MessageReceiver.Decoded d) {
        if (d.addon() != null) {
            switch (d.addon().kind()) {
                case POLL_VOTE -> System.out.println(
                    "Vote: " + d.addon().selectedOptions());
                case ENC_REACTION -> System.out.println(
                    "Reaction: " + d.addon().reaction().getText());
                case MESSAGE_EDIT, EVENT_EDIT, ENC_COMMENT ->
                    System.out.println("Addon text: " + d.text());
                case EVENT_RESPONSE -> System.out.println(
                    "RSVP: " + d.addon().eventResponse().getResponse());
            }
        }
    }
});

// Encrypted reaction/comment and secret edit (secret must be stored)
client.messages().sendEncReaction(groupJid, targetMsgId, targetSenderJid, "🔥");
client.messages().sendSecretEdit(chatJid, ownMsgId, "teks baru");
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="retry-resend"></a>
### Retry Receipts, Sender-Key Recovery & Placeholder Resend

JaWa keeps the last 256 sent messages in memory. When another device sends a retry receipt, the original message is re-encrypted for that single requesting device: group resends embed a fresh sender-key distribution message, own-device resends are wrapped as device-sent messages, and a fresh pre-key bundle in the receipt (or a stale session from retry count two) rebuilds the Signal session first. Messages that have left the cache can still be answered through a `messageRetryLookup` callback that returns the original `Wa.Message` from your own storage.

Inbound decrypt failures send a retry receipt automatically (up to five attempts, seeded from the stanza `count` after a restart). From the second attempt, or immediately when a group sender key is missing, the receipt carries a fresh one-time pre-key bundle so the sender can rebuild the session. Failed group messages are cached and decoded locally as soon as the sender-key distribution message arrives. Partial send failures are tracked per recipient: DM recipients whose identity was untrusted and group members whose sender-key distribution failed are logged, and their devices can recover through the same retry flow.

Messages that arrive as `<unavailable/>` placeholders, and messages that stay undecryptable, are requested again from the primary phone with a peer placeholder-resend request. View-once, sender-drop, hosted, and bot placeholders are not recoverable and are only reported. Recovered messages are dispatched through `onMessage` with `unavailableRequestId` set, and placeholder responses are accepted only from your own account. Use `onUnavailable` / `onUndecryptable` listener callbacks to observe failures, and `client.messages().requestPlaceholderResend(...)` / `sendPeerMessage(...)` for manual peer requests.

```java
client.autoRetryResend(true)
      .autoPlaceholderResend(true)
      .placeholderResendDelaySeconds(5)
      .messageRetryLookup((requesterJid, chatJid, msgId) ->
          myStore.findMessage(chatJid, msgId)); // Wa.Message or null

client.listener(new JaWaClient.Listener() {
    @Override
    public void onUnavailable(RetryManager.UnavailableMessage u) {
        System.out.println("Unavailable " + u.kind() + " id=" + u.msgId());
    }

    @Override
    public void onUndecryptable(RetryManager.UndecryptableMessage u) {
        System.out.println("Undecryptable id=" + u.msgId()
            + " retry=" + u.retryCount());
    }
});
```

[↑ Back to Feature Directory](#feature-directory)

---


<a id="history-sync"></a>
### History Sync & On-Demand History

History chunks pushed by the primary phone (`HISTORY_SYNC_NOTIFICATION`) are handled automatically: inline bootstrap payloads are inflated directly, larger chunks are downloaded as encrypted media (`WhatsApp History Keys`), hash-verified, zlib-inflated, decoded into `HistorySync`, and deduplicated per chunk. Before `Listener.onHistorySync(chunk)` runs, JaWa extracts the state history carries into the persisted stores: authoritative LID/PN mappings, conversation tctokens (with sender timestamps, so bucket re-issuance does not restart), and per-message secrets from `WebMessageInfo.messageSecret` including poll metadata, so poll votes and encrypted add-ons on historical messages decrypt later. Downloaded blobs are deleted from the CDN afterwards. Set `.autoHistorySyncDownload(false)` to receive the raw notification through `onMessage` and call `client.downloadHistorySync(notification)` yourself.

Older messages of one chat can be requested on demand; the answer arrives as another chunk with sync type `ON_DEMAND`. Full-history and chunk-retry peer answers surface through `onHistorySyncRequestResponse`.

```java
client.listener(new JaWaClient.Listener() {
    @Override
    public void onHistorySync(HistorySyncManager.Chunk chunk) {
        System.out.println(chunk.sync().getSyncType() + ": "
            + chunk.conversations().size() + " chats, "
            + chunk.messages().size() + " messages, extracted "
            + chunk.extraction().lidMappings() + " mappings, "
            + chunk.extraction().privacyTokens() + " tctokens, "
            + chunk.extraction().messageSecrets() + " secrets");
    }
});

// 50 messages before the oldest known message of a chat
client.messages().requestHistorySync(chatJid, oldestMsgId, false, 50,
    oldestMsgTimestampMs);

// Or ask the phone for a full history sync
client.messages().requestFullHistorySync();
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="passkey-linking"></a>
### Passkey (Shortcake) Linking

Some accounts are gated behind a passkey: after QR or pairing-code registration the server pushes `passkey_prologue_request` instead of completing the link, and the account owner must produce a WebAuthn assertion with their own authenticator. There is no headless bypass; JaWa drives the Shortcake (CRSC) handshake (prologue with commit-reveal ephemeral identity, ADV-secret handoff proof with secret rotation, companion nonce reveal, verification code, and the AES-GCM encrypted pairing request) and delegates only the assertion to your signer.

```java
client.passkeyAssertionSigner(options ->
    myAuthenticator.sign(options.rawJson())); // CompletableFuture<Assertion>

client.listener(new JaWaClient.Listener() {
    @Override
    public void onPasskeyRequest(PasskeyPairing.RequestOptions options,
                                 boolean hasSigner) {
        System.out.println("Passkey required, rpId=" + options.rpId());
    }

    @Override
    public void onPasskeyConfirmation(PasskeyPairing.Confirmation confirmation) {
        if (!confirmation.skipHandoffUX()) {
            System.out.println("Confirm this code on your phone: "
                + confirmation.code());
            // After the user confirms it matches:
            // client.sendPasskeyConfirmation();
        }
    }
});
```

Without a signer, `onPasskeyRequest` still fires and the application can obtain the assertion itself (for example in a `web.whatsapp.com` browser context) and call `client.sendPasskeyResponse(assertion)`. When a valid handoff proof lets both sides skip the code-matching UX, JaWa confirms automatically unless `.autoPasskeyConfirmation(false)` is set.

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-2"></a><a id="phone-pairing"></a>
### 2. Phone Pairing Code Connection

Connect and pair using an 8-character pairing code sent directly to your phone number:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.store.FileAuthStore;

import java.nio.file.Path;
import java.util.List;

public class PhonePairingExample {

    public static void main(String[] args) throws Exception {
        FileAuthStore store = new FileAuthStore(Path.of("sessions/phone.session"));
        JaWaClient client = new JaWaClient(store, Path.of("sessions/phone.signal"))
                .autoReconnect(true)
                .autoReadReceipt(true)
                .autoComposingPresence(false)
                .autoPreKeyUpload(true);

        client.listener(new JaWaClient.Listener() {
            @Override
            public void onQr(List<String> qrs) {
                String targetPhone = "6285607589072";
                client.requestPairingCode(targetPhone, null).whenComplete((code, err) -> {
                    if (err != null) {
                        System.err.println("Failed to get pairing code: " + err.getMessage());
                        return;
                    }
                    System.out.println("==================================================");
                    System.out.println("📱 Target Phone Number: +" + targetPhone);
                    System.out.println("🔑 Pairing Code      : " + code.substring(0, 4) + "-" + code.substring(4));
                    System.out.println("==================================================");
                });
            }

            @Override
            public void onConnected() {
                System.out.println("🎉 Connected and paired successfully via Phone Code!");
            }
        });

        client.connect();
        client.join();
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-3"></a><a id="qr-pairing"></a>
### 3. Terminal QR Code Pairing

Connect and pair by scanning an ASCII QR matrix in the terminal:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.store.FileAuthStore;
import id.jawa.feature.pairing.QrTerminal;

import java.nio.file.Path;
import java.util.List;

public class QrPairingExample {

    public static void main(String[] args) throws Exception {
        FileAuthStore store = new FileAuthStore(Path.of("sessions/qr.session"));
        JaWaClient client = new JaWaClient(store, Path.of("sessions/qr.signal")).autoReconnect(true);

        client.listener(new JaWaClient.Listener() {
            @Override
            public void onQr(List<String> qrs) {
                if (!qrs.isEmpty()) {
                    System.out.println("\n>>> Scan this QR code with WhatsApp Linked Devices:\n");
                    System.out.print(QrTerminal.render(qrs.get(0)));
                }
            }

            @Override
            public void onConnected() {
                System.out.println("🎉 Connected successfully via QR Scan!");
            }
        });

        client.connect();
        client.join();
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-4"></a><a id="buttons-list"></a>
### 4. Interactive CTA Buttons & Selection Lists

Send rich interactive call-to-action buttons (URL link, copy promo code, quick reply), reply buttons, and single-selection dropdown lists. Always use the high-level send APIs below, in DM and group alike: in a private chat JaWa wraps the interactive message in `viewOnceMessage` (unwrapped interactive messages are ACKed but never rendered), `sendButtonsMessage` emits native-flow `quick_reply` buttons, and `sendListMessage` emits a native-flow `single_select` button list. The legacy `buttonsMessage` / `listMessage` protos no longer render on current clients and are kept only for parsing/raw use.

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.feature.messaging.MessageEncoder.CtaButton;
import id.jawa.feature.messaging.MessageEncoder.ListRow;
import id.jawa.feature.messaging.MessageEncoder.ListSection;
import id.jawa.feature.messaging.MessageEncoder.QuickReplyButton;

import java.util.List;

public class ButtonsAndListExample {

    public static void sendCtaButtons(JaWaClient client, String chatJid) {
        client.messages().sendCtaButtons(
            chatJid,
            "*Interactive CTA Buttons Example*",
            "Choose an action below:",
            List.of(
                CtaButton.url("🌐 Visit GitHub", "https://github.com/jochris/JaWa"),
                CtaButton.copy("📋 Copy Code", "JAWA-PROMO-2026"),
                CtaButton.quickReply("🏓 Ping Bot", "ping_cmd")
            ));
    }

    public static void sendReplyButtons(JaWaClient client, String chatJid) {
        client.messages().sendButtonsMessage(
            chatJid,
            "*Reply Buttons Example*",
            "Choose one:",
            List.of(
                new QuickReplyButton("ping_cmd", "🏓 Ping"),
                new QuickReplyButton("info_cmd", "ℹ️ Info")
            ));
    }

    public static void sendDropdownList(JaWaClient client, String chatJid) {
        client.messages().sendListMessage(
            chatJid,
            "Dropdown Selection List Example",
            "Select an option from the menu:",
            "JaWa",
            "Open Menu 📋",
            List.of(
                new ListSection("Main Actions", List.of(
                    new ListRow("ping_cmd", "Ping Server", "Check server uptime & health"),
                    new ListRow("menu_cmd", "Show Menu", "Display main navigation")
                )),
                new ListSection("Demos", List.of(
                    new ListRow("buttons_cmd", "CTA Buttons", "Test interactive buttons"),
                    new ListRow("carousel_cmd", "Carousel Slider", "Test card carousel")
                ))
            ));
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-5"></a><a id="carousel"></a>
### 5. Carousel Cards Slider

Send horizontal scrolling carousel cards featuring images, descriptions, and action buttons:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.feature.messaging.MessageEncoder.CtaButton;

import java.util.List;

public class CarouselExample {

    public static void sendCarouselSlider(JaWaClient client, String chatJid, byte[] imageBytes) {
        List<JaWaClient.CarouselCardInput> cards = List.of(
            new JaWaClient.CarouselCardInput(
                "Card 1: Feature Overview",
                "Learn more about JaWa features",
                imageBytes,
                "image/jpeg",
                "Slide 1",
                List.of(CtaButton.quickReply("Select Card 1", "card_1_cmd"))
            ),
            new JaWaClient.CarouselCardInput(
                "Card 2: Documentation",
                "Read the official guide & docs",
                imageBytes,
                "image/jpeg",
                "Slide 2",
                List.of(CtaButton.quickReply("Select Card 2", "card_2_cmd"))
            )
        );

        client.sendCarousel(chatJid, "*Swipe cards horizontally:*", "Carousel Demo", cards, null);
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-6"></a><a id="sqlite-store"></a>
### 6. SQLite Database Session Storage & Maintenance

Save and restore WhatsApp credentials & session state using an SQLite database (`SqliteAuthStore`):

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.store.SqliteAuthStore;

import java.nio.file.Path;
import java.util.Map;

public class SqliteSessionExample {

    public static void main(String[] args) throws Exception {
        SqliteAuthStore store = new SqliteAuthStore(Path.of("sessions/app.db"));

        boolean isHealthy = store.checkIntegrity();
        store.vacuum();
        Map<String, Integer> stats = store.getStats();

        JaWaClient client = new JaWaClient(store, Path.of("sessions/app.signal")).autoReconnect(true);

        client.listener(new JaWaClient.Listener() {
            @Override
            public void onConnected() {
                System.out.println("🎉 Connected using SQLite Database session store!");
            }
        });

        client.connect();
        client.join();
    }
}
```

#### SQLite Maintenance API Reference

| Method | Description |
| :--- | :--- |
| `store.checkIntegrity()` | Runs `PRAGMA integrity_check` to verify database health. Returns `true` if intact. |
| `store.vacuum()` | Executes `VACUUM` to compact disk size and reclaim unused space after pruning prekeys. |
| `store.getStats()` | Returns active row counts across `credentials`, `sessions`, `prekeys`, `sender_keys`, `appstate_keys`, `lid_mappings`, `privacy_tokens`, and `message_secrets`. |
| `store.clearAll()` | Clears all stored records and keys for clean session unpairing and reset. |

#### Custom Database Store

Applications with their own database can implement `PersistentStore` from `id.jawa.domain.store` and pass that instance to the `JaWaClient` constructor, with no Signal directory needed. JaWa then routes credentials, LID mappings, privacy tokens, message secrets, Signal sessions, pre-keys, sender keys, and app-state keys, collections, and metadata through the custom store instead of the built-in file or SQLite stores, which keep working unchanged.

| Method group | Contract |
| :--- | :--- |
| `load`, `save`, `isPaired` | Credential persistence from `AuthStore`, returning null from `load` when nothing is stored yet. |
| `loadSessions`, `saveSession`, `deleteSession` | Signal session records keyed by address, stored as opaque bytes. |
| `loadPreKeys`, `savePreKey`, `deletePreKey`, `prunePreKeys` | One-time pre-keys by id, with pruning keeping the highest ids. |
| `loadSenderKeys`, `saveSenderKey`, `deleteSenderKey` | Group sender-key records keyed by sender-key name, stored as opaque bytes. |
| `loadAppStateKeys`, `saveAppStateKey`, `deleteAppStateKey` | App-state sync keys by base64 key id. |
| `loadAppStateCollectionRaw`, `saveAppStateCollectionRaw`, `getAppStateMeta`, `putAppStateMeta` | App-state collection version, hash, and mutations, plus small metadata values. |
| Identity and message-secret methods | LID mappings, privacy tokens, and per-message secrets from `IdentityStore` and `MessageSecretStore`. |

Load methods return an empty map or list rather than null when nothing is stored, save methods upsert by key, and delete methods tolerate missing keys. Implementations should be safe for concurrent calls, since JaWa reads and writes the store from its connection and message-processing threads.

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-7"></a><a id="media-downloader"></a>
### 7. Automatic Media Downloader Helper

Automatically download and decrypt attachments (Image, Video, Audio PTT, Document, Sticker) from an inbound message, with automatic fallback resolution to `directPath` via WhatsApp MMG CDN if direct URLs are blank:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.feature.messaging.MessageReceiver;

public class MediaDownloadExample {

    public static void onIncomingMessage(JaWaClient client, MessageReceiver.Decoded decoded) {
        if (decoded.message() == null) return;

        byte[] mediaBytes = client.downloadMedia(decoded);
        if (mediaBytes != null) {
            System.out.println("Downloaded decrypted file: " + mediaBytes.length + " bytes");
        }
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-8"></a><a id="profile-privacy-api"></a>
### 8. Profile, Privacy & Blocklist API

Manage account bio status, fetch profile picture URLs, and manage contact blocklists:

```java
package com.example;

import id.jawa.client.JaWaClient;

import java.util.List;

public class ProfilePrivacyExample {

    public static void manageProfile(JaWaClient client, String targetJid) throws Exception {
        client.updateProfileStatus("Built with JaWa Library 🚀");

        String avatarUrl = client.fetchProfilePictureUrl(targetJid).get();
        System.out.println("Avatar URL: " + avatarUrl);

        client.updateBlockStatus(targetJid, true);
        List<String> blockedJids = client.fetchBlockList().get();
        System.out.println("Blocked Contacts: " + blockedJids);
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-9"></a><a id="chat-management"></a>
### 9. Chat Management (Pin, Archive, Mute & Disappearing Messages)

Manage chat pin, archive, mute, read, contact, and label states, plus ephemeral
disappearing message timers. Pin/archive/mute/read/contact/label changes are real
app-state (syncd) mutation patches: JaWa syncs the collection first with full MAC
validation (mutation, patch, and snapshot MACs plus the LtHash transition),
persists the collection version/hash, then uploads the patch signed with the
newest shared app-state key, resyncing and retrying once on a version conflict:

```java
package com.example;

import id.jawa.client.JaWaClient;

public class ChatManagementExample {

    public static void manageChat(JaWaClient client, String chatJid, String groupJid) {
        client.chats().pinChat(chatJid, true);
        client.chats().archiveChat(chatJid, true);
        client.chats().muteChat(chatJid, 8 * 3600);
        client.chats().markChatAsRead(chatJid, true);
        client.chats().saveContact(chatJid, "Full Name", "Full");
        client.chats().editLabel("7", "VIP", 3, false);
        client.chats().labelChat("7", chatJid, true);
        client.chats().setDisappearingTimer(chatJid, 86400);
        client.groups().setDisappearingTimer(groupJid, 604800);
    }
}
```

#### Disappearing Message Presets Reference

| Duration | Seconds | Description |
| :--- | :--- | :--- |
| Off | `0` | Disables disappearing messages in chat or group. |
| 24 Hours | `86400` | Messages disappear after 24 hours. |
| 7 Days | `604800` | Messages disappear after 7 days. |
| 90 Days | `7776000` | Messages disappear after 90 days. |

#### Automatic Ephemeral Message Wrapping

JaWa automatically wraps outbound messages in `ephemeralMessage` envelopes when a chat or group has an active disappearing timer (`autoEphemeral = true` by default). Inbound disappearing messages are also automatically unpacked so message text and media are directly accessible.

```java
client.autoEphemeral(true);

client.chats().setDisappearingTimer(chatJid, 86400);

int currentTimer = client.chats().getDisappearingTimer(chatJid);

client.messages().sendText(chatJid, "This message automatically disappears after 24 hours!");
```

To configure or disable automatic wrapping:

```java
client.autoEphemeral(false);
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-10"></a><a id="privacy-settings"></a>
### 10. Privacy Settings & Default Ephemeral Timer

Inspect and configure account privacy visibility across categories (last seen, profile photo, status, online status, read receipts) and set the default disappearing message timer for all new chats:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.PrivacySettings;

public class PrivacyExample {

    public static void configurePrivacy(JaWaClient client) throws Exception {
        PrivacySettings settings = client.privacy().getPrivacySettings().get();
        System.out.println("Last Seen: " + settings.lastSeen());
        System.out.println("Profile Pic: " + settings.profilePhoto());
        System.out.println("Status: " + settings.status());
        System.out.println("Read Receipts: " + settings.readReceipts());
        System.out.println("Default Disappearing Timer: " + settings.defaultDisappearingDuration() + "s");

        client.privacy().setPrivacySetting("last", "all").get();
        client.privacy().setPrivacySetting("status", "contacts").get();
        client.privacy().setPrivacySetting("readreceipts", "all").get();

        client.privacy().setDefaultDisappearingTimer(86400).get();
    }
}
```

#### Privacy Categories & Allowed Values Reference

| Category | Description | Allowed Values |
| :--- | :--- | :--- |
| `last` | Last Seen visibility | `all`, `contacts`, `contact_blacklist`, `none` |
| `online` | Online status visibility | `all`, `match_last_seen` |
| `profile` | Profile photo visibility | `all`, `contacts`, `contact_blacklist`, `none` |
| `status` | About status text visibility | `all`, `contacts`, `contact_blacklist`, `none` |
| `readreceipts` | Read receipts (blue ticks) | `all`, `none` |
| `calladd` | Who can call this account | `all`, `known` |

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-11"></a><a id="qr-shortlinks"></a>
### 11. Personal Contact QR & Business Short Links

Generate personal contact QR links (`https://wa.me/qr/<code>`), revoke them, or resolve contact and business message short links (`https://wa.me/message/<code>`):

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.BusinessMessageLinkTarget;
import id.jawa.domain.model.ContactQrTarget;

public class QrAndShortLinkExample {

    public static void handleLinks(JaWaClient client) throws Exception {
        String myQrUrl = client.profile().getContactQrLink().get();
        System.out.println("My Contact QR URL: " + myQrUrl);

        String refreshedQrUrl = client.profile().getContactQrLink(true).get();
        System.out.println("Refreshed QR URL: " + refreshedQrUrl);

        ContactQrTarget contact = client.profile().resolveContactQrLink("https://wa.me/qr/ABCDEF12345").get();
        System.out.println("Resolved Contact JID: " + contact.jid());
        System.out.println("Push Name: " + contact.pushName());

        BusinessMessageLinkTarget biz = client.profile().resolveBusinessMessageLink("https://wa.me/message/XYZ987").get();
        System.out.println("Business JID: " + biz.jid());
        System.out.println("Business Name: " + biz.verifiedName());
        System.out.println("Prefilled Message: " + biz.message());
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-12"></a><a id="biz-usync"></a>
### 12. Business Profiles & USync User Info

Fetch full WhatsApp business profiles (address, email, description, website list, categories, operating hours) and query multi-field user info via USync in a single network round trip:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.BusinessProfile;
import id.jawa.domain.model.UserInfo;

import java.util.List;
import java.util.Map;

public class BusinessAndUserInfoExample {

    public static void inspectUsers(JaWaClient client, String targetJid) throws Exception {
        BusinessProfile profile = client.profile().getBusinessProfile(targetJid).get();
        if (profile != null) {
            System.out.println("Address: " + profile.address());
            System.out.println("Email: " + profile.email());
            System.out.println("Description: " + profile.description());
            System.out.println("Websites: " + profile.websites());
            for (BusinessProfile.Category cat : profile.categories()) {
                System.out.println("Category: " + cat.name());
            }
        }

        UserInfo info = client.profile().getUserInfo(targetJid).get();
        if (info != null) {
            System.out.println("About bio: " + info.status());
            System.out.println("Profile picture ID: " + info.pictureId());
            System.out.println("Associated LID: " + info.lid());
            System.out.println("Active Devices: " + info.devices().size());
        }

        Map<String, UserInfo> batch = client.profile().getUserInfo(List.of(targetJid, "628987654321@s.whatsapp.net")).get();
        System.out.println("Batch size: " + batch.size());
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-13"></a><a id="group-admin"></a>
### 13. Advanced Group Administration

Control group join approval requirements, member add mode (admin only versus all members), and manage pending membership approval requests:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.GroupJoinRequest;

import java.util.List;

public class AdvancedGroupAdminExample {

    public static void manageGroupSettings(JaWaClient client, String groupJid) throws Exception {
        client.groups().setGroupJoinApprovalMode(groupJid, true).get();

        client.groups().setGroupMemberAddMode(groupJid, true).get();

        List<GroupJoinRequest> pending = client.groups().getGroupRequestParticipants(groupJid).get();
        for (GroupJoinRequest req : pending) {
            System.out.println("User waiting for approval: " + req.jid() + " at " + req.requestedAt());
        }

        if (!pending.isEmpty()) {
            List<String> toApprove = List.of(pending.get(0).jid());
            client.groups().updateGroupRequestParticipants(groupJid, toApprove, true).get();
        }
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-14"></a><a id="newsletter-channel"></a>
### 14. Newsletter & Channel Management

Interact with WhatsApp Channels / Newsletters: create, edit, and delete channels you own, manage admins and followers, publish polls and plaintext media, subscribe to live updates, follow, mute, fetch metadata, send reactions, mark messages as viewed, and read typed newsletter history:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.NewsletterMessage;
import id.jawa.domain.model.NewsletterMetadata;

import java.util.List;

public class NewsletterExample {

    public static void channelActions(JaWaClient client, String channelJid) throws Exception {
        client.newsletters().acceptNewsletterTOSNotice().get();
        System.out.println("Channel TOS notice accepted");

        client.newsletters().follow(channelJid).get();
        System.out.println("Followed channel: " + channelJid);

        client.newsletters().toggleMute(channelJid, true).get();
        System.out.println("Muted channel notifications");

        NewsletterMetadata meta = client.newsletters().getInfo(channelJid).get();
        if (meta != null) {
            System.out.println("Channel Name: " + meta.name());
            System.out.println("Subscribers : " + meta.subscriberCount());
            System.out.println("My Role     : " + meta.role());
            System.out.println("Invite Code : " + meta.inviteCode());
        }

        NewsletterMetadata inviteMeta = client.newsletters().getInfoWithInvite("https://whatsapp.com/channel/ABC123XYZ").get();
        if (inviteMeta != null) {
            System.out.println("Preview Channel: " + inviteMeta.name());
        }

        long durationSec = client.newsletters().subscribeLiveUpdates(channelJid).get();
        System.out.println("Subscribed to live channel updates for: " + durationSec + "s");

        client.newsletters().sendReaction(channelJid, "12345", "🔥");

        client.newsletters().markViewed(channelJid, List.of(12345L, 12346L)).get();

        List<NewsletterMessage> messages = client.newsletters().getMessages(channelJid, 20).get();
        for (NewsletterMessage msg : messages) {
            System.out.println("Message ID: " + msg.messageId() + " Views: " + msg.viewsCount());
        }

        client.newsletters().unfollow(channelJid).get();

        // Create and administer your own channel (creation TOS auto-accepted)
        NewsletterMetadata created = client.newsletters()
            .create("Astralune News", "Official updates").get();
        String ownChannel = created.id();
        client.newsletters().update(ownChannel, "Astralune News ID", null, null, false, null).get();
        client.newsletters().inviteAdmin(ownChannel, "628123456789@s.whatsapp.net").get();
        client.newsletters().followers(ownChannel, 50).get()
            .forEach(f -> System.out.println(f.id() + " " + f.role()));

        // Channel poll + vote + voters
        client.newsletters().sendPoll(ownChannel, "Next release?", List.of("Now", "Later"), 1).get();
        client.newsletters().votePoll(channelJid, 12345L, List.of("Now")).get();
        client.newsletters().pollVoters(ownChannel, 12345L, "Now", 50).get();

        // Plaintext channel media (never Signal-encrypted, no media key)
        byte[] jpeg = java.nio.file.Files.readAllBytes(java.nio.file.Path.of("banner.jpg"));
        client.newsletters().sendMedia(ownChannel, jpeg, "image", "image/jpeg", "Banner").get();
        // sendImage/sendVideo/sendAudio/sendDocument/sendSticker to a
        // @newsletter JID route through the same plaintext upload.

        client.newsletters().delete(ownChannel).get();
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-15"></a><a id="call-management"></a>
### 15. Call Management

Reject incoming WhatsApp voice and video calls programmatically:

```java
package com.example;

import id.jawa.client.JaWaClient;

public class CallManagementExample {

    public static void handleIncomingCall(JaWaClient client, String callerJid, String callId) {
        client.rejectCall(callerJid, callId).whenComplete((v, err) -> {
            if (err == null) {
                System.out.println("Call " + callId + " rejected successfully");
            }
        });
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-16"></a><a id="offline-sync"></a>
### 16. Offline Sync Message Filtering

When connecting after being offline, WhatsApp sends backlogged offline messages. JaWa includes automatic offline message filtering to avoid responding to outdated commands while saving sender LID mappings:

```java
JaWaClient client = new JaWaClient(store)
    .autoIgnoreOfflineMessages(true)
    .offlineMessageGracePeriodSec(2);
```

| Method | Default | Description |
| :--- | :--- | :--- |
| `.autoIgnoreOfflineMessages(boolean)` | `true` | When true, ignores historical offline messages delivered during initial connection. |
| `.offlineMessageGracePeriodSec(int)` | `2` | Number of seconds grace period around login timestamp for message evaluation. |

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-17"></a><a id="push-name"></a>
### 17. Updating Push Name (Companion Display Name)

Change the companion device display name sent in presence broadcasts:

```java
package com.example;

import id.jawa.client.JaWaClient;

public class PushNameExample {

    public static void changeName(JaWaClient client) throws Exception {
        client.profile().updatePushName("JaWa Bot Official").get();
        System.out.println("Display name updated successfully");
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-18"></a><a id="logout-session"></a>
### 18. Logout & Session Unlinking

Safely unlink the companion device from WhatsApp Web, purge credentials from storage, and close socket connection:

```java
package com.example;

import id.jawa.client.JaWaClient;

public class LogoutExample {

    public static void exitSession(JaWaClient client) throws Exception {
        client.logout().get();
        System.out.println("Session unlinked and logged out cleanly");
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-19"></a><a id="order-details"></a>
### 19. Order Details (WhatsApp Business & Commerce Orders)

Fetch and parse structured order details from incoming `OrderMessage` containing order ID and base64 security token:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.OrderDetails;

public class OrderExample {

    public static void inspectOrder(JaWaClient client, String orderId, String tokenBase64) throws Exception {
        OrderDetails order = client.profile().getOrderDetails(orderId, tokenBase64).get();
        if (order != null) {
            System.out.println("Order ID    : " + order.id());
            System.out.println("Created At  : " + order.createdAt());
            System.out.println("Catalog ID  : " + order.catalogId());
            if (order.price() != null) {
                System.out.println("Total Amount: " + order.price().total() + " " + order.price().currency());
            }
            for (OrderDetails.OrderProduct item : order.products()) {
                System.out.println("Item: " + item.name() + " x" + item.quantity() + " (" + item.price() + ")");
            }
        }
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-20"></a><a id="star-cleanup"></a>
### 20. Message Starring and Chat Cleanup

Star messages, delete chats, or clear message histories:

```java
package com.example;

import id.jawa.client.JaWaClient;

public class StarAndChatExample {

    public static void run(JaWaClient client, String chatJid, String messageId) throws Exception {
        client.chats().starMessage(chatJid, messageId, true).get();
        client.chats().starMessage(chatJid, messageId, false).get();

        client.chats().clearChat(chatJid).get();
        client.chats().deleteChat(chatJid).get();
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-21"></a><a id="blocklist"></a>
### 21. Blocklist Management

Retrieve full blocklist with companion LID and phone number mappings, or block and unblock contacts:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.Blocklist;
import id.jawa.domain.model.BlocklistItem;

public class BlocklistExample {

    public static void manageBlocklist(JaWaClient client, String contactJid) throws Exception {
        Blocklist blocklist = client.privacy().getBlocklist().get();
        System.out.println("DHash: " + blocklist.dhash());
        for (BlocklistItem item : blocklist.items()) {
            System.out.println("Blocked: LID=" + item.lid() + " PN=" + item.pn() + " Active=" + item.active());
        }

        client.privacy().block(contactJid).get();
        client.privacy().unblock(contactJid).get();
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-22"></a><a id="status-privacy"></a>
### 22. Status Updates & Privacy

Personal Status is sender-key fan-out to an explicit audience, not a DM to
`status@broadcast`. Pass the audience JIDs; PN audience entries are converted
to their LID identity when a mapping is known (pre-key fetch by PN is
rejected by the server), and the Status stanza carries no `addressing_mode`
attribute, which the server rejects with error 479. Up to five
mention targets can be attached; JaWa lists them on the Status stanza and then
sends the contact/group mention notices. The no-audience overloads use the
current whitelist privacy rule and fail clearly for contacts/blacklist modes,
because JaWa does not maintain a contacts database.

Group Status uses `groupStatusMessageV2` plus
`<meta is_group_status="true" origin="group_status"/>`. Incoming personal and
group statuses are accepted from both `<message>` and the newer top-level
`<status>` stanza, acked with `class="status"`, and exposed through
`decoded.statusKind()`, `decoded.isPersonalStatus()`,
`decoded.isGroupStatus()`, and `decoded.statusMention()`. Pairwise
`session_scope="status"` sessions are stored separately from DM sessions.

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.StatusPrivacy;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.status.StatusMessages;

import java.util.List;

public class StatusExample {

    public static void status(JaWaClient client) throws Exception {
        List<String> audience = List.of(
            "628123456789@s.whatsapp.net",
            "628987654321@s.whatsapp.net");

        String statusId = client.messages().sendStatusText(
            "Halo dari JaWa", 0xFF007ACC, 1,
            StatusMessages.StatusSendOptions.of(
                audience,
                List.of("628123456789@s.whatsapp.net", "120363000000000000@g.us")))
            .get();

        client.messages().sendGroupStatusText(
            "120363000000000000@g.us", "Status grup", 0xFF128C7E, 0).get();

        // Delete from the same audience that received the personal Status.
        client.messages().deleteStatus(statusId, audience).get();

        // Own group Status uses edit=7; admin delete of another member uses edit=8.
        client.messages().deleteGroupStatus(
            "120363000000000000@g.us", "STATUS_ID", "628123456789@s.whatsapp.net", false)
            .get();

        List<StatusPrivacy> settings = client.privacy().getStatusPrivacy().get();
        for (StatusPrivacy sp : settings) {
            System.out.println("Type: " + sp.type()
                + " Default: " + sp.isDefault()
                + " Users: " + sp.list().size());
        }

        // contacts | whitelist | blacklist. This controls who can view
        // Status updates, unlike privacy category "status" (About text).
        client.privacy().setStatusPrivacy("whitelist", audience).get();
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-23"></a><a id="about-bio"></a>
### 23. Profile Text Status (About / Bio)

Update the user profile "About" bio text via WhatsApp Web MEX mutation:

```java
package com.example;

import id.jawa.client.JaWaClient;

public class ProfileStatusExample {

    public static void updateBio(JaWaClient client) throws Exception {
        client.profile().setStatusMessage("Available on WhatsApp via JaWa!").get();
        System.out.println("About bio updated successfully");
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-24"></a><a id="community"></a>
### 24. Community Management

Create a WhatsApp Community, create visible or hidden subgroups, fetch the
announcement group (the default subgroup the server creates automatically),
inspect child subgroups and linked participants, link/unlink child groups,
and manage membership settings (join approval, who may add members, and
whether non-admin members may create subgroups). Subgroup visibility is
chosen at creation/link time and can only change by unlinking and
re-linking. `GroupInfo` also classifies community groups:
`isCommunity()`, `linkedParentJid()`, `isCommunityAnnounce()`,
`generalChat()`, and `hiddenGroup()`.

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.CommunitySubGroup;
import id.jawa.domain.model.GroupJoinRequest;
import id.jawa.feature.community.CommunityStanzas;

import java.util.List;

public class CommunityExample {

    public static void manageCommunity(JaWaClient client, String childGroupJid) throws Exception {
        // WhatsApp defaults: join approval required, members may create
        // subgroups, general chat subgroup created.
        String communityJid = client.groups()
            .createCommunity("Astralune", "Komunitas Astralune").get();

        // Or with explicit options:
        String restrictedJid = client.groups().createCommunity("Internal",
            new CommunityStanzas.CreateOptions("Khusus tim", true, false, false)).get();

        // Announcement group is created by the server with the community.
        CommunitySubGroup announcement =
            client.groups().getAnnouncementGroup(communityJid).get();
        System.out.println("Announcement: " + announcement.jid());

        // Hidden subgroup: not listed to members who are not in it.
        String hiddenJid = client.groups().createCommunityGroup(
            "Moderator", List.of("6281234567890@s.whatsapp.net"), communityJid, true).get();
        String visibleJid = client.groups().createCommunityGroup(
            "Umum", List.of(), communityJid, false).get();

        // Link an existing group, hidden or visible.
        client.groups().linkGroup(communityJid, childGroupJid, true).get();
        client.groups().unlinkGroup(communityJid, childGroupJid).get();

        List<CommunitySubGroup> subGroups = client.groups().getSubGroups(communityJid).get();
        for (CommunitySubGroup group : subGroups) {
            System.out.println("Subgroup: " + group.subject() + " (" + group.jid() + ")"
                + " Default: " + group.defaultSubGroup()
                + " Hidden: " + group.hidden()
                + " General: " + group.generalChat());
        }

        List<String> participants = client.groups().getLinkedGroupsParticipants(communityJid).get();
        System.out.println("Total community participants: " + participants.size());

        // Membership settings.
        client.groups().setCommunityJoinApprovalMode(communityJid, true).get();
        client.groups().setCommunityMemberAddMode(communityJid, true).get();
        client.groups().setCommunityAllowNonAdminSubGroupCreation(communityJid, false).get();

        List<GroupJoinRequest> requests =
            client.groups().getCommunityRequestParticipants(communityJid).get();
        if (!requests.isEmpty()) {
            client.groups().updateCommunityRequestParticipants(
                communityJid, List.of(requests.get(0).jid()), true).get();
        }
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-25"></a><a id="group-invite"></a>
### 25. Group Invite Message Acceptance

Accept private group invitations sent as invite messages (containing group JID, inviter JID, code, and expiration timestamp):

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.protocol.codec.BinaryNode;

public class GroupInviteMessageExample {

    public static void acceptInvite(JaWaClient client, String groupJid, String inviterJid, String code, long expiration) throws Exception {
        BinaryNode info = client.groups().getGroupInfoFromInvite(groupJid, inviterJid, code, expiration).get();
        System.out.println("Group info from invite: " + info);

        client.groups().joinGroupWithInvite(groupJid, inviterJid, code, expiration).get();
        System.out.println("Joined group successfully via invite message");
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-26"></a><a id="profile-picture"></a>
### 26. High-Resolution Profile Pictures

Fetch structured profile picture metadata including direct path, image ID, and URLs for full-resolution HD photos or preview thumbnails:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.ProfilePictureInfo;

public class ProfilePictureExample {

    public static void fetchPictures(JaWaClient client, String targetJid) throws Exception {
        ProfilePictureInfo hdPic = client.profile().getProfilePictureInfo(targetJid).get();
        if (hdPic != null) {
            System.out.println("HD Picture URL : " + hdPic.url());
            System.out.println("Picture ID     : " + hdPic.id());
            System.out.println("Direct Path    : " + hdPic.directPath());
        }

        ProfilePictureInfo thumbnail = client.profile().getProfilePictureInfo(targetJid, true).get();
        if (thumbnail != null) {
            System.out.println("Thumbnail URL  : " + thumbnail.url());
        }
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-27"></a><a id="bot-discovery"></a>
### 27. Meta AI Bot, Rich Messages & Reporting Tokens

Topic examples live in `examples/id/jawa/`, one file per topic:
`Basic`, `Client`, `Group`, `Interactive`, `Media`, `Message`, `Pair`,
and `QuoteReaction`. Run one with
`mvn test-compile exec:java -Dexec.mainClass=id.jawa.Pair`.

Prompt Meta AI directly, or invoke it inline in a group. Replies stream
back as decrypted `msmsg` chunks through `onBotChunk` (and `onMessage`):

```java
client.messages().sendMetaAiPrompt("Halo, siapa kamu?");
client.messages().invokeBotInGroup(groupJid,
    BotMessages.META_AI_JID, BotMessages.META_AI_PERSONA,
    "jelaskan JaWa singkat");

// In your Listener:
@Override public void onBotChunk(BotMessages.Chunk chunk) {
    System.out.println(chunk.assembledText());
    if (chunk.finalChunk()) System.out.println("(done)");
}
```

Send AI rich response messages (text, code, table, images, latex, maps,
unified JSON) to any chat, and read them back via `decoded.richResponse()`:

```java
client.messages().sendRichResponse(chatJid, List.of(
    RichMessage.Submessage.text("Rich **hello**"),
    RichMessage.Submessage.code("java", "System.out.println(\"JaWa\");"),
    RichMessage.Submessage.table("Plan",
        List.of(List.of("Name", "Limit"), List.of("Basic", "5000")), true)));
```

Eligible outgoing messages carry a reporting token by default
(`.sendReportingTokens(false)` to opt out); groups containing Meta AI
drop ordinary messages without one.

Discover WhatsApp AI personas and bot accounts registered on the server:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.domain.model.BotListInfo;

import java.util.List;

public class BotDiscoveryExample {

    public static void listBots(JaWaClient client) throws Exception {
        List<BotListInfo> bots = client.profile().getBotList().get();
        for (BotListInfo bot : bots) {
            System.out.println("Bot Persona ID: " + bot.personaId() + " JID: " + bot.botJid());
        }
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-28"></a><a id="stickers"></a>
### 28. WebP Stickers (Static & Animated)

Send static or animated WebP stickers to private chats or groups:

```java
package com.example;

import id.jawa.client.JaWaClient;
import java.nio.file.Files;
import java.nio.file.Path;

public class StickerExample {

    public static void sendStickers(JaWaClient client, String chatJid) throws Exception {
        byte[] staticWebp = Files.readAllBytes(Path.of("sticker.webp"));
        String staticMsgId = client.media().sendSticker(chatJid, staticWebp).get();
        System.out.println("Static sticker sent: " + staticMsgId);

        byte[] animatedWebp = Files.readAllBytes(Path.of("animated.webp"));
        String animMsgId = client.media().sendSticker(chatJid, animatedWebp, true).get();
        System.out.println("Animated sticker sent: " + animMsgId);
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-29"></a><a id="media-delete"></a>
### 29. Media Deletion from WhatsApp CDN

Explicitly delete uploaded media files from WhatsApp CDN servers using direct path and encrypted file hash:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.feature.media.MediaCrypto;

public class MediaDeleteExample {

    public static void deleteUploadedMedia(JaWaClient client, String directPath, byte[] encFileHash) throws Exception {
        client.media().deleteMedia(directPath, encFileHash, MediaCrypto.MediaType.IMAGE).get();
        System.out.println("Media deleted from WhatsApp CDN successfully");
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-30"></a><a id="media-retry"></a>
### 30. Media Retry Requests (404/410 Handling)

Request phone re-upload when media files expire or return 404/410, and decrypt incoming retry responses:

```java
package com.example;

import id.jawa.client.JaWaClient;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.proto.Wa;

public class MediaRetryExample {

    public static void requestMediaRetry(JaWaClient client, MessageReceiver.Decoded target, byte[] mediaKey) throws Exception {
        client.media().sendMediaRetryReceipt(target, mediaKey).get();
        System.out.println("Media retry receipt sent to primary phone");
    }

    public static void handleRetryResponse(byte[] ciphertext, byte[] iv, String messageId, byte[] mediaKey) {
        Wa.MediaRetryNotification notif = JaWaClient.decryptMediaRetryNotification(ciphertext, iv, messageId, mediaKey);
        System.out.println("Retry Result: " + notif.getResult());
        System.out.println("New Direct Path: " + notif.getDirectPath());
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-31"></a><a id="privacy-receipts"></a>
### 31. Companion Privacy Receipts (Read-Self & Played-Self)

Mark messages or view-once media as read locally on companion devices without sending blue ticks to the counterparty:

```java
package com.example;

import id.jawa.client.JaWaClient;

public class PrivacyReceiptsExample {

    public static void markReadPrivately(JaWaClient client, String chatJid, String msgId) {
        client.messages().sendReadSelfReceipt(chatJid, msgId);
        client.messages().sendPlayedSelfReceipt(chatJid, msgId);
        System.out.println("Privacy receipt sent for companion sync");
    }
}
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="sec-32"></a><a id="catalog-business"></a>
### 32. Catalog & Business Tools

Browse a WhatsApp Business catalog through the MEX queries WhatsApp Web uses
(the legacy `w:biz:catalog` IQ is no longer answered; the owner is addressed
by LID when a mapping is known). Prices are in thousandths of the currency
unit, exactly as on the wire. Product create/update/delete has no WA Web
equivalent and is not offered.

The business cover photo uploads as plaintext to the `biz-cover-photo`
media endpoint, then the returned `fbid`, `meta_hmac`, and `ts` receipt is
quoted back in a `w:biz` profile delta. `updateCoverPhoto` performs both
legs and returns the cover id for `removeCoverPhoto`; a pre-uploaded
receipt can also be applied directly with `setCoverPhoto`. Business
profile reads expose the current cover id as `coverPhotoId()` when the
server returns one. SMB agents and chat assignments sync through the
`regular` app-state collection: `syncAgents()` refreshes the local
directory, and `agents()`, `assignments()`, `assignedAgent(chatJid)`, and
`assignedChats(agentId)` read the synced set, including soft-deleted
agents and opened status. Reads reflect what has synced to this
companion, so a chat can briefly show no agent while its agent record is
still arriving.

```java
import id.jawa.domain.model.Catalog;
import id.jawa.domain.model.CatalogCollection;
import id.jawa.feature.business.AutomatedMessages;
import id.jawa.feature.business.BusinessStanzas;

Catalog page = client.business().getCatalog(null, 10, null).get(); // own catalog
page.products().forEach(p -> System.out.println(p.name() + " " + p.price() + " " + p.currency()));
Catalog next = client.business().getCatalog(null, 10, page.nextPageCursor()).get();

for (CatalogCollection c : client.business().getCollections(null, 51).get()) {
    System.out.println(c.name() + ": " + c.products().size() + " products");
}

// Edit the own business profile (delta; null fields stay untouched).
// Business-hours times are minutes from midnight; closed days are omitted.
client.business().updateProfile(BusinessStanzas.EditProfile.builder()
    .description("Toko kopi")
    .websites(java.util.List.of("https://example.com"))
    .businessHours("Asia/Jakarta", java.util.List.of(
        new id.jawa.domain.model.BusinessProfile.BusinessHourConfig(
            "mon", "specific_hours", "540", "1020")))
    .build()).get();

// Quick replies and SMB chat assignment sync through app-state.
client.business().setQuickReply("qr-halo", "/halo", "Halo kak, ada yang bisa dibantu?",
    java.util.List.of("halo")).get();
client.business().deleteQuickReply("qr-halo").get();
client.business().setDeviceAgent("agent-1", "CS Satu", 1, false).get();
client.business().assignChat(chatJid, "agent-1").get();
client.business().assignChat(chatJid, null).get(); // unassign

// Greeting/away have no companion wire protocol (primary-phone automation,
// not synced), so JaWa runs the same trigger rules locally: feed incoming
// DMs in and the automated text is sent as a normal message when a rule fires.
client.business().setGreeting(AutomatedMessages.Greeting.of("Halo, selamat datang!"));
client.business().setAway(AutomatedMessages.Away.outsideBusinessHours(
    "Kami sedang tutup, balas besok ya.",
    java.util.Map.of(java.time.DayOfWeek.MONDAY,
        new AutomatedMessages.Window(java.time.LocalTime.of(9, 0),
                                     java.time.LocalTime.of(17, 0)))));
client.business().handleAutomatedReply(chatJid, false).get();
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="payments-checkout"></a>
### 33. Payments & Checkout

In-chat payment protocol messages use amounts in thousandths of the
currency unit (`amount1000`). The Business checkout flows are interactive
native-flow messages: `review_and_pay` carries the itemised
`order_details` parameters and `payment_info` the same order payload,
with integer `value`/`offset` amounts whose arithmetic must be exact
(item amount x quantity sums to the subtotal; subtotal + tax + shipping
- discount equals the total). Rendering and actual money movement
depend on the recipient market and the business payment configuration
named in `paymentSettingsJson`; JaWa builds the wire messages only.

When history sync or a placeholder
resend carries a `PaymentInfo` transaction object, it is exposed as
`decoded.paymentInfo()`, with `decoded.paymentStatus()` normalising the
coarse status, transaction status, amount, currency, receiver, and
timestamps.

```java
import id.jawa.feature.payment.PaymentMessages;
import java.util.List;

// Payment request: 50,000.00 IDR (amount in thousandths).
client.business().requestPayment(chatJid, "IDR", 50_000_000L,
    null, "Buat kopi", 0).get();

// Decline / cancel a payment request by its message key.
client.business().declinePaymentRequest(chatJid, requestKey).get();
client.business().cancelPaymentRequest(chatJid, requestKey).get();

// Review-and-pay checkout with an itemised order.
PaymentMessages.Checkout checkout = PaymentMessages.Checkout.builder()
    .referenceId("ORD-2026-001")
    .type("physical-goods")
    .currency("IDR")
    .description("Pesanan kopi")
    .items(List.of(
        new PaymentMessages.Item("kopi-1", "Kopi Susu",
            PaymentMessages.Amount.ofUnits(20_000), 2),
        new PaymentMessages.Item(null, "Gula",
            PaymentMessages.Amount.ofUnits(2_500), 1)))
    .shipping(PaymentMessages.Amount.ofUnits(10_000))
    .discount(PaymentMessages.Amount.ofUnits(5_000))
    .totalAmount(PaymentMessages.Amount.ofUnits(47_500))
    .build();
client.business().reviewAndPay(chatJid,
    "Silakan review pesananmu", "Astralune", checkout).get();
client.business().paymentInfo(chatJid, "Info pembayaran", null, checkout).get();
client.business().orderStatus(chatJid, "Pesanan dikirim", null,
    "ORD-2026-001", "shipped", "Resi 123").get();
```

[↑ Back to Feature Directory](#feature-directory)

---

<a id="interactive-polls-events"></a>
### 34. Interactive Templates, Poll V6, Quiz, Image Polls & Events

The `<biz>` stanza node follows current WhatsApp Web: payment checkout
flows carry `native_flow_name` on the biz node itself
(`review_and_pay` -> `order_details`, `payment_info` -> `payment_info`),
lists carry `<list type="single_select|product_list" v="2"/>`, and every
other native-flow message carries
`<interactive type="native_flow" v="1"><native_flow v="9" name="mixed"/></interactive>`.
Hosting attributes and `<quality_control>` are not sent.

Polls pick their slot like WhatsApp Web: plain polls ride
`pollCreationMessageV3`, quizzes `pollCreationMessageV5`, and polls with
an end time, hidden voter names, or add-option
`pollCreationMessageV6`. Image polls are V3 creations with
`pollContentType=IMAGE`, per-option wire hashes, and one associated
`pollCreationOptionImageMessage` child per option. Option uploads may
finish out of order, but the poll options and their associated image
children are always built and sent in the caller's input order, with
each child's `messageIndex` matching its option position. Calendar events carry
a message secret so encrypted RSVPs decrypt into `decoded.addon()`.

```java
import id.jawa.feature.interactive.InteractiveMessages;
import java.util.List;

// Hydrated template with quick-reply / URL / call buttons.
client.messages().sendTemplate(chatJid, "Promo", "Diskon hari ini",
    "Astralune", "promo-1", List.of(
        InteractiveMessages.TemplateButton.quickReply("Mau", "mau"),
        InteractiveMessages.TemplateButton.url("Situs", "https://astralune.cv"),
        InteractiveMessages.TemplateButton.call("Telepon", "6281234567890"))).get();

// Catalog native-flow button inside a CTA message.
client.messages().sendCtaButtons(chatJid, "Lihat katalog kami", null, List.of(
    InteractiveMessages.catalogButton("Katalog", "6281234567890@s.whatsapp.net"))).get();

// Extended poll (V6): closes in a day, hidden voters, add-option allowed.
client.messages().sendAdvancedPoll(groupJid, "Makan apa?",
    List.of("Pizza", "Sushi"), 1,
    new InteractiveMessages.PollOptions(
        System.currentTimeMillis() + 86_400_000L, true, true)).get();

// Quiz with a correct answer.
client.messages().sendQuiz(groupJid, "2+2?", List.of("3", "4"), "4").get();

// Image poll: one uploaded image per option.
client.messages().sendImagePoll(groupJid, "Cover favorit?", List.of(
    new JaWaClient.ImagePollOptionInput("A", imageA, "image/jpeg"),
    new JaWaClient.ImagePollOptionInput("B", imageB, "image/jpeg")), 1).get();

// Calendar event and encrypted RSVP.
String eventId = client.messages().sendEvent(groupJid,
    new InteractiveMessages.EventDetails("Meetup", "Bawa camilan",
        1_800_000_000L)).get();
client.messages().sendEventRsvp(groupJid, eventId, organizerJid,
    InteractiveMessages.Rsvp.GOING, 1).get();
```


<a id="advanced-media"></a>
### 35. Albums, HD Media, Sticker Packs & Media Retry

```java
import id.jawa.feature.media.MediaMessages;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

// Album: parent counts first, then associated image/video children.
List<String> albumIds = client.media().sendAlbum(groupJid, List.of(
    MediaMessages.AlbumItem.image(Files.readAllBytes(Path.of("a.jpg")), "image/jpeg", null),
    MediaMessages.AlbumItem.image(Files.readAllBytes(Path.of("b.jpg")), "image/jpeg", null))).get();

// HD dual upload: standard copy first, HD associated child second.
List<String> hdIds = client.media().sendImageHd(chatJid,
    Files.readAllBytes(Path.of("standard.jpg")),
    Files.readAllBytes(Path.of("hd.jpg")), "image/jpeg", "HD").get();

// Sticker pack: 1-60 WebP stickers, PNG cover/tray icon, max 180 emojis total.
String packId = client.media().sendStickerPack(chatJid,
    new MediaMessages.StickerPack(null, "Astralune", "Nathan", null,
        Files.readAllBytes(Path.of("cover.png")),
        List.of(new MediaMessages.StickerPackItem(
            Files.readAllBytes(Path.of("sticker.webp")), List.of("🔥"))),
        null)).get();

// Sticker with sound: Ogg Opus or MP4/M4A, max 1,000,000 bytes / 30 seconds.
// Not accepted by newsletters, Status, or bot chats.
String stickerId = client.media().sendStickerWithSound(chatJid,
    Files.readAllBytes(Path.of("sticker.webp")), false,
    Files.readAllBytes(Path.of("sound.ogg")), "audio/ogg; codecs=opus", 3).get();

// Expired CDN media: on HTTP 404/410 JaWa requests a re-upload from the
// primary phone, waits for the mediaretry notification, then downloads again.
byte[] media = client.media().downloadMediaWithRetry(decoded).get();
```

Channel posts carry the current combined `<meta>` attributes, including
`message_association_type` for associated media. Newsletter history now also
exposes edit state, sender flag, forwards/responses counts, poll votes, raw
meta attributes, and admin-profile metadata on `NewsletterMessage`.


[↑ Back to Feature Directory](#feature-directory)

---

### 31. Scheduled Messages and Usernames

Scheduled messages use the companion conditional-reveal flow. The content is encrypted locally with a one-time reveal key, sent as a `conditionalRevealMessage`, and WhatsApp posts it at the chosen time even while the client is offline. Text and a single non-view-once image or video can be scheduled in individual chats and groups. Incoming scheduled messages are held until WhatsApp sends the reveal key, then delivered through the normal message listener with the scheduled timestamp. A message scheduled by this client can be cancelled before it posts, and the same applies to messages scheduled from the primary phone once their post notification arrives.

| Method | Description |
| :--- | :--- |
| `client.scheduleText(chatJid, text, sendAt)` | Schedule a text message for an `Instant` in the future, returning the message id. |
| `client.scheduleMessage(chatJid, message, sendAt)` | Schedule a prepared text, image, or video `Wa.Message`. |
| `client.unscheduleMessage(chatJid, msgId)` | Cancel a message scheduled by this client before it posts. |
| `client.messages().scheduleText(...)` | The same operations through the messaging sub-service. |

WhatsApp usernames are managed through MEX and looked up through USync. Usernames are sent and returned without the leading `@`, although inputs may include it. Validation follows WhatsApp Web rules for length, characters, periods, domain suffixes, and reserved words, and a username key is either four digits or six uppercase letters and digits.

| Method | Description |
| :--- | :--- |
| `client.getUsername()` | Fetch the account username, its ACTIVE or RESERVED state, and its username key. |
| `client.checkUsernameAvailability(username)` | Check availability and receive suggestions when the name is taken. |
| `client.setUsername(username)` / `client.removeUsername()` | Set, change, or remove the account username. |
| `client.setUsernameKey(key)` / `client.removeUsernameKey()` | Set or clear the key people must enter to start a chat by username. |
| `client.resolveUsername(username, key)` | Resolve a username to the account LID, or report that a key is required. |
| `client.fetchUsernames(jids)` | Fetch usernames for known user JIDs, with null for accounts without one. |
| `client.profile().getUsername()` | The same operations through the profile sub-service. |

[↑ Back to Feature Directory](#feature-directory)

---

### 32. PQXDH Post-Quantum Sessions

New one-to-one sessions to LID-addressed devices use PQXDH when the fetched pre-key bundle carries a Kyber pre-key. The classic X25519 X3DH secret is combined with an ML-KEM-1024 shared secret, and the resulting version 4 session runs beside the classic session instead of replacing it, so PN-addressed devices, groups, bots, hosted devices, and Status keep using the classic path. JaWa uploads its own signed Kyber last-resort and one-time pre-keys after login, offers the last-resort key in retry receipts, and falls back to a classic session whenever a bundle has no Kyber key. Kyber private keys persist in the signal directory, or in the custom database store when one is configured. No application code changes are needed, sending and receiving stay on the usual message APIs. Incoming messages expose whether they arrived over a PQ session through the `pq` flag on the decoded message, and incoming call keys encrypted over a PQ session are decrypted through the same path.

[↑ Back to Feature Directory](#feature-directory)

---

### 33. Link Preview

Link preview cards ride on an `ExtendedTextMessage` with matched text, title, and description. The thumbnail is uploaded once as an encrypted link thumbnail, which is what makes WhatsApp render the large full-size card, and the upload is cached by image hash in the signal directory so repeat sends skip the upload. A small inline JPEG is generated from the thumbnail and embedded in the message as the fallback while the large card downloads, and the message still goes out with only that inline thumbnail when the upload fails. When the URL is not already in the text it is prepended on its own first line, which WhatsApp hides because it matches the matched text.

| Method | Description |
| :--- | :--- |
| `client.sendLinkPreview(chatJid, text, url, title, description, thumbnail)` | Send text with a link preview card and a JPEG or PNG thumbnail. |
| `client.sendLinkPreview(chatJid, text, preview)` | The same with a `LinkPreview.Preview`, optionally carrying a custom small inline thumbnail. |
| `client.messages().sendLinkPreview(...)` | The same operations through the messaging sub-service. |

[↑ Back to Feature Directory](#feature-directory)

---

### 34. Call Signaling and Media

One-to-one call signaling runs over the same companion connection. Incoming call stanzas are acknowledged, offers get an offer receipt, the per-device encrypted call key is decrypted when present, and every action is delivered to the listener as a `CallSignaling.Event` with kind offer, preaccept, accept, reject, terminate, transport, relay latency, or mute. Outgoing calls resolve the peer LID, enumerate the peer devices, establish Signal sessions, and send an offer carrying a fresh 32-byte call key encrypted for each device, with audio advertised at 8000 and 16000 Hz and an optional video marker.

The offer acknowledgement relay allocation is parsed and delivered through `Listener.onCallRelay`. `startCallMedia` opens the relay media session in pure Java: private STUN allocate with relay token, stream subscription, connection ID, and message integrity, binding replies, keepalives, relay-latency reporting on preaccept, RTP payload type 120 with the WARP header extension, E2E SRTP with the 4-byte WARP integrity tag, native-form SRTCP, and RTCP SDES, transport feedback, stream hello, and application feedback at the observed cadence. Applications supply encoded 60 ms audio frames through `CallMedia.Session.sendFrame`, or PCM through their own `CallMedia.EncodedAudioCodec`, and receive decrypted downlink frames through `CallMedia.Listener.onFrame`. WhatsApp audio is MLow, a Meta Opus variant, so plain Opus frames are not guaranteed to play on the official client, and the WebRTC DataChannel relay transport used by web clients is not implemented yet, the built-in transport is raw UDP to the relay endpoint. `CallAudio` classifies downlink frames by TOC byte into MLow, MLow RED, MLow CELT, and standard Opus SILK, hybrid, or CELT, reports the frame duration, and provides a 60 ms PCM jitter buffer with reorder handling and decaying packet-loss concealment for use behind a decoder. A bundled MLow or Opus codec is not included yet, so two-way audio with the official client still needs an application-supplied `EncodedAudioCodec` and live confirmation.

| Method | Description |
| :--- | :--- |
| `client.startCall(peerJid, video)` | Start an outgoing call offer and return its `CallSignaling.Info`. |
| `client.preacceptCall(callId)` | Signal ringing for an incoming call. |
| `client.acceptCall(callId)` | Answer an incoming call at the signaling level. |
| `client.rejectCall(callId)` | Decline an incoming call. |
| `client.terminateCall(callId, reason)` | End an outgoing or accepted call. |
| `client.muteCall(callId, muted)` | Send a mute state change. |
| `client.activeCalls()` | List calls JaWa currently tracks. |
| `client.calls()` | The same operations through the call sub-service. |
| `client.callRelay(callId)` | Relay allocation parsed from the offer acknowledgement. |
| `client.startCallMedia(callId, listener)` | Open the relay STUN and SRTP media session for a tracked call. |
| `client.callMedia(callId)` | The open media session for a call, when present. |
| `Listener.onCall(event)` | Receive every parsed call signaling event. |
| `Listener.onCallRelay(callId, relay)` | Receive the relay allocation for a call. |

[↑ Back to Feature Directory](#feature-directory)

---

### 35. Galaxy Message (WhatsApp Flows)

A galaxy message is an interactive native-flow message whose single `galaxy_message` button opens a WhatsApp Flow form, the shape behind buttons such as Rate experience. The flow itself lives at Meta, so the caller supplies the published flow id and flow token from WhatsApp Business Manager, the button call to action, and either a navigate action with its first screen and screen parameters or a data-exchange action. Mode, flow message version, and the flow metadata fields carry the defaults current clients send and can be overridden through the full `GalaxyFlow` record. An optional image header rides above the body, uploaded and encrypted like other interactive media. Tapping the button only opens the form when the flow id and token belong to a real published flow, a made-up pair renders the button and then errors inside WhatsApp.

| Method | Description |
| :--- | :--- |
| `client.sendGalaxyMessage(chatJid, body, footer, flow)` | Send a galaxy message with an `InteractiveMessages.GalaxyFlow`. |
| `client.sendGalaxyMessage(chatJid, body, footer, flow, headerImageBytes, mimetype)` | The same with an image header above the body. |
| `client.messages().sendGalaxyMessage(...)` | The same operations through the messaging sub-service. |
| `InteractiveMessages.GalaxyFlow.navigate(flowId, flowToken, cta, screen)` | Flow opening on a named first screen, optionally with screen parameters. |
| `InteractiveMessages.GalaxyFlow.dataExchange(flowId, flowToken, cta)` | Flow starting with a data-exchange action. |

[↑ Back to Feature Directory](#feature-directory)

---

### 36. AB Props Sync

Server-driven experiment flags are fetched over the `abt` IQ on login and cached in memory, with the stored hash sent back on later fetches so the server can answer with a delta. Props travel as numeric config codes with string values, and typed readers parse booleans, integers, longs, and decimals with caller defaults for codes the server did not send. JaWa gates its own trusted-contact token behaviour on the known codes for 1:1 sends and profile-picture queries, matching WhatsApp Web defaults until the first sync lands.

| Method | Description |
| :--- | :--- |
| `client.fetchAbProps()` | Fetch or delta-refresh the AB props catalog. |
| `client.abProps()` | Current cached snapshot with hash, refresh, and props. |
| `client.abPropBool(code, fallback)` | Boolean prop by numeric config code. |
| `client.abPropInt(code, fallback)` | Integer prop by numeric config code. |
| `client.abPropValue(code)` | Raw string value, or null when absent. |
| `Listener.onAbProps(snapshot)` | Receive each applied full or delta sync. |

[↑ Back to Feature Directory](#feature-directory)

---

### 37. External App-State Snapshots

Large app-state collections no longer stop sync. When the server answers a snapshot request with an external blob reference instead of an inline snapshot, JaWa downloads the encrypted blob from the media CDN with the app-state media keys, verifies its size and SHA-256, and applies the snapshot with the same record, LtHash, and snapshot MAC validation as an inline one. Patches whose mutations moved to an external blob are handled the same way, with the downloaded mutations folded into patch MAC validation in wire order.

[↑ Back to Feature Directory](#feature-directory)

---

### 38. Typed Events

`JaWaClient.Listener` also receives typed events, so bots do not need to parse raw stanzas for common updates:

| Callback | Event | Source |
| --- | --- | --- |
| `onGroupParticipants` | `TypedEvents.GroupParticipantEvent` | Group add, remove, promote, demote, leave, subject, description, announce, restrict, ephemeral, and invite notifications |
| `onPresence` | `TypedEvents.PresenceEvent` | Available, unavailable with last seen, composing, paused, and recording |
| `onMessageUpdate` | `TypedEvents.MessageUpdateEvent` | Edit, revoke, pin, unpin, keep, unkeep, and reaction messages |
| `onChatUpsert` | `TypedEvents.ChatUpsertEvent` | App-state archive, pin, mute, read, delete, and clear actions, plus history conversations |
| `onContactUpsert` | `TypedEvents.ContactUpsertEvent` | App-state contact actions and history push names |

Raw `onStanza`, `onMessage`, `onAppStateMutations`, and `onHistorySync` callbacks keep firing as before.


### 40. Pin and Keep Messages

| API | Behavior |
| --- | --- |
| `pinMessage(decoded, true)` / `unpinMessage(decoded)` | Pin or unpin a message for everyone in its chat |
| `keepMessage(decoded, true)` / `unkeepMessage(decoded)` | Keep or unkeep a message in disappearing chats |
| `pinMessage(chatJid, msgId, participant, fromMe, pin)` | Same by explicit message key |
| `keepMessage(chatJid, msgId, participant, fromMe, keep)` | Same by explicit message key |

Incoming pin and keep actions also arrive as `onMessageUpdate` typed events.


### 41. Broadcast Lists

| API | Behavior |
| --- | --- |
| `createBroadcastList(name, recipients)` | Saves a broadcast list through app-state and returns its `@broadcast` JID |
| `saveBroadcastList(listJid, name, recipients)` | Creates or replaces a saved broadcast list |
| `deleteBroadcastList(listJid)` | Deletes a saved broadcast list through app-state |
| `sendBroadcastText(listJid, recipients, text)` | Sends text to every recipient device with sender-key fanout |
| `sendBroadcastList(listJid, recipients, message)` | Sends any `Wa.Message` to a broadcast list |

Recipients may be bare numbers, PN JIDs, or LID JIDs, but one send must resolve to a single addressing mode. A null list JID on send generates a fresh timestamp list JID.


### 42. Catalog Write and Product Messages

Catalog writes use the same Facebook GraphQL mutations as WhatsApp Web, with the business ad account token fetched through the silent nonce flow. The linked account must be a WhatsApp Business account.

| API | Behavior |
| --- | --- |
| `createProduct(input)` | Adds a product, uploading `imageBytes` to the product image endpoint first |
| `updateProduct(productId, input)` | Replaces a product |
| `deleteProducts(productIds)` | Deletes products, returns the deleted count |
| `createCollection(name, productIds)` / `updateCollection(id, name, add, remove)` | Creates or edits a collection |
| `deleteCollections(ids)` / `reorderCollections(moves)` | Deletes or reorders collections |
| `setProductVisibility(productId, visible)` | Hides or shows one product |
| `setCartEnabled(enabled)` | Toggles the catalog cart |
| `sendProductMessage(chatJid, product, ownerJid, body, footer)` | Sends a catalog product card |

Prices use the wire form, thousandths of the currency unit. `originCountryCode` may be null for country-origin-exempt products.


### 43. Live Location

`sendLiveLocation(chatJid, new MessageEncoder.LiveLocation(lat, lng, caption, sequence))` sends a live location update. Send further updates with a higher `sequenceNumber`; the full record also carries accuracy, speed, heading, time offset, and a JPEG thumbnail.


### 44. Contact Arrays

`sendContacts(chatJid, List.of(MessageEncoder.ContactCard.of("Nathan", "62812..."), ...))` sends several contact cards in one message. `ContactCard.of` builds the vCard with the WhatsApp id; pass a raw vCard through the record constructor when you need extra fields.


### 45. GIF Playback and PTV Video Notes

| API | Behavior |
| --- | --- |
| `sendGif(chatJid, videoBytes, caption)` | Sends an MP4 with `gifPlayback` set so it loops like a GIF |
| `sendVideo(..., gifPlayback)` | Same flag on the full video API |
| `sendPtv(chatJid, videoBytes, seconds)` | Sends a round PTV video note in DM, group, or newsletter |


### 46. Sticker EXIF Metadata

`sendSticker(chatJid, webpBytes, animated, new MediaMessages.StickerMetadata(packId, packName, publisher, emojis))` embeds pack metadata into the WebP EXIF chunk before upload. `MediaMessages.withStickerMetadata` and `stickerMetadataOf` expose the same transform for local files. The sticker must use the extended VP8X WebP format.


### 47. Connection Proxy

Set a proxy before `connect()` for the WhatsApp WebSocket connection:

| API | Behavior |
| --- | --- |
| `client.proxy("http://user:pass@host:3128")` | HTTP CONNECT proxy |
| `client.proxy("socks5://host:1080")` | SOCKS5 proxy with TLS layered over the tunnel |
| `client.proxy(ProxyConfig.http(host, port))` | Same, typed |
| `client.proxy((ProxyConfig) null)` | Direct connection |

Media uploads and catalog GraphQL calls use their own HTTPS clients and do not follow this proxy yet.


## 📄 License

This project is licensed under the terms of the **GNU General Public License v3.0** (GPL-3.0-or-later). See [LICENSE](LICENSE) for details.
