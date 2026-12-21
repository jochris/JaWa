# Changelog

## Unreleased

- Add catalog/business tools: browse catalog, collections, single collection, and single product through the current MEX operations (`client.business().getCatalog/getCollections/getCollection/getProduct`, owner addressed by LID when known, cursor paging, prices kept in wire thousandths). The legacy `w:biz:catalog` IQ is dead and product create/update/delete has no WA Web equivalent, so it is not offered.
- Add own business profile editing (`updateBusinessProfile`) as a delta `w:biz` IQ: address, description, email, up to two websites (empty list clears), categories, business hours (minutes from midnight, closed days omitted, mode validated locally), latitude/longitude.
- Add business quick replies and SMB chat assignment as app-state mutations: `setQuickReply`/`deleteQuickReply` (`quick_reply` index), `setDeviceAgent` (`deviceAgent`), `assignChat` (`agentChatAssignment`, null agent unassigns), and `setChatAssignmentOpened`.
- Add local greeting/away automation (`AutomatedMessages`, `client.business().setGreeting/setAway/handleAutomatedReply`): greeting on first message or after 14 days of silence, away always/on a custom schedule/outside business hours, with app-style recipient filters. Greeting/away have no companion wire protocol and are not synced from the phone, so the rules run locally and send normal messages.
- Add Status support: personal Status sender-key fan-out to an explicit PN/LID-uniform audience with `phash` and `addressing_mode`, group Status via `groupStatusMessageV2` plus group-status meta, up to five Status mentions with contact/group notice messages, personal/group Status deletion (`edit="7"` own, `edit="8"` admin), and Status read receipts. Incoming top-level `<status>` stanzas are decrypted/acked (`class="status"`) and classified as personal/group/channel on `Decoded`; pairwise `session_scope="status"` sessions are kept separate from DM sessions. Add Status-audience privacy setter (`setStatusPrivacy`) using the `xmlns="status"` IQ plus the `status_privacy` app-state mutation when persistent storage is configured.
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
