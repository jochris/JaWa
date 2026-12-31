package id.jawa.client;

import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Blocklist;
import id.jawa.domain.model.BotListInfo;
import id.jawa.domain.model.BusinessMessageLinkTarget;
import id.jawa.domain.model.BusinessProfile;
import id.jawa.domain.model.Catalog;
import id.jawa.domain.model.CatalogCollection;
import id.jawa.domain.model.CatalogProduct;
import id.jawa.domain.model.ChatPresence;
import id.jawa.domain.model.CommunitySubGroup;
import id.jawa.domain.model.ContactQrTarget;
import id.jawa.domain.model.ContactStatus;
import id.jawa.domain.model.DeviceInfo;
import id.jawa.domain.model.GroupJoinRequest;
import id.jawa.domain.model.MessageSecretRecord;
import id.jawa.domain.model.PrivacyToken;
import id.jawa.domain.model.NewsletterAdminInfo;
import id.jawa.domain.model.NewsletterAdminInvite;
import id.jawa.domain.model.NewsletterFollower;
import id.jawa.domain.model.NewsletterMessage;
import id.jawa.domain.model.NewsletterPollVoter;
import id.jawa.domain.model.NewsletterMetadata;
import id.jawa.domain.model.OrderDetails;
import id.jawa.domain.model.PrivacySettings;
import id.jawa.domain.model.ProfilePictureInfo;
import id.jawa.domain.model.Receipt;
import id.jawa.domain.model.StatusPrivacy;
import id.jawa.domain.model.UserInfo;
import id.jawa.domain.model.WaConstants;
import id.jawa.domain.store.AuthStore;
import id.jawa.domain.store.FileIdentityStore;
import id.jawa.domain.store.FileMessageSecretStore;
import id.jawa.domain.store.InMemoryMessageSecretStore;
import id.jawa.domain.store.MessageSecretStore;
import id.jawa.domain.store.IdentityStore;
import id.jawa.domain.store.InMemoryIdentityStore;
import id.jawa.domain.store.FilePreKeyStorage;
import id.jawa.domain.store.FileSenderKeyStorage;
import id.jawa.domain.store.FileSessionStorage;
import id.jawa.domain.store.InMemorySenderKeyStore;
import id.jawa.domain.store.InMemorySignalKeyStore;
import id.jawa.domain.store.SignalKeyStore;
import id.jawa.event.TypedEvents;
import id.jawa.feature.abprops.AbProps;
import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.appstate.AppStateManager;
import id.jawa.feature.appstate.AppStateProcessor;
import id.jawa.feature.appstate.FileAppStateKeyStorage;
import id.jawa.feature.appstate.PatchName;
import id.jawa.feature.bot.BotMessages;
import id.jawa.feature.call.CallMedia;
import id.jawa.feature.call.CallSignaling;
import id.jawa.feature.business.AutomatedMessages;
import id.jawa.feature.business.BusinessAgents;
import id.jawa.feature.business.BusinessStanzas;
import id.jawa.feature.interactive.InteractiveMessages;
import id.jawa.feature.business.CatalogWrite;
import id.jawa.feature.bot.RichMessage;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.history.HistorySyncManager;
import id.jawa.feature.payment.PaymentMessages;
import id.jawa.feature.media.MediaConn;
import id.jawa.feature.media.MediaCrypto;
import id.jawa.feature.media.MediaMessages;
import id.jawa.feature.media.MediaDownloader;
import id.jawa.feature.media.MediaUploader;
import id.jawa.feature.messaging.BroadcastLists;
import id.jawa.feature.messaging.GroupAction;
import id.jawa.feature.messaging.GroupListQuery;
import id.jawa.feature.messaging.DecryptedAddon;
import id.jawa.feature.messaging.LinkPreview;
import id.jawa.feature.messaging.MessageSecretCrypto;
import id.jawa.feature.messaging.MessageSecretManager;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.messaging.RetryManager;
import id.jawa.feature.messaging.SentMessageCache;
import id.jawa.feature.community.CommunityStanzas;
import id.jawa.feature.newsletter.NewsletterMex;
import id.jawa.feature.username.Usernames;
import id.jawa.feature.pairing.PairingCodeHandler;
import id.jawa.feature.pairing.PasskeyPairing;
import id.jawa.feature.status.StatusMessages;
import id.jawa.feature.signal.JaWaProtocolStore;
import id.jawa.feature.signal.KyberPreKeyStore;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.connection.FrameSocket;
import id.jawa.protocol.connection.NoiseHandshake;
import id.jawa.protocol.connection.NoiseTransport;
import id.jawa.protocol.connection.ProxyConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.whispersystems.libsignal.SignalProtocolAddress;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Primary client and facade for interacting with the WhatsApp Web multi-device protocol.
 * <p>
 * Provides high-level domain namespaces for operations:
 * <ul>
 *   <li>{@link #messages()} - Core text, media, interactive messages, reactions, edits, and receipts</li>
 *   <li>{@link #groups()} - Group creation, administration, permissions, and communities</li>
 *   <li>{@link #media()} - Encrypted file upload, download, and stickers</li>
 *   <li>{@link #newsletters()} - Channel broadcasts, followers, and MEX GraphQL queries</li>
 *   <li>{@link #profile()} - Status bio, avatars, business catalogs, and contact QR</li>
 *   <li>{@link #chats()} - Presence, pinning, archiving, muting, and clearing</li>
 *   <li>{@link #privacy()} - Privacy controls, disappearing timers, and blocklist</li>
 * </ul>
 */
public final class JaWaClient implements AutoCloseable {

    final BusinessOps businessOps = new BusinessOps(this);
    final CallOps callOps = new CallOps(this);
    final ConnectionOps connectionOps = new ConnectionOps(this);
    final GroupOps groupOps = new GroupOps(this);
    final IdentityOps identityOps = new IdentityOps(this);
    final InteractiveOps interactiveOps = new InteractiveOps(this);
    final MediaOps mediaOps = new MediaOps(this);
    final MessageOps messageOps = new MessageOps(this);
    final OutboundOps outboundOps = new OutboundOps(this);
    final NewsletterOps newsletterOps = new NewsletterOps(this);
    final PrivacyOps privacyOps = new PrivacyOps(this);
    final ProfileOps profileOps = new ProfileOps(this);
    final ReceiveOps receiveOps = new ReceiveOps(this);
    final RetryOps retryOps = new RetryOps(this);

    static final Logger LOG = LoggerFactory.getLogger(JaWaClient.class);

    /**
     * Legacy shared LID to PN cache, kept in sync with the persisted
     * {@link IdentityManager}. Prefer {@link #pnForLid(String)}.
     */
    public static final ConcurrentHashMap<String, String> LID_TO_PN_MAP =
        new ConcurrentHashMap<>();

    /**
     * Categorization of connection closure or account session invalidation reasons.
     */
    public enum TerminationReason {
        /** Companion device authorization was explicitly revoked from primary phone. */
        REVOKED,
        /** Account phone number was banned by WhatsApp. */
        BANNED,
        /** Connection was replaced by another active session for this client. */
        REPLACED,
        /** Web client protocol version is obsolete and must be updated. */
        VERSION_OBSOLETE,
        /** Network drop or transient disconnection. */
        TRANSIENT,
        /** Unknown or unclassified termination reason. */
        UNKNOWN
    }

    /**
     * Event listener interface for receiving connection state, QR codes, incoming messages, and receipts.
     */
    public interface Listener {
        /**
         * Called when a new pairing QR code string is generated.
         *
         * @param qrStrings Raw QR code payload strings
         */
        default void onQr(List<String> qrStrings) {}

        /**
         * Called upon successful pairing and registration with the primary account.
         *
         * @param jid Authenticated account phone number JID
         * @param pushName Configured display push name
         * @param platform Primary phone OS platform
         */
        default void onPaired(String jid, String pushName, String platform) {}

        /**
         * Called when the server gates linking behind a passkey (Shortcake).
         * When a signer is configured JaWa drives the flow automatically;
         * otherwise the application must obtain an assertion from the
         * account owner's authenticator and call
         * {@link JaWaClient#sendPasskeyResponse}.
         */
        default void onPasskeyRequest(PasskeyPairing.RequestOptions options,
                                      boolean hasSigner) {}

        /**
         * Called with the Shortcake verification code. Show it to the user
         * and call {@link JaWaClient#sendPasskeyConfirmation} once they
         * confirm it matches the phone, unless {@code skipHandoffUX} is set.
         */
        default void onPasskeyConfirmation(PasskeyPairing.Confirmation confirmation) {}

        /** Called when passkey linking fails. */
        default void onPasskeyError(Throwable error, boolean continuation) {}

        /**
         * Called when the encrypted Noise transport handshake finishes and connection is established.
         */
        default void onConnected() {}

        /**
         * Called when an incoming encrypted message is received and successfully decrypted.
         *
         * @param decoded Decoded message details and protobuf payload
         */
        default void onMessage(MessageReceiver.Decoded decoded) {}

        /**
         * Called for every decrypted Meta AI streaming chunk. The same
         * chunk also arrives through {@link #onMessage}; use
         * {@code chunk.assembledText()} for the current full answer and
         * {@code chunk.finalChunk()} to detect completion.
         */
        default void onBotChunk(BotMessages.Chunk chunk) {}

        default void onCall(CallSignaling.Event event) {}

        default void onCallRelay(String callId, CallMedia.Relay relay) {}

        default void onAbProps(AbProps.Snapshot snapshot) {}

        default void onGroupParticipants(TypedEvents.GroupParticipantEvent event) {}

        default void onPresence(TypedEvents.PresenceEvent event) {}

        default void onMessageUpdate(TypedEvents.MessageUpdateEvent event) {}

        default void onChatUpsert(TypedEvents.ChatUpsertEvent event) {}

        default void onContactUpsert(TypedEvents.ContactUpsertEvent event) {}

        /**
         * Called when a delivery, read, or playback receipt is received.
         *
         * @param receipt Parsed receipt information
         */
        default void onReceipt(Receipt receipt) {}

        /** Called when a media re-upload notification arrives. */
        default void onMediaRetry(Wa.MediaRetryNotification notification) {}

        /**
         * Called when a message arrives as an unavailable placeholder with
         * no ciphertext. Recoverable placeholders are requested from the
         * primary phone automatically and later arrive through
         * {@link #onMessage} with the same message id.
         */
        default void onUnavailable(RetryManager.UnavailableMessage unavailable) {}

        /**
         * Called when an inbound message cannot be decrypted. JaWa sends
         * retry receipts (and, when eligible, a placeholder resend request)
         * automatically; a successful resend arrives through
         * {@link #onMessage}.
         */
        default void onUndecryptable(RetryManager.UndecryptableMessage undecryptable) {}

        /**
         * Called when app state synchronization keys are received.
         *
         * @param count Number of app state keys downloaded
         */
        default void onAppStateKeysReceived(int count) {}

        /**
         * Called for every decoded history-sync chunk (initial bootstrap,
         * recent/full, push-name, and on-demand answers). LID mappings,
         * tctokens, and message secrets in the chunk are already extracted
         * into the persisted stores when this runs.
         */
        default void onHistorySync(HistorySyncManager.Chunk chunk) {}

        /**
         * Called when the primary phone answers a full-history or
         * chunk-retry peer request.
         */
        default void onHistorySyncRequestResponse(
                HistorySyncManager.RequestResponse response) {}

        /**
         * Called when app state mutations are processed (e.g. contact sync, chat history sync).
         *
         * @param name Name of the app state collection patch
         * @param mutations List of mutations applied
         */
        default void onAppStateMutations(PatchName name,
                                         List<AppStateProcessor.Mutation> mutations) {}

        /**
         * Called when the connection or session is terminated.
         *
         * @param reason Termination classification
         * @param detail Additional diagnostic message
         * @param permanent True if session credentials are permanently invalid (e.g. revoked or banned)
         */
        default void onTerminated(TerminationReason reason, String detail, boolean permanent) {}

        /**
         * Called when a server ack stanza is received.
         *
         * @param ack Server ack BinaryNode
         */
        default void onAck(BinaryNode ack) {}

        /**
         * Called for every incoming raw binary protocol stanza.
         *
         * @param node Incoming BinaryNode stanza
         */
        default void onStanza(BinaryNode node) {}

        /**
         * Called when an uncaught protocol or network exception occurs.
         *
         * @param t Cause exception
         */
        default void onError(Throwable t) {}
    }

    final AuthStore store;

    final IdentityManager identityManager;

    final MessageSecretManager messageSecrets;

    final Set<String> privacyTokenIssuanceInFlight = ConcurrentHashMap.newKeySet();

    final ConcurrentHashMap<String, String> pendingDmRecipients =
        new ConcurrentHashMap<>();

    final ConcurrentHashMap<String, String> botThreadIds =
        new ConcurrentHashMap<>();

    record PendingBotChunk(BinaryNode stanza,
                                   BotMessages.MsmsgStanza msmsg) {}

    final ConcurrentHashMap<String, java.util.List<PendingBotChunk>>
        pendingBotChunks = new ConcurrentHashMap<>();

    SignalKeyStore signalStore = new InMemorySignalKeyStore();

    InMemorySenderKeyStore senderKeyStore = new InMemorySenderKeyStore();

    final Path signalDir;

    final LinkPreview.Cache linkPreviewCache;

    FileSessionStorage sessionStorage;

    FilePreKeyStorage preKeyStorage;

    FileSenderKeyStorage senderKeyStorage;

    FileAppStateKeyStorage appStateKeyStorage;

    AppStateProcessor appStateProcessor;

    AppStateManager appStateManager;

    JaWaProtocolStore protocolStore;

    KyberPreKeyStore kyberPreKeyStore;

    final AbProps.Cache abPropsCache = new AbProps.Cache();

    PairingCodeHandler pairCodeHandler;

    final PasskeyPairing passkeyPairing = new PasskeyPairing();

    volatile PasskeyPairing.AssertionSigner passkeyAssertionSigner;

    boolean autoPasskeyConfirmation = true;

    ScheduledExecutorService keepalive;

    Listener listener = new Listener() {};

    volatile FrameSocket frame;

    NoiseHandshake noise;

    volatile NoiseTransport transport;

    AuthCreds creds;

    Thread readerThread;

    final AtomicBoolean closing = new AtomicBoolean(false);

    final AtomicBoolean reconnectAfterPair = new AtomicBoolean(false);

    final AtomicBoolean terminated = new AtomicBoolean(false);

    final AtomicInteger reconnectAttempts =
        new AtomicInteger(0);

    boolean autoReconnect = true;

    boolean syncVersion = true;

    boolean autoReadReceipt = false;

    boolean autoComposingPresence = false;

    boolean autoPreKeyUpload = true;

    boolean autoEphemeral = true;

    boolean autoIgnoreOfflineMessages = true;

    int offlineMessageGracePeriodSec = 2;

    boolean autoRetryResend = true;

    boolean autoHistorySyncDownload = true;

    final Set<String> historyChunksInFlight =
        ConcurrentHashMap.newKeySet();

    final Set<String> historyChunksDone =
        ConcurrentHashMap.newKeySet();

    boolean autoPlaceholderResend = true;

    boolean sendReportingTokens = true;

    final BotMessages.ChunkAssembler botChunkAssembler =
        new BotMessages.ChunkAssembler();

    final ConcurrentMap<String, CompletableFuture<Wa.MediaRetryNotification>>
        pendingMediaRetries = new ConcurrentHashMap<>();

    final ConcurrentMap<String, byte[]> pendingMediaRetryKeys =
        new ConcurrentHashMap<>();

    int maxIncomingRetryRequests = 10;

    long placeholderResendMaxAgeDays = 14;

    long placeholderResendDelaySeconds = 5;

    volatile RetryManager.MessageLookup messageRetryLookup;

    final SentMessageCache sentMessageCache = new SentMessageCache();

    final RetryManager.PendingSenderKeyMessages pendingSenderKeyMessages =
        new RetryManager.PendingSenderKeyMessages();

    record RetryCounter(int count, int lastHandledCount, long lastSeenMillis) {}

    final ConcurrentMap<String, RetryCounter> incomingRetryCounters =
        new ConcurrentHashMap<>();

    final Object[] retryLocks = new Object[64];

    {
        for (int i = 0; i < retryLocks.length; i++) retryLocks[i] = new Object();
    }

    final ConcurrentMap<String, String> scheduledRevealKeyIds =
        new ConcurrentHashMap<>();

    final ConcurrentMap<String, PendingScheduled> pendingScheduled =
        new ConcurrentHashMap<>();

    final ConcurrentMap<String, byte[]> orphanRevealKeys =
        new ConcurrentHashMap<>();

    final ConcurrentMap<String, String> knownUsernames =
        new ConcurrentHashMap<>();

    final String usernameSessionId = java.util.UUID.randomUUID().toString();

    record PendingScheduled(BinaryNode stanza,
                                    MessageReceiver.Decoded decoded,
                                    long scheduledTimestamp,
                                    byte[] revealKey) {}

    final ConcurrentMap<String, Long> sessionRecreateHistory =
        new ConcurrentHashMap<>();

    final Set<String> placeholderRequestsInFlight =
        ConcurrentHashMap.newKeySet();

    final ConcurrentMap<String, java.util.concurrent.ScheduledFuture<?>>
        placeholderScheduled = new ConcurrentHashMap<>();

    volatile ScheduledExecutorService retryScheduler;

    volatile long connectedAtEpochSec = 0;

    final ConcurrentHashMap<String, Integer>
        chatEphemeralTimers = new ConcurrentHashMap<>();

    String wsUrl = WaConstants.WS_URL;

    ProxyConfig proxy;

    static final long[] RECONNECT_BACKOFF_MS = {2_000, 4_000, 8_000, 16_000, 30_000, 60_000};

    volatile CountDownLatch closeLatch = new CountDownLatch(1);

    final java.util.concurrent.atomic.AtomicLong lifecycleGeneration =
        new java.util.concurrent.atomic.AtomicLong(0);

    static final int PRE_KEY_UPLOAD_COUNT = 30;

    final MessagingService messagingService = new MessagingService(this);

    final GroupService groupService = new GroupService(this);

    final MediaService mediaService = new MediaService(this);

    final NewsletterService newsletterService = new NewsletterService(this);

    final ProfileService profileService = new ProfileService(this);

    final ChatService chatService = new ChatService(this);

    final PrivacyService privacyService = new PrivacyService(this);

    final BusinessService businessService = new BusinessService(this);

    final CallService callService = new CallService(this);

    final ConcurrentHashMap<String, CallSignaling.Info> activeCallMap =
        new ConcurrentHashMap<>();

    final ConcurrentHashMap<String, CallMedia.Relay> callRelayMap =
        new ConcurrentHashMap<>();

    final ConcurrentHashMap<String, String> pendingCallAckMap =
        new ConcurrentHashMap<>();

    final ConcurrentHashMap<String, List<String>> callDestinationMap =
        new ConcurrentHashMap<>();

    final ConcurrentHashMap<String, CallMedia.Session> callMediaMap =
        new ConcurrentHashMap<>();

    final java.util.Set<String> callRelayLatencySent =
        ConcurrentHashMap.newKeySet();

    final AutomatedMessages automatedMessages = new AutomatedMessages();

    final BusinessAgents businessAgents = new BusinessAgents();

    volatile CatalogWrite.AccessToken businessAccessToken;

    volatile CompletableFuture<CatalogWrite.AccessToken> businessAccessTokenPending;

    volatile CompletableFuture<String> businessNonceWaiter;

    final ConcurrentHashMap<String, GroupListQuery.GroupInfo>
        groupCache = new ConcurrentHashMap<>();

    final ConcurrentHashMap<String, List<DeviceInfo>>
        deviceCache = new ConcurrentHashMap<>();

    final ConcurrentHashMap<String, String>
        groupPhashMap = new ConcurrentHashMap<>();

    final ReentrantLock messageSendLock =
        new ReentrantLock();

    /**
     * Constructs a JaWaClient instance using the provided credential store.
     *
     * @param store Persistent storage implementation for authentication credentials
     */
    public JaWaClient(AuthStore store) {
        this(store, null);
    }

    /**
     * Constructs a JaWaClient instance with custom credential store and file-based Signal key directory.
     *
     * @param store Persistent storage implementation for authentication credentials
     * @param signalDir File system directory for SQLite or file-based Signal protocol keys, or null for in-memory
     */
    public JaWaClient(AuthStore store, Path signalDir) {
        this.store = store;
        this.signalDir = signalDir;
        this.linkPreviewCache = new LinkPreview.Cache(signalDir == null ? null
            : signalDir.resolve("link-preview-cache.properties"));
        IdentityStore identityStore;
        if (store instanceof IdentityStore persistent) {
            identityStore = persistent;
        } else if (signalDir != null) {
            identityStore = new FileIdentityStore(signalDir.resolve("identity.kv"));
        } else {
            identityStore = new InMemoryIdentityStore();
        }
        this.identityManager = new IdentityManager(identityStore);
        MessageSecretStore secretStore;
        if (store instanceof MessageSecretStore persistent) {
            secretStore = persistent;
        } else if (signalDir != null) {
            secretStore = new FileMessageSecretStore(
                signalDir.resolve("message-secrets.kv"));
        } else {
            secretStore = new InMemoryMessageSecretStore();
        }
        this.messageSecrets = new MessageSecretManager(secretStore, identityManager);
        identityOps.syncLegacyLidMap();
    }

    /** Persisted LID mapping and tctoken lifecycle manager. */
    public IdentityManager identity() { return identityManager; }

    /** Persisted message-secret store and encrypted add-on decryptor. */
    public MessageSecretManager messageSecrets() { return messageSecrets; }

    /** Stored secret record for a message, resolving LID/PN sender forms. */
    public Optional<MessageSecretRecord> messageSecret(
            String chatJid, String senderJid, String msgId) {
        return messageSecrets.find(chatJid, senderJid, msgId);
    }

    public List<String> ownJids() { return identityOps.ownJids(); }

    public boolean learnLidMapping(String lid, String pn) { return identityOps.learnLidMapping(lid, pn); }

    public Optional<String> pnForLid(String lid) { return identityOps.pnForLid(lid); }

    public Optional<String> lidForPn(String pn) { return identityOps.lidForPn(pn); }

    public Optional<PrivacyToken> validPrivacyToken(String jid) { return privacyOps.validPrivacyToken(jid); }

    public int pruneExpiredPrivacyTokens() { return privacyOps.pruneExpiredPrivacyTokens(); }

    public CompletableFuture<Integer> issuePrivacyTokens(Collection<String> jids) { return privacyOps.issuePrivacyTokens(jids); }

    /**
     * Registers an event listener callback for connection events, QR codes, incoming messages, and receipts.
     *
     * @param l Listener implementation
     * @return This client instance for method chaining
     */
    public JaWaClient listener(Listener l) { this.listener = l != null ? l : new Listener() {}; return this; }

    /**
     * Enables or disables automatic reconnection with exponential backoff upon unexpected disconnection.
     *
     * @param enabled True to automatically reconnect, false to terminate immediately on disconnect
     * @return This client instance for method chaining
     */
    public JaWaClient autoReconnect(boolean enabled) {
        this.autoReconnect = enabled;
        return this;
    }

    /**
     * Enables or disables automatic read receipt transmission upon message decryption.
     *
     * @param enabled True to automatically send read receipts
     * @return This client instance for method chaining
     */
    public JaWaClient autoReadReceipt(boolean enabled) {
        this.autoReadReceipt = enabled;
        return this;
    }

    /**
     * Enables or disables automatic typing presence indicator while encrypting and sending messages.
     *
     * @param enabled True to automatically broadcast composing presence
     * @return This client instance for method chaining
     */
    public JaWaClient autoComposingPresence(boolean enabled) {
        this.autoComposingPresence = enabled;
        return this;
    }

    /**
     * Enables or disables automatic upload of new signed Signal prekeys when server reserves run low.
     *
     * @param enabled True to auto-upload prekeys
     * @return This client instance for method chaining
     */
    public JaWaClient autoPreKeyUpload(boolean enabled) {
        this.autoPreKeyUpload = enabled;
        return this;
    }

    /**
     * Enables or disables automatic synchronization with the latest WhatsApp Web client revision.
     * When enabled and connecting to the official WhatsApp endpoint, JaWa checks for the active
     * web revision dynamically before establishing the WebSocket connection.
     *
     * @param enabled True to automatically synchronize version before connecting
     * @return This client instance for method chaining
     */
    public JaWaClient syncVersion(boolean enabled) {
        this.syncVersion = enabled;
        return this;
    }

    /**
     * Checks if automatic version synchronization is enabled.
     *
     * @return True if sync-version is active
     */
    public boolean syncVersion() {
        return syncVersion;
    }

    public static int[] fetchLatestVersion() {
        return ConnectionOps.fetchLatestVersion();
    }

    /**
     * Checks if automatic reconnection is enabled.
     *
     * @return True if auto-reconnect is active
     */
    public boolean autoReconnect() { return autoReconnect; }

    /**
     * Checks if automatic read receipt transmission is enabled.
     *
     * @return True if auto-read-receipt is active
     */
    public boolean autoReadReceipt() { return autoReadReceipt; }

    /**
     * Checks if automatic typing presence is enabled.
     *
     * @return True if auto-composing-presence is active
     */
    public boolean autoComposingPresence() { return autoComposingPresence; }

    /**
     * Checks if automatic prekey replenishment is enabled.
     *
     * @return True if auto-prekey-upload is active
     */
    public boolean autoPreKeyUpload() { return autoPreKeyUpload; }

    /**
     * Checks if automatic ephemeral wrapping is enabled.
     *
     * @return True if auto-ephemeral is active
     */
    public boolean autoEphemeral() { return autoEphemeral; }

    /**
     * Checks if automatic ephemeral wrapping is enabled.
     *
     * @return True if auto-ephemeral is active
     */
    public boolean isAutoEphemeral() { return autoEphemeral; }

    /**
     * Enables or disables automatic ephemeral message wrapper injection when conversation timers are active.
     *
     * @param enabled True to auto-wrap messages in ephemeral envelopes
     * @return This client instance for method chaining
     */
    public JaWaClient autoEphemeral(boolean enabled) {
        this.autoEphemeral = enabled;
        return this;
    }

    /**
     * Checks if offline message dropping is enabled.
     *
     * @return True if offline messages are filtered
     */
    public boolean autoIgnoreOfflineMessages() { return autoIgnoreOfflineMessages; }

    /**
     * Checks if offline message dropping is enabled.
     *
     * @return True if offline messages are filtered
     */
    public boolean isAutoIgnoreOfflineMessages() { return autoIgnoreOfflineMessages; }

    /**
     * Enables or disables dropping historical messages delivered during initial connection replay.
     *
     * @param enabled True to ignore offline messages
     * @return This client instance for method chaining
     */
    public JaWaClient autoIgnoreOfflineMessages(boolean enabled) {
        this.autoIgnoreOfflineMessages = enabled;
        return this;
    }

    /**
     * Gets the grace period in seconds after connection during which messages are treated as offline replay.
     *
     * @return Grace period in seconds
     */
    public int offlineMessageGracePeriodSec() { return offlineMessageGracePeriodSec; }

    /**
     * Sets the grace period in seconds after connection during which messages are treated as offline replay.
     *
     * @param seconds Grace period duration
     * @return This client instance for method chaining
     */
    public JaWaClient offlineMessageGracePeriodSec(int seconds) {
        this.offlineMessageGracePeriodSec = Math.max(0, seconds);
        return this;
    }

    /** Enables or disables automatic resend when a device asks for a retry. */
    public JaWaClient autoRetryResend(boolean enabled) {
        this.autoRetryResend = enabled;
        return this;
    }

    public boolean autoRetryResend() { return autoRetryResend; }

    /**
     * Enables or disables asking the primary phone for a copy of
     * unavailable or undecryptable messages.
     */
    public JaWaClient autoPlaceholderResend(boolean enabled) {
        this.autoPlaceholderResend = enabled;
        return this;
    }

    public boolean autoPlaceholderResend() { return autoPlaceholderResend; }

    /**
     * Enables or disables reporting tokens on eligible outgoing messages.
     * Groups containing Meta AI drop ordinary messages without one, so
     * this defaults to enabled.
     */
    public JaWaClient sendReportingTokens(boolean enabled) {
        this.sendReportingTokens = enabled;
        return this;
    }

    public boolean sendReportingTokens() { return sendReportingTokens; }

    /** Maximum resends answered per requesting device and message id. */
    public JaWaClient maxIncomingRetryRequests(int max) {
        this.maxIncomingRetryRequests = Math.max(0, max);
        return this;
    }

    public int maxIncomingRetryRequests() { return maxIncomingRetryRequests; }

    /** Oldest placeholder age, in days, worth requesting from the phone. */
    public JaWaClient placeholderResendMaxAgeDays(long days) {
        this.placeholderResendMaxAgeDays = Math.max(0, days);
        return this;
    }

    public long placeholderResendMaxAgeDays() { return placeholderResendMaxAgeDays; }

    /**
     * Delay before asking the phone for an undecryptable message, giving
     * the sender's retry resend a chance to arrive first.
     */
    public JaWaClient placeholderResendDelaySeconds(long seconds) {
        this.placeholderResendDelaySeconds = Math.max(0, seconds);
        return this;
    }

    public long placeholderResendDelaySeconds() { return placeholderResendDelaySeconds; }

    /**
     * Enables or disables automatic download and decoding of history-sync
     * chunks pushed by the primary phone. When disabled, notifications are
     * only surfaced through {@code onMessage} for manual
     * {@link #downloadHistorySync} handling.
     */
    public JaWaClient autoHistorySyncDownload(boolean enabled) {
        this.autoHistorySyncDownload = enabled;
        return this;
    }

    public boolean autoHistorySyncDownload() { return autoHistorySyncDownload; }

    /**
     * Sets the WebAuthn assertion signer used when the server gates linking
     * behind a passkey (Shortcake). The signer must produce an assertion
     * from the account owner's own authenticator; JaWa never touches
     * passkey material. Without a signer, the request is surfaced through
     * {@link Listener#onPasskeyRequest} for manual handling.
     */
    public JaWaClient passkeyAssertionSigner(PasskeyPairing.AssertionSigner signer) {
        this.passkeyAssertionSigner = signer;
        return this;
    }

    public boolean hasPasskeyAssertionSigner() { return passkeyAssertionSigner != null; }

    /**
     * Enables or disables automatic confirmation when a valid pairing
     * handoff proof lets both sides skip the code-matching UX.
     */
    public JaWaClient autoPasskeyConfirmation(boolean enabled) {
        this.autoPasskeyConfirmation = enabled;
        return this;
    }

    public boolean autoPasskeyConfirmation() { return autoPasskeyConfirmation; }

    /** Shortcake passkey linking state machine. */
    public PasskeyPairing passkeyPairing() { return passkeyPairing; }

    public CompletableFuture<BinaryNode> sendPasskeyResponse(PasskeyPairing.Assertion assertion) {
        return connectionOps.sendPasskeyResponse(assertion);
    }

    public CompletableFuture<BinaryNode> sendPasskeyConfirmation() { return connectionOps.sendPasskeyConfirmation(); }

    /**
     * Sets the application fallback used to find originally sent messages
     * for retry receipts when they have left the recent-sent cache.
     */
    public JaWaClient messageRetryLookup(RetryManager.MessageLookup lookup) {
        this.messageRetryLookup = lookup;
        return this;
    }

    /** Recent sent-message cache backing automatic retry resends. */
    public SentMessageCache sentMessageCache() { return sentMessageCache; }

    /**
     * Returns the epoch timestamp seconds when the current connection established.
     *
     * @return Connected epoch seconds, or 0 if not connected
     */
    public long getConnectedAtEpochSec() { return connectedAtEpochSec; }

    public Map<String, Integer> getChatEphemeralTimers() { return profileOps.getChatEphemeralTimers(); }

    public void setChatEphemeralTimer(String chatJid, int timerSeconds) { profileOps.setChatEphemeralTimer(chatJid, timerSeconds); }

    public int getChatEphemeralTimer(String chatJid) { return profileOps.getChatEphemeralTimer(chatJid); }

    public Wa.Message wrapEphemeralIfNeeded(String chatJid, Wa.Message msg) { return profileOps.wrapEphemeralIfNeeded(chatJid, msg); }

    /**
     * Overrides the target WhatsApp Web WebSocket endpoint URL.
     *
     * @param url WebSocket endpoint URI string
     * @return This client instance for method chaining
     */
    public JaWaClient wsUrl(String url) {
        this.wsUrl = (url == null || url.isBlank()) ? WaConstants.WS_URL : url;
        return this;
    }

    /**
     * Gets the configured WhatsApp Web WebSocket endpoint URL.
     *
     * @return WebSocket URI string
     */
    public String wsUrl() { return wsUrl; }

    public JaWaClient proxy(ProxyConfig proxy) {
        this.proxy = proxy;
        MediaUploader.setProxy(proxy);
        MediaDownloader.setProxy(proxy);
        return this;
    }

    public JaWaClient proxy(String proxyUrl) {
        return proxy(ProxyConfig.parse(proxyUrl));
    }

    public ProxyConfig proxy() { return proxy; }

    /**
     * Accesses the messaging service namespace for sending text, media, interactive elements, reactions, and receipts.
     *
     * @return MessagingService domain instance
     */
    public MessagingService messages() { return messagingService; }

    /**
     * Accesses the group service namespace for group creation, membership administration, and communities.
     *
     * @return GroupService domain instance
     */
    public GroupService groups() { return groupService; }

    /**
     * Accesses the media service namespace for uploading, encrypted downloading, voice notes, and stickers.
     *
     * @return MediaService domain instance
     */
    public MediaService media() { return mediaService; }

    /**
     * Accesses the newsletter service namespace for channel broadcasts, subscriptions, and MEX queries.
     *
     * @return NewsletterService domain instance
     */
    public NewsletterService newsletters() { return newsletterService; }

    /**
     * Accesses the profile service namespace for status bio, avatars, business catalogs, and contact QR links.
     *
     * @return ProfileService domain instance
     */
    public ProfileService profile() { return profileService; }

    /**
     * Accesses the chat service namespace for presence, archiving, pinning, muting, and clearing history.
     *
     * @return ChatService domain instance
     */
    public ChatService chats() { return chatService; }

    /**
     * Accesses the privacy service namespace for privacy controls, disappearing timers, and blocklists.
     *
     * @return PrivacyService domain instance
     */
    public PrivacyService privacy() { return privacyService; }

    /**
     * Accesses the business service namespace for catalogs, business profile
     * editing, quick replies, greeting/away automation, and chat assignment.
     *
     * @return BusinessService domain instance
     */
    public BusinessService business() { return businessService; }

    public CallService calls() { return callService; }

    /** Local greeting/away automation state (not synced; see AutomatedMessages). */
    public AutomatedMessages automatedMessages() { return automatedMessages; }

    public synchronized void connect() throws Exception {
        connectionOps.connect();
    }

    public void join() throws InterruptedException {
        connectionOps.join();
    }

    public CompletableFuture<List<AppStateProcessor.Mutation>> requestAppStateSync(PatchName name, long fromVersion) {
        return retryOps.requestAppStateSync(name, fromVersion);
    }

    public CompletableFuture<AbProps.Snapshot> fetchAbProps() { return retryOps.fetchAbProps(); }

    public AbProps.Snapshot abProps() { return retryOps.abProps(); }

    public boolean abPropBool(int code, boolean fallback) { return retryOps.abPropBool(code, fallback); }

    public int abPropInt(int code, int fallback) { return retryOps.abPropInt(code, fallback); }

    public String abPropValue(int code) { return retryOps.abPropValue(code); }

    public CompletableFuture<BinaryNode> writeAppState(AppStateActions.Pending pending) { return retryOps.writeAppState(pending); }

    final Map<String, CompletableFuture<BinaryNode>> pendingIqResults
        = new ConcurrentHashMap<>();

    public String generateMessageId() { return connectionOps.generateMessageId(); }

    public String sendIq(BinaryNode iq, Consumer<BinaryNode> onResponse) { return connectionOps.sendIq(iq, onResponse); }

    public CompletableFuture<BinaryNode> sendIqAsync(BinaryNode iq) { return connectionOps.sendIqAsync(iq); }

    public CompletableFuture<String> requestPairingCode(String phoneNumber, String customCode) {
        return connectionOps.requestPairingCode(phoneNumber, customCode);
    }

    public CompletableFuture<String> sendMessage(String chatJid, Wa.Message msg) { return messageOps.sendMessage(chatJid, msg); }

    public CompletableFuture<String> sendMessage( MessageReceiver.Decoded target, Wa.Message msg) { return messageOps.sendMessage(target, msg); }

    public CompletableFuture<String> relayMessage(String chatJid, Wa.Message msg) { return messageOps.relayMessage(chatJid, msg); }

    public CompletableFuture<String> forwardMessage(String chatJid, Wa.Message msg) { return messageOps.forwardMessage(chatJid, msg); }

    public CompletableFuture<String> forwardMessage(String chatJid, MessageReceiver.Decoded source) {
        return messageOps.forwardMessage(chatJid, source);
    }

    public CompletableFuture<List<String>> forwardMessage( List<String> chatJids, MessageReceiver.Decoded source) {
        return messageOps.forwardMessage(chatJids, source);
    }

    public CompletableFuture<String> pinMessage(String chatJid, String targetMsgId, String targetParticipant, boolean fromMe, boolean pin) {
        return messageOps.pinMessage(chatJid, targetMsgId, targetParticipant, fromMe, pin);
    }

    public CompletableFuture<String> pinMessage(MessageReceiver.Decoded target, boolean pin) { return messageOps.pinMessage(target, pin); }

    public CompletableFuture<String> unpinMessage(MessageReceiver.Decoded target) { return messageOps.unpinMessage(target); }

    public CompletableFuture<String> keepMessage(String chatJid, String targetMsgId, String targetParticipant, boolean fromMe, boolean keep) {
        return messageOps.keepMessage(chatJid, targetMsgId, targetParticipant, fromMe, keep);
    }

    public CompletableFuture<String> keepMessage(MessageReceiver.Decoded target, boolean keep) { return messageOps.keepMessage(target, keep); }

    public CompletableFuture<String> unkeepMessage(MessageReceiver.Decoded target) { return messageOps.unkeepMessage(target); }

    public CompletableFuture<String> sendBroadcastList( String listJid, List<String> recipients, Wa.Message message) {
        return messageOps.sendBroadcastList(listJid, recipients, message);
    }

    public CompletableFuture<String> sendBroadcastText( String listJid, List<String> recipients, String text) {
        return messageOps.sendBroadcastText(listJid, recipients, text);
    }

    public CompletableFuture<String> sendBroadcastList( BroadcastLists.BroadcastList list, Wa.Message message) {
        return messageOps.sendBroadcastList(list, message);
    }

    public CompletableFuture<String> saveBroadcastList( String listJid, String name, List<String> recipients) {
        return messageOps.saveBroadcastList(listJid, name, recipients);
    }

    public CompletableFuture<String> createBroadcastList( String name, List<String> recipients) {
        return messageOps.createBroadcastList(name, recipients);
    }

    public CompletableFuture<BinaryNode> deleteBroadcastList(String listJid) { return messageOps.deleteBroadcastList(listJid); }

    public CompletableFuture<String> sendText(String chatJid, String text) { return messageOps.sendText(chatJid, text); }

    public CompletableFuture<String> sendText( MessageReceiver.Decoded target, String text) { return messageOps.sendText(target, text); }

    public CompletableFuture<String> sendTextWithMentions( String chatJid, String text, List<String> mentionedBareJids) {
        return messageOps.sendTextWithMentions(chatJid, text, mentionedBareJids);
    }

    public CompletableFuture<String> sendLinkPreview(String chatJid, String text, LinkPreview.Preview preview) {
        return messageOps.sendLinkPreview(chatJid, text, preview);
    }

    public CompletableFuture<String> sendLinkPreview(String chatJid, String text, String url, String title, String description, byte[] thumbnail) {
        return messageOps.sendLinkPreview(chatJid, text, url, title, description, thumbnail);
    }

    public CompletableFuture<String> scheduleMessage(String chatJid, Wa.Message msg, Instant sendAt) {
        return messageOps.scheduleMessage(chatJid, msg, sendAt);
    }

    public CompletableFuture<String> scheduleText(String chatJid, String text, Instant sendAt) {
        return messageOps.scheduleText(chatJid, text, sendAt);
    }

    public CompletableFuture<Void> unscheduleMessage(String chatJid, String msgId) { return messageOps.unscheduleMessage(chatJid, msgId); }

    public CompletableFuture<Void> unscheduleMessage(String chatJid, String msgId, String revealKeyId) {
        return messageOps.unscheduleMessage(chatJid, msgId, revealKeyId);
    }

    public CompletableFuture<Usernames.Info> getUsername() { return identityOps.getUsername(); }

    public CompletableFuture<Usernames.Availability> checkUsernameAvailability( String username) {
        return identityOps.checkUsernameAvailability(username);
    }

    public CompletableFuture<Void> setUsername(String username) { return identityOps.setUsername(username); }

    public CompletableFuture<Void> removeUsername() { return identityOps.removeUsername(); }

    public CompletableFuture<Void> setUsernameKey(String key) { return identityOps.setUsernameKey(key); }

    public CompletableFuture<Void> removeUsernameKey() { return identityOps.removeUsernameKey(); }

    public CompletableFuture<Map<String, String>> fetchUsernames( Collection<String> jids) { return identityOps.fetchUsernames(jids); }

    public CompletableFuture<Usernames.Resolved> resolveUsername( String username) { return identityOps.resolveUsername(username); }

    public CompletableFuture<Usernames.Resolved> resolveUsername( String username, String key) { return identityOps.resolveUsername(username, key); }

    public Optional<String> knownUsername(String jid) { return identityOps.knownUsername(jid); }

    public CompletableFuture<String> sendRichResponse( String chatJid, List<RichMessage.Submessage> submessages) {
        return interactiveOps.sendRichResponse(chatJid, submessages);
    }

    public CompletableFuture<String> sendRichUnified( String chatJid, String json, List<RichMessage.Submessage> fallback) {
        return interactiveOps.sendRichUnified(chatJid, json, fallback);
    }

    /**
     * Sends a payment request. {@code amount1000} is in thousandths of
     * the currency unit; the payer pays this account unless
     * {@code requestFrom} names another JID (null means own JID).
     */
    public CompletableFuture<String> sendRequestPayment(
            String chatJid, String currencyCodeIso4217, long amount1000,
            String requestFrom, String note, long expiryTimestampSec) {
        String from = requestFrom != null && !requestFrom.isBlank()
            ? requestFrom : identityOps.ownJidFor(chatJid);
        return sendMessage(chatJid, PaymentMessages.requestPayment(
            currencyCodeIso4217, amount1000, from, note, expiryTimestampSec));
    }

    public CompletableFuture<String> sendPayment( String chatJid, String note, Wa.MessageKey requestMessageKey) {
        return businessOps.sendPayment(chatJid, note, requestMessageKey);
    }

    public CompletableFuture<String> declinePaymentRequest( String chatJid, Wa.MessageKey requestKey) {
        return businessOps.declinePaymentRequest(chatJid, requestKey);
    }

    public CompletableFuture<String> cancelPaymentRequest( String chatJid, Wa.MessageKey requestKey) {
        return businessOps.cancelPaymentRequest(chatJid, requestKey);
    }

    public CompletableFuture<String> sendPaymentInvite( String chatJid, Wa.Message.PaymentInviteMessage.ServiceType serviceType, long expiryTimestampSec) {
        return businessOps.sendPaymentInvite(chatJid, serviceType, expiryTimestampSec);
    }

    public CompletableFuture<String> sendInvoice( String chatJid, String note, String token) { return businessOps.sendInvoice(chatJid, note, token); }

    public CompletableFuture<String> sendOrder( String chatJid, String orderId, int itemCount, Wa.Message.OrderMessage.OrderStatus status, String message, String orderTitle, String sellerJid, String token, long totalAmount1000, String totalCurrencyCode) {
        return businessOps.sendOrder(chatJid, orderId, itemCount, status, message, orderTitle, sellerJid, token, totalAmount1000, totalCurrencyCode);
    }

    /**
     * Sends a Business review-and-pay checkout: an interactive
     * {@code order_details} native flow with the itemised order.
     * Rendering and money movement depend on the recipient market and
     * the business payment configuration named in the checkout.
     */
    public CompletableFuture<String> sendReviewAndPay(
            String chatJid, String body, String footer,
            PaymentMessages.Checkout checkout) {
        return sendMessage(chatJid,
            PaymentMessages.reviewAndPay(body, footer, checkout));
    }

    public CompletableFuture<String> sendPaymentInfo( String chatJid, String body, String footer, PaymentMessages.Checkout checkout) {
        return businessOps.sendPaymentInfo(chatJid, body, footer, checkout);
    }

    public CompletableFuture<String> sendOrderStatus( String chatJid, String body, String footer, String referenceId, String status, String description) {
        return businessOps.sendOrderStatus(chatJid, body, footer, referenceId, status, description);
    }

    public CompletableFuture<String> sendEdit( String chatJid, String targetMsgId, Wa.Message newContent) {
        return messageOps.sendEdit(chatJid, targetMsgId, newContent);
    }

    /**
     * Sends a prompt directly to a bot JID. The reply streams back through
     * {@link Listener#onBotChunk} and {@link Listener#onMessage}.
     */
    public CompletableFuture<String> sendBotPrompt(
            String botJid, String personaId, String text) {
        return sendBotPrompt(botJid, personaId, text, null);
    }

    public CompletableFuture<String> sendBotPrompt( String botJid, String personaId, String text, String threadId) {
        return interactiveOps.sendBotPrompt(botJid, personaId, text, threadId);
    }

    public String botThreadId(String botJid) { return interactiveOps.botThreadId(botJid); }

    public CompletableFuture<String> sendMetaAiPrompt(String text) { return interactiveOps.sendMetaAiPrompt(text); }

    public CompletableFuture<String> sendMetaAiPrompt(String text, String threadId) { return interactiveOps.sendMetaAiPrompt(text, threadId); }

    public CompletableFuture<String> invokeBotInGroup( String groupJid, String botJid, String personaId, String text) {
        return groupOps.invokeBotInGroup(groupJid, botJid, personaId, text);
    }

    public CompletableFuture<String> sendPoll( String chatJid, String name, List<String> options, int selectableCount) {
        return interactiveOps.sendPoll(chatJid, name, options, selectableCount);
    }

    public CompletableFuture<String> sendAdvancedPoll( String chatJid, String name, List<String> options, int selectableCount, InteractiveMessages.PollOptions pollOptions) {
        return interactiveOps.sendAdvancedPoll(chatJid, name, options, selectableCount, pollOptions);
    }

    public CompletableFuture<String> sendQuiz( String chatJid, String name, List<String> options, String correctAnswer) {
        return messageOps.sendQuiz(chatJid, name, options, correctAnswer);
    }

    public record ImagePollOptionInput(String name, byte[] imageBytes,
                                       String mimetype) {}

    public CompletableFuture<String> sendImagePoll( String chatJid, String name, List<ImagePollOptionInput> options, int selectableCount) {
        return interactiveOps.sendImagePoll(chatJid, name, options, selectableCount);
    }

    static <T> List<T> joinInOrder(List<CompletableFuture<T>> futures) {
        return BusinessOps.joinInOrder(futures);
    }

    public CompletableFuture<String> addPollOption( String chatJid, String pollMsgId, String pollSenderJid, String optionName) {
        return interactiveOps.addPollOption(chatJid, pollMsgId, pollSenderJid, optionName);
    }

    public CompletableFuture<String> sendTemplate( String chatJid, String title, String body, String footer, String templateId, List<InteractiveMessages.TemplateButton> buttons) {
        return interactiveOps.sendTemplate(chatJid, title, body, footer, templateId, buttons);
    }

    public CompletableFuture<String> sendEvent( String chatJid, InteractiveMessages.EventDetails event) {
        return interactiveOps.sendEvent(chatJid, event);
    }

    public CompletableFuture<String> sendEventRsvp( String chatJid, String eventMsgId, String eventSenderJid, InteractiveMessages.Rsvp rsvp, int extraGuests) {
        return interactiveOps.sendEventRsvp(chatJid, eventMsgId, eventSenderJid, rsvp, extraGuests);
    }

    public CompletableFuture<String> sendPollVote( String chatJid, String pollMsgId, String pollSenderJid, List<String> selectedOptions) {
        return interactiveOps.sendPollVote(chatJid, pollMsgId, pollSenderJid, selectedOptions);
    }

    public CompletableFuture<String> sendPollVote( MessageReceiver.Decoded poll, List<String> selectedOptions) {
        return interactiveOps.sendPollVote(poll, selectedOptions);
    }

    public Optional<DecryptedAddon> decryptAddon(MessageReceiver.Decoded decoded) { return interactiveOps.decryptAddon(decoded); }

    /**
     * Sends an encrypted reaction targeting a message whose secret is stored.
     * Plain {@link #sendReaction} remains the default WhatsApp behavior; this
     * is for community announcement groups that use encReactionMessage.
     */
    public CompletableFuture<String> sendEncReaction(
            String chatJid, String targetMsgId, String targetSenderJid,
            String emoji) {
        Optional<MessageSecretRecord> record =
            messageSecrets.find(chatJid, targetSenderJid, targetMsgId);
        if (record.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "message secret not found for " + targetMsgId));
        }
        String modifier = identityOps.ownJidFor(record.get().senderJid());
        if (modifier == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        Wa.Message.ReactionMessage reaction = Wa.Message.ReactionMessage.newBuilder()
            .setText(emoji == null ? "" : emoji)
            .setSenderTimestampMs(System.currentTimeMillis())
            .build();
        MessageSecretCrypto.Encrypted enc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.ENC_REACTION, record.get().secret(),
            targetMsgId, record.get().senderJid(), modifier,
            reaction.toByteArray());
        return sendMessage(chatJid, MessageEncoder.encReactionMessage(chatJid,
            record.get().senderJid(), targetMsgId,
            identityOps.isOwnSender(record.get().senderJid()), enc));
    }

    public CompletableFuture<String> sendEncComment( String chatJid, String targetMsgId, String targetSenderJid, Wa.Message comment) {
        return interactiveOps.sendEncComment(chatJid, targetMsgId, targetSenderJid, comment);
    }

    public CompletableFuture<String> sendSecretEdit( String chatJid, String targetMsgId, String newText) {
        return interactiveOps.sendSecretEdit(chatJid, targetMsgId, newText);
    }

    public CompletableFuture<String> sendLocation( String chatJid, double latitude, double longitude, String name, String address) {
        return messageOps.sendLocation(chatJid, latitude, longitude, name, address);
    }

    public CompletableFuture<String> sendLiveLocation( String chatJid, MessageEncoder.LiveLocation location) {
        return messageOps.sendLiveLocation(chatJid, location);
    }

    public CompletableFuture<String> sendLiveLocation( String chatJid, double latitude, double longitude, String caption, long sequenceNumber) {
        return messageOps.sendLiveLocation(chatJid, latitude, longitude, caption, sequenceNumber);
    }

    public CompletableFuture<String> sendContact( String chatJid, String displayName, String vcard) {
        return profileOps.sendContact(chatJid, displayName, vcard);
    }

    public CompletableFuture<String> sendContacts( String chatJid, String displayName, List<MessageEncoder.ContactCard> contacts) {
        return profileOps.sendContacts(chatJid, displayName, contacts);
    }

    public CompletableFuture<String> sendContacts( String chatJid, List<MessageEncoder.ContactCard> contacts) {
        return profileOps.sendContacts(chatJid, contacts);
    }

    public CompletableFuture<String> sendStatusText( String text, int backgroundArgb, int fontType) {
        return profileOps.sendStatusText(text, backgroundArgb, fontType);
    }

    public CompletableFuture<String> sendStatusText( String text, int backgroundArgb, int fontType, List<String> audienceJids) {
        return profileOps.sendStatusText(text, backgroundArgb, fontType, audienceJids);
    }

    public CompletableFuture<String> sendStatusText( String text, int backgroundArgb, int fontType, StatusMessages.StatusSendOptions options) {
        return profileOps.sendStatusText(text, backgroundArgb, fontType, options);
    }

    public CompletableFuture<String> sendStatusMedia(Wa.Message mediaMsg) { return mediaOps.sendStatusMedia(mediaMsg); }

    public CompletableFuture<String> sendStatusMedia( Wa.Message mediaMsg, List<String> audienceJids) {
        return mediaOps.sendStatusMedia(mediaMsg, audienceJids);
    }

    public CompletableFuture<String> sendStatusMedia( Wa.Message mediaMsg, StatusMessages.StatusSendOptions options) {
        return mediaOps.sendStatusMedia(mediaMsg, options);
    }

    public CompletableFuture<String> sendStatus( Wa.Message message, StatusMessages.StatusSendOptions options) {
        return profileOps.sendStatus(message, options);
    }

    public CompletableFuture<String> sendStatus( Wa.Message message, List<String> audienceJids, List<String> mentionJids) {
        return profileOps.sendStatus(message, audienceJids, mentionJids);
    }

    public CompletableFuture<String> sendStatusMention( String targetJid, String statusMsgId) {
        return profileOps.sendStatusMention(targetJid, statusMsgId);
    }

    public CompletableFuture<String> sendGroupStatus( String groupJid, Wa.Message message) { return groupOps.sendGroupStatus(groupJid, message); }

    public CompletableFuture<String> sendGroupStatusText( String groupJid, String text, int backgroundArgb, int fontType) {
        return groupOps.sendGroupStatusText(groupJid, text, backgroundArgb, fontType);
    }

    public CompletableFuture<String> deleteStatus( String statusMsgId, List<String> audienceJids) {
        return profileOps.deleteStatus(statusMsgId, audienceJids);
    }

    public CompletableFuture<String> deleteGroupStatus( String groupJid, String statusMsgId, String authorJid, boolean fromMe) {
        return groupOps.deleteGroupStatus(groupJid, statusMsgId, authorJid, fromMe);
    }

    public CompletableFuture<Void> setStatusPrivacy( String type, List<String> userJids) { return privacyOps.setStatusPrivacy(type, userJids); }

    public CompletableFuture<Void> setStatusPrivacyIq( String type, List<String> userJids) { return privacyOps.setStatusPrivacyIq(type, userJids); }

    public CompletableFuture<BinaryNode> syncStatusPrivacy( String mode, List<String> userJids) {
        return privacyOps.syncStatusPrivacy(mode, userJids);
    }

    public CompletableFuture<String> sendNewsletterText( String newsletterJid, String text) {
        return newsletterOps.sendNewsletterText(newsletterJid, text);
    }

    public CompletableFuture<String> sendNewsletterReaction( String newsletterJid, String serverId, String reactionCode) {
        return newsletterOps.sendNewsletterReaction(newsletterJid, serverId, reactionCode);
    }

    public CompletableFuture<BinaryNode> fetchNewsletterMessages( String newsletterJid, int count) {
        return newsletterOps.fetchNewsletterMessages(newsletterJid, count);
    }

    public byte[] downloadMedia(Wa.Message msg) { return mediaOps.downloadMedia(msg); }

    public byte[] downloadMedia(MessageReceiver.Decoded target) { return mediaOps.downloadMedia(target); }

    public CompletableFuture<Void> acceptTOSNotice(String noticeId, String stage) { return newsletterOps.acceptTOSNotice(noticeId, stage); }

    public CompletableFuture<BinaryNode> updateProfileStatus(String statusText) { return profileOps.updateProfileStatus(statusText); }

    public CompletableFuture<String> setStatusMessage(String statusText) { return profileOps.setStatusMessage(statusText); }

    public CompletableFuture<String> fetchProfilePictureUrl(String targetJid) { return profileOps.fetchProfilePictureUrl(targetJid); }

    public CompletableFuture<BinaryNode> updateGroupPicture( String groupJid, byte[] imageBytes) {
        return groupOps.updateGroupPicture(groupJid, imageBytes);
    }

    public CompletableFuture<BinaryNode> removeGroupPicture(String groupJid) { return groupOps.removeGroupPicture(groupJid); }

    public CompletableFuture<BinaryNode> updateProfilePicture(byte[] imageBytes) { return profileOps.updateProfilePicture(imageBytes); }

    public CompletableFuture<BinaryNode> removeProfilePicture() { return profileOps.removeProfilePicture(); }

    public CompletableFuture<BinaryNode> updateBlockStatus(String targetJid, boolean block) { return privacyOps.updateBlockStatus(targetJid, block); }

    public CompletableFuture<List<String>> fetchBlockList() { return privacyOps.fetchBlockList(); }

    public CompletableFuture<Blocklist> getBlocklist(String dhash) { return privacyOps.getBlocklist(dhash); }

    public CompletableFuture<Blocklist> getBlocklist() { return privacyOps.getBlocklist(); }

    public CompletableFuture<Blocklist> updateBlocklist(String jid, boolean block) { return privacyOps.updateBlocklist(jid, block); }

    public CompletableFuture<List<StatusPrivacy>> getStatusPrivacy() { return privacyOps.getStatusPrivacy(); }

    public CompletableFuture<BinaryNode> pinChat(String chatJid, boolean pin) { return profileOps.pinChat(chatJid, pin); }

    public CompletableFuture<BinaryNode> archiveChat(String chatJid, boolean archive) { return profileOps.archiveChat(chatJid, archive); }

    /** {@code lastMessageTimestampSec} is the chat's last message time (seconds), if known. */
    public CompletableFuture<BinaryNode> archiveChat(String chatJid, boolean archive,
                                                     long lastMessageTimestampSec) {
        return profileOps.archiveChat(chatJid, archive, lastMessageTimestampSec);
    }

    /** {@code durationSeconds} 0 unmutes, -1 mutes forever, otherwise mute length in seconds. */
    public CompletableFuture<BinaryNode> muteChat(String chatJid, long durationSeconds) { return profileOps.muteChat(chatJid, durationSeconds); }

    public CompletableFuture<BinaryNode> markChatAsRead(String chatJid, boolean read) { return profileOps.markChatAsRead(chatJid, read); }

    public CompletableFuture<BinaryNode> markChatAsRead(String chatJid, boolean read, long lastMessageTimestampSec) {
        return profileOps.markChatAsRead(chatJid, read, lastMessageTimestampSec);
    }

    public CompletableFuture<BinaryNode> saveContact(String chatJid, String fullName, String firstName) {
        return profileOps.saveContact(chatJid, fullName, firstName);
    }

    public CompletableFuture<BinaryNode> removeContact(String chatJid) { return profileOps.removeContact(chatJid); }

    public CompletableFuture<BinaryNode> editLabel(String labelId, String name, int color, boolean deleted) {
        return businessOps.editLabel(labelId, name, color, deleted);
    }

    public CompletableFuture<BinaryNode> labelChat(String labelId, String chatJid, boolean labeled) {
        return businessOps.labelChat(labelId, chatJid, labeled);
    }

    public CompletableFuture<BinaryNode> setQuickReply(String id, String shortcut, String message, List<String> keywords) {
        return businessOps.setQuickReply(id, shortcut, message, keywords);
    }

    public CompletableFuture<BinaryNode> deleteQuickReply(String id) { return businessOps.deleteQuickReply(id); }

    public CompletableFuture<BinaryNode> setDeviceAgent(String agentId, String name, int deviceId, boolean deleted) {
        return businessOps.setDeviceAgent(agentId, name, deviceId, deleted);
    }

    public CompletableFuture<BinaryNode> assignChat(String chatJid, String deviceAgentId) { return profileOps.assignChat(chatJid, deviceAgentId); }

    public CompletableFuture<BinaryNode> setChatAssignmentOpened(String chatJid, String agentId, boolean opened) {
        return profileOps.setChatAssignmentOpened(chatJid, agentId, opened);
    }

    public CompletableFuture<String> handleAutomatedReply(String chatJid, boolean inAddressBook) {
        return businessOps.handleAutomatedReply(chatJid, inAddressBook);
    }

    public CompletableFuture<BinaryNode> starMessage(String chatJid, String msgId, boolean star) {
        return profileOps.starMessage(chatJid, msgId, star);
    }

    public CompletableFuture<BinaryNode> deleteChat(String chatJid) { return profileOps.deleteChat(chatJid); }

    public CompletableFuture<BinaryNode> clearChat(String chatJid) { return profileOps.clearChat(chatJid); }

    public CompletableFuture<String> sendDmMessage(String toUser, Wa.Message msg) { return messageOps.sendDmMessage(toUser, msg); }

    CompletableFuture<String> sendDmMessage(String toUser, Wa.Message msg, List<BinaryNode> extraNodes, Map<String, String> extraAttrs) {
        return messageOps.sendDmMessage(toUser, msg, extraNodes, extraAttrs);
    }

    public CompletableFuture<List<SignalProtocolAddress>> fetchBundlesAndInstallSessions(List<String> deviceJids) {
        return identityOps.fetchBundlesAndInstallSessions(deviceJids);
    }

    public CompletableFuture<Void> setDisappearingTimer(String chatJid, int timerSeconds) {
        return profileOps.setDisappearingTimer(chatJid, timerSeconds);
    }

    public CompletableFuture<String> sendGroupText(String groupJid, String text) { return groupOps.sendGroupText(groupJid, text); }

    public CompletableFuture<String> sendGroupMessage(String groupJid, Wa.Message msg) { return groupOps.sendGroupMessage(groupJid, msg); }

    CompletableFuture<String> sendGroupMessage( String groupJid, Wa.Message msg, List<BinaryNode> extraNodes) {
        return groupOps.sendGroupMessage(groupJid, msg, extraNodes);
    }

    CompletableFuture<String> sendGroupMessage( String groupJid, Wa.Message msg, List<BinaryNode> extraNodes, Map<String, String> extraAttrs) {
        return groupOps.sendGroupMessage(groupJid, msg, extraNodes, extraAttrs);
    }

    public CompletableFuture<String> sendNewsletterMessage( String newsletterJid, Wa.Message msg) {
        return newsletterOps.sendNewsletterMessage(newsletterJid, msg);
    }

    public CompletableFuture<String> sendNewsletterMessage( String newsletterJid, Wa.Message msg, String mediaHandle) {
        return newsletterOps.sendNewsletterMessage(newsletterJid, msg, mediaHandle);
    }

    public CompletableFuture<String> editNewsletterMessage( String newsletterJid, String originalMsgId, Wa.Message msg) {
        return newsletterOps.editNewsletterMessage(newsletterJid, originalMsgId, msg);
    }

    public CompletableFuture<String> revokeNewsletterMessage( String newsletterJid, String originalMsgId) {
        return newsletterOps.revokeNewsletterMessage(newsletterJid, originalMsgId);
    }

    public CompletableFuture<String> sendNewsletterPoll( String newsletterJid, String name, List<String> options, int selectableCount) {
        return newsletterOps.sendNewsletterPoll(newsletterJid, name, options, selectableCount);
    }

    public CompletableFuture<String> voteNewsletterPoll( String newsletterJid, long parentServerId, List<String> selectedOptions) {
        return newsletterOps.voteNewsletterPoll(newsletterJid, parentServerId, selectedOptions);
    }

    public CompletableFuture<String> voteNewsletterPollHashes( String newsletterJid, long parentServerId, List<byte[]> voteHashes) {
        return newsletterOps.voteNewsletterPollHashes(newsletterJid, parentServerId, voteHashes);
    }

    public CompletableFuture<String> sendNewsletterMedia( String newsletterJid, byte[] bytes, String mediaKind, String mimetype, String caption) {
        return newsletterOps.sendNewsletterMedia(newsletterJid, bytes, mediaKind, mimetype, caption);
    }

    public CompletableFuture<String> sendReaction( String chatJid, String targetMsgId, String targetParticipant, boolean fromMe, String emoji) {
        return messageOps.sendReaction(chatJid, targetMsgId, targetParticipant, fromMe, emoji);
    }

    public CompletableFuture<String> sendReaction( MessageReceiver.Decoded target, String emoji) { return messageOps.sendReaction(target, emoji); }

    public CompletableFuture<String> sendReply( String chatJid, String text, String quotedMsgId, String quotedSender, String quotedText) {
        return messageOps.sendReply(chatJid, text, quotedMsgId, quotedSender, quotedText);
    }

    public CompletableFuture<String> sendReply( MessageReceiver.Decoded target, String text) { return messageOps.sendReply(target, text); }

    public CompletableFuture<String> sendListMessage( String chatJid, String title, String body, String footer, String buttonText, List<MessageEncoder.ListSection> sections) {
        return interactiveOps.sendListMessage(chatJid, title, body, footer, buttonText, sections);
    }

    public CompletableFuture<String> sendCtaButtons( String chatJid, String body, String footer, List<MessageEncoder.CtaButton> buttons) {
        return interactiveOps.sendCtaButtons(chatJid, body, footer, buttons);
    }

    public CompletableFuture<String> sendGalaxyMessage( String chatJid, String body, String footer, InteractiveMessages.GalaxyFlow flow) {
        return interactiveOps.sendGalaxyMessage(chatJid, body, footer, flow);
    }

    public CompletableFuture<String> sendGalaxyMessage( String chatJid, String body, String footer, InteractiveMessages.GalaxyFlow flow, byte[] headerImageBytes, String mimetype) {
        return interactiveOps.sendGalaxyMessage(chatJid, body, footer, flow, headerImageBytes, mimetype);
    }

    public record CarouselCardInput(
        String title,
        String caption,
        byte[] mediaBytes,
        String mimetype,
        String footer,
        List<MessageEncoder.CtaButton> buttons
    ) {}

    public CompletableFuture<String> sendCarousel( String chatJid, String body, String footer, List<CarouselCardInput> inputs) {
        return interactiveOps.sendCarousel(chatJid, body, footer, inputs);
    }

    public CompletableFuture<String> sendCarousel( String chatJid, String body, String footer, List<CarouselCardInput> inputs, Wa.ContextInfo quoted) {
        return interactiveOps.sendCarousel(chatJid, body, footer, inputs, quoted);
    }

    public CompletableFuture<String> sendButtonsMessage( String chatJid, String body, String footer, List<MessageEncoder.QuickReplyButton> buttons) {
        return interactiveOps.sendButtonsMessage(chatJid, body, footer, buttons);
    }

    public CompletableFuture<String> sendEdit( String chatJid, String targetMsgId, String newText) {
        return messageOps.sendEdit(chatJid, targetMsgId, newText);
    }

    public CompletableFuture<String> sendEdit( MessageReceiver.Decoded target, String newText) { return messageOps.sendEdit(target, newText); }

    public CompletableFuture<byte[]> downloadMedia( String url, String directPath, byte[] mediaKey, byte[] fileEncSha256, MediaCrypto.MediaType type) {
        return mediaOps.downloadMedia(url, directPath, mediaKey, fileEncSha256, type);
    }

    record MediaUpload(
        byte[] mediaKey,
        MediaCrypto.EncryptedMedia enc,
        MediaUploader.Result upload
    ) {}

    public CompletableFuture<String> sendImage( String chatJid, byte[] imageBytes, String mimetype, String caption) {
        return mediaOps.sendImage(chatJid, imageBytes, mimetype, caption);
    }

    public CompletableFuture<String> sendImageViewOnce( String chatJid, byte[] imageBytes, String mimetype, String caption) {
        return mediaOps.sendImageViewOnce(chatJid, imageBytes, mimetype, caption);
    }

    public CompletableFuture<String> sendVideoViewOnce( String chatJid, byte[] videoBytes, String mimetype, String caption, int seconds, int width, int height) {
        return mediaOps.sendVideoViewOnce(chatJid, videoBytes, mimetype, caption, seconds, width, height);
    }

    public CompletableFuture<String> sendAudioViewOnce( String chatJid, byte[] audioBytes, String mimetype, int seconds, boolean ptt) {
        return mediaOps.sendAudioViewOnce(chatJid, audioBytes, mimetype, seconds, ptt);
    }

    public CompletableFuture<String> sendVideo( String chatJid, byte[] videoBytes, String mimetype, String caption, int seconds, int width, int height) {
        return mediaOps.sendVideo(chatJid, videoBytes, mimetype, caption, seconds, width, height);
    }

    public CompletableFuture<String> sendVideo( String chatJid, byte[] videoBytes, String mimetype, String caption, int seconds, int width, int height, boolean gifPlayback) {
        return mediaOps.sendVideo(chatJid, videoBytes, mimetype, caption, seconds, width, height, gifPlayback);
    }

    public CompletableFuture<String> sendGif( String chatJid, byte[] videoBytes, String mimetype, String caption, int seconds, int width, int height) {
        return mediaOps.sendGif(chatJid, videoBytes, mimetype, caption, seconds, width, height);
    }

    public CompletableFuture<String> sendGif( String chatJid, byte[] videoBytes, String caption) {
        return mediaOps.sendGif(chatJid, videoBytes, caption);
    }

    public CompletableFuture<String> sendPtv( String chatJid, byte[] videoBytes, String mimetype, int seconds, int width, int height) {
        return mediaOps.sendPtv(chatJid, videoBytes, mimetype, seconds, width, height);
    }

    public CompletableFuture<String> sendPtv( String chatJid, byte[] videoBytes, int seconds) {
        return mediaOps.sendPtv(chatJid, videoBytes, seconds);
    }

    public CompletableFuture<String> sendAudio( String chatJid, byte[] audioBytes, String mimetype, int seconds, boolean ptt) {
        return mediaOps.sendAudio(chatJid, audioBytes, mimetype, seconds, ptt);
    }

    public CompletableFuture<String> sendDocument( String chatJid, byte[] documentBytes, String mimetype, String fileName, String title) {
        return mediaOps.sendDocument(chatJid, documentBytes, mimetype, fileName, title);
    }

    public CompletableFuture<String> sendSticker( String chatJid, byte[] webpBytes, boolean isAnimated) {
        return mediaOps.sendSticker(chatJid, webpBytes, isAnimated);
    }

    public CompletableFuture<String> sendSticker( String chatJid, byte[] webpBytes, boolean isAnimated, MediaMessages.StickerMetadata metadata) {
        return mediaOps.sendSticker(chatJid, webpBytes, isAnimated, metadata);
    }

    public CompletableFuture<String> sendSticker(String chatJid, byte[] webpBytes) { return mediaOps.sendSticker(chatJid, webpBytes); }

    public CompletableFuture<List<String>> sendAlbum( String chatJid, List<MediaMessages.AlbumItem> items) {
        return mediaOps.sendAlbum(chatJid, items);
    }

    public CompletableFuture<List<String>> sendImageHd( String chatJid, byte[] standardBytes, byte[] hdBytes, String mimetype, String caption) {
        return mediaOps.sendImageHd(chatJid, standardBytes, hdBytes, mimetype, caption);
    }

    public CompletableFuture<List<String>> sendVideoHd( String chatJid, byte[] standardBytes, byte[] hdBytes, String mimetype, String caption, int seconds, int width, int height) {
        return mediaOps.sendVideoHd(chatJid, standardBytes, hdBytes, mimetype, caption, seconds, width, height);
    }

    public CompletableFuture<String> sendStickerWithSound( String chatJid, byte[] webpBytes, boolean animated, byte[] soundBytes, String soundMimetype, int soundSeconds) {
        return mediaOps.sendStickerWithSound(chatJid, webpBytes, animated, soundBytes, soundMimetype, soundSeconds);
    }

    public CompletableFuture<String> sendStickerPack( String chatJid, MediaMessages.StickerPack pack) {
        return mediaOps.sendStickerPack(chatJid, pack);
    }

    public CompletableFuture<byte[]> downloadMediaWithRetry( MessageReceiver.Decoded target) { return mediaOps.downloadMediaWithRetry(target); }

    public CompletableFuture<byte[]> downloadMediaWithRetry( MessageReceiver.Decoded target, java.time.Duration timeout) {
        return mediaOps.downloadMediaWithRetry(target, timeout);
    }

    public CompletableFuture<Void> deleteMedia( String directPath, byte[] encFileHash, MediaCrypto.MediaType type) {
        return mediaOps.deleteMedia(directPath, encFileHash, type);
    }

    public CompletableFuture<String> sendRevoke( String chatJid, String targetMsgId, String targetParticipant, boolean fromMe) {
        return messageOps.sendRevoke(chatJid, targetMsgId, targetParticipant, fromMe);
    }

    public CompletableFuture<String> sendRevoke( MessageReceiver.Decoded target) { return messageOps.sendRevoke(target); }

    volatile MediaConn mediaConnCache;
    CompletableFuture<MediaConn> mediaConnInFlight;

    final Object mediaConnLock = new Object();

    public CompletableFuture<MediaConn> refreshMediaConn() { return mediaOps.refreshMediaConn(); }

    public CompletableFuture<String> createGroup( String name, List<String> participantBareJids) {
        return groupOps.createGroup(name, participantBareJids);
    }

    public CompletableFuture<String> createCommunity(String subject, String description) { return groupOps.createCommunity(subject, description); }

    public CompletableFuture<String> createCommunity( String subject, CommunityStanzas.CreateOptions options) {
        return groupOps.createCommunity(subject, options);
    }

    public CompletableFuture<String> createCommunityGroup( String subject, List<String> participantBareJids, String communityJid, boolean hidden) {
        return groupOps.createCommunityGroup(subject, participantBareJids, communityJid, hidden);
    }

    public CompletableFuture<String> createCommunityGroup( String subject, List<String> participantBareJids, String communityJid) {
        return groupOps.createCommunityGroup(subject, participantBareJids, communityJid);
    }

    public CompletableFuture<Void> leaveGroup(String groupJid) { return groupOps.leaveGroup(groupJid); }

    public CompletableFuture<Void> updateGroupParticipants( String groupJid, GroupAction.ParticipantChange action, List<String> participantBareJids) {
        return groupOps.updateGroupParticipants(groupJid, action, participantBareJids);
    }

    public CompletableFuture<Void> setGroupSubject(String groupJid, String name) { return groupOps.setGroupSubject(groupJid, name); }

    public CompletableFuture<Void> setGroupDescription( String groupJid, String body, String previousId) {
        return groupOps.setGroupDescription(groupJid, body, previousId);
    }

    public CompletableFuture<String> getGroupInviteLink(String groupJid, boolean reset) { return groupOps.getGroupInviteLink(groupJid, reset); }

    public CompletableFuture<String> getGroupInviteLink(String groupJid) { return groupOps.getGroupInviteLink(groupJid); }

    public CompletableFuture<String> revokeGroupInviteLink(String groupJid) { return groupOps.revokeGroupInviteLink(groupJid); }

    public CompletableFuture<BinaryNode> getGroupInfoFromLink(String code) { return groupOps.getGroupInfoFromLink(code); }

    public CompletableFuture<String> joinGroupWithLink(String code) { return groupOps.joinGroupWithLink(code); }

    public CompletableFuture<Void> setGroupLocked(String groupJid, boolean locked) { return groupOps.setGroupLocked(groupJid, locked); }

    public CompletableFuture<Void> setGroupAnnounce(String groupJid, boolean announce) { return groupOps.setGroupAnnounce(groupJid, announce); }

    public CompletableFuture<List<GroupListQuery.GroupInfo>> queryJoinedGroups() { return groupOps.queryJoinedGroups(); }

    public CompletableFuture<List<GroupListQuery.GroupInfo>> queryJoinedGroups(boolean forceRefresh) {
        return groupOps.queryJoinedGroups(forceRefresh);
    }

    public CompletableFuture<GroupListQuery.GroupInfo> queryGroupInfo(String groupJid) { return groupOps.queryGroupInfo(groupJid); }

    public CompletableFuture<List<SignalProtocolAddress>> bootstrapSessions(String targetUser) { return identityOps.bootstrapSessions(targetUser); }

    public CompletableFuture<Map<String, List<DeviceInfo>>> queryDevices(Collection<String> targetJids) {
        return identityOps.queryDevices(targetJids);
    }

    public void send(BinaryNode node) { messageOps.send(node); }


    final ConcurrentMap<String, RetryCounter> messageRetries
        = new ConcurrentHashMap<>();

    static final int MAX_RETRY_COUNT = 5;

    public boolean requestPlaceholderResend(String chatJid, String senderJid, String msgId, long timestampSeconds, boolean fromMe) {
        return retryOps.requestPlaceholderResend(chatJid, senderJid, msgId, timestampSeconds, fromMe);
    }

    public CompletableFuture<String> sendPeerMessage(Wa.Message msg) { return retryOps.sendPeerMessage(msg); }

    public CompletableFuture<HistorySyncManager.Chunk> downloadHistorySync( Wa.Message.HistorySyncNotification notification) {
        return mediaOps.downloadHistorySync(notification);
    }

    /**
     * Requests up to {@code count} older messages of one chat from the
     * primary phone. The answer arrives through
     * {@link Listener#onHistorySync} with sync type {@code ON_DEMAND}.
     *
     * @return future resolving to the peer request message id
     */
    public CompletableFuture<String> requestHistorySync(String chatJid,
                                                        String oldestMsgId,
                                                        boolean oldestMsgFromMe,
                                                        int count,
                                                        long oldestMsgTimestampMs) {
        String accountLid = creds != null ? IdentityManager.bare(creds.meLid)
            : null;
        return sendPeerMessage(HistorySyncManager.buildOnDemandRequest(
            chatJid, oldestMsgId, oldestMsgFromMe, count,
            oldestMsgTimestampMs, accountLid));
    }

    /**
     * Requests a full history sync from the primary phone. Progress and
     * chunks arrive through {@link Listener#onHistorySync}; the phone's
     * accept/decline answer through
     * {@link Listener#onHistorySyncRequestResponse}.
     */
    public CompletableFuture<String> requestFullHistorySync() {
        return sendPeerMessage(HistorySyncManager.buildFullHistoryRequest());
    }

    public CompletableFuture<String> requestHistoryChunkRetry( Wa.Message.HistorySyncNotification notification, String chunkNotificationId) {
        return retryOps.requestHistoryChunkRetry(notification, chunkNotificationId);
    }

    public void sendReadReceipt(String chatJid, String msgId, String senderJid) { retryOps.sendReadReceipt(chatJid, msgId, senderJid); }

    public void sendReadReceipt(MessageReceiver.Decoded target) { retryOps.sendReadReceipt(target); }

    public void sendStatusReceipt(String chatJid, String msgId, String authorJid, String type) {
        profileOps.sendStatusReceipt(chatJid, msgId, authorJid, type);
    }

    public void sendPlayedReceipt(String chatJid, String msgId, String senderJid) { retryOps.sendPlayedReceipt(chatJid, msgId, senderJid); }

    public void sendPlayedReceipt(MessageReceiver.Decoded target) { retryOps.sendPlayedReceipt(target); }

    public void sendReadReceiptBatch(String chatJid, List<String> msgIds, String senderJid) {
        retryOps.sendReadReceiptBatch(chatJid, msgIds, senderJid);
    }

    public void sendReadSelfReceipt(String chatJid, String msgId) { retryOps.sendReadSelfReceipt(chatJid, msgId); }

    public void sendPlayedSelfReceipt(String chatJid, String msgId) { retryOps.sendPlayedSelfReceipt(chatJid, msgId); }

    public CompletableFuture<Void> sendMediaRetryReceipt( String messageId, String chatJid, String senderJid, boolean isFromMe, boolean isGroup, byte[] mediaKey) {
        return mediaOps.sendMediaRetryReceipt(messageId, chatJid, senderJid, isFromMe, isGroup, mediaKey);
    }

    public CompletableFuture<Void> sendMediaRetryReceipt( MessageReceiver.Decoded target, byte[] mediaKey) {
        return mediaOps.sendMediaRetryReceipt(target, mediaKey);
    }

    public static Wa.MediaRetryNotification decryptMediaRetryNotification( byte[] ciphertext, byte[] iv, String messageId, byte[] mediaKey) {
        return MediaOps.decryptMediaRetryNotification(ciphertext, iv, messageId, mediaKey);
    }

    @Override public void close() { connectionOps.close(); }

    public CompletableFuture<Map<String, ContactStatus>> isOnWhatsApp( Collection<String> phones) { return profileOps.isOnWhatsApp(phones); }

    public void sendChatPresence(String chatJid, ChatPresence state) { profileOps.sendChatPresence(chatJid, state); }

    public void sendPresence(boolean available) { profileOps.sendPresence(available); }

    public void subscribePresence(String jid) { profileOps.subscribePresence(jid); }

    public CompletableFuture<ProfilePictureInfo> getProfilePictureInfo(String targetJid, boolean preview) {
        return profileOps.getProfilePictureInfo(targetJid, preview);
    }

    public CompletableFuture<ProfilePictureInfo> getProfilePictureInfo(String targetJid) { return profileOps.getProfilePictureInfo(targetJid); }

    public CompletableFuture<List<BotListInfo>> getBotList() { return interactiveOps.getBotList(); }

    public CompletableFuture<PrivacySettings> getPrivacySettings() { return privacyOps.getPrivacySettings(); }

    public CompletableFuture<Void> setPrivacySetting(String category, String value) { return privacyOps.setPrivacySetting(category, value); }

    public CompletableFuture<Void> setDefaultDisappearingTimer(int seconds) { return profileOps.setDefaultDisappearingTimer(seconds); }

    public CompletableFuture<String> getContactQrLink(boolean revoke) { return profileOps.getContactQrLink(revoke); }

    public CompletableFuture<ContactQrTarget> resolveContactQrLink(String codeOrUrl) { return profileOps.resolveContactQrLink(codeOrUrl); }

    public CompletableFuture<Map<String, UserInfo>> getUserInfo(Collection<String> targetJids) { return profileOps.getUserInfo(targetJids); }

    public CompletableFuture<UserInfo> getUserInfo(String targetJid) { return profileOps.getUserInfo(targetJid); }

    public CompletableFuture<BusinessProfile> getBusinessProfile(String jid) { return businessOps.getBusinessProfile(jid); }

    public CompletableFuture<Catalog> getCatalog(String jid, int limit, String cursor) { return businessOps.getCatalog(jid, limit, cursor); }

    public CompletableFuture<Catalog> getCatalog(String jid) { return businessOps.getCatalog(jid); }

    public CompletableFuture<List<CatalogCollection>> getCollections(String jid, int limit) { return businessOps.getCollections(jid, limit); }

    public CompletableFuture<CatalogProduct> getCatalogProduct(String jid, String productId) { return businessOps.getCatalogProduct(jid, productId); }

    public CompletableFuture<CatalogCollection> getCatalogCollection( String jid, String collectionId, int limit, String cursor) {
        return businessOps.getCatalogCollection(jid, collectionId, limit, cursor);
    }

    public CompletableFuture<CatalogProduct> createProduct( CatalogWrite.ProductInput input) { return businessOps.createProduct(input); }

    public CompletableFuture<CatalogProduct> updateProduct( String productId, CatalogWrite.ProductInput input) {
        return businessOps.updateProduct(productId, input);
    }

    public CompletableFuture<Integer> deleteProducts(List<String> productIds) { return businessOps.deleteProducts(productIds); }

    public CompletableFuture<CatalogWrite.CollectionResult> createCollection( String name, List<String> productIds) {
        return businessOps.createCollection(name, productIds);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> createCollection( String name, List<String> productIds, String catalogSessionId) {
        return businessOps.createCollection(name, productIds, catalogSessionId);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> updateCollection( String collectionId, String name, List<String> add, List<String> remove) {
        return businessOps.updateCollection(collectionId, name, add, remove);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> updateCollection( String collectionId, String name, List<String> add, List<String> remove, String catalogSessionId) {
        return businessOps.updateCollection(collectionId, name, add, remove, catalogSessionId);
    }

    public CompletableFuture<Void> deleteCollections(List<String> collectionIds) { return businessOps.deleteCollections(collectionIds); }

    public CompletableFuture<Void> deleteCollections( List<String> collectionIds, String catalogSessionId) {
        return businessOps.deleteCollections(collectionIds, catalogSessionId);
    }

    public CompletableFuture<Void> reorderCollections( List<CatalogWrite.CollectionMove> moves) { return businessOps.reorderCollections(moves); }

    public CompletableFuture<Void> setProductVisibility( String productId, boolean visible) {
        return businessOps.setProductVisibility(productId, visible);
    }

    public CompletableFuture<Boolean> setCartEnabled(boolean enabled) { return businessOps.setCartEnabled(enabled); }

    public CompletableFuture<String> sendProductMessage( String chatJid, CatalogProduct product, String businessOwnerJid, String body, String footer) {
        return businessOps.sendProductMessage(chatJid, product, businessOwnerJid, body, footer);
    }

    public CompletableFuture<String> sendProductMessage( String chatJid, String productId, String title, String description, String currency, long price1000, String businessOwnerJid, String body, String footer) {
        return businessOps.sendProductMessage(chatJid, productId, title, description, currency, price1000, businessOwnerJid, body, footer);
    }

    public BusinessAgents businessAgents() {
        return businessAgents;
    }

    public CompletableFuture<BusinessAgents> syncBusinessAgents() { return businessOps.syncBusinessAgents(); }

    public java.util.List<BusinessAgents.Agent> getBusinessAgents() { return businessOps.getBusinessAgents(); }

    public java.util.List<BusinessAgents.Assignment> getChatAssignments() { return profileOps.getChatAssignments(); }

    public BusinessAgents.Agent getAssignedAgent(String chatJid) { return businessOps.getAssignedAgent(chatJid); }

    public java.util.List<String> getAssignedChats(String agentId) { return profileOps.getAssignedChats(agentId); }

    public CompletableFuture<String> updateBusinessCoverPhoto(byte[] imageBytes) { return businessOps.updateBusinessCoverPhoto(imageBytes); }

    public CompletableFuture<BinaryNode> setBusinessCoverPhoto( BusinessStanzas.CoverPhotoUpload upload) {
        return businessOps.setBusinessCoverPhoto(upload);
    }

    public CompletableFuture<BinaryNode> removeBusinessCoverPhoto(String coverPhotoId) { return businessOps.removeBusinessCoverPhoto(coverPhotoId); }

    /** Edits the own business profile with a delta {@code w:biz} IQ. */
    public CompletableFuture<BinaryNode> updateBusinessProfile(
            BusinessStanzas.EditProfile edit) {
        return sendIqAsync(BusinessStanzas.editBusinessProfileIq(connectionOps.newIqId(), edit));
    }

    public CompletableFuture<BusinessMessageLinkTarget> resolveBusinessMessageLink(String codeOrUrl) {
        return businessOps.resolveBusinessMessageLink(codeOrUrl);
    }

    public CompletableFuture<String> getStatus(String targetJid) { return profileOps.getStatus(targetJid); }

    public CompletableFuture<Void> setGroupJoinApprovalMode(String groupJid, boolean approvalRequired) {
        return groupOps.setGroupJoinApprovalMode(groupJid, approvalRequired);
    }

    public CompletableFuture<Void> setGroupMemberAddMode(String groupJid, boolean adminOnly) {
        return groupOps.setGroupMemberAddMode(groupJid, adminOnly);
    }

    public CompletableFuture<List<GroupJoinRequest>> getGroupRequestParticipants(String groupJid) {
        return groupOps.getGroupRequestParticipants(groupJid);
    }

    public CompletableFuture<Void> updateGroupRequestParticipants( String groupJid, List<String> userJids, boolean approve) {
        return groupOps.updateGroupRequestParticipants(groupJid, userJids, approve);
    }

    public CompletableFuture<List<CommunitySubGroup>> getSubGroups(String communityJid) { return groupOps.getSubGroups(communityJid); }

    public CompletableFuture<CommunitySubGroup> getAnnouncementGroup(String communityJid) { return groupOps.getAnnouncementGroup(communityJid); }

    public CompletableFuture<List<String>> getLinkedGroupsParticipants(String communityJid) {
        return groupOps.getLinkedGroupsParticipants(communityJid);
    }

    public CompletableFuture<Void> linkGroup(String communityJid, String childGroupJid) { return groupOps.linkGroup(communityJid, childGroupJid); }

    public CompletableFuture<Void> linkGroup( String communityJid, String childGroupJid, boolean hidden) {
        return groupOps.linkGroup(communityJid, childGroupJid, hidden);
    }

    public CompletableFuture<Void> unlinkGroup(String communityJid, String childGroupJid) {
        return groupOps.unlinkGroup(communityJid, childGroupJid);
    }

    public CompletableFuture<Void> setCommunityAllowNonAdminSubGroupCreation( String communityJid, boolean allow) {
        return groupOps.setCommunityAllowNonAdminSubGroupCreation(communityJid, allow);
    }

    public CompletableFuture<Void> setCommunityJoinApprovalMode( String communityJid, boolean approvalRequired) {
        return groupOps.setCommunityJoinApprovalMode(communityJid, approvalRequired);
    }

    public CompletableFuture<Void> setCommunityMemberAddMode( String communityJid, boolean adminOnly) {
        return groupOps.setCommunityMemberAddMode(communityJid, adminOnly);
    }

    public CompletableFuture<List<GroupJoinRequest>> getCommunityRequestParticipants( String communityJid) {
        return groupOps.getCommunityRequestParticipants(communityJid);
    }

    public CompletableFuture<Void> updateCommunityRequestParticipants( String communityJid, List<String> userJids, boolean approve) {
        return groupOps.updateCommunityRequestParticipants(communityJid, userJids, approve);
    }

    public CompletableFuture<BinaryNode> getGroupInfoFromInvite(String groupJid, String inviterJid, String code, long expiration) {
        return groupOps.getGroupInfoFromInvite(groupJid, inviterJid, code, expiration);
    }

    public CompletableFuture<Void> joinGroupWithInvite(String groupJid, String inviterJid, String code, long expiration) {
        return groupOps.joinGroupWithInvite(groupJid, inviterJid, code, expiration);
    }

    public List<CallSignaling.Info> activeCalls() { return callOps.activeCalls(); }

    public CompletableFuture<CallSignaling.Info> startCall(String peerJid, boolean video) { return callOps.startCall(peerJid, video); }

    public CompletableFuture<Void> preacceptCall(String callId) { return callOps.preacceptCall(callId); }

    public CompletableFuture<Void> acceptCall(String callId) { return callOps.acceptCall(callId); }

    public CompletableFuture<Void> rejectCall(String callId) { return callOps.rejectCall(callId); }

    public CompletableFuture<Void> rejectCall(String callFrom, String callId) { return callOps.rejectCall(callFrom, callId); }

    public CompletableFuture<Void> terminateCall(String callId, String reason) { return callOps.terminateCall(callId, reason); }

    public CompletableFuture<Void> muteCall(String callId, boolean muted) { return callOps.muteCall(callId, muted); }

    public CallMedia.Relay callRelay(String callId) { return callOps.callRelay(callId); }

    public CompletableFuture<CallMedia.Session> startCallMedia( String callId, CallMedia.Listener listener) {
        return callOps.startCallMedia(callId, listener);
    }

    public CallMedia.Session callMedia(String callId) { return callOps.callMedia(callId); }

    public void sendCallRelayLatency(String callId) { callOps.sendCallRelayLatency(callId); }

    public CompletableFuture<Long> subscribeNewsletterLiveUpdates(String newsletterJid) {
        return newsletterOps.subscribeNewsletterLiveUpdates(newsletterJid);
    }

    public CompletableFuture<Void> markNewsletterViewed(String newsletterJid, List<Long> serverIds) {
        return newsletterOps.markNewsletterViewed(newsletterJid, serverIds);
    }

    public CompletableFuture<List<NewsletterMessage>> getNewsletterMessages(String newsletterJid, int count, Long beforeServerId) {
        return newsletterOps.getNewsletterMessages(newsletterJid, count, beforeServerId);
    }

    public void disconnect() { connectionOps.disconnect(); }

    public CompletableFuture<Void> logout() { return connectionOps.logout(); }

    public CompletableFuture<Void> updatePushName(String newPushName) { return profileOps.updatePushName(newPushName); }

    public CompletableFuture<String> sendMexQuery(String queryId, String jsonVariables) { return connectionOps.sendMexQuery(queryId, jsonVariables); }

    public CompletableFuture<Void> followNewsletter(String newsletterJid) { return newsletterOps.followNewsletter(newsletterJid); }

    public CompletableFuture<Void> unfollowNewsletter(String newsletterJid) { return newsletterOps.unfollowNewsletter(newsletterJid); }

    public CompletableFuture<Void> toggleMuteNewsletter(String newsletterJid, boolean mute) {
        return newsletterOps.toggleMuteNewsletter(newsletterJid, mute);
    }

    public CompletableFuture<Void> toggleMuteNewsletter( String newsletterJid, boolean adminActivity, boolean mute) {
        return newsletterOps.toggleMuteNewsletter(newsletterJid, adminActivity, mute);
    }

    public CompletableFuture<NewsletterMetadata> getNewsletterInfo(String newsletterJid) { return newsletterOps.getNewsletterInfo(newsletterJid); }

    public CompletableFuture<NewsletterMetadata> getNewsletterInfoWithInvite(String inviteCodeOrUrl) {
        return newsletterOps.getNewsletterInfoWithInvite(inviteCodeOrUrl);
    }

    public CompletableFuture<NewsletterMetadata> createNewsletter( String name, String description, byte[] pictureJpeg) {
        return newsletterOps.createNewsletter(name, description, pictureJpeg);
    }

    public CompletableFuture<NewsletterMetadata> createNewsletter(String name, String description) {
        return newsletterOps.createNewsletter(name, description);
    }

    /**
     * Edits channel name/description/picture/reaction setting. Null fields
     * stay untouched; pass {@code removePicture=true} to clear the picture.
     */
    public CompletableFuture<NewsletterMetadata> updateNewsletter(
            String newsletterJid, String name, String description,
            byte[] pictureJpeg, boolean removePicture, String reactionCodesSetting) {
        boolean pictureTouched = removePicture || pictureJpeg != null;
        return sendMexQuery(NewsletterMex.UPDATE, NewsletterMex.updateVars(
                newsletterJid, name, description, pictureTouched,
                removePicture ? null : pictureJpeg, reactionCodesSetting))
            .thenApply(json -> {
                NewsletterMetadata meta = NewsletterMex.parseMetadata(json, newsletterJid);
                if (meta == null) {
                    throw new IllegalStateException("newsletter update returned no envelope");
                }
                return meta;
            });
    }

    public CompletableFuture<Void> deleteNewsletter(String newsletterJid) { return newsletterOps.deleteNewsletter(newsletterJid); }

    public CompletableFuture<NewsletterAdminInfo> getNewsletterAdminInfo(String newsletterJid) {
        return newsletterOps.getNewsletterAdminInfo(newsletterJid);
    }

    public CompletableFuture<Set<String>> getNewsletterAdminCapabilities(String newsletterJid) {
        return newsletterOps.getNewsletterAdminCapabilities(newsletterJid);
    }

    public CompletableFuture<List<NewsletterFollower>> getNewsletterFollowers( String newsletterJid, int count) {
        return newsletterOps.getNewsletterFollowers(newsletterJid, count);
    }

    public CompletableFuture<List<String>> getNewsletterPendingAdminInvites(String newsletterJid) {
        return newsletterOps.getNewsletterPendingAdminInvites(newsletterJid);
    }

    public CompletableFuture<NewsletterAdminInvite> inviteNewsletterAdmin( String newsletterJid, String userJid) {
        return newsletterOps.inviteNewsletterAdmin(newsletterJid, userJid);
    }

    public CompletableFuture<Void> acceptNewsletterAdminInvite(String newsletterJid) {
        return newsletterOps.acceptNewsletterAdminInvite(newsletterJid);
    }

    public CompletableFuture<Void> revokeNewsletterAdminInvite( String newsletterJid, String userJid) {
        return newsletterOps.revokeNewsletterAdminInvite(newsletterJid, userJid);
    }

    public CompletableFuture<Void> demoteNewsletterAdmin(String newsletterJid, String userJid) {
        return newsletterOps.demoteNewsletterAdmin(newsletterJid, userJid);
    }

    public CompletableFuture<Void> changeNewsletterOwner(String newsletterJid, String userJid) {
        return newsletterOps.changeNewsletterOwner(newsletterJid, userJid);
    }

    public CompletableFuture<Map<String, List<NewsletterPollVoter>>> getNewsletterPollVoters( String newsletterJid, long serverId, String optionName, int limit) {
        return newsletterOps.getNewsletterPollVoters(newsletterJid, serverId, optionName, limit);
    }

    public CompletableFuture<Map<String, List<String>>> getNewsletterReactionSenders( String newsletterJid, long serverId) {
        return newsletterOps.getNewsletterReactionSenders(newsletterJid, serverId);
    }

    public CompletableFuture<OrderDetails> getOrderDetails(String orderId, String tokenBase64) {
        return businessOps.getOrderDetails(orderId, tokenBase64);
    }

    public AuthCreds creds() { return creds; }


}
