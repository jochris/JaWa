# Changelog

## Unreleased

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
