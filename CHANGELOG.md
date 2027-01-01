# Changelog

## Unreleased

Known gaps, not fixed or not live-proven yet:

- Call audio: two-way audio and the DataChannel handshake are not live-proven. Signaling, relay allocation, and the DataChannel transport exist and are unit tested, but no call has carried sound end to end yet.
- Incoming PQXDH initiation is not live-proven, and neither is PQXDH without a one-time prekey. Outbound PQ DM decryption on the official phone was live-proven earlier.
- Group sender-key distribution with PQ versus classic sessions is not live-proven.
- External app-state snapshot download has no live trigger proof yet. Inline app-state sync is live-proven.
- Broadcast list save, create, and delete through app-state are unit tested only. Sending to a broadcast list was live-proven earlier.
- SOCKS5 proxy is unit tested only, not live-proven.
- Typed presence, message-update, chat, and contact events are unit tested only. Typed group events fired live earlier.
- Image poll visual ordering on the phone is unconfirmed. The send itself was ACK verified.
- Catalog write, product messages, and business cover photo need a real WhatsApp Business account to live-test. Catalog write currently gets a 403 without one.
- `galaxy_message` needs a published WhatsApp Flow from a real WhatsApp Business Account. The button renders live, the flow content cannot load without one.

## 0.1.0

First batch release since 0.0.8. Everything below is on main; live status is stated per item.

- Fix PQ and classic Signal sessions coexisting: a classic session next to a PQXDH session is no longer skipped, and the own-device wire namespace now matches DM routing. Live-proven with clean PN and LID DMs.
- Bug audit batch: media-retry routing, LID and PN fromMe detection, PQ session preservation, separate one-time prekeys, per-device send isolation, atomic Noise encrypt and send, IQ timeout and fail on reconnect, non-blocking media upload. Unit tested, live PN and LID DMs stayed clean after it.
- Harden the frame buffer and media connection refresh, rotate group sender keys on audience and group changes, dedup and expire retry counters, and fix the reconnect lifecycle. Unit tested.
- Normalize `createGroup` participants: device suffixes stripped, duplicates dropped, creator removed. Live-proven with a real group creation.
- Resolve call peers from PN to LID through USync before offering. Live-proven ringing, audio still open, see Unreleased.
- Add the call DataChannel relay transport: ICE, DTLS 1.2, and a pure Java SCTP stack for the companion relay path. Unit tested with a loopback test, not live-proven, see Unreleased.
- Connection proxy now covers media upload, media download, and catalog GraphQL HTTP in addition to the main WebSocket, for both HTTP and SOCKS5 proxy settings. Unit tested. HTTP CONNECT proxy was live-proven earlier for the WebSocket, SOCKS5 is still open, see Unreleased.
- Split `JaWaClient` into topic Ops classes behind the same public facade, and route service wrappers directly to the Ops classes. Public API unchanged, unit tested.
- Move WebSocket integration tests to failsafe so the unit suite stays fast.
- Shrink the published jars: the main jar no longer carries the proto sources and the javadoc jar skips generated proto docs. Debug info is behind a local debug profile only, release jars ship without it.
- Relicense to MIT.
- Shorten the README to an introduction, installation, and a quick start. Full documentation lives on the docs site, and the in-repo docs folder was removed.
- Add bot, newsletter, and business examples.
- Fix the DataChannel loopback test cipher suites so CI is green again. Test code only.

## 0.0.6

