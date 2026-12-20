# Changelog

## Unreleased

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