- Live-test fixes against a real WhatsApp account (private chat and group): phone pairing-code linking ignores non-`primary_hello` link-code notifications after `companion_finish`; DM encryption uses the recipient LID identity with PN routing, excludes the own current device from pre-key bundle fetches, and surfaces pre-key fetch errors; interactive messages in DM are wrapped in `viewOnceMessage` so clients render them; `sendButtonsMessage` sends native-flow `quick_reply` buttons and `sendListMessage` a native-flow `single_select` button list instead of the legacy `buttonsMessage`/`listMessage` protos that current clients drop (and the server rejects in groups); group reaction keys omit `participant` for own messages and use the author LID for other people's messages, with `decrypt-fail="hide"` on group reaction/poll-update enc nodes; media uploads fall back across all media-connection CDN hosts. Verified live: text, quote, reaction, CTA/reply buttons, button list, poll/quiz/poll V6/image poll, image/HD image/album/sticker/sticker pack, rich message, template, event, carousel, personal and group Status, payment request plus cancel, and review-and-pay. Meta AI prompt delivery is ACK-verified; a streamed reply was not observed live.
- Add advanced media: albums (`sendAlbum`, `collection` parent plus `MEDIA_ALBUM` associated children), HD image/video dual upload (`sendImageHd`/`sendVideoHd`), sticker packs (`sendStickerPack`, STORED ZIP archive, tray icon, shared-media-key thumbnail, 1-60 stickers and 180-emoji validation), and stickers with sound (`sendStickerWithSound`, Ogg Opus or MP4/M4A up to 1,000,000 bytes and 30 seconds, rejected for newsletter/status/bot targets).
- Add automatic expired-CDN media retry (`downloadMediaWithRetry`): strict download, `server-error` re-upload receipt on HTTP 404/410, `mediaretry` notification decryption with stanza-id validation and fast `<error code>` failure, fresh `directPath` download, and `Listener.onMediaRetry`. Media references cover image, video, PTV, audio, document, sticker, sticker pack, associated children, and audio stickers.
- Update channel media metadata: combined newsletter `<meta>` node with poll and message-association attributes, `collection`/`sticker_pack` wire media types, image thumbnail and video metadata/thumbnail direct paths from plaintext uploads, and richer `NewsletterMessage` history metadata (edit state, sender flag, forwards/responses counts, poll votes, raw meta attributes, admin profile).
- Add interactive templates, catalog native-flow buttons, extended polls, quizzes, image polls, and calendar events: hydrated four-row template builder (`sendTemplate`), `cta_catalog`/`catalog_message` buttons, poll V6 (`pollCreationMessageV6` field 119 with `endTime`/`hideParticipantName`/`allowAddOption`, `sendAdvancedPoll`), quiz polls (`sendQuiz`, V5 with correct answer), image polls (`sendImagePoll`, V3 `pollContentType=IMAGE` with per-option wire hashes and `MEDIA_POLL`-associated option-image children), `addPollOption` (`pollAddOptionMessage` field 121), and events with encrypted RSVP (`sendEvent`/`sendEventRsvp`, decrypting into `decoded.addon()`). Incoming poll/quiz/event/template messages now summarise in `decoded.text()`, and V4-wrapped polls are unwrapped for secret capture.
- Align the `<biz>` stanza node with current WhatsApp Web: payment flows keep `native_flow_name` on the biz node, lists use `single_select`/`product_list` by proto list type, other native flows use `mixed` v9, and hosting attributes plus `<quality_control>` are no longer sent.
- Add WhatsApp Business payments: in-chat payment protocol messages (`sendRequestPayment` with amount in thousandths, `sendPayment`, `declinePaymentRequest`, `cancelPaymentRequest`, `sendPaymentInvite`, `sendInvoice`, catalog `sendOrder`) with plain-text summaries for incoming payment/order/invoice messages in `decoded.text()`. Add Business checkout native flows: `sendReviewAndPay` (`review_and_pay` button, biz `native_flow_name="order_details"`), `sendPaymentInfo` (`payment_info`), and `sendOrderStatus`, built from a validated itemised `PaymentMessages.Checkout` (reference id rules, exact subtotal/tax/shipping/discount/total arithmetic, raw `payment_settings` route JSON passed through). Rendering and money movement depend on the recipient market and business payment configuration; JaWa builds the wire messages only.
- Add catalog/business tools: browse catalog, collections, single collection, and single product through the current MEX operations (`client.business().getCatalog/getCollections/getCollection/getProduct`, owner addressed by LID when known, cursor paging, prices kept in wire thousandths). The legacy `w:biz:catalog` IQ is dead and product create/update/delete has no WA Web equivalent, so it is not offered.
- Add own business profile editing (`updateBusinessProfile`) as a delta `w:biz` IQ: address, description, email, up to two websites (empty list clears), categories, business hours (minutes from midnight, closed days omitted, mode validated locally), latitude/longitude.
- Add business quick replies and SMB chat assignment as app-state mutations: `setQuickReply`/`deleteQuickReply` (`quick_reply` index), `setDeviceAgent` (`deviceAgent`), `assignChat` (`agentChatAssignment`, null agent unassigns), and `setChatAssignmentOpened`.
- Add local greeting/away automation (`AutomatedMessages`, `client.business().setGreeting/setAway/handleAutomatedReply`): greeting on first message or after 14 days of silence, away always/on a custom schedule/outside business hours, with app-style recipient filters. Greeting/away have no companion wire protocol and are not synced from the phone, so the rules run locally and send normal messages.
- Add Status support: personal Status sender-key fan-out to an explicit audience (PN entries converted to LID when known) with `phash` and no `addressing_mode` attribute, group Status via `groupStatusMessageV2` plus group-status meta, up to five Status mentions with contact/group notice messages, personal/group Status deletion (`edit="7"` own, `edit="8"` admin), and Status read receipts. Incoming top-level `<status>` stanzas are decrypted/acked (`class="status"`) and classified as personal/group/channel on `Decoded`; pairwise `session_scope="status"` sessions are kept separate from DM sessions. Add Status-audience privacy setter (`setStatusPrivacy`) using the `xmlns="status"` IQ plus the `status_privacy` app-state mutation when persistent storage is configured.
- Add Meta AI bot support: direct prompts to `@bot` JIDs with message secret and persona metadata (`sendBotPrompt`, `sendMetaAiPrompt` with discovery and fallback), inline group invocation with an encrypted bot sidecar (`invokeBotInGroup`), `msmsg` reply decryption, and streaming chunk assembly through `Listener.onBotChunk` (chunks also arrive via `onMessage`).
- Add AI rich response messages: `RichMessage` builder/parser for text, code, table, inline/grid image, latex, map, dynamic, and unified-response JSON submessages; `sendRichResponse`/`sendRichUnified`, rich text extraction in `decoded.text()`, and `decoded.richResponse()`.
- Send reporting tokens on eligible outgoing messages by default (`sendReportingTokens`), so ordinary messages in groups containing Meta AI are delivered; outgoing messages now carry a persisted message secret for token/add-on derivation.
- Reorganize examples into per-topic files (`Basic`, `Client`, `Group`, `Interactive`, `Media`, `Message`, `Pair`, `QuoteReaction`) and remove `SimpleBot`/`Main`.

- Add community management: `createCommunity` (description, default membership approval mode, allow non-admin subgroup creation, general chat options), `createCommunityGroup` for visible/hidden subgroups, `getAnnouncementGroup` for the server-created default subgroup, hidden-aware `linkGroup`, and membership settings (`setCommunityJoinApprovalMode`, `setCommunityMemberAddMode`, `setCommunityAllowNonAdminSubGroupCreation`, community join-request listing/approval). `CommunitySubGroup` now reports `hidden` and `generalChat`; `GroupInfo` classifies parent/linked/default/general/hidden groups and parses membership setting nodes.


- Add newsletter channel administration: create (creation TOS auto-accepted), update name/description/picture/reaction setting, and delete channels via current MEX operations; admin info/capabilities, follower listing, pending admin invites, invite/accept/revoke admin, demote admin, and change owner.
- Add newsletter polls: publish poll creations (`type="poll"` with `polltype="creation"` meta), vote by option names or raw vote hashes, and fetch poll voters and reaction senders via MEX. Add channel post edit and admin revoke stanzas.
- Fix newsletter media to the plaintext endpoint: uploads go to `/newsletter/newsletter-*` MMS paths unencrypted, publish as `type="media"` with `mediatype` on the plaintext child and the upload handle as `media_id`, and carry no media key. Generic `sendImage`/`sendVideo`/`sendAudio`/`sendDocument`/`sendSticker`/`sendPoll` to a `@newsletter` JID now route through this path instead of Signal-encrypting.
- Update stale newsletter MEX operation IDs (join/leave/mute/fetch) to the current operation set and parse MEX responses with a real JSON parser instead of substring extraction.

- Add Shortcake passkey-gated linking: `passkey_prologue_request` handling with inline or IQ-fetched WebAuthn request options, ADV-secret handoff proof with secret rotation, commit-reveal prologue, `crsc_continuation` nonce reveal and verification code, and AES-GCM encrypted pairing request. The WebAuthn assertion is delegated to an application `passkeyAssertionSigner` callback (no headless bypass), with `onPasskeyRequest`/`onPasskeyConfirmation`/`onPasskeyError` listener callbacks and manual `sendPasskeyResponse`/`sendPasskeyConfirmation` for applications that drive the ceremony themselves.

- Add history sync: `HISTORY_SYNC_NOTIFICATION` chunks from the primary phone are downloaded (inline payload or encrypted `WhatsApp History Keys` media blob), zlib-inflated, decoded, deduplicated, and dispatched through `Listener.onHistorySync`, with `autoHistorySyncDownload` to opt out and `downloadHistorySync` for manual handling.
- Extract state from history chunks into the persisted stores: authoritative LID/PN mappings (`phoneNumberToLidMappings` and conversation identity hints), conversation tctokens with sender timestamps, and per-message secrets from `WebMessageInfo.messageSecret` including poll metadata.
- Add on-demand history requests: `requestHistorySync` for older messages of one chat, `requestFullHistorySync`, and `requestHistoryChunkRetry`, with full-history/chunk-retry peer answers surfaced through `Listener.onHistorySyncRequestResponse`. Pairing now advertises history-sync capabilities (inline bootstrap, on-demand ready).

- Add app-state write path: pin, archive, mute, mark-as-read, contact save/remove, and label edit/association are uploaded as real syncd mutation patches (sync-first, newest shared key, resync-and-retry once on version conflict), replacing the previous non-protocol `xmlns="action"` IQs for pin/archive/mute.
- Validate app-state MACs on the sync path: per-mutation index/value MACs, patch MAC, snapshot MAC, and the LtHash transition, with persisted per-collection version/hash/mutation state (files under `appstate-state/` or SQLite `appstate_collections`).
- Track the newest shared app-state key by share timestamp for outgoing patches; fix inline snapshots being misdetected as external blob references.

- Add automatic retry-receipt handling: recent sent messages are cached (256 entries, optional `messageRetryLookup` fallback) and re-encrypted for the requesting device, with fresh sender-key distribution for groups, device-sent wrapping for own devices, and session rebuild from retry-receipt pre-key bundles.
- Send retry receipts with a fresh one-time pre-key bundle from the second attempt (immediately for missing group sender keys); cache undecryptable group messages and decode them when the sender-key distribution arrives.
- Add placeholder unavailable recovery: recoverable `<unavailable/>` messages and persistent decrypt failures are requested from the primary phone via peer data operation, with self-only response validation, age window, delayed/cancellable requests, and `onUnavailable`/`onUndecryptable` callbacks.
- Track partial send failures per recipient (untrusted DM identities, failed group sender-key distributions) so those devices can recover through retry receipts.

- Add persistent message-secret store (file, SQLite `message_secrets`, or `message-secrets.kv`) capturing secrets and poll metadata from sent/received messages, with LID/PN-tolerant lookup and revoke/chat cleanup.
- Add full poll voting: `sendPollVote` encrypts votes with the stored poll secret, and incoming votes are decrypted automatically into `decoded.addon()` with option names resolved.
- Decrypt encrypted reactions, encrypted comments, event responses, and secret-encrypted message/event edits into `decoded.addon()`; add `sendEncReaction`, `sendEncComment`, and `sendSecretEdit`.
- Fix `PollDecoder` to use the `PollVoteMessage` protobuf plaintext instead of raw option hashes.

- Add trusted-contact privacy token (tctoken) lifecycle: persistent storage, notification parsing, DM/profile-picture/presence/USync attachment, bucket-based re-issuance, expiry, and pruning.
- Persist LID/PN mappings in file and SQLite stores.
- Harden LID learning against poisoning: unauthenticated stanza attributes are ignored, authenticated-message hints cannot overwrite existing mappings, and only authoritative sources can replace a mapping.

## 0.0.5

- Update BouncyCastle to 1.87.
- Keep Protocol Buffers pinned at 3.10.0 for signal-protocol-java compatibility.
- Update ZXing to 3.6.0.
- Update SQLite JDBC to 3.55.0.0.
- Update SLF4J to 2.0.20 and Logback to 1.6.10.
- Update JUnit to 6.1.3 and AssertJ to 3.27.7.
- Update Maven build plugins.
