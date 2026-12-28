package id.jawa.client;

import com.google.protobuf.ByteString;
import id.jawa.domain.model.AuthCreds;
import id.jawa.domain.model.Blocklist;
import id.jawa.domain.model.BlocklistItem;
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
import id.jawa.domain.model.Jid;
import id.jawa.domain.model.LidMapping;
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
import id.jawa.domain.model.SignedPreKey;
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
import id.jawa.domain.store.PersistentStore;
import id.jawa.event.TypedEvents;
import id.jawa.feature.abprops.AbProps;
import id.jawa.feature.appstate.AppStateActions;
import id.jawa.feature.appstate.AppStateKey;
import id.jawa.feature.appstate.AppStateManager;
import id.jawa.feature.appstate.AppStateProcessor;
import id.jawa.feature.appstate.AppStateStateStore;
import id.jawa.feature.appstate.FileAppStateKeyStorage;
import id.jawa.feature.appstate.PatchName;
import id.jawa.feature.bot.BotMessages;
import id.jawa.feature.call.CallMedia;
import id.jawa.feature.call.CallSignaling;
import id.jawa.feature.business.AutomatedMessages;
import id.jawa.feature.business.BusinessAgents;
import id.jawa.feature.business.BusinessStanzas;
import id.jawa.feature.interactive.InteractiveMessages;
import id.jawa.feature.business.CatalogMex;
import id.jawa.feature.business.CatalogWrite;
import id.jawa.feature.bot.ReportingToken;
import id.jawa.feature.bot.RichMessage;
import id.jawa.feature.identity.IdentityManager;
import id.jawa.feature.history.HistorySyncManager;
import id.jawa.feature.identity.PrivacyTokenStanzas;
import id.jawa.feature.payment.PaymentMessages;
import id.jawa.feature.media.MediaConn;
import id.jawa.feature.media.MediaCrypto;
import id.jawa.feature.media.MediaDownloader;
import id.jawa.feature.media.MediaMessages;
import id.jawa.feature.media.MediaUploader;
import id.jawa.feature.messaging.BroadcastLists;
import id.jawa.feature.messaging.GroupAction;
import id.jawa.feature.messaging.GroupListQuery;
import id.jawa.feature.messaging.DecryptedAddon;
import id.jawa.feature.messaging.GroupSender;
import id.jawa.feature.messaging.LinkPreview;
import id.jawa.feature.messaging.MessageSecretCrypto;
import id.jawa.feature.messaging.MessageSecretManager;
import id.jawa.feature.messaging.MessageEncoder;
import id.jawa.feature.messaging.MessageReceiver;
import id.jawa.feature.messaging.MessageSender;
import id.jawa.feature.messaging.RetryManager;
import id.jawa.feature.messaging.SentMessageCache;
import id.jawa.feature.messaging.UsyncQuery;
import id.jawa.feature.community.CommunityStanzas;
import id.jawa.feature.newsletter.NewsletterMex;
import id.jawa.feature.scheduled.ScheduledMessages;
import id.jawa.feature.username.Usernames;
import id.jawa.feature.newsletter.NewsletterStanzas;
import id.jawa.feature.pairing.ClientPayloadBuilder;
import id.jawa.feature.pairing.PairingCodeHandler;
import id.jawa.feature.pairing.PairingHandler;
import id.jawa.feature.pairing.PasskeyPairing;
import id.jawa.feature.status.StatusMessages;
import id.jawa.feature.signal.JaWaProtocolStore;
import id.jawa.feature.signal.KyberPreKeyStore;
import id.jawa.feature.signal.PqxdhSession;
import id.jawa.feature.signal.PreKeyBundleFetcher;
import id.jawa.feature.signal.PreKeyManager;
import id.jawa.feature.signal.SessionBootstrap;
import id.jawa.proto.Wa;
import id.jawa.protocol.codec.BinaryDecoder;
import id.jawa.protocol.codec.BinaryEncoder;
import id.jawa.protocol.codec.BinaryNode;
import id.jawa.protocol.connection.FrameSocket;
import id.jawa.protocol.connection.NoiseHandshake;
import id.jawa.protocol.connection.NoiseTransport;
import id.jawa.protocol.connection.ProxyConfig;
import id.jawa.protocol.crypto.AesGcm;
import id.jawa.protocol.crypto.Bytes;
import id.jawa.protocol.crypto.Curve25519;
import id.jawa.protocol.crypto.Hkdf;
import id.jawa.protocol.crypto.KeyPair25519;
import id.jawa.protocol.crypto.Sha256;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.whispersystems.libsignal.InvalidKeyException;
import org.whispersystems.libsignal.SignalProtocolAddress;
import org.whispersystems.libsignal.ecc.Curve;
import org.whispersystems.libsignal.ecc.ECKeyPair;
import org.whispersystems.libsignal.state.PreKeyRecord;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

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

    private static final Logger LOG = LoggerFactory.getLogger(JaWaClient.class);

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

    private final AuthStore store;
    private final IdentityManager identityManager;
    private final MessageSecretManager messageSecrets;
    private final Set<String> privacyTokenIssuanceInFlight = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, String> pendingDmRecipients =
        new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> botThreadIds =
        new ConcurrentHashMap<>();
    private record PendingBotChunk(BinaryNode stanza,
                                   BotMessages.MsmsgStanza msmsg) {}
    private final ConcurrentHashMap<String, java.util.List<PendingBotChunk>>
        pendingBotChunks = new ConcurrentHashMap<>();
    private SignalKeyStore signalStore = new InMemorySignalKeyStore();
    private InMemorySenderKeyStore senderKeyStore = new InMemorySenderKeyStore();
    private final Path signalDir;
    private final LinkPreview.Cache linkPreviewCache;
    private FileSessionStorage sessionStorage;
    private FilePreKeyStorage preKeyStorage;
    private FileSenderKeyStorage senderKeyStorage;
    private FileAppStateKeyStorage appStateKeyStorage;
    private AppStateProcessor appStateProcessor;
    private AppStateManager appStateManager;
    private JaWaProtocolStore protocolStore;
    private KyberPreKeyStore kyberPreKeyStore;
    private final AbProps.Cache abPropsCache = new AbProps.Cache();
    private PairingCodeHandler pairCodeHandler;
    private final PasskeyPairing passkeyPairing = new PasskeyPairing();
    private volatile PasskeyPairing.AssertionSigner passkeyAssertionSigner;
    private boolean autoPasskeyConfirmation = true;
    private ScheduledExecutorService keepalive;
    private Listener listener = new Listener() {};
    private FrameSocket frame;
    private NoiseHandshake noise;
    private NoiseTransport transport;
    private AuthCreds creds;
    private Thread readerThread;
    private final AtomicBoolean closing = new AtomicBoolean(false);

    private final AtomicBoolean reconnectAfterPair = new AtomicBoolean(false);

    private final AtomicBoolean terminated = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempts =
        new AtomicInteger(0);
    private boolean autoReconnect = true;
    private boolean syncVersion = true;
    private boolean autoReadReceipt = false;
    private boolean autoComposingPresence = false;
    private boolean autoPreKeyUpload = true;
    private boolean autoEphemeral = true;
    private boolean autoIgnoreOfflineMessages = true;
    private int offlineMessageGracePeriodSec = 2;
    private boolean autoRetryResend = true;
    private boolean autoHistorySyncDownload = true;
    private final Set<String> historyChunksInFlight =
        ConcurrentHashMap.newKeySet();
    private final Set<String> historyChunksDone =
        ConcurrentHashMap.newKeySet();
    private boolean autoPlaceholderResend = true;
    private boolean sendReportingTokens = true;
    private final BotMessages.ChunkAssembler botChunkAssembler =
        new BotMessages.ChunkAssembler();
    private final ConcurrentMap<String, CompletableFuture<Wa.MediaRetryNotification>>
        pendingMediaRetries = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, byte[]> pendingMediaRetryKeys =
        new ConcurrentHashMap<>();
    private int maxIncomingRetryRequests = 10;
    private long placeholderResendMaxAgeDays = 14;
    private long placeholderResendDelaySeconds = 5;
    private volatile RetryManager.MessageLookup messageRetryLookup;
    private final SentMessageCache sentMessageCache = new SentMessageCache();
    private final RetryManager.PendingSenderKeyMessages pendingSenderKeyMessages =
        new RetryManager.PendingSenderKeyMessages();
    private final ConcurrentMap<String, Integer> incomingRetryCounters =
        new ConcurrentHashMap<>();
    private final ConcurrentMap<String, String> scheduledRevealKeyIds =
        new ConcurrentHashMap<>();
    private final ConcurrentMap<String, PendingScheduled> pendingScheduled =
        new ConcurrentHashMap<>();
    private final ConcurrentMap<String, byte[]> orphanRevealKeys =
        new ConcurrentHashMap<>();
    private final ConcurrentMap<String, String> knownUsernames =
        new ConcurrentHashMap<>();
    private final String usernameSessionId = java.util.UUID.randomUUID().toString();

    private record PendingScheduled(BinaryNode stanza,
                                    MessageReceiver.Decoded decoded,
                                    long scheduledTimestamp,
                                    byte[] revealKey) {}
    private final ConcurrentMap<String, Long> sessionRecreateHistory =
        new ConcurrentHashMap<>();
    private final Set<String> placeholderRequestsInFlight =
        ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<String, java.util.concurrent.ScheduledFuture<?>>
        placeholderScheduled = new ConcurrentHashMap<>();
    private volatile ScheduledExecutorService retryScheduler;
    private volatile long connectedAtEpochSec = 0;
    private final ConcurrentHashMap<String, Integer>
        chatEphemeralTimers = new ConcurrentHashMap<>();
    private String wsUrl = WaConstants.WS_URL;
    private ProxyConfig proxy;

    private static final long[] RECONNECT_BACKOFF_MS = {2_000, 4_000, 8_000, 16_000, 30_000, 60_000};

    private final CountDownLatch closeLatch = new CountDownLatch(1);
    private static final int PRE_KEY_UPLOAD_COUNT = 30;

    private final MessagingService messagingService = new MessagingService(this);
    private final GroupService groupService = new GroupService(this);
    private final MediaService mediaService = new MediaService(this);
    private final NewsletterService newsletterService = new NewsletterService(this);
    private final ProfileService profileService = new ProfileService(this);
    private final ChatService chatService = new ChatService(this);
    private final PrivacyService privacyService = new PrivacyService(this);
    private final BusinessService businessService = new BusinessService(this);
    private final CallService callService = new CallService(this);
    private final ConcurrentHashMap<String, CallSignaling.Info> activeCallMap =
        new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CallMedia.Relay> callRelayMap =
        new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> pendingCallAckMap =
        new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<String>> callDestinationMap =
        new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CallMedia.Session> callMediaMap =
        new ConcurrentHashMap<>();
    private final java.util.Set<String> callRelayLatencySent =
        ConcurrentHashMap.newKeySet();
    private final AutomatedMessages automatedMessages = new AutomatedMessages();
    private final BusinessAgents businessAgents = new BusinessAgents();
    private volatile CatalogWrite.AccessToken businessAccessToken;
    private volatile CompletableFuture<CatalogWrite.AccessToken> businessAccessTokenPending;
    private volatile CompletableFuture<String> businessNonceWaiter;

    private final ConcurrentHashMap<String, GroupListQuery.GroupInfo>
        groupCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<DeviceInfo>>
        deviceCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String>
        groupPhashMap = new ConcurrentHashMap<>();
    private final ReentrantLock messageSendLock =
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
        syncLegacyLidMap();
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

    /** Own bare identity forms (PN first, then LID when known). */
    public List<String> ownJids() {
        LinkedHashSet<String> own = new LinkedHashSet<>();
        if (creds != null) {
            String pn = IdentityManager.bare(creds.meJid);
            String lid = IdentityManager.bare(creds.meLid);
            if (pn != null) own.add(pn);
            if (lid != null) own.add(lid);
        }
        return List.copyOf(own);
    }

    private String ownJidFor(String peerJid) {
        List<String> own = ownJids();
        if (own.isEmpty()) return null;
        boolean peerLid = IdentityManager.isLid(peerJid);
        for (String candidate : own) {
            if (IdentityManager.isLid(candidate) == peerLid) return candidate;
        }
        return own.get(0);
    }

    private boolean isOwnSender(String senderJid) {
        String bare = IdentityManager.bare(senderJid);
        return bare != null && ownJids().contains(bare);
    }

    /** Manually registers an authoritative LID to PN mapping. */
    public boolean learnLidMapping(String lid, String pn) {
        return learnLidMapping(lid, pn, LidMapping.Source.MANUAL);
    }

    public Optional<String> pnForLid(String lid) { return identityManager.pnForLid(lid); }

    public Optional<String> lidForPn(String pn) { return identityManager.lidForPn(pn); }

    public Optional<PrivacyToken> validPrivacyToken(String jid) {
        return identityManager.validPrivacyToken(jid);
    }

    public int pruneExpiredPrivacyTokens() {
        return identityManager.pruneExpiredPrivacyTokens();
    }

    private boolean learnLidMapping(String lid, String pn, LidMapping.Source source) {
        boolean learned = identityManager.learnLidMapping(lid, pn, source);
        if (learned) syncLegacyLidMap();
        return learned;
    }

    private boolean learnIdentityPair(String a, String b, LidMapping.Source source) {
        boolean learned = identityManager.learnPair(a, b, source);
        if (learned) syncLegacyLidMap();
        return learned;
    }

    private void syncLegacyLidMap() {
        LID_TO_PN_MAP.clear();
        LID_TO_PN_MAP.putAll(identityManager.lidToPnSnapshot());
    }

    private boolean isOwnJid(String jid) {
        if (creds == null || jid == null) return false;
        String bare = IdentityManager.bare(jid);
        return bare != null && (bare.equals(IdentityManager.bare(creds.meJid))
            || bare.equals(IdentityManager.bare(creds.meLid)));
    }

    private boolean privacyTokenEligible(String jid) {
        return IdentityManager.isRegularUser(jid) && !isOwnJid(jid);
    }

    /**
     * Requests trusted-contact token issuance for contacts whose sender-side
     * bucket has rolled over. Returns how many contacts were requested.
     */
    public CompletableFuture<Integer> issuePrivacyTokens(Collection<String> jids) {
        long now = System.currentTimeMillis() / 1000L;
        List<String> targets = new ArrayList<>();
        for (String jid : jids) {
            if (!privacyTokenEligible(jid) || !identityManager.shouldIssuePrivacyToken(jid, now)) {
                continue;
            }
            String key = identityManager.tokenStorageJid(jid);
            if (key != null && privacyTokenIssuanceInFlight.add(key)) targets.add(jid);
        }
        if (targets.isEmpty()) return CompletableFuture.completedFuture(0);
        String iqId = newIqId();
        BinaryNode iq = PrivacyTokenStanzas.issueIq(iqId, targets, now, jid -> {
            String bare = IdentityManager.bare(jid);
            if (IdentityManager.isLid(bare)) {
                return identityManager.pnForLid(bare).orElse(bare);
            }
            return bare;
        });
        return sendIqAsync(iq).handle((resp, err) -> {
            try {
                if (err != null || resp == null || "error".equals(resp.attr("type"))) {
                    LOG.debug("Privacy token issuance failed for {}", targets);
                    return 0;
                }
                for (var received : PrivacyTokenStanzas.parseIqResult(resp)) {
                    identityManager.storePrivacyToken(
                        received.jid(), received.token(), received.timestamp());
                }
                for (String target : targets) {
                    identityManager.recordTokenIssuance(target, now);
                }
                return targets.size();
            } finally {
                for (String target : targets) {
                    String key = identityManager.tokenStorageJid(target);
                    if (key != null) privacyTokenIssuanceInFlight.remove(key);
                }
            }
        });
    }

    private void issuePrivacyTokenAfterDm(String jid, Wa.Message msg) {
        if (msg != null && msg.hasProtocolMessage()) return;
        if (!privacyTokenEligible(jid)) return;
        issuePrivacyTokens(List.of(jid)).exceptionally(err -> {
            LOG.debug("Background privacy token issuance failed for {}", jid, err);
            return 0;
        });
    }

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

    /**
     * Fetches the latest WhatsApp Web client revision dynamically from the live service worker.
     *
     * @return Version triplet [primary, secondary, tertiary]
     */
    public static int[] fetchLatestVersion() {
        return WaConstants.fetchLatestVersion();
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

    /**
     * Sends a WebAuthn assertion obtained from the owner's authenticator,
     * completing the passkey prologue. Call after
     * {@link Listener#onPasskeyRequest} when no signer is configured.
     */
    public CompletableFuture<BinaryNode> sendPasskeyResponse(
            PasskeyPairing.Assertion assertion) {
        return sendIqAsync(PasskeyPairing.buildGetRefIq(newIqId()))
            .thenCompose(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("get ref rejected: " + resp);
                }
                String ref = PasskeyPairing.parseRef(resp);
                return sendIqAsync(passkeyPairing.buildPrologueIq(
                    newIqId(), assertion, ref));
            })
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("passkey prologue rejected: " + resp);
                }
                return resp;
            });
    }

    /**
     * Confirms the Shortcake verification code and sends the encrypted
     * pairing request that finishes linking.
     */
    public CompletableFuture<BinaryNode> sendPasskeyConfirmation() {
        BinaryNode iq = passkeyPairing.buildConfirmationIq(newIqId(), creds);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException(
                    "encrypted pairing request rejected: " + resp);
            }
            passkeyPairing.clear();
            return resp;
        });
    }

    private void handlePasskeyPrologueRequest(BinaryNode node) {
        if (!Jid.SERVER_WHATSAPP.equals(node.attr("from"))) {
            LOG.warn("Ignoring passkey notification from non-server JID {}",
                node.attr("from"));
            return;
        }
        Thread.ofVirtual().name("jawa-passkey").start(() -> {
            try {
                PasskeyPairing.RequestOptions options;
                try {
                    options = PasskeyPairing.parseRequestOptions(node);
                } catch (Throwable parseError) {
                    BinaryNode resp = sendIqAsync(
                        PasskeyPairing.buildGetRequestOptionsIq(newIqId())).join();
                    if ("error".equals(resp.attr("type"))) throw parseError;
                    options = PasskeyPairing.parseRequestOptions(resp);
                }
                passkeyPairing.stashHandoffKey(creds.advSecretKey);
                creds.advSecretKey = Bytes.random(32);
                try { store.save(creds); }
                catch (Exception e) { LOG.warn("save creds after ADV rotation failed", e); }
                PasskeyPairing.AssertionSigner signer = passkeyAssertionSigner;
                try { listener.onPasskeyRequest(options, signer != null); }
                catch (Throwable t) { LOG.warn("listener.onPasskeyRequest threw", t); }
                if (signer == null) {
                    LOG.warn("Passkey linking required but no assertion signer configured");
                    return;
                }
                PasskeyPairing.Assertion assertion = signer.sign(options).join();
                sendPasskeyResponse(assertion).join();
                LOG.info("Passkey prologue sent, waiting for continuation");
            } catch (Throwable t) {
                LOG.warn("Passkey prologue failed", t);
                try { listener.onPasskeyError(t, false); }
                catch (Throwable ignored) {}
            }
        });
    }

    private void handlePasskeyContinuation(BinaryNode node) {
        if (!Jid.SERVER_WHATSAPP.equals(node.attr("from"))) {
            LOG.warn("Ignoring passkey continuation from non-server JID {}",
                node.attr("from"));
            return;
        }
        Thread.ofVirtual().name("jawa-passkey-continuation").start(() -> {
            try {
                PasskeyPairing.Confirmation confirmation =
                    passkeyPairing.handleContinuation(node);
                BinaryNode resp = sendIqAsync(
                    passkeyPairing.buildNonceIq(newIqId())).join();
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("companion nonce rejected: " + resp);
                }
                try { listener.onPasskeyConfirmation(confirmation); }
                catch (Throwable t) { LOG.warn("listener.onPasskeyConfirmation threw", t); }
                if (confirmation.skipHandoffUX() && autoPasskeyConfirmation) {
                    sendPasskeyConfirmation().join();
                    LOG.info("Passkey linking confirmed via handoff proof");
                }
            } catch (Throwable t) {
                LOG.warn("Passkey continuation failed", t);
                try { listener.onPasskeyError(t, true); }
                catch (Throwable ignored) {}
            }
        });
    }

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

    /**
     * Returns a map of cached per-chat disappearing message timers.
     *
     * @return Map of chat JID to timer in seconds
     */
    public Map<String, Integer> getChatEphemeralTimers() {
        return chatEphemeralTimers;
    }

    /**
     * Sets or clears the local ephemeral message expiration timer for a chat.
     *
     * @param chatJid Target conversation JID
     * @param timerSeconds Expiration duration in seconds (0 to disable)
     */
    public void setChatEphemeralTimer(String chatJid, int timerSeconds) {
        if (chatJid == null) return;
        if (timerSeconds > 0) {
            chatEphemeralTimers.put(chatJid, timerSeconds);
        } else {
            chatEphemeralTimers.remove(chatJid);
        }
    }

    /**
     * Returns the configured ephemeral message expiration timer in seconds for a chat.
     *
     * @param chatJid Target conversation JID
     * @return Expiration seconds, or 0 if disabled
     */
    public int getChatEphemeralTimer(String chatJid) {
        if (chatJid == null) return 0;
        return chatEphemeralTimers.getOrDefault(chatJid, 0);
    }

    /**
     * Wraps a message payload into an ephemeral container if the conversation timer is active.
     *
     * @param chatJid Target conversation JID
     * @param msg Raw Protobuf message
     * @return Ephemeral-wrapped message, or original message if no timer is active
     */
    public Wa.Message wrapEphemeralIfNeeded(String chatJid, Wa.Message msg) {
        if (!autoEphemeral || msg == null || chatJid == null) {
            return msg;
        }
        if (msg.hasEphemeralMessage() || msg.hasProtocolMessage() || msg.hasReactionMessage()) {
            return msg;
        }
        String key = chatJid;
        Jid parsed = Jid.parse(chatJid);
        if (parsed != null && !chatJid.endsWith("@g.us")) {
            key = parsed.user() + "@" + parsed.server();
        }
        Integer timer = chatEphemeralTimers.get(key);
        if (timer == null && !key.equals(chatJid)) {
            timer = chatEphemeralTimers.get(chatJid);
        }
        if (timer != null && timer > 0) {
            return Wa.Message.newBuilder()
                .setEphemeralMessage(Wa.Message.FutureProofMessage.newBuilder()
                    .setMessage(msg))
                .build();
        }
        return msg;
    }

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
        return this;
    }

    public JaWaClient proxy(String proxyUrl) {
        this.proxy = ProxyConfig.parse(proxyUrl);
        return this;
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

    /**
     * Establishes a WebSocket connection to WhatsApp servers and initiates the Noise cryptographic handshake.
     *
     * @throws Exception if network connection or cryptographic handshake fails
     */
    public synchronized void connect() throws Exception {
        if (frame != null) throw new IllegalStateException("already connected");

        if (syncVersion && WaConstants.WS_URL.equals(wsUrl)) {
            try {
                WaConstants.fetchLatestVersion(Duration.ofSeconds(3));
            } catch (Exception t) {
                LOG.debug("Could not fetch latest WA version dynamically, using fallback", t);
            }
        }

        creds = store.load();
        if (creds != null && creds.meLid != null && creds.meJid != null) {
            learnLidMapping(creds.meLid, creds.meJid, LidMapping.Source.SELF);
        }
        identityManager.pruneExpiredPrivacyTokens();
        boolean isPairing = (creds == null || creds.account == null);
        if (creds == null) {
            creds = AuthCreds.generate();
            LOG.info("No creds found: generated fresh pair: regId={}", creds.registrationId);
        } else if (isPairing) {
            LOG.info("Found unpaired creds (regId={}): resuming QR pairing", creds.registrationId);
        } else {
            LOG.info("Found paired creds: login mode (jid={})", creds.meJid);
        }

        frame = new FrameSocket(null, wsUrl, proxy);
        frame.connect();

        KeyPair25519 ephemeral = Curve25519.generateKeyPair();
        noise = new NoiseHandshake(ephemeral, WaConstants.WA_HEADER);

        Wa.HandshakeMessage clientHello = Wa.HandshakeMessage.newBuilder()
                .setClientHello(Wa.HandshakeMessage.ClientHello.newBuilder()
                        .setEphemeral(ByteString.copyFrom(ephemeral.publicKey()))
                        .build())
                .build();
        frame.send(clientHello.toByteArray());

        byte[] serverHelloBytes = frame.receive(15_000);
        if (serverHelloBytes == null) throw new IllegalStateException("ServerHello timeout");
        Wa.HandshakeMessage serverFrame = Wa.HandshakeMessage.parseFrom(serverHelloBytes);
        Wa.HandshakeMessage.ServerHello serverHello = serverFrame.getServerHello();

        byte[] encStatic = noise.processServerHello(
            serverHello.getEphemeral().toByteArray(),
            serverHello.getStatic().toByteArray(),
            serverHello.getPayload().toByteArray(),
            creds.noiseKey
        );

        Wa.ClientPayload payload = isPairing
                ? ClientPayloadBuilder.register(creds)
                : ClientPayloadBuilder.login(creds);
        byte[] encPayload = noise.encrypt(payload.toByteArray());

        Wa.HandshakeMessage clientFinish = Wa.HandshakeMessage.newBuilder()
                .setClientFinish(Wa.HandshakeMessage.ClientFinish.newBuilder()
                        .setStatic(ByteString.copyFrom(encStatic))
                        .setPayload(ByteString.copyFrom(encPayload))
                        .build())
                .build();
        frame.send(clientFinish.toByteArray());

        transport = noise.finish();
        if (store instanceof PersistentStore persistentStore && sessionStorage == null) {
            sessionStorage     = new FileSessionStorage(persistentStore);
            preKeyStorage      = new FilePreKeyStorage(persistentStore);
            senderKeyStorage   = new FileSenderKeyStorage(persistentStore);
            appStateKeyStorage = new FileAppStateKeyStorage(persistentStore);
            signalStore        = new InMemorySignalKeyStore(preKeyStorage);
            senderKeyStore     = new InMemorySenderKeyStore(senderKeyStorage);
            appStateProcessor  = new AppStateProcessor(appStateKeyStorage);
            appStateManager    = new AppStateManager(appStateKeyStorage, appStateProcessor,
                new AppStateStateStore(persistentStore), this::sendIqAsync, this::newIqId,
                this::downloadExternalAppStateBlob);
            kyberPreKeyStore   = new KyberPreKeyStore(persistentStore);
        } else if (signalDir != null && sessionStorage == null) {
            sessionStorage     = new FileSessionStorage(signalDir.resolve("sessions"));
            preKeyStorage      = new FilePreKeyStorage(signalDir.resolve("prekeys"));
            senderKeyStorage   = new FileSenderKeyStorage(signalDir.resolve("sender-keys"));
            appStateKeyStorage = new FileAppStateKeyStorage(signalDir.resolve("appstate-keys"));
            signalStore        = new InMemorySignalKeyStore(preKeyStorage);
            senderKeyStore     = new InMemorySenderKeyStore(senderKeyStorage);
            appStateProcessor  = new AppStateProcessor(appStateKeyStorage);
            appStateManager    = new AppStateManager(appStateKeyStorage, appStateProcessor,
                new AppStateStateStore(signalDir.resolve("appstate-state")),
                this::sendIqAsync, this::newIqId, this::downloadExternalAppStateBlob);
            kyberPreKeyStore   = new KyberPreKeyStore(signalDir);
        }
        if (kyberPreKeyStore == null) {
            kyberPreKeyStore = new KyberPreKeyStore((java.nio.file.Path) null);
        }
        protocolStore = new JaWaProtocolStore(creds, sessionStorage);

        if (preKeyStorage != null) {

            preKeyStorage.pruneKeepHighest(600);
            for (var entry : preKeyStorage.snapshot().entrySet()) {
                try {
                    byte[] prefixedPub = Curve25519.prependType(entry.getValue().publicKey());
                    ECKeyPair kp =
                        new ECKeyPair(
                            Curve.decodePoint(prefixedPub, 0),
                            Curve.decodePrivatePoint(entry.getValue().privateKey()));
                    protocolStore.storePreKey(entry.getKey(),
                        new PreKeyRecord(entry.getKey(), kp));
                } catch (InvalidKeyException e) {
                    LOG.warn("Failed to re-mirror persisted pre-key {} into protocolStore", entry.getKey(), e);
                }
            }
            LOG.info("Re-mirrored {} persisted pre-key(s) into protocolStore", preKeyStorage.size());
        }
        LOG.info("Noise handshake complete: steady state {}", isPairing ? "(pairing)" : "(login)");

        readerThread = Thread.ofVirtual().name("jawa-reader").start(this::readLoop);
        startKeepalive();
    }

    private void startKeepalive() {
        if (keepalive != null) return;
        keepalive = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = Thread.ofVirtual().name("jawa-keepalive").unstarted(r);
            t.setDaemon(true);
            return t;
        });

        Runnable tick = new Runnable() {
            @Override public void run() {
                if (closing.get() || frame == null || !frame.isOpen()) return;
                try {
                    String iqId = newIqId();
                    BinaryNode ping = new BinaryNode("iq",
                        Map.of(
                            "to",    Jid.SERVER_WHATSAPP,
                            "type",  "get",
                            "xmlns", "w:p",
                            "id",    iqId
                        ),
                        List.of(new BinaryNode("ping", Map.of(), null)));
                    sendIq(ping, resp -> LOG.trace("keepalive ack id={}", iqId));
                } catch (Throwable t) {
                    LOG.warn("Keepalive send failed", t);
                }

                long delay = 20 + ThreadLocalRandom.current().nextInt(10);
                keepalive.schedule(this, delay, TimeUnit.SECONDS);
            }
        };
        keepalive.schedule(tick, 20, TimeUnit.SECONDS);
    }

    public void join() throws InterruptedException {
        closeLatch.await();
    }

    private void readLoop() {
        PairingHandler pair = new PairingHandler(creds);
        try {
            while (!closing.get() && frame.isOpen()) {
                byte[] enc = frame.receive(60_000);
                if (enc == null) {
                    if (!frame.isOpen()) break;
                    continue;
                }
                byte[] plain = transport.decrypt(enc);
                BinaryNode node = BinaryDecoder.decode(plain);
                LOG.trace("recv: {}", node);

                try {
                    if (handleStanza(node, pair)) continue;
                    listener.onStanza(node);
                } catch (Throwable per) {
                    LOG.warn("Error handling stanza {}: continuing", node.tag(), per);
                }
            }
        } catch (Throwable t) {
            if (!closing.get() && !reconnectAfterPair.get() && !terminated.get()) {
                listener.onError(t);
            }
        } finally {
            if (reconnectAfterPair.compareAndSet(true, false)) {
                Thread.ofVirtual().name("jawa-reconnect").start(this::doReconnectPostPair);
            } else if (!closing.get() && !terminated.get() && autoReconnect && creds != null && creds.account != null) {
                Thread.ofVirtual().name("jawa-autoreconnect").start(this::doAutoReconnect);
            } else {
                close();
            }
        }
    }

    private void learnBotThreadFrom(MessageReceiver.Decoded decoded) {
        if (decoded.message() == null) return;
        learnBotThreadFromMessage(decoded.message(), decoded.chatJid());
    }

    private void learnBotThreadFromMessage(Wa.Message message,
                                           String chatJid) {
        if (message == null) return;
        if (message.hasMessageContextInfo()) {
            for (Wa.ThreadID thread : message.getMessageContextInfo()
                    .getThreadIdList()) {
                if (thread.getThreadType() != Wa.ThreadID.ThreadType.AI_THREAD
                        || !thread.hasThreadKey()) continue;
                String remoteJid = thread.getThreadKey().getRemoteJid();
                String threadId = thread.getThreadKey().getId();
                String botJid = BotMessages.isBotJid(remoteJid)
                    ? remoteJid
                    : BotMessages.isBotJid(chatJid) ? chatJid : null;
                if (botJid != null && threadId != null
                        && !threadId.isBlank()) {
                    String previous = botThreadIds.put(
                        BotMessages.bare(botJid), threadId);
                    if (!threadId.equals(previous)) {
                        LOG.info("Learned bot thread for {} from own message",
                            BotMessages.bare(botJid));
                    }
                }
            }
        }
        Wa.Message inner = null;
        if (message.hasDeviceSentMessage()
                && message.getDeviceSentMessage().hasMessage()) {
            inner = message.getDeviceSentMessage().getMessage();
            String destination = message.getDeviceSentMessage()
                .getDestinationJid();
            if (destination != null && !destination.isBlank()) {
                chatJid = destination;
            }
        } else if (message.hasBotInvokeMessage()
                && message.getBotInvokeMessage().hasMessage()) {
            inner = message.getBotInvokeMessage().getMessage();
        } else if (message.hasBotForwardedMessage()
                && message.getBotForwardedMessage().hasMessage()) {
            inner = message.getBotForwardedMessage().getMessage();
        } else if (message.hasEphemeralMessage()
                && message.getEphemeralMessage().hasMessage()) {
            inner = message.getEphemeralMessage().getMessage();
        } else if (message.hasViewOnceMessage()
                && message.getViewOnceMessage().hasMessage()) {
            inner = message.getViewOnceMessage().getMessage();
        } else if (message.hasViewOnceMessageV2()
                && message.getViewOnceMessageV2().hasMessage()) {
            inner = message.getViewOnceMessageV2().getMessage();
        } else if (message.hasDocumentWithCaptionMessage()
                && message.getDocumentWithCaptionMessage().hasMessage()) {
            inner = message.getDocumentWithCaptionMessage().getMessage();
        } else if (message.hasEditedMessage()
                && message.getEditedMessage().hasMessage()) {
            inner = message.getEditedMessage().getMessage();
        }
        if (inner != null && inner != message) {
            learnBotThreadFromMessage(inner, chatJid);
        }
    }

    private void replayPendingBotChunks(String promptMessageId) {
        if (promptMessageId == null) return;
        java.util.List<PendingBotChunk> pending =
            pendingBotChunks.remove(promptMessageId);
        if (pending == null || pending.isEmpty()) return;
        LOG.info("Replaying {} buffered bot chunk(s) for prompt {}",
            pending.size(), promptMessageId);
        for (PendingBotChunk chunk : pending) {
            handleBotChunk(chunk.stanza(), chunk.msmsg(), true);
        }
    }

    private void captureAppStateKeysFrom(MessageReceiver.Decoded decoded) {
        if (appStateKeyStorage == null || decoded.message() == null) return;
        if (!decoded.message().hasProtocolMessage()) return;
        var pm = decoded.message().getProtocolMessage();
        if (!pm.hasAppStateSyncKeyShare()) return;
        int count = 0;
        for (Wa.Message.AppStateSyncKey k : pm.getAppStateSyncKeyShare().getKeysList()) {
            byte[] id = k.getKeyId().getKeyId().toByteArray();
            byte[] data = k.getKeyData().getKeyData().toByteArray();
            if (data.length != 32) continue;
            long ts = k.getKeyData().getTimestamp();
            appStateKeyStorage.put(new AppStateKey(id, data), ts > 0 ? ts : System.currentTimeMillis());
            count++;
        }
        if (count > 0) {
            LOG.info("Persisted {} app-state key(s) shared by {}", count, decoded.senderJid());
            try { listener.onAppStateKeysReceived(count); }
            catch (Throwable t) { LOG.warn("listener.onAppStateKeysReceived threw", t); }
        }
    }

    /**
     * Syncs one app-state collection with full MAC validation (mutation,
     * patch, and snapshot MACs plus the LtHash transition) into the persisted
     * collection state. {@code fromVersion} is kept for compatibility; the
     * stored state version decides where sync resumes.
     */
    public CompletableFuture<List<AppStateProcessor.Mutation>>
            requestAppStateSync(PatchName name, long fromVersion) {
        if (appStateManager == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("signalDir not set: app-state sync requires persistent storage"));
        }
        return appStateManager.sync(name).thenApply(all -> {
            if (name == PatchName.REGULAR) businessAgents.applyAll(all);
            LOG.info("App-state sync {}: {} mutation(s) decoded and MAC-validated",
                name.wire, all.size());
            if (!all.isEmpty()) {
                try { listener.onAppStateMutations(name, all); }
                catch (Throwable t) { LOG.warn("listener.onAppStateMutations threw", t); }
                for (AppStateProcessor.Mutation mutation : all) {
                    dispatchTypedEvents(TypedEvents.appStateEvents(mutation));
                }
            }
            return all;
        });
    }

    private CompletableFuture<byte[]> downloadExternalAppStateBlob(
            Wa.ExternalBlobReference ref) {
        return downloadMedia(null, ref.getDirectPath(),
            ref.getMediaKey().toByteArray(),
            ref.getFileEncSha256().toByteArray(),
            MediaCrypto.MediaType.APP_STATE);
    }

    public CompletableFuture<AbProps.Snapshot> fetchAbProps() {
        String hash = abPropsCache.seeded() ? abPropsCache.hash() : null;
        return sendIqAsync(AbProps.buildQuery(newIqId(), hash, abPropsCache.refreshId()))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("ab props sync rejected: " + resp);
                }
                AbProps.Snapshot parsed = AbProps.parseResponse(resp);
                if (parsed == null) {
                    throw new IllegalStateException("ab props response missing props node");
                }
                AbProps.Snapshot applied = abPropsCache.apply(parsed);
                LOG.info("AB props sync: {} prop(s), delta={}, hash={}",
                    applied.props().size(), parsed.delta(), applied.hash());
                try { listener.onAbProps(applied); }
                catch (Throwable t) { LOG.warn("listener.onAbProps threw", t); }
                return applied;
            });
    }

    public AbProps.Snapshot abProps() {
        return abPropsCache.snapshot();
    }

    public boolean abPropBool(int code, boolean fallback) {
        return abPropsCache.bool(code, fallback);
    }

    public int abPropInt(int code, int fallback) {
        return abPropsCache.integer(code, fallback);
    }

    public String abPropValue(int code) {
        return abPropsCache.value(code);
    }

    /** Writes one app-state mutation patch (syncs first, retries once on conflict). */
    public CompletableFuture<BinaryNode> writeAppState(AppStateActions.Pending pending) {
        if (appStateManager == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("signalDir not set: app-state write requires persistent storage"));
        }
        return appStateManager.write(List.of(pending));
    }

    private void handleFailure(BinaryNode node) {
        String reason = node.attr("reason", "");
        String location = node.attr("location", "");
        TerminationReason cat;
        boolean permanent;
        switch (reason) {
            case "401" -> { cat = TerminationReason.REVOKED;          permanent = true;  }
            case "405" -> { cat = TerminationReason.VERSION_OBSOLETE; permanent = true;  }
            case "403", "co_block", "banned" -> {
                                cat = TerminationReason.BANNED;        permanent = true;  }
            case "500", "503", "504" -> {
                                cat = TerminationReason.TRANSIENT;     permanent = false; }
            default     -> { cat = TerminationReason.UNKNOWN;          permanent = true;  }
        }
        LOG.warn("Server <failure> reason={} location={} -> {} (permanent={})",
            reason, location, cat, permanent);
        if (permanent) terminated.set(true);
        String detail = "reason=" + reason + (location.isEmpty() ? "" : " location=" + location);
        try { listener.onTerminated(cat, detail, permanent); }
        catch (Throwable t) { LOG.warn("listener.onTerminated threw", t); }
        try { listener.onError(new IllegalStateException("server rejected session: " + detail)); }
        catch (Throwable t) { LOG.warn("listener.onError threw", t); }
    }

    private void handleStreamError(BinaryNode node) {
        BinaryNode conflict = node.child("conflict");
        if (conflict != null) {
            String type = conflict.attr("type", "");
            LOG.warn("Stream error: conflict type={}: another session for this device is active", type);

            terminated.set(true);
            try { listener.onTerminated(TerminationReason.REPLACED, "conflict type=" + type, true); }
            catch (Throwable t) { LOG.warn("listener.onTerminated threw", t); }
            return;
        }
        LOG.warn("Stream error: {} (treating as transient)", node);
        try { listener.onTerminated(TerminationReason.TRANSIENT, "stream:error " + node, false); }
        catch (Throwable t) { LOG.warn("listener.onTerminated threw", t); }
    }

    private void doAutoReconnect() {
        int attempt = reconnectAttempts.incrementAndGet();
        long sleepMs = RECONNECT_BACKOFF_MS[Math.min(attempt - 1, RECONNECT_BACKOFF_MS.length - 1)];
        LOG.info("Auto-reconnect attempt {} in {}ms", attempt, sleepMs);
        synchronized (this) {
            if (frame != null) { try { frame.close(); } catch (Throwable ignored) {} frame = null; }
            if (keepalive != null) { keepalive.shutdownNow(); keepalive = null; }
            noise = null;
            transport = null;
            pendingIqResults.clear();
        }
        try { Thread.sleep(sleepMs); }
        catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
        if (closing.get() || terminated.get()) return;
        try {
            connect();
            LOG.info("Auto-reconnect succeeded on attempt {}", attempt);
        } catch (Exception e) {
            LOG.warn("Auto-reconnect attempt {} failed: {}", attempt, e.toString());
            if (!closing.get() && !terminated.get() && autoReconnect) {
                Thread.ofVirtual().name("jawa-autoreconnect").start(this::doAutoReconnect);
            } else {
                listener.onError(e);
                close();
            }
        }
    }

    private void doReconnectPostPair() {
        if (frame != null) { try { frame.close(); } catch (Throwable ignored) {} frame = null; }
        if (keepalive != null) { keepalive.shutdownNow(); keepalive = null; }
        noise = null;
        transport = null;
        pendingIqResults.clear();

        try { Thread.sleep(500); }
        catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
        if (closing.get()) return;
        try {
            connect();
            LOG.info("Auto-reconnected post-pair → login mode");
        } catch (Exception e) {
            LOG.error("Auto-reconnect failed", e);
            listener.onError(e);
            close();
        }
    }

    private final Map<String, Consumer<BinaryNode>> pendingIqResults
        = new ConcurrentHashMap<>();

    private String newIqId() {
        return Bytes.toHex(Bytes.random(8));
    }

    public String generateMessageId() {
        ByteBuffer bb = ByteBuffer.allocate(8 + 64 + 16);
        bb.putLong(System.currentTimeMillis() / 1000L);
        if (creds != null && creds.meJid != null) {
            Jid j = Jid.parse(creds.meJid);
            if (j != null && j.user() != null) {
                bb.put((j.user() + "@c.us").getBytes(StandardCharsets.UTF_8));
            }
        }
        bb.put(Bytes.random(16));
        bb.flip();
        byte[] input = new byte[bb.remaining()];
        bb.get(input);
        byte[] hash = Sha256.hash(input);
        byte[] prefix = Arrays.copyOfRange(hash, 0, 9);
        return "3EB0" + Bytes.toHex(prefix).toUpperCase();
    }

    public String sendIq(BinaryNode iq, Consumer<BinaryNode> onResponse) {
        String id = iq.attr("id");
        if (id == null) throw new IllegalArgumentException("iq has no id attribute");
        if (onResponse != null) pendingIqResults.put(id, onResponse);
        send(iq);
        return id;
    }

    public CompletableFuture<BinaryNode> sendIqAsync(BinaryNode iq) {
        var f = new CompletableFuture<BinaryNode>();
        sendIq(iq, f::complete);
        return f;
    }

    public CompletableFuture<String> requestPairingCode(String phoneNumber, String customCode) {
        if (creds.account != null) {
            throw new IllegalStateException("already paired (creds.account is set): cannot request a pairing code");
        }
        pairCodeHandler = new PairingCodeHandler(creds);
        String iqId = newIqId();
        BinaryNode iq = pairCodeHandler.buildCompanionHello(iqId, phoneNumber, customCode);
        try { store.save(creds); } catch (Exception e) { LOG.warn("save creds failed", e); }
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("companion_hello rejected: " + resp);
            }
            return pairCodeHandler.pairingCode();
        });
    }

    public CompletableFuture<String> sendMessage(String chatJid, Wa.Message msg) {
        if (chatJid.endsWith("@newsletter")) {
            return sendNewsletterMessage(chatJid, msg);
        }
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendMessage(
            MessageReceiver.Decoded target, Wa.Message msg) {
        String chatJid = target.groupJid() != null ? target.groupJid() : target.senderJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) {
                chatJid = j.user() + "@" + j.server();
            }
        }
        return sendMessage(chatJid, msg);
    }

    public CompletableFuture<String> relayMessage(String chatJid, Wa.Message msg) {
        if (msg == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("message is required"));
        }
        return sendMessage(chatJid, msg);
    }

    public CompletableFuture<String> forwardMessage(String chatJid, Wa.Message msg) {
        try {
            return sendMessage(chatJid, MessageEncoder.forwarded(msg));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CompletableFuture<String> forwardMessage(String chatJid,
                                                    MessageReceiver.Decoded source) {
        if (source == null || source.message() == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("source message is required"));
        }
        return forwardMessage(chatJid, source.message());
    }

    public CompletableFuture<List<String>> forwardMessage(
            List<String> chatJids, MessageReceiver.Decoded source) {
        List<CompletableFuture<String>> sent = new ArrayList<>();
        for (String chatJid : chatJids) sent.add(forwardMessage(chatJid, source));
        return CompletableFuture.allOf(sent.toArray(new CompletableFuture[0]))
            .thenApply(ignored -> sent.stream()
                .map(CompletableFuture::join).toList());
    }

    public CompletableFuture<String> pinMessage(String chatJid, String targetMsgId,
                                                String targetParticipant,
                                                boolean fromMe, boolean pin) {
        Wa.Message msg = MessageEncoder.pinInChatMessage(chatJid, targetMsgId,
            targetParticipant, fromMe, pin, System.currentTimeMillis());
        return sendMessage(chatJid, msg);
    }

    public CompletableFuture<String> pinMessage(MessageReceiver.Decoded target,
                                                boolean pin) {
        return pinMessage(target.chatJid(), target.msgId(),
            target.groupJid() != null ? target.senderJid() : null,
            isOwnSender(target.senderJid()), pin);
    }

    public CompletableFuture<String> unpinMessage(MessageReceiver.Decoded target) {
        return pinMessage(target, false);
    }

    public CompletableFuture<String> keepMessage(String chatJid, String targetMsgId,
                                                 String targetParticipant,
                                                 boolean fromMe, boolean keep) {
        Wa.Message msg = MessageEncoder.keepInChatMessage(chatJid, targetMsgId,
            targetParticipant, fromMe, keep, System.currentTimeMillis());
        return sendMessage(chatJid, msg);
    }

    public CompletableFuture<String> keepMessage(MessageReceiver.Decoded target,
                                                 boolean keep) {
        return keepMessage(target.chatJid(), target.msgId(),
            target.groupJid() != null ? target.senderJid() : null,
            isOwnSender(target.senderJid()), keep);
    }

    public CompletableFuture<String> unkeepMessage(MessageReceiver.Decoded target) {
        return keepMessage(target, false);
    }

    public CompletableFuture<String> sendBroadcastList(
            String listJid, List<String> recipients, Wa.Message message) {
        final String target;
        final List<String> audience;
        try {
            target = BroadcastLists.normalizeListJid(listJid);
            audience = resolveStatusAudience(
                BroadcastLists.normalizeRecipients(recipients));
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        if (message == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("message is required"));
        }
        boolean lidAddressing = audience.get(0).endsWith("@lid");
        String own = ownJidFor(audience.get(0));
        if (own == null || IdentityManager.isLid(own) != lidAddressing) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                lidAddressing
                    ? "own LID is unknown; cannot send LID-addressed broadcast"
                    : "own PN JID is unknown; cannot send PN-addressed broadcast"));
        }
        LinkedHashSet<String> bareUsers = new LinkedHashSet<>(audience);
        bareUsers.add(own);
        Wa.Message outbound = prepareOutbound(target, message);
        return queryDevices(bareUsers).thenCompose(devicesMap -> {
            List<String> allDeviceJids = new ArrayList<>();
            for (String bareUser : bareUsers) {
                Jid base = Jid.parse(bareUser);
                if (base == null) continue;
                for (var device : devicesMap.getOrDefault(bareUser, List.of())) {
                    String deviceJid = device.asJid(base.user(), base.server()).asString();
                    if (!allDeviceJids.contains(deviceJid)) allDeviceJids.add(deviceJid);
                }
            }
            if (allDeviceJids.isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                    "no devices found for broadcast recipients"));
            }
            return fetchBundlesAndInstallSessions(allDeviceJids).thenApply(addresses -> {
                String msgId = generateMessageId();
                messageSendLock.lock();
                try {
                    GroupSender.Result result = GroupSender.buildStanza(
                        protocolStore, senderKeyStore, creds, msgId,
                        target, allDeviceJids, outbound, List.of(), Map.of());
                    send(result.stanza());
                    sentMessageCache.put(target, msgId, outbound);
                    messageSecrets.captureOwn(target, ownJids(), msgId, outbound,
                        System.currentTimeMillis() / 1000L);
                    LOG.info("Sent broadcast id={} list={} recipients={} device(s)={}",
                        msgId, target, audience.size(), allDeviceJids.size());
                    return msgId;
                } finally {
                    messageSendLock.unlock();
                }
            });
        });
    }

    public CompletableFuture<String> sendBroadcastText(
            String listJid, List<String> recipients, String text) {
        return sendBroadcastList(listJid, recipients, MessageEncoder.text(text));
    }

    public CompletableFuture<String> sendBroadcastList(
            BroadcastLists.BroadcastList list, Wa.Message message) {
        return sendBroadcastList(list.listJid(), list.recipients(), message);
    }

    public CompletableFuture<String> saveBroadcastList(
            String listJid, String name, List<String> recipients) {
        final String target;
        final List<String> normalized;
        try {
            target = BroadcastLists.normalizeListJid(listJid);
            normalized = BroadcastLists.normalizeRecipients(recipients);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return writeAppState(AppStateActions.broadcastList(
            target, name, normalized, false)).thenApply(ignored -> target);
    }

    public CompletableFuture<String> createBroadcastList(
            String name, List<String> recipients) {
        return saveBroadcastList(null, name, recipients);
    }

    public CompletableFuture<BinaryNode> deleteBroadcastList(String listJid) {
        final String target;
        try {
            target = BroadcastLists.normalizeListJid(listJid);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return writeAppState(AppStateActions.broadcastList(
            target, null, List.of(), true));
    }

    public CompletableFuture<String> sendText(String chatJid, String text) {
        return sendMessage(chatJid, MessageEncoder.text(text));
    }

    public CompletableFuture<String> sendText(
            MessageReceiver.Decoded target, String text) {
        return sendMessage(target, MessageEncoder.text(text));
    }

    public CompletableFuture<String> sendTextWithMentions(
            String chatJid, String text, List<String> mentionedBareJids) {
        Wa.Message msg = MessageEncoder.textWithMentions(text, mentionedBareJids);
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendLinkPreview(String chatJid, String text,
                                                     LinkPreview.Preview preview) {
        if (preview == null || preview.url() == null || preview.url().isBlank()) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("link preview url is required"));
        }
        byte[] thumbnail = preview.thumbnail();
        if (thumbnail == null || thumbnail.length == 0) {
            return sendBuiltMessage(chatJid, LinkPreview.build(text, preview, null));
        }
        String key = LinkPreview.cacheKey(thumbnail);
        LinkPreview.HqThumbnail cached = linkPreviewCache.get(key);
        if (cached != null) {
            return sendBuiltMessage(chatJid, LinkPreview.build(text, preview, cached));
        }
        return encryptAndUpload(thumbnail, MediaCrypto.MediaType.LINK_THUMBNAIL)
            .thenApply(upload -> {
                int[] size = LinkPreview.dimensions(thumbnail);
                LinkPreview.HqThumbnail hq = new LinkPreview.HqThumbnail(
                    upload.upload().directPath(), upload.enc().fileSha256(),
                    upload.enc().fileEncSha256(), upload.mediaKey(),
                    size[0], size[1], System.currentTimeMillis() / 1000L);
                linkPreviewCache.put(key, hq);
                return hq;
            })
            .exceptionally(error -> {
                LOG.warn("Link preview HQ thumbnail upload failed, inline only: {}",
                    error.toString());
                return null;
            })
            .thenCompose(hq -> sendBuiltMessage(chatJid,
                LinkPreview.build(text, preview, hq)));
    }

    public CompletableFuture<String> sendLinkPreview(String chatJid, String text,
                                                     String url, String title,
                                                     String description,
                                                     byte[] thumbnail) {
        return sendLinkPreview(chatJid, text,
            new LinkPreview.Preview(url, title, description, thumbnail));
    }

    public CompletableFuture<String> scheduleMessage(String chatJid,
                                                     Wa.Message msg,
                                                     Instant sendAt) {
        if (chatJid == null || chatJid.endsWith("@newsletter")
                || "status@broadcast".equals(chatJid)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "Messages can only be scheduled in individual chats and groups"));
        }
        long timestamp = sendAt == null ? 0 : sendAt.getEpochSecond();
        if (timestamp <= System.currentTimeMillis() / 1000L) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "A message can only be scheduled for a time in the future"));
        }
        ScheduledMessages.Prepared prepared;
        try {
            prepared = ScheduledMessages.encrypt(msg);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        BinaryNode meta = ScheduledMessages.metaNode(prepared.revealKeyId(),
            timestamp, prepared.revealKey());
        CompletableFuture<String> sent = chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, prepared.wrapped(), List.of(meta))
            : sendDmMessage(chatJid, prepared.wrapped(), List.of(meta), Map.of());
        return sent.thenApply(msgId -> {
            scheduledRevealKeyIds.put(chatJid + "|" + msgId,
                prepared.revealKeyId());
            return msgId;
        });
    }

    public CompletableFuture<String> scheduleText(String chatJid, String text,
                                                  Instant sendAt) {
        return scheduleMessage(chatJid, MessageEncoder.text(text), sendAt);
    }

    public CompletableFuture<Void> unscheduleMessage(String chatJid,
                                                     String msgId) {
        String revealKeyId = scheduledRevealKeyIds.get(chatJid + "|" + msgId);
        if (revealKeyId == null) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "No scheduled message from this client has this key"));
        }
        return unscheduleMessage(chatJid, msgId, revealKeyId);
    }

    public CompletableFuture<Void> unscheduleMessage(String chatJid,
                                                     String msgId,
                                                     String revealKeyId) {
        Wa.Message protocol = Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setKey(MessageEncoder.messageKey(chatJid, null, msgId, true))
                .setType(Wa.Message.ProtocolMessage.Type.MESSAGE_UNSCHEDULE))
            .build();
        BinaryNode meta = ScheduledMessages.metaNode(revealKeyId, 0, null);
        CompletableFuture<String> sent = chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, protocol, List.of(meta),
                Map.of("edit", "7"))
            : sendDmMessage(chatJid, protocol, List.of(meta),
                Map.of("edit", "7"));
        return sent.thenApply(id -> {
            scheduledRevealKeyIds.remove(chatJid + "|" + msgId);
            pendingScheduled.remove(revealKeyId);
            return null;
        });
    }

    public CompletableFuture<Usernames.Info> getUsername() {
        return sendMexQuery(Usernames.QUERY_GET, "{}")
            .thenApply(Usernames::parseInfo);
    }

    public CompletableFuture<Usernames.Availability> checkUsernameAvailability(
            String username) {
        String normalized;
        try {
            normalized = Usernames.requireValid(username);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return sendMexQuery(Usernames.QUERY_CHECK,
            Usernames.checkVars(normalized, usernameSessionId))
            .thenApply(Usernames::parseAvailability);
    }

    public CompletableFuture<Void> setUsername(String username) {
        String normalized;
        try {
            normalized = Usernames.requireValid(username);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return getUsername().thenCompose(info -> sendMexQuery(
                Usernames.QUERY_SET,
                Usernames.setVars(normalized,
                    "RESERVED".equals(info.state()), usernameSessionId))
            .thenApply(json -> {
                if (!Usernames.parseSuccess(json, "xwa2_username_set")) {
                    throw new IllegalStateException("Failed to set username");
                }
                return null;
            }));
    }

    public CompletableFuture<Void> removeUsername() {
        return sendMexQuery(Usernames.QUERY_SET, "{}").thenApply(json -> {
            if (!Usernames.parseSuccess(json, "xwa2_username_set")) {
                throw new IllegalStateException("Failed to remove username");
            }
            return null;
        });
    }

    public CompletableFuture<Void> setUsernameKey(String key) {
        if (!Usernames.isValidKey(key)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "Invalid username key, expected 4 digits or 6 uppercase letters and digits"));
        }
        return sendMexQuery(Usernames.QUERY_KEY_SET, Usernames.keyVars(key))
            .thenApply(json -> {
                if (!Usernames.parseSuccess(json, "xwa2_username_pin_set")) {
                    throw new IllegalStateException("Failed to set username key");
                }
                return null;
            });
    }

    public CompletableFuture<Void> removeUsernameKey() {
        return sendMexQuery(Usernames.QUERY_KEY_SET, Usernames.keyVars(null))
            .thenApply(json -> {
                if (!Usernames.parseSuccess(json, "xwa2_username_pin_set")) {
                    throw new IllegalStateException("Failed to remove username key");
                }
                return null;
            });
    }

    public CompletableFuture<Map<String, String>> fetchUsernames(
            Collection<String> jids) {
        BinaryNode query = Usernames.buildFetchQuery(newIqId(), newIqId(), jids);
        return sendIqAsync(query).thenApply(resp -> {
            Map<String, String> usernames = Usernames.parseFetchResult(resp);
            usernames.forEach((jid, username) -> {
                if (username != null) knownUsernames.put(jid, username);
            });
            return usernames;
        });
    }

    public CompletableFuture<Usernames.Resolved> resolveUsername(
            String username) {
        return resolveUsername(username, null);
    }

    public CompletableFuture<Usernames.Resolved> resolveUsername(
            String username, String key) {
        String normalized = Usernames.normalize(username);
        BinaryNode query = Usernames.buildResolveQuery(newIqId(), newIqId(),
            normalized, key);
        return sendIqAsync(query).thenApply(resp -> {
            Usernames.Resolved resolved =
                Usernames.parseResolveResult(resp, normalized);
            if (resolved != null && resolved.lid() != null) {
                knownUsernames.put(resolved.lid(), resolved.username());
            }
            return resolved;
        });
    }

    public Optional<String> knownUsername(String jid) {
        return Optional.ofNullable(knownUsernames.get(jid));
    }


    /**
     * Stamps a message secret (and bot persona for {@code @bot} chats) so
     * reporting tokens and bot replies can be derived from it.
     */
    private Wa.Message prepareOutbound(String chatJid, Wa.Message msg) {
        Wa.Message prepared = MessageEncoder.ensureMessageSecret(msg);
        boolean botChat = BotMessages.isBotJid(chatJid);
        boolean needsSecret = botChat
            || (sendReportingTokens && ReportingToken.eligible(prepared)
                && chatJid != null && !chatJid.endsWith("@newsletter")
                && !"status@broadcast".equals(chatJid));
        boolean hasSecret = prepared.hasMessageContextInfo()
            && prepared.getMessageContextInfo().hasMessageSecret()
            && prepared.getMessageContextInfo().getMessageSecret().size() == 32;
        if (needsSecret && !hasSecret) {
            Wa.MessageContextInfo.Builder context =
                prepared.hasMessageContextInfo()
                    ? prepared.getMessageContextInfo().toBuilder()
                    : Wa.MessageContextInfo.newBuilder();
            context.setMessageSecret(ByteString.copyFrom(Bytes.random(32)));
            prepared = prepared.toBuilder().setMessageContextInfo(context).build();
            hasSecret = true;
        }
        if (botChat && (!prepared.hasMessageContextInfo()
                || !prepared.getMessageContextInfo().hasBotMetadata()
                || !prepared.getMessageContextInfo().getBotMetadata()
                    .hasPersonaId())) {
            byte[] secret = hasSecret ? prepared.getMessageContextInfo()
                .getMessageSecret().toByteArray() : Bytes.random(32);
            prepared = BotMessages.withBotContext(prepared,
                BotMessages.META_AI_PERSONA, secret, null);
        }
        return prepared;
    }

    private BinaryNode withReportingToken(BinaryNode stanza, Wa.Message msg,
                                          String msgId, String senderJid,
                                          String chatJid) {
        if (!sendReportingTokens || !ReportingToken.eligible(msg)) return stanza;
        BinaryNode reporting = ReportingToken.node(msg, msgId, senderJid, chatJid);
        if (reporting == null) return stanza;
        List<BinaryNode> children = new ArrayList<>(stanza.childrenList());
        children.add(reporting);
        return new BinaryNode(stanza.tag(), stanza.attrs(), children);
    }

    private String reportingSenderJid(String chatJid) {
        List<String> own = ownJids();
        if (own.isEmpty()) return null;
        if (BotMessages.isBotJid(chatJid)) {
            for (String candidate : own) {
                if (IdentityManager.isLid(candidate)) return candidate;
            }
        }
        return ownJidFor(chatJid);
    }

    /** Sends an AI rich response message to any chat. */
    public CompletableFuture<String> sendRichResponse(
            String chatJid, List<RichMessage.Submessage> submessages) {
        return sendMessage(chatJid, RichMessage.build(submessages));
    }

    /** Sends a rich message with a unified-response JSON payload. */
    public CompletableFuture<String> sendRichUnified(
            String chatJid, String json,
            List<RichMessage.Submessage> fallback) {
        return sendMessage(chatJid, RichMessage.buildUnified(json, fallback));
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
            ? requestFrom : ownJidFor(chatJid);
        return sendMessage(chatJid, PaymentMessages.requestPayment(
            currencyCodeIso4217, amount1000, from, note, expiryTimestampSec));
    }

    /** Sends a payment message, optionally answering a payment request. */
    public CompletableFuture<String> sendPayment(
            String chatJid, String note, Wa.MessageKey requestMessageKey) {
        return sendMessage(chatJid,
            PaymentMessages.sendPayment(note, requestMessageKey, null, null));
    }

    /** Declines a received payment request. */
    public CompletableFuture<String> declinePaymentRequest(
            String chatJid, Wa.MessageKey requestKey) {
        return sendMessage(chatJid,
            PaymentMessages.declinePaymentRequest(requestKey));
    }

    /** Cancels a payment request this account sent earlier. */
    public CompletableFuture<String> cancelPaymentRequest(
            String chatJid, Wa.MessageKey requestKey) {
        return sendMessage(chatJid,
            PaymentMessages.cancelPaymentRequest(requestKey));
    }

    /** Sends a payment-service invite. */
    public CompletableFuture<String> sendPaymentInvite(
            String chatJid,
            Wa.Message.PaymentInviteMessage.ServiceType serviceType,
            long expiryTimestampSec) {
        return sendMessage(chatJid,
            PaymentMessages.paymentInvite(serviceType, expiryTimestampSec));
    }


    /** Sends an invoice message with its opaque token. */
    public CompletableFuture<String> sendInvoice(
            String chatJid, String note, String token) {
        return sendMessage(chatJid, PaymentMessages.invoice(note, token));
    }

    /**
     * Sends a catalog order summary card. Totals are in thousandths of
     * the currency unit.
     */
    public CompletableFuture<String> sendOrder(
            String chatJid, String orderId, int itemCount,
            Wa.Message.OrderMessage.OrderStatus status, String message,
            String orderTitle, String sellerJid, String token,
            long totalAmount1000, String totalCurrencyCode) {
        return sendMessage(chatJid, PaymentMessages.order(orderId, itemCount,
            status, message, orderTitle, sellerJid, token, totalAmount1000,
            totalCurrencyCode, null));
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

    /** Sends a payment-info native flow carrying the order payload. */
    public CompletableFuture<String> sendPaymentInfo(
            String chatJid, String body, String footer,
            PaymentMessages.Checkout checkout) {
        return sendMessage(chatJid,
            PaymentMessages.paymentInfo(body, footer, checkout));
    }

    /** Sends an order-status follow-up reusing the checkout reference id. */
    public CompletableFuture<String> sendOrderStatus(
            String chatJid, String body, String footer, String referenceId,
            String status, String description) {
        return sendMessage(chatJid, PaymentMessages.orderStatus(
            body, footer, referenceId, status, description));
    }

    /** Edits a message with arbitrary new content, including rich. */
    public CompletableFuture<String> sendEdit(
            String chatJid, String targetMsgId, Wa.Message newContent) {
        Wa.Message msg = MessageEncoder.edit(
            chatJid, targetMsgId, newContent, System.currentTimeMillis());
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    /**
     * Sends a prompt directly to a bot JID. The reply streams back through
     * {@link Listener#onBotChunk} and {@link Listener#onMessage}.
     */
    public CompletableFuture<String> sendBotPrompt(
            String botJid, String personaId, String text) {
        return sendBotPrompt(botJid, personaId, text, null);
    }

    public CompletableFuture<String> sendBotPrompt(
            String botJid, String personaId, String text, String threadId) {
        String resolvedBotJid = BotMessages.resolveBotJid(botJid, personaId);
        String resolvedThreadId = threadId != null && !threadId.isBlank()
            ? threadId
            : botThreadIds.computeIfAbsent(resolvedBotJid,
                key -> java.util.UUID.randomUUID().toString());
        botThreadIds.put(resolvedBotJid, resolvedThreadId);
        Wa.Message prompt = BotMessages.withBotThread(
            BotMessages.directPrompt(text, personaId, Bytes.random(32)),
            resolvedBotJid, resolvedThreadId);
        return sendDmMessage(resolvedBotJid, prompt);
    }

    public String botThreadId(String botJid) {
        return botThreadIds.get(BotMessages.bare(botJid));
    }

    /** Prompts Meta AI, discovering the bot JID/persona when possible. */
    public CompletableFuture<String> sendMetaAiPrompt(String text) {
        return sendMetaAiPrompt(text, null);
    }

    public CompletableFuture<String> sendMetaAiPrompt(String text,
                                                      String threadId) {
        return getBotList().handle((bots, error) -> {
            if (error == null && bots != null) {
                for (BotListInfo bot : bots) {
                    if (bot.botJid() != null && bot.personaId() != null) {
                        return bot;
                    }
                }
            }
            return new BotListInfo(BotMessages.META_AI_PERSONA,
                BotMessages.META_AI_JID);
        }).thenCompose(bot -> sendBotPrompt(bot.botJid(), bot.personaId(),
            text, threadId));
    }

    /**
     * Invokes a bot inline in a group: the group sees the mention message
     * and the bot receives an encrypted sidecar copy.
     */
    public CompletableFuture<String> invokeBotInGroup(
            String groupJid, String botJid, String personaId, String text) {
        String mention = "@" + BotMessages.bare(botJid).split("@")[0] + " ";
        String promptText = text != null && text.startsWith(mention.strip())
            ? text : mention + (text == null ? "" : text);
        BotMessages.InlinePrompt prompt = BotMessages.inlinePrompt(
            promptText, botJid, personaId, Bytes.random(32));
        return queryDevices(List.of(botJid)).thenCompose(devicesMap -> {
            List<String> botDevices = new ArrayList<>();
            Jid base = Jid.parse(botJid);
            for (DeviceInfo device : devicesMap.getOrDefault(botJid, List.of())) {
                botDevices.add(device.asJid(base.user(), base.server()).asString());
            }
            if (botDevices.isEmpty()) botDevices.add(botJid);
            return fetchBundlesAndInstallSessions(botDevices)
                .thenCompose(addresses -> {
                    BinaryNode sidecar = buildBotSidecar(botJid, botDevices,
                        prompt.sidecarMessage());
                    return sendGroupMessage(groupJid, prompt.groupMessage(),
                        sidecar == null ? List.of() : List.of(sidecar));
                });
        });
    }

    private BinaryNode buildBotSidecar(String botJid, List<String> botDevices,
                                       Wa.Message sidecarMessage) {
        List<BinaryNode> recipients = new ArrayList<>();
        byte[] padded = MessageEncoder.encode(sidecarMessage);
        for (String deviceJid : botDevices) {
            Jid jid = Jid.parse(deviceJid);
            if (jid == null) continue;
            try {
                var cipher = new org.whispersystems.libsignal.SessionCipher(
                    protocolStore, SessionBootstrap.addressFor(jid));
                var ciphertext = cipher.encrypt(padded);
                String type = ciphertext.getType()
                    == org.whispersystems.libsignal.protocol.CiphertextMessage
                        .PREKEY_TYPE ? "pkmsg" : "msg";
                recipients.add(new BinaryNode("to", Map.of("jid", deviceJid),
                    List.of(new BinaryNode("enc",
                        Map.of("v", "2", "type", type), ciphertext.serialize()))));
            } catch (Exception e) {
                LOG.warn("Bot sidecar encrypt failed for {}: {}", deviceJid, e);
            }
        }
        if (recipients.isEmpty()) return null;
        return new BinaryNode("bot", Map.of(), recipients);
    }

    public CompletableFuture<String> sendPoll(
            String chatJid, String name, List<String> options, int selectableCount) {
        Wa.Message msg = MessageEncoder.pollMessage(name, options, selectableCount);
        if (chatJid.endsWith("@newsletter")) {
            return sendNewsletterMessage(chatJid, msg);
        }
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }


    /** Extended poll: end time / hidden voters / add-option ride V6. */
    public CompletableFuture<String> sendAdvancedPoll(
            String chatJid, String name, List<String> options,
            int selectableCount, InteractiveMessages.PollOptions pollOptions) {
        return sendMessage(chatJid, InteractiveMessages.pollMessage(
            name, options, selectableCount, pollOptions));
    }

    /** Quiz poll with a correct answer (V5, single selectable). */
    public CompletableFuture<String> sendQuiz(
            String chatJid, String name, List<String> options,
            String correctAnswer) {
        return sendMessage(chatJid,
            InteractiveMessages.quizMessage(name, options, correctAnswer));
    }

    public record ImagePollOptionInput(String name, byte[] imageBytes,
                                       String mimetype) {}

    /**
     * Image poll: uploads each option image, sends the V3 image poll, then
     * sends one associated option-image child per option.
     */
    public CompletableFuture<String> sendImagePoll(
            String chatJid, String name, List<ImagePollOptionInput> options,
            int selectableCount) {
        List<CompletableFuture<InteractiveMessages.ImagePollOption>> futures =
            new ArrayList<>();
        for (ImagePollOptionInput in : options) {
            futures.add(encryptAndUpload(in.imageBytes(),
                    MediaCrypto.MediaType.IMAGE)
                .thenApply(u -> new InteractiveMessages.ImagePollOption(
                    in.name(), MessageEncoder.imageMessage(
                        u.upload().url(), u.upload().directPath(), u.mediaKey(),
                        u.enc().fileSha256(), u.enc().fileEncSha256(),
                        in.imageBytes().length,
                        in.mimetype() == null ? "image/jpeg" : in.mimetype(),
                        null).getImageMessage())));
        }
        return CompletableFuture.allOf(
                futures.toArray(new CompletableFuture<?>[0]))
            .thenCompose(v -> {
                List<InteractiveMessages.ImagePollOption> built =
                    joinInOrder(futures);
                return sendMessage(chatJid, InteractiveMessages.imagePollMessage(
                        name, built, selectableCount))
                    .thenCompose(pollMsgId -> {
                        String own = ownJidFor(chatJid);
                        CompletableFuture<String> chain =
                            CompletableFuture.completedFuture(pollMsgId);
                        for (int i = 0; i < built.size(); i++) {
                            final int index = i;
                            chain = chain.thenCompose(id -> sendMessage(chatJid,
                                InteractiveMessages.imagePollOptionMessage(
                                    chatJid, own, pollMsgId, true, index,
                                    built.get(index).image()))
                                .thenApply(childId -> pollMsgId));
                        }
                        return chain;
                    });
            });
    }


    static <T> List<T> joinInOrder(List<CompletableFuture<T>> futures) {
        return futures.stream().map(CompletableFuture::join).toList();
    }

    /** Adds one option to an existing poll that allows additions. */
    public CompletableFuture<String> addPollOption(
            String chatJid, String pollMsgId, String pollSenderJid,
            String optionName) {
        return sendMessage(chatJid, InteractiveMessages.pollAddOptionMessage(
            chatJid, pollSenderJid, pollMsgId, isOwnSender(pollSenderJid),
            optionName));
    }

    /** Hydrated template message with quick-reply / URL / call buttons. */
    public CompletableFuture<String> sendTemplate(
            String chatJid, String title, String body, String footer,
            String templateId,
            List<InteractiveMessages.TemplateButton> buttons) {
        return sendMessage(chatJid, InteractiveMessages.templateMessage(
            title, body, footer, templateId, buttons));
    }

    /** Calendar event; RSVPs decrypt via the stored message secret. */
    public CompletableFuture<String> sendEvent(
            String chatJid, InteractiveMessages.EventDetails event) {
        return sendMessage(chatJid, InteractiveMessages.eventMessage(event));
    }

    /** Encrypted RSVP to an event whose secret is stored. */
    public CompletableFuture<String> sendEventRsvp(
            String chatJid, String eventMsgId, String eventSenderJid,
            InteractiveMessages.Rsvp rsvp, int extraGuests) {
        Optional<MessageSecretRecord> record =
            messageSecrets.find(chatJid, eventSenderJid, eventMsgId);
        if (record.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "message secret not found for event " + eventMsgId));
        }
        String modifier = ownJidFor(record.get().senderJid());
        if (modifier == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        MessageSecretCrypto.Encrypted enc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.EVENT_RESPONSE, record.get().secret(),
            eventMsgId, record.get().senderJid(), modifier,
            InteractiveMessages.eventResponse(rsvp, extraGuests)
                .toByteArray());
        Wa.Message msg = Wa.Message.newBuilder()
            .setEncEventResponseMessage(
                Wa.Message.EncEventResponseMessage.newBuilder()
                    .setEventCreationMessageKey(MessageEncoder.messageKey(
                        chatJid, record.get().senderJid(), eventMsgId,
                        isOwnSender(record.get().senderJid())))
                    .setEncPayload(ByteString.copyFrom(enc.encPayload()))
                    .setEncIv(ByteString.copyFrom(enc.encIv()))
                    .build())
            .build();
        return sendMessage(chatJid, msg);
    }

    /**
     * Votes on a poll whose creation secret is stored. Selected options are
     * option names; they are hashed and encrypted with the poll secret.
     */
    public CompletableFuture<String> sendPollVote(
            String chatJid, String pollMsgId, String pollSenderJid,
            List<String> selectedOptions) {
        Optional<MessageSecretRecord> record =
            messageSecrets.find(chatJid, pollSenderJid, pollMsgId);
        if (record.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "message secret not found for poll " + pollMsgId));
        }
        String voter = ownJidFor(record.get().senderJid());
        if (voter == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        MessageSecretCrypto.Encrypted vote = MessageSecretCrypto.encryptPollVote(
            record.get().secret(), pollMsgId, record.get().senderJid(), voter,
            selectedOptions);
        Wa.Message msg = MessageEncoder.pollVoteMessage(chatJid,
            record.get().senderJid(), pollMsgId,
            isOwnSender(record.get().senderJid()), vote,
            System.currentTimeMillis());
        return sendMessage(chatJid, msg);
    }

    /** Votes on a received (or own synced) poll creation message. */
    public CompletableFuture<String> sendPollVote(
            MessageReceiver.Decoded poll, List<String> selectedOptions) {
        String chatJid = poll.chatJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        return sendPollVote(chatJid, poll.msgId(), poll.senderJid(), selectedOptions);
    }

    /** Manually decrypts an encrypted add-on on a decoded message. */
    public Optional<DecryptedAddon> decryptAddon(MessageReceiver.Decoded decoded) {
        if (decoded == null || decoded.message() == null) return Optional.empty();
        if (decoded.addon() != null) return Optional.of(decoded.addon());
        return messageSecrets.decryptAddon(decoded.chatJid(),
            decoded.senderJid(), ownJids(), decoded.message());
    }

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
        String modifier = ownJidFor(record.get().senderJid());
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
            isOwnSender(record.get().senderJid()), enc));
    }

    /** Sends an encrypted comment targeting a message whose secret is stored. */
    public CompletableFuture<String> sendEncComment(
            String chatJid, String targetMsgId, String targetSenderJid,
            Wa.Message comment) {
        Optional<MessageSecretRecord> record =
            messageSecrets.find(chatJid, targetSenderJid, targetMsgId);
        if (record.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                "message secret not found for " + targetMsgId));
        }
        String modifier = ownJidFor(record.get().senderJid());
        if (modifier == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        MessageSecretCrypto.Encrypted enc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.ENC_COMMENT, record.get().secret(),
            targetMsgId, record.get().senderJid(), modifier,
            comment.toByteArray());
        return sendMessage(chatJid, MessageEncoder.encCommentMessage(chatJid,
            record.get().senderJid(), targetMsgId,
            isOwnSender(record.get().senderJid()), enc));
    }

    /**
     * Sends a secret-encrypted edit of an own message whose secret is stored.
     * Falls back to a plain protocol edit when no secret is known.
     */
    public CompletableFuture<String> sendSecretEdit(
            String chatJid, String targetMsgId, String newText) {
        String own = ownJidFor(chatJid);
        Optional<MessageSecretRecord> record =
            messageSecrets.find(chatJid, own, targetMsgId);
        if (record.isEmpty() || own == null) {
            return sendEdit(chatJid, targetMsgId, newText);
        }
        Wa.Message edited = Wa.Message.newBuilder()
            .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                .setKey(MessageEncoder.messageKey(chatJid, own, targetMsgId, true))
                .setType(Wa.Message.ProtocolMessage.Type.MESSAGE_EDIT)
                .setEditedMessage(MessageEncoder.text(newText))
                .setTimestampMs(System.currentTimeMillis()))
            .build();
        MessageSecretCrypto.Encrypted enc = MessageSecretCrypto.encrypt(
            MessageSecretCrypto.UseCase.MESSAGE_EDIT, record.get().secret(),
            targetMsgId, record.get().senderJid(), own, edited.toByteArray());
        return sendMessage(chatJid, MessageEncoder.secretEncryptedMessage(chatJid,
            record.get().senderJid(), targetMsgId, true,
            Wa.Message.SecretEncryptedMessage.SecretEncType.MESSAGE_EDIT, enc));
    }

    public CompletableFuture<String> sendLocation(
            String chatJid, double latitude, double longitude, String name, String address) {
        Wa.Message msg = MessageEncoder.locationMessage(latitude, longitude, name, address);
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendLiveLocation(
            String chatJid, MessageEncoder.LiveLocation location) {
        try {
            return sendMessage(chatJid, MessageEncoder.liveLocationMessage(location));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CompletableFuture<String> sendLiveLocation(
            String chatJid, double latitude, double longitude, String caption,
            long sequenceNumber) {
        return sendLiveLocation(chatJid, new MessageEncoder.LiveLocation(
            latitude, longitude, caption, sequenceNumber));
    }

    public CompletableFuture<String> sendContact(
            String chatJid, String displayName, String vcard) {
        Wa.Message msg = MessageEncoder.contactMessage(displayName, vcard);
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }


    public CompletableFuture<String> sendContacts(
            String chatJid, String displayName,
            List<MessageEncoder.ContactCard> contacts) {
        try {
            return sendMessage(chatJid,
                MessageEncoder.contactsArrayMessage(displayName, contacts));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CompletableFuture<String> sendContacts(
            String chatJid, List<MessageEncoder.ContactCard> contacts) {
        return sendContacts(chatJid, null, contacts);
    }

    /**
     * Posts a text Status using the whitelist audience from the current
     * Status privacy setting. Contacts/blacklist modes need an explicit
     * audience overload because JaWa does not maintain a contacts database.
     */
    public CompletableFuture<String> sendStatusText(
            String text, int backgroundArgb, int fontType) {
        return sendStatusWithPrivacyAudience(
            MessageEncoder.statusTextMessage(text, backgroundArgb, fontType));
    }

    public CompletableFuture<String> sendStatusText(
            String text, int backgroundArgb, int fontType,
            List<String> audienceJids) {
        return sendStatus(MessageEncoder.statusTextMessage(text, backgroundArgb, fontType),
            StatusMessages.StatusSendOptions.audience(audienceJids));
    }

    public CompletableFuture<String> sendStatusText(
            String text, int backgroundArgb, int fontType,
            StatusMessages.StatusSendOptions options) {
        return sendStatus(MessageEncoder.statusTextMessage(text, backgroundArgb, fontType),
            options);
    }

    /** Posts a media Status using the whitelist privacy audience. */
    public CompletableFuture<String> sendStatusMedia(Wa.Message mediaMsg) {
        return sendStatusWithPrivacyAudience(mediaMsg);
    }

    public CompletableFuture<String> sendStatusMedia(
            Wa.Message mediaMsg, List<String> audienceJids) {
        return sendStatus(mediaMsg,
            StatusMessages.StatusSendOptions.audience(audienceJids));
    }

    public CompletableFuture<String> sendStatusMedia(
            Wa.Message mediaMsg, StatusMessages.StatusSendOptions options) {
        return sendStatus(mediaMsg, options);
    }

    /**
     * Posts a personal Status to an explicit audience. Mention targets are
     * listed on the Status stanza and then notified with separate
     * statusMentionMessage/groupStatusMentionMessage messages.
     */
    public CompletableFuture<String> sendStatus(
            Wa.Message message, StatusMessages.StatusSendOptions options) {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(options, "options");
        return sendPersonalStatus(message, options, Map.of()).thenCompose(statusId -> {
            CompletableFuture<Void> notices = CompletableFuture.completedFuture(null);
            for (String target : options.mentionJids()) {
                notices = notices.thenCompose(ignored ->
                    sendStatusMention(target, statusId).thenApply(id -> null));
            }
            return notices.thenApply(ignored -> statusId);
        });
    }

    public CompletableFuture<String> sendStatus(
            Wa.Message message, List<String> audienceJids,
            List<String> mentionJids) {
        return sendStatus(message,
            StatusMessages.StatusSendOptions.of(audienceJids, mentionJids));
    }

    /** Sends one Status mention notice to a contact or group. */
    public CompletableFuture<String> sendStatusMention(
            String targetJid, String statusMsgId) {
        String target = StatusMessages.bare(targetJid);
        if (target == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("invalid status mention target: " + targetJid));
        }
        String own = ownJidFor(target);
        Wa.Message notice = StatusMessages.statusMentionMessage(target, statusMsgId, own);
        return target.endsWith("@g.us")
            ? sendGroupMessage(target, notice)
            : sendDmMessage(target, notice);
    }

    /** Posts a Status inside a group using groupStatusMessageV2 plus meta. */
    public CompletableFuture<String> sendGroupStatus(
            String groupJid, Wa.Message message) {
        if (groupJid == null || !groupJid.endsWith("@g.us")) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("group status target must be a group JID"));
        }
        Objects.requireNonNull(message, "message");
        return sendGroupMessage(groupJid,
            StatusMessages.groupStatusMessage(message),
            List.of(StatusMessages.groupStatusMetaNode()), Map.of());
    }

    public CompletableFuture<String> sendGroupStatusText(
            String groupJid, String text, int backgroundArgb, int fontType) {
        return sendGroupStatus(groupJid,
            MessageEncoder.statusTextMessage(text, backgroundArgb, fontType));
    }

    /** Deletes an own personal Status from the original audience. */
    public CompletableFuture<String> deleteStatus(
            String statusMsgId, List<String> audienceJids) {
        Wa.Message revoke = StatusMessages.revokeMessage(
            StatusMessages.STATUS_BROADCAST_JID, statusMsgId, null, true);
        return sendPersonalStatus(revoke,
            StatusMessages.StatusSendOptions.audience(audienceJids),
            Map.of("edit", "7"));
    }

    /** Deletes a group Status; edit=7 for own, edit=8 for admin delete. */
    public CompletableFuture<String> deleteGroupStatus(
            String groupJid, String statusMsgId, String authorJid,
            boolean fromMe) {
        if (groupJid == null || !groupJid.endsWith("@g.us")) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("group status target must be a group JID"));
        }
        Wa.Message revoke = StatusMessages.revokeMessage(
            groupJid, statusMsgId, authorJid, fromMe);
        return sendGroupMessage(groupJid, revoke,
            List.of(StatusMessages.groupStatusMetaNode()),
            Map.of("edit", fromMe ? "7" : "8"));
    }

    private CompletableFuture<String> sendStatusWithPrivacyAudience(Wa.Message message) {
        return getStatusPrivacy().thenCompose(rules -> {
            StatusPrivacy rule = rules.stream()
                .filter(StatusPrivacy::isDefault)
                .findFirst()
                .orElse(rules.isEmpty() ? null : rules.get(0));
            if (rule == null || !"whitelist".equalsIgnoreCase(rule.type())
                    || rule.list() == null || rule.list().isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                    "status audience is not a non-empty whitelist; pass audienceJids explicitly"));
            }
            return sendStatus(message,
                StatusMessages.StatusSendOptions.audience(rule.list()));
        });
    }

    private List<String> resolveStatusAudience(List<String> audienceJids) {
        List<String> users = new ArrayList<>();
        for (String raw : audienceJids) {
            String bare = StatusMessages.bare(raw);
            if (bare != null && !users.contains(bare)) users.add(bare);
        }
        boolean hasLid = users.stream().anyMatch(j -> j.endsWith("@lid"));
        boolean hasPn = users.stream().anyMatch(j -> j.endsWith("@s.whatsapp.net"));
        if (hasPn) {
            List<String> asLid = new ArrayList<>();
            boolean allLid = true;
            for (String user : users) {
                if (user.endsWith("@lid")) {
                    asLid.add(user);
                } else {
                    Optional<String> lid = identityManager.lidForPn(user);
                    if (lid.isEmpty()) { allLid = false; break; }
                    if (!asLid.contains(lid.get())) asLid.add(lid.get());
                }
            }
            if (allLid) return StatusMessages.normalizeAudience(asLid);
            List<String> asPn = new ArrayList<>();
            boolean allPn = true;
            for (String user : users) {
                if (user.endsWith("@s.whatsapp.net")) {
                    asPn.add(user);
                } else {
                    Optional<String> pn = identityManager.pnForLid(user);
                    if (pn.isEmpty()) { allPn = false; break; }
                    if (!asPn.contains(pn.get())) asPn.add(pn.get());
                }
            }
            if (allPn) return StatusMessages.normalizeAudience(asPn);
        }
        return StatusMessages.normalizeAudience(users);
    }

    private CompletableFuture<String> sendPersonalStatus(
            Wa.Message message, StatusMessages.StatusSendOptions options,
            Map<String, String> extraAttrs) {
        final List<String> audience;
        try {
            audience = resolveStatusAudience(options.audienceJids());
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        boolean lidAddressing = audience.get(0).endsWith("@lid");
        String own = ownJidFor(audience.get(0));
        if (own == null || IdentityManager.isLid(own) != lidAddressing) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                lidAddressing
                    ? "own LID is unknown; cannot send LID-addressed status"
                    : "own PN JID is unknown; cannot send PN-addressed status"));
        }
        LinkedHashSet<String> bareUsers = new LinkedHashSet<>(audience);
        bareUsers.add(own);
        Wa.Message outbound = prepareOutbound(
            StatusMessages.STATUS_BROADCAST_JID, message);
        return queryDevices(bareUsers).thenCompose(devicesMap -> {
            List<String> allDeviceJids = new ArrayList<>();
            for (String bareUser : bareUsers) {
                Jid base = Jid.parse(bareUser);
                if (base == null) continue;
                for (var device : devicesMap.getOrDefault(bareUser, List.of())) {
                    String deviceJid = device.asJid(base.user(), base.server()).asString();
                    if (!allDeviceJids.contains(deviceJid)) allDeviceJids.add(deviceJid);
                }
            }
            if (allDeviceJids.isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                    "no devices found for status audience"));
            }
            return fetchBundlesAndInstallSessions(allDeviceJids).thenApply(addresses -> {
                String msgId = generateMessageId();
                messageSendLock.lock();
                try {
                    List<BinaryNode> extras = new ArrayList<>();
                    BinaryNode mentions = StatusMessages.mentionedUsersMetaNode(
                        options.mentionJids());
                    if (mentions != null) extras.add(mentions);
                    Map<String, String> attrs = new LinkedHashMap<>();
                    attrs.putAll(extraAttrs);
                    GroupSender.Result result = GroupSender.buildStanza(
                        protocolStore, senderKeyStore, creds, msgId,
                        StatusMessages.STATUS_BROADCAST_JID, allDeviceJids,
                        outbound, extras, attrs);
                    send(result.stanza());
                    sentMessageCache.put(StatusMessages.STATUS_BROADCAST_JID,
                        msgId, outbound);
                    messageSecrets.captureOwn(StatusMessages.STATUS_BROADCAST_JID,
                        ownJids(), msgId, outbound,
                        System.currentTimeMillis() / 1000L);
                    LOG.info("Sent status id={} audience={} device(s)={} mentions={}",
                        msgId, audience.size(), allDeviceJids.size(),
                        options.mentionJids().size());
                    return msgId;
                } finally {
                    messageSendLock.unlock();
                }
            });
        });
    }

    /**
     * Sets who can view Status updates. Sends the Status-audience IQ and,
     * when persistent app-state storage is configured, the matching
     * status_privacy app-state mutation for other devices.
     */
    public CompletableFuture<Void> setStatusPrivacy(
            String type, List<String> userJids) {
        String normalized = StatusMessages.normalizePrivacyType(type);
        List<String> users = userJids == null ? List.of() : userJids;
        return setStatusPrivacyIq(normalized, users).thenCompose(ignored -> {
            if (appStateManager == null) return CompletableFuture.completedFuture(null);
            return writeAppState(AppStateActions.statusPrivacy(normalized, users))
                .handle((resp, error) -> {
                    if (error != null) {
                        LOG.warn("Status privacy IQ succeeded but app-state sync failed: {}",
                            error.toString());
                    }
                    return null;
                });
        });
    }

    /** Raw Status-audience privacy setter IQ only. */
    public CompletableFuture<Void> setStatusPrivacyIq(
            String type, List<String> userJids) {
        BinaryNode iq = StatusMessages.statusPrivacySetterIq(
            newIqId(), type, userJids);
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException(
                    "Failed to set status privacy: " + resp);
            }
        });
    }

    /** App-state Status privacy mutation only. */
    public CompletableFuture<BinaryNode> syncStatusPrivacy(
            String mode, List<String> userJids) {
        return writeAppState(AppStateActions.statusPrivacy(mode, userJids));
    }

    public CompletableFuture<String> sendNewsletterText(
            String newsletterJid, String text) {
        return sendNewsletterMessage(newsletterJid, MessageEncoder.text(text));
    }

    public CompletableFuture<String> sendNewsletterReaction(
            String newsletterJid, String serverId, String reactionCode) {
        String msgId = generateMessageId();
        send(NewsletterStanzas.reactionNode(newsletterJid, msgId, serverId, reactionCode));
        return CompletableFuture.completedFuture(msgId);
    }

    public CompletableFuture<BinaryNode> fetchNewsletterMessages(
            String newsletterJid, int count) {
        String iqId = newIqId();
        BinaryNode node = new BinaryNode("iq",
            Map.of(
                "id", iqId,
                "type", "get",
                "xmlns", "newsletter",
                "to", newsletterJid
            ),
            List.of(new BinaryNode("message_updates", Map.of("count", String.valueOf(count)), null)));
        return sendIqAsync(node);
    }

    public byte[] downloadMedia(Wa.Message msg) {
        return MediaDownloader.download(msg);
    }

    public byte[] downloadMedia(MessageReceiver.Decoded target) {
        return MediaDownloader.download(target);
    }

    public CompletableFuture<Void> acceptTOSNotice(String noticeId, String stage) {
        BinaryNode notice = new BinaryNode("notice", Map.of("id", noticeId, "stage", stage), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", generateMessageId(),
            "type", "set",
            "xmlns", "tos",
            "to", Jid.SERVER_WHATSAPP
        ), List.of(notice));
        return sendIqAsync(iq).thenApply(resp -> null);
    }

    public CompletableFuture<BinaryNode> updateProfileStatus(String statusText) {
        String iqId = newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "status", "id", iqId),
            List.of(new BinaryNode("status", Map.of(), statusText.getBytes(StandardCharsets.UTF_8))));
        return sendIqAsync(iq);
    }

    public CompletableFuture<String> setStatusMessage(String statusText) {
        String escaped = statusText != null ? statusText.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") : "";
        String vars = "{\"input\":{\"text\":\"" + escaped + "\"}}";
        return sendMexQuery("9152604461510864", vars);
    }

    public CompletableFuture<String> fetchProfilePictureUrl(String targetJid) {
        String iqId = newIqId();
        List<BinaryNode> pictureChildren = privacyTokenEligible(targetJid)
            && abPropBool(AbProps.PROFILE_PIC_PRIVACY_TOKEN, true)
            ? identityManager.validPrivacyToken(targetJid)
                .map(t -> List.of(PrivacyTokenStanzas.timestampedToken(t)))
                .orElse(null)
            : null;
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", targetJid, "type", "get", "xmlns", "w:profile:picture", "id", iqId),
            List.of(new BinaryNode("picture", Map.of("type", "preview"), pictureChildren)));
        return sendIqAsync(iq).thenApply(resp -> {
            var picNode = resp.child("picture");
            return picNode != null ? picNode.attr("url") : null;
        });
    }

    public CompletableFuture<BinaryNode> updateGroupPicture(
            String groupJid, byte[] imageBytes) {
        if (imageBytes == null || imageBytes.length == 0) {
            return removeGroupPicture(groupJid);
        }
        String iqId = newIqId();
        BinaryNode picNode = new BinaryNode("picture",
            Map.of("type", "image"),
            imageBytes);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:profile:picture", "id", iqId),
            List.of(picNode));
        return sendIqAsync(iq);
    }

    public CompletableFuture<BinaryNode> removeGroupPicture(String groupJid) {
        String iqId = newIqId();
        BinaryNode picNode = new BinaryNode("picture",
            Map.of("type", "delete"),
            null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:profile:picture", "id", iqId),
            List.of(picNode));
        return sendIqAsync(iq);
    }

    public CompletableFuture<BinaryNode> updateProfilePicture(byte[] imageBytes) {
        Jid myJid = Jid.parse(creds.meJid);
        String ownBareJid = myJid != null ? myJid.user() + "@s.whatsapp.net" : creds.meJid;
        return updateGroupPicture(ownBareJid, imageBytes);
    }

    public CompletableFuture<BinaryNode> removeProfilePicture() {
        Jid myJid = Jid.parse(creds.meJid);
        String ownBareJid = myJid != null ? myJid.user() + "@s.whatsapp.net" : creds.meJid;
        return removeGroupPicture(ownBareJid);
    }

    public CompletableFuture<BinaryNode> updateBlockStatus(String targetJid, boolean block) {
        String iqId = newIqId();
        BinaryNode item = new BinaryNode("item", Map.of("action", block ? "block" : "unblock", "jid", targetJid), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "blocklist", "id", iqId),
            List.of(item));
        return sendIqAsync(iq);
    }

    public CompletableFuture<List<String>> fetchBlockList() {
        return getBlocklist().thenApply(bl -> {
            List<String> list = new ArrayList<>();
            for (var item : bl.items()) {
                list.add(item.lid() != null ? item.lid() : item.pn());
            }
            return list;
        });
    }

    public CompletableFuture<Blocklist> getBlocklist(String dhash) {
        String iqId = newIqId();
        List<BinaryNode> content = null;
        if (dhash != null && !dhash.isBlank()) {
            content = List.of(new BinaryNode("item", Map.of("dhash", dhash), null));
        }
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "blocklist", "id", iqId),
            content);
        return sendIqAsync(iq).thenApply(this::parseBlocklistNode);
    }

    public CompletableFuture<Blocklist> getBlocklist() {
        return getBlocklist(null);
    }

    public CompletableFuture<Blocklist> updateBlocklist(String jid, boolean block) {
        String iqId = newIqId();
        String targetJid = jid.contains("@") ? jid : jid + "@s.whatsapp.net";
        Map<String, String> itemAttrs = new HashMap<>();
        itemAttrs.put("jid", targetJid);
        itemAttrs.put("action", block ? "block" : "unblock");
        BinaryNode item = new BinaryNode("item", itemAttrs, null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "blocklist", "id", iqId),
            List.of(item));
        return sendIqAsync(iq).thenApply(this::parseBlocklistNode);
    }

    private Blocklist parseBlocklistNode(BinaryNode resp) {
        BinaryNode listNode = resp.child("list");
        if (listNode == null) {
            return new Blocklist(null, null, List.of());
        }
        String dhash = listNode.attr("dhash");
        String addressingMode = listNode.attr("addressing_mode");
        List<BlocklistItem> items = new ArrayList<>();
        for (var item : listNode.childrenList()) {
            if ("item".equals(item.tag()) && item.attr("jid") != null) {
                String itemJid = item.attr("jid");
                String pnJid = item.attr("pn_jid");
                boolean active = "true".equalsIgnoreCase(item.attr("active"));
                learnIdentityPair(itemJid, pnJid, LidMapping.Source.BLOCKLIST);
                items.add(new BlocklistItem(itemJid, pnJid, active));
            }
        }
        return new Blocklist(dhash, addressingMode, items);
    }

    public CompletableFuture<List<StatusPrivacy>> getStatusPrivacy() {
        String iqId = newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "status", "id", iqId),
            List.of(new BinaryNode("privacy", Map.of(), null)));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode privacyNode = resp.child("privacy");
            if (privacyNode == null) return List.of();
            List<StatusPrivacy> list = new ArrayList<>();
            for (BinaryNode child : privacyNode.childrenList()) {
                if (!"list".equals(child.tag())) continue;
                String type = child.attr("type");
                boolean isDefault = "true".equalsIgnoreCase(child.attr("default"));
                List<String> users = new ArrayList<>();
                for (BinaryNode u : child.childrenList()) {
                    if ("user".equals(u.tag()) && u.attr("jid") != null) {
                        users.add(u.attr("jid"));
                    }
                }
                list.add(new StatusPrivacy(type, isDefault, users));
            }
            return list;
        });
    }

    public CompletableFuture<BinaryNode> pinChat(String chatJid, boolean pin) {
        return writeAppState(AppStateActions.pin(chatJid, pin));
    }

    public CompletableFuture<BinaryNode> archiveChat(String chatJid, boolean archive) {
        return archiveChat(chatJid, archive, 0);
    }

    /** {@code lastMessageTimestampSec} is the chat's last message time (seconds), if known. */
    public CompletableFuture<BinaryNode> archiveChat(String chatJid, boolean archive,
                                                     long lastMessageTimestampSec) {
        return writeAppState(AppStateActions.archive(chatJid, archive, lastMessageTimestampSec));
    }

    /** {@code durationSeconds} 0 unmutes, -1 mutes forever, otherwise mute length in seconds. */
    public CompletableFuture<BinaryNode> muteChat(String chatJid, long durationSeconds) {
        long muteEndMs = durationSeconds == 0 ? 0
            : durationSeconds < 0 ? System.currentTimeMillis() + 365L * 24 * 3600 * 1000
            : System.currentTimeMillis() + durationSeconds * 1000;
        return writeAppState(AppStateActions.mute(chatJid, muteEndMs));
    }

    public CompletableFuture<BinaryNode> markChatAsRead(String chatJid, boolean read) {
        return markChatAsRead(chatJid, read, 0);
    }

    public CompletableFuture<BinaryNode> markChatAsRead(String chatJid, boolean read,
                                                        long lastMessageTimestampSec) {
        return writeAppState(AppStateActions.markChatAsRead(chatJid, read, lastMessageTimestampSec));
    }

    public CompletableFuture<BinaryNode> saveContact(String chatJid, String fullName, String firstName) {
        return writeAppState(AppStateActions.saveContact(chatJid, fullName, firstName));
    }

    public CompletableFuture<BinaryNode> removeContact(String chatJid) {
        return writeAppState(AppStateActions.removeContact(chatJid));
    }

    public CompletableFuture<BinaryNode> editLabel(String labelId, String name, int color, boolean deleted) {
        return writeAppState(AppStateActions.editLabel(labelId, name, color, deleted));
    }

    public CompletableFuture<BinaryNode> labelChat(String labelId, String chatJid, boolean labeled) {
        return writeAppState(AppStateActions.labelChat(labelId, chatJid, labeled));
    }


    /** Creates/edits a business quick reply template via app-state. */
    public CompletableFuture<BinaryNode> setQuickReply(String id, String shortcut,
                                                       String message, List<String> keywords) {
        return writeAppState(AppStateActions.quickReply(id, shortcut, message, keywords, 0));
    }

    /** Deletes a business quick reply template via app-state. */
    public CompletableFuture<BinaryNode> deleteQuickReply(String id) {
        return writeAppState(AppStateActions.deleteQuickReply(id));
    }

    /** Registers/updates an SMB device agent via app-state. */
    public CompletableFuture<BinaryNode> setDeviceAgent(String agentId, String name,
                                                        int deviceId, boolean deleted) {
        return writeAppState(AppStateActions.deviceAgent(agentId, name, deviceId, deleted));
    }

    /** Assigns a chat to an SMB agent (null/blank agent unassigns) via app-state. */
    public CompletableFuture<BinaryNode> assignChat(String chatJid, String deviceAgentId) {
        return writeAppState(AppStateActions.chatAssignment(chatJid, deviceAgentId));
    }

    /** Marks an assigned chat opened/closed for an agent via app-state. */
    public CompletableFuture<BinaryNode> setChatAssignmentOpened(String chatJid,
                                                                 String agentId, boolean opened) {
        return writeAppState(AppStateActions.chatAssignmentOpened(chatJid, agentId, opened));
    }

    /**
     * Feeds an incoming DM into local greeting/away automation and sends the
     * automated text when a rule fires. Returns the sent text, or null.
     * Greeting/away have no companion wire protocol; this is local only.
     */
    public CompletableFuture<String> handleAutomatedReply(String chatJid,
                                                          boolean inAddressBook) {
        long nowMs = System.currentTimeMillis();
        String text = automatedMessages.onIncoming(chatJid, inAddressBook, nowMs,
            java.time.LocalDateTime.now(), 60_000L);
        if (text == null) return CompletableFuture.completedFuture(null);
        return sendText(chatJid, text).thenApply(id -> text);
    }

    public CompletableFuture<BinaryNode> starMessage(String chatJid, String msgId, boolean star) {
        String iqId = newIqId();
        BinaryNode item = new BinaryNode("star", Map.of("jid", chatJid, "id", msgId, "action", star ? "star" : "unstar"), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "action", "id", iqId),
            List.of(item));
        return sendIqAsync(iq);
    }

    public CompletableFuture<BinaryNode> deleteChat(String chatJid) {
        messageSecrets.deleteChat(chatJid);
        String iqId = newIqId();
        BinaryNode item = new BinaryNode("chat", Map.of("jid", chatJid, "action", "delete"), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "action", "id", iqId),
            List.of(item));
        return sendIqAsync(iq);
    }

    public CompletableFuture<BinaryNode> clearChat(String chatJid) {
        messageSecrets.deleteChat(chatJid);
        String iqId = newIqId();
        BinaryNode item = new BinaryNode("chat", Map.of("jid", chatJid, "action", "clear"), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "set", "xmlns", "action", "id", iqId),
            List.of(item));
        return sendIqAsync(iq);
    }

    public CompletableFuture<String>
            sendDmMessage(String toUser, Wa.Message msg) {
        return sendDmMessage(toUser, msg, List.of(), Map.of());
    }

    CompletableFuture<String> sendDmMessage(String toUser, Wa.Message msg,
                                            List<BinaryNode> extraNodes,
                                            Map<String, String> extraAttrs) {
        final Wa.Message outboundMsg = prepareOutbound(toUser,
            wrapEphemeralIfNeeded(toUser, msg));
        String ownBareJid;
        if (toUser != null && toUser.endsWith("@lid") && creds.meLid != null && !creds.meLid.isBlank()) {
            Jid lidJid = Jid.parse(creds.meLid);
            ownBareJid = lidJid != null ? lidJid.user() + "@lid" : creds.meLid;
        } else {
            Jid myJid = Jid.parse(creds.meJid);
            if (myJid == null) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("creds.meJid invalid"));
            }
            ownBareJid = myJid.user() + "@" + Jid.SERVER_WHATSAPP;
        }
        boolean isSelfSend = toUser != null && toUser.equals(ownBareJid);
        List<String> queryTargets = isSelfSend
            ? List.of(toUser)
            : List.of(toUser, ownBareJid);

        Jid ownJidObj = Jid.parse(ownBareJid);
        String ownUser = ownJidObj != null ? ownJidObj.user() : "";
        Jid targetJidObj = Jid.parse(toUser);

        return queryDevices(queryTargets).thenCompose(devicesMap -> {
            String resolvedRoutingJid = toUser;
            String resolvedEncryptionLid = null;
            if (toUser != null && toUser.endsWith("@lid")) {
                String mappedPn = identityManager.pnForLid(toUser).orElse(null);
                if (mappedPn != null && !mappedPn.isEmpty()) {
                    LOG.debug("DM dual-identity resolved: route via PN {} but encrypt via LID {}", mappedPn, toUser);
                    resolvedRoutingJid = mappedPn;
                    resolvedEncryptionLid = toUser;
                }
            }
            final String finalRoutingJid = resolvedRoutingJid;
            final String finalEncryptionLid = resolvedEncryptionLid;

            Jid pnBase = Jid.parse(finalRoutingJid);
            Jid lidBase = finalEncryptionLid != null ? Jid.parse(finalEncryptionLid) : null;

            List<String> allDeviceJids = new ArrayList<>();
            List<String> encryptionDeviceJids = new ArrayList<>();

            for (var entry : devicesMap.entrySet()) {
                Jid base = Jid.parse(entry.getKey());
                if (base == null) continue;
                boolean isTarget = targetJidObj != null && base.user().equals(targetJidObj.user());
                Jid wireBase = base;
                Jid encBase = base;
                if (isTarget && finalEncryptionLid != null && pnBase != null && lidBase != null) {
                    wireBase = pnBase;
                    encBase = lidBase;
                } else if (Jid.SERVER_WHATSAPP.equals(base.server())) {
                    String mappedLid = identityManager.lidForPn(entry.getKey()).orElse(null);
                    Jid parsedLid = Jid.parse(mappedLid);
                    if (parsedLid != null) encBase = parsedLid;
                }

                for (var d : entry.getValue()) {
                    allDeviceJids.add(d.asJid(wireBase.user(), wireBase.server()).asString());
                    encryptionDeviceJids.add(d.asJid(encBase.user(), encBase.server()).asString());
                }
            }
            if (BotMessages.isBotJid(toUser)
                    && allDeviceJids.stream().noneMatch(jid -> jid.startsWith(
                        BotMessages.bare(toUser).split("@")[0] + "@"))
                    && allDeviceJids.stream().noneMatch(jid -> jid.startsWith(
                        BotMessages.bare(toUser).split("@")[0] + ":"))) {
                allDeviceJids.add(BotMessages.bare(toUser));
                encryptionDeviceJids.add(BotMessages.bare(toUser));
            }

            return fetchBundlesAndInstallSessions(encryptionDeviceJids).thenApply(addresses -> {
                String msgId = generateMessageId();
                messageSendLock.lock();
                try {
                    PrivacyToken privacyToken = privacyTokenEligible(toUser)
                        && abPropBool(AbProps.PRIVACY_TOKEN_ON_1TO1, true)
                        && !outboundMsg.hasProtocolMessage()
                        ? identityManager.validPrivacyToken(toUser).orElse(null)
                        : null;
                    MessageSender.Result result = MessageSender.buildDualIdentityStanza(
                        protocolStore, creds, msgId, finalRoutingJid,
                        allDeviceJids, encryptionDeviceJids, outboundMsg, privacyToken,
                        extraNodes, extraAttrs);
                    if (privacyTokenEligible(toUser)) {
                        pendingDmRecipients.put(msgId, toUser);
                    }
                    send(withReportingToken(result.stanza(), outboundMsg,
                        msgId, reportingSenderJid(toUser), toUser));
                    sentMessageCache.put(toUser, msgId, outboundMsg);
                    if (!result.failedRecipients().isEmpty()) {
                        LOG.warn("DM {} could not be encrypted for {} device(s) {}; "
                                + "they can recover via retry receipt",
                            msgId, result.failedRecipients().size(),
                            result.failedRecipients());
                    }
                    messageSecrets.captureOwn(toUser, ownJids(), msgId,
                        outboundMsg, System.currentTimeMillis() / 1000L);
                    issuePrivacyTokenAfterDm(toUser, outboundMsg);
                    int ownCount = countOwnDevices(allDeviceJids, ownUser);
                    LOG.info("Sent message id={} to={} ({} device(s) total, {} own-companion DSM)",
                        msgId, finalRoutingJid, allDeviceJids.size(),
                        Math.max(0, ownCount - 1));
                    return msgId;
                } finally {
                    messageSendLock.unlock();
                }
            });
        });
    }

    private static int countOwnDevices(List<String> deviceJids, String ownUser) {
        int n = 0;
        for (String dj : deviceJids) {
            Jid j = Jid.parse(dj);
            if (j != null && ownUser.equals(j.user())) n++;
        }
        return n;
    }

    private boolean isOwnCurrentDevice(Jid jid) {
        if (creds == null || jid == null) return false;
        Jid me = Jid.parse(creds.meJid);
        if (me != null && jid.user().equals(me.user())
                && jid.device() == me.device()
                && Jid.SERVER_WHATSAPP.equals(jid.server())) return true;
        Jid lid = Jid.parse(creds.meLid);
        return lid != null && jid.user().equals(lid.user())
            && jid.device() == lid.device()
            && Jid.SERVER_LID.equals(jid.server());
    }

    public CompletableFuture<List<SignalProtocolAddress>>
            fetchBundlesAndInstallSessions(List<String> deviceJids) {
        List<String> missing = new ArrayList<>();
        for (String dj : deviceJids) {
            Jid j = Jid.parse(dj);
            if (j == null) continue;
            if (isOwnCurrentDevice(j)) continue;
            SignalProtocolAddress addr = SessionBootstrap.addressFor(j);
            boolean pqMissing = Jid.SERVER_LID.equals(j.server())
                && !PqxdhSession.hasSession(sessionStorage, j);
            if (!protocolStore.containsSession(addr) || pqMissing) {
                missing.add(dj);
            }
        }
        if (missing.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        if (missing.size() <= 40) {
            String iqId = newIqId();
            BinaryNode q = PreKeyBundleFetcher.buildFetchStanza(iqId, missing);
            LOG.debug("Sent pre-key fetch IQ id={} for {} devices", iqId, missing.size());
            return sendIqAsync(q).thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("Pre-key fetch failed: " + resp);
                }
                var bundles = PreKeyBundleFetcher.parseResponse(resp);
                LOG.debug("Parsed {} bundles", bundles.size());
                return SessionBootstrap.installAll(protocolStore, creds, bundles);
            });
        }
        int batchSize = 40;
        List<CompletableFuture<List<SignalProtocolAddress>>> futures = new ArrayList<>();
        for (int i = 0; i < missing.size(); i += batchSize) {
            List<String> chunk = missing.subList(i, Math.min(i + batchSize, missing.size()));
            String iqId = newIqId();
            BinaryNode q = PreKeyBundleFetcher.buildFetchStanza(iqId, chunk);
            futures.add(sendIqAsync(q).thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("Pre-key fetch failed: " + resp);
                }
                var bundles = PreKeyBundleFetcher.parseResponse(resp);
                return SessionBootstrap.installAll(protocolStore, creds, bundles);
            }));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0]))
            .thenApply(v -> {
                List<SignalProtocolAddress> result = new ArrayList<>();
                for (var f : futures) {
                    result.addAll(f.join());
                }
                return result;
            });
    }

    public CompletableFuture<Void> setDisappearingTimer(String chatJid, int timerSeconds) {
        if (chatJid == null) return CompletableFuture.completedFuture(null);
        setChatEphemeralTimer(chatJid, timerSeconds);
        if (chatJid.endsWith("@g.us")) {
            String iqId = newIqId();
            BinaryNode content = timerSeconds <= 0
                ? new BinaryNode("not_ephemeral", Map.of(), null)
                : new BinaryNode("ephemeral", Map.of("expiration", String.valueOf(timerSeconds)), null);
            BinaryNode iq = new BinaryNode("iq",
                Map.of("to", chatJid, "type", "set", "xmlns", "w:g2", "id", iqId),
                List.of(content));
            return sendIqAsync(iq).thenApply(res -> null);
        } else {
            Wa.Message msg = Wa.Message.newBuilder()
                .setProtocolMessage(Wa.Message.ProtocolMessage.newBuilder()
                    .setType(Wa.Message.ProtocolMessage.Type.EPHEMERAL_SETTING)
                    .setEphemeralExpiration(timerSeconds)
                    .setEphemeralSettingTimestamp(System.currentTimeMillis() / 1000L))
                .build();
            return sendMessage(chatJid, msg).thenApply(res -> null);
        }
    }

    public CompletableFuture<String>
            sendGroupText(String groupJid, String text) {
        return sendGroupMessage(groupJid, MessageEncoder.text(text));
    }

    public CompletableFuture<String>
            sendGroupMessage(String groupJid, Wa.Message msg) {
        return sendGroupMessage(groupJid, msg, List.of());
    }

    CompletableFuture<String> sendGroupMessage(
            String groupJid, Wa.Message msg, List<BinaryNode> extraNodes) {
        return sendGroupMessage(groupJid, msg, extraNodes, Map.of());
    }

    CompletableFuture<String> sendGroupMessage(
            String groupJid, Wa.Message msg, List<BinaryNode> extraNodes,
            Map<String, String> extraAttrs) {
        final Wa.Message outboundMsg = prepareOutbound(groupJid,
            wrapEphemeralIfNeeded(groupJid, msg));
        GroupListQuery.GroupInfo cached = groupCache.get(groupJid);
        CompletableFuture<GroupListQuery.GroupInfo> targetFuture =
            cached != null
                ? CompletableFuture.completedFuture(cached)
                : queryGroupInfo(groupJid);

        return targetFuture.thenCompose(target -> {
            if (target == null) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("not a member of group: " + groupJid));
            }
            LinkedHashSet<String> bareUsers = new LinkedHashSet<>();
            for (String pj : target.participantJids()) {
                Jid j = Jid.parse(pj);
                if (j == null) continue;
                bareUsers.add(j.user() + "@" + j.server());
            }
            if (bareUsers.isEmpty()) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("group has no participants"));
            }
            return queryDevices(bareUsers).thenCompose(devicesMap -> {
                List<String> allDeviceJids = new ArrayList<>();
                for (var entry : devicesMap.entrySet()) {
                    Jid base = Jid.parse(entry.getKey());
                    if (base == null) continue;
                    for (var d : entry.getValue()) {
                        allDeviceJids.add(d.asJid(base.user(), base.server()).asString());
                    }
                }
                return fetchBundlesAndInstallSessions(allDeviceJids).thenApply(addresses -> {
                    String msgId = generateMessageId();
                    messageSendLock.lock();
                    try {
                        List<BinaryNode> extras = new ArrayList<>(extraNodes);
                        if (sendReportingTokens
                                && ReportingToken.eligible(outboundMsg)) {
                            BinaryNode reporting = ReportingToken.node(
                                outboundMsg, msgId,
                                reportingSenderJid(groupJid), groupJid);
                            if (reporting != null) extras.add(reporting);
                        }
                        GroupSender.Result result =
                            GroupSender.buildStanza(
                                protocolStore, senderKeyStore, creds, msgId,
                                groupJid, allDeviceJids, outboundMsg, extras,
                                extraAttrs);
                        if (result.phash() != null && !result.phash().isEmpty()) {
                            groupPhashMap.put(groupJid, result.phash());
                        }
                        send(result.stanza());
                        sentMessageCache.put(groupJid, msgId, outboundMsg);
                        if (!result.failedSkdmRecipients().isEmpty()) {
                            LOG.warn("Group message {} SKDM could not be encrypted for "
                                    + "{} device(s) {}; they can recover via retry receipt",
                                msgId, result.failedSkdmRecipients().size(),
                                result.failedSkdmRecipients());
                        }
                        messageSecrets.captureOwn(groupJid, ownJids(), msgId,
                            outboundMsg, System.currentTimeMillis() / 1000L);
                        LOG.info("Sent group message id={} to={} ({} participant device(s), SKDM to {}, phash={})",
                            msgId, groupJid, allDeviceJids.size(), result.skdmRecipients(), result.phash());
                        return msgId;
                    } finally {
                        messageSendLock.unlock();
                    }
                });
            });
        });
    }

    public CompletableFuture<String> sendNewsletterMessage(
            String newsletterJid, Wa.Message msg) {
        return sendNewsletterMessage(newsletterJid, msg, null);
    }

    public CompletableFuture<String> sendNewsletterMessage(
            String newsletterJid, Wa.Message msg, String mediaHandle) {
        String msgId = generateMessageId();
        send(NewsletterStanzas.messageNode(newsletterJid, msgId, msg, mediaHandle));
        LOG.info("Sent newsletter message id={} to={}", msgId, newsletterJid);
        return CompletableFuture.completedFuture(msgId);
    }

    /** Edits an existing newsletter post. Poll creations cannot be edited. */
    public CompletableFuture<String> editNewsletterMessage(
            String newsletterJid, String originalMsgId, Wa.Message msg) {
        send(NewsletterStanzas.editNode(newsletterJid, originalMsgId, msg));
        return CompletableFuture.completedFuture(originalMsgId);
    }

    /** Admin-revokes (deletes) a newsletter post. */
    public CompletableFuture<String> revokeNewsletterMessage(
            String newsletterJid, String originalMsgId) {
        send(NewsletterStanzas.revokeNode(newsletterJid, originalMsgId));
        return CompletableFuture.completedFuture(originalMsgId);
    }

    /** Publishes a poll to a newsletter channel. */
    public CompletableFuture<String> sendNewsletterPoll(
            String newsletterJid, String name, List<String> options, int selectableCount) {
        return sendNewsletterMessage(newsletterJid,
            MessageEncoder.pollMessage(name, options, selectableCount));
    }

    /** Votes on a newsletter poll by option names (hashed on the wire). */
    public CompletableFuture<String> voteNewsletterPoll(
            String newsletterJid, long parentServerId, List<String> selectedOptions) {
        String msgId = generateMessageId();
        send(NewsletterStanzas.pollVoteNode(newsletterJid, msgId, parentServerId,
            NewsletterStanzas.voteHashes(selectedOptions)));
        return CompletableFuture.completedFuture(msgId);
    }

    /** Votes on a newsletter poll with raw option vote hashes. */
    public CompletableFuture<String> voteNewsletterPollHashes(
            String newsletterJid, long parentServerId, List<byte[]> voteHashes) {
        String msgId = generateMessageId();
        send(NewsletterStanzas.pollVoteNode(newsletterJid, msgId, parentServerId, voteHashes));
        return CompletableFuture.completedFuture(msgId);
    }

    /**
     * Uploads plaintext media to the newsletter MMS endpoint and publishes it.
     * Channel media is never Signal-encrypted and carries no media key.
     *
     * @param mediaKind image, video, gif, audio, ptt, ptv, document, or sticker
     */
    public CompletableFuture<String> sendNewsletterMedia(
            String newsletterJid, byte[] bytes, String mediaKind, String mimetype,
            String caption) {
        return refreshMediaConn().thenCompose(mc -> {
            MediaUploader.Result up;
            try {
                up = MediaUploader.uploadNewsletterPlaintext(mc, bytes, mediaKind, mimetype);
            } catch (Exception e) {
                return CompletableFuture.failedFuture(e);
            }
            Wa.Message msg = switch (mediaKind) {
                case "image" -> {
                    Wa.Message base = MessageEncoder.imageMessage(up.url(), up.directPath(),
                        null, up.fileSha256(), null, bytes.length, mimetype, caption);
                    var image = base.getImageMessage().toBuilder();
                    if (up.thumbnailDirectPath() != null) {
                        image.setThumbnailDirectPath(up.thumbnailDirectPath());
                    }
                    yield Wa.Message.newBuilder().setImageMessage(image).build();
                }
                case "video", "gif", "ptv" -> {
                    Wa.Message base = MessageEncoder.videoMessage(up.url(), up.directPath(),
                        null, up.fileSha256(), null, bytes.length, mimetype, caption, 0, 0, 0);
                    var video = base.getVideoMessage().toBuilder();
                    if (up.metadataUrl() != null) video.setMetadataUrl(up.metadataUrl());
                    if (up.thumbnailDirectPath() != null) {
                        video.setThumbnailDirectPath(up.thumbnailDirectPath());
                    }
                    if ("gif".equals(mediaKind)) video.setGifPlayback(true);
                    yield "ptv".equals(mediaKind)
                        ? Wa.Message.newBuilder().setPtvMessage(video).build()
                        : Wa.Message.newBuilder().setVideoMessage(video).build();
                }
                case "audio", "ptt" -> MessageEncoder.audioMessage(up.url(), up.directPath(),
                    null, up.fileSha256(), null, bytes.length, mimetype, 0, "ptt".equals(mediaKind));
                case "document" -> MessageEncoder.documentMessage(up.url(), up.directPath(),
                    null, up.fileSha256(), null, bytes.length, mimetype, caption, null);
                case "sticker" -> MessageEncoder.stickerMessage(up.url(), up.directPath(),
                    null, up.fileSha256(), null, bytes.length, false);
                default -> throw new IllegalArgumentException(
                    "unsupported newsletter media kind: " + mediaKind);
            };
            return sendNewsletterMessage(newsletterJid, msg, up.handle());
        });
    }

    public CompletableFuture<String> sendReaction(
            String chatJid,
            String targetMsgId,
            String targetParticipant,
            boolean fromMe,
            String emoji) {
        long ts = System.currentTimeMillis();
        String participant = targetParticipant;
        if (chatJid.endsWith("@g.us") && participant != null
                && !participant.endsWith("@lid")) {
            // Other people's messages in LID-addressed groups are keyed
            // by author LID. Own messages omit participant entirely
            // (handled in MessageEncoder.reaction).
            participant = identityManager.lidForPn(participant).orElse(participant);
        }
        Wa.Message msg = MessageEncoder.reaction(
            chatJid, targetMsgId, participant, fromMe, emoji, ts);
        if (chatJid.endsWith("@g.us")) {
            return sendGroupMessage(chatJid, msg);
        }
        return sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendReaction(
            MessageReceiver.Decoded target, String emoji) {
        String chatJid = target.groupJid() != null ? target.groupJid() : target.senderJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        Jid myJid = Jid.parse(creds.meJid);
        Jid senderJid = Jid.parse(target.senderJid());
        boolean fromMe = myJid != null && senderJid != null && myJid.user().equals(senderJid.user());
        String targetParticipant = target.groupJid() != null ? target.senderJid() : null;
        return sendReaction(chatJid, target.msgId(), targetParticipant, fromMe, emoji);
    }

    public CompletableFuture<String> sendReply(
            String chatJid,
            String text,
            String quotedMsgId,
            String quotedSender,
            String quotedText) {
        Wa.Message msg = MessageEncoder.reply(
            text, quotedMsgId, quotedSender, quotedText);
        if (chatJid.endsWith("@g.us")) {
            return sendGroupMessage(chatJid, msg);
        }
        return sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendReply(
            MessageReceiver.Decoded target, String text) {
        String chatJid = target.groupJid() != null ? target.groupJid() : target.senderJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        String quotedSender = target.groupJid() != null ? target.senderJid() : null;
        String quotedText = target.text() != null ? target.text() : "";
        return sendReply(chatJid, text, target.msgId(), quotedSender, quotedText);
    }

    public CompletableFuture<String> sendListMessage(
            String chatJid,
            String title,
            String body,
            String footer,
            String buttonText,
            List<MessageEncoder.ListSection> sections) {
        // Button list as native-flow single_select everywhere: the
        // legacy listMessage proto does not render on the phone apps in
        // private chats and is rejected by the server in groups.
        Wa.Message msg = MessageEncoder.buttonListMessage(
            title, body, footer, buttonText, sections);
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
    }

    public CompletableFuture<String> sendCtaButtons(
            String chatJid,
            String body,
            String footer,
            List<MessageEncoder.CtaButton> buttons) {
        Wa.Message msg = MessageEncoder.interactiveCtaButtons(body, footer, buttons);
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
    }

    public CompletableFuture<String> sendGalaxyMessage(
            String chatJid,
            String body,
            String footer,
            InteractiveMessages.GalaxyFlow flow) {
        Wa.Message msg = InteractiveMessages.galaxyMessage(body, footer, flow);
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
    }

    public CompletableFuture<String> sendGalaxyMessage(
            String chatJid,
            String body,
            String footer,
            InteractiveMessages.GalaxyFlow flow,
            byte[] headerImageBytes,
            String mimetype) {
        if (headerImageBytes == null || headerImageBytes.length == 0) {
            return sendGalaxyMessage(chatJid, body, footer, flow);
        }
        return encryptAndUpload(headerImageBytes, MediaCrypto.MediaType.IMAGE)
            .thenCompose(u -> {
                Wa.Message inner = MessageEncoder.imageMessage(
                    u.upload().url(), u.upload().directPath(), u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    headerImageBytes.length,
                    mimetype == null || mimetype.isBlank() ? "image/jpeg" : mimetype,
                    null);
                Wa.Message msg = InteractiveMessages.galaxyMessage(
                    body, footer, flow, inner.getImageMessage());
                return chatJid.endsWith("@g.us")
                    ? sendGroupMessage(chatJid, msg)
                    : sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
            });
    }

    public record CarouselCardInput(
        String title,
        String caption,
        byte[] mediaBytes,
        String mimetype,
        String footer,
        List<MessageEncoder.CtaButton> buttons
    ) {}

    public CompletableFuture<String> sendCarousel(
            String chatJid,
            String body,
            String footer,
            List<CarouselCardInput> inputs) {
        return sendCarousel(chatJid, body, footer, inputs, null);
    }

    public CompletableFuture<String> sendCarousel(
            String chatJid,
            String body,
            String footer,
            List<CarouselCardInput> inputs,
            Wa.ContextInfo quoted) {
        List<CompletableFuture<MessageEncoder.CarouselCard>> futures =
            new ArrayList<>();
        for (CarouselCardInput in : inputs) {
            boolean isVideo = in.mimetype() != null && in.mimetype().startsWith("video/");
            MediaCrypto.MediaType type = isVideo
                ? MediaCrypto.MediaType.VIDEO
                : MediaCrypto.MediaType.IMAGE;
            futures.add(encryptAndUpload(in.mediaBytes(), type).thenApply(u -> {
                if (isVideo) {
                    Wa.Message inner = MessageEncoder.videoMessage(
                        u.upload().url(), u.upload().directPath(),
                        u.mediaKey(),
                        u.enc().fileSha256(), u.enc().fileEncSha256(),
                        in.mediaBytes().length, in.mimetype(),
                        in.caption(), 0, 0, 0);
                    return new MessageEncoder.CarouselCard(
                        in.title(), in.caption(), null, inner.getVideoMessage(),
                        in.footer(), in.buttons());
                }
                Wa.Message inner = MessageEncoder.imageMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    in.mediaBytes().length, in.mimetype(), in.caption());
                return new MessageEncoder.CarouselCard(
                    in.title(), in.caption(), inner.getImageMessage(), null,
                    in.footer(), in.buttons());
            }));
        }
        CompletableFuture<Void> all = CompletableFuture
            .allOf(futures.toArray(new CompletableFuture<?>[0]));
        return all.thenCompose(v -> {
            List<MessageEncoder.CarouselCard> cards = new ArrayList<>();
            for (var f : futures) cards.add(f.join());
            Wa.Message msg = MessageEncoder.interactiveCarousel(body, footer, cards);
            if (quoted != null) {
                msg = msg.toBuilder()
                    .setInteractiveMessage(msg.getInteractiveMessage().toBuilder().setContextInfo(quoted))
                    .build();
            }
            return sendBuiltMessage(chatJid, msg);
        });
    }

    public CompletableFuture<String> sendButtonsMessage(
            String chatJid,
            String body,
            String footer,
            List<MessageEncoder.QuickReplyButton> buttons) {
        // Native-flow quick replies: the legacy buttonsMessage proto is
        // dropped by current WhatsApp clients in private chats.
        Wa.Message msg = MessageEncoder.replyButtonsMessage(body, footer, buttons);
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, MessageEncoder.viewOnce(msg));
    }

    public CompletableFuture<String> sendEdit(
            String chatJid,
            String targetMsgId,
            String newText) {
        Wa.Message inner = MessageEncoder.text(newText);
        Wa.Message msg = MessageEncoder.edit(
            chatJid, targetMsgId, inner, System.currentTimeMillis());
        if (chatJid.endsWith("@g.us")) {
            return sendGroupMessage(chatJid, msg);
        }
        return sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendEdit(
            MessageReceiver.Decoded target, String newText) {
        String chatJid = target.groupJid() != null ? target.groupJid() : target.senderJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        return sendEdit(chatJid, target.msgId(), newText);
    }

    public CompletableFuture<byte[]> downloadMedia(
            String url,
            String directPath,
            byte[] mediaKey,
            byte[] fileEncSha256,
            MediaCrypto.MediaType type) {
        if (url != null && !url.isEmpty()) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return MediaDownloader.downloadByUrl(url, mediaKey, fileEncSha256, type);
                } catch (IOException | InterruptedException e) {
                    throw new CompletionException(e);
                }
            });
        }
        if (directPath == null || directPath.isEmpty()) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("both url and directPath are empty"));
        }
        return refreshMediaConn().thenCompose(mc ->
            CompletableFuture.supplyAsync(() -> {
                try {
                    return MediaDownloader.downloadByDirectPath(
                        mc, directPath, mediaKey, fileEncSha256, type);
                } catch (IOException | InterruptedException e) {
                    throw new CompletionException(e);
                }
            }));
    }

    private record MediaUpload(
        byte[] mediaKey,
        MediaCrypto.EncryptedMedia enc,
        MediaUploader.Result upload
    ) {}

    private CompletableFuture<MediaUpload> encryptAndUpload(
            byte[] bytes,
            MediaCrypto.MediaType type) {
        return encryptAndUpload(bytes, type, Bytes.random(32));
    }

    private CompletableFuture<MediaUpload> encryptAndUpload(
            byte[] bytes,
            MediaCrypto.MediaType type,
            byte[] mediaKey) {
        MediaCrypto.EncryptedMedia enc =
            MediaCrypto.encrypt(bytes, mediaKey, type);
        return refreshMediaConn().thenCompose(mc -> {
            try {
                MediaUploader.Result up =
                    MediaUploader.upload(mc, enc, type);
                return CompletableFuture.completedFuture(
                    new MediaUpload(mediaKey, enc, up));
            } catch (IOException | InterruptedException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private CompletableFuture<String> sendBuiltMessage(
            String chatJid, Wa.Message msg) {
        if (chatJid.endsWith("@newsletter")) {
            return sendNewsletterMessage(chatJid, msg);
        }
        return chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
    }

    public CompletableFuture<String> sendImage(
            String chatJid,
            byte[] imageBytes,
            String mimetype,
            String caption) {
        if (chatJid.endsWith("@newsletter")) {
            return sendNewsletterMedia(chatJid, imageBytes, "image", mimetype, caption);
        }
        return encryptAndUpload(imageBytes, MediaCrypto.MediaType.IMAGE)
            .thenCompose(u -> sendBuiltMessage(chatJid,
                MessageEncoder.imageMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    imageBytes.length, mimetype, caption)));
    }

    public CompletableFuture<String> sendImageViewOnce(
            String chatJid, byte[] imageBytes, String mimetype, String caption) {
        return encryptAndUpload(imageBytes, MediaCrypto.MediaType.IMAGE)
            .thenCompose(u -> {
                Wa.Message inner = MessageEncoder.imageMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    imageBytes.length, mimetype, caption);
                return sendBuiltMessage(chatJid, MessageEncoder.viewOnceWrap(inner));
            });
    }

    public CompletableFuture<String> sendVideoViewOnce(
            String chatJid, byte[] videoBytes, String mimetype, String caption,
            int seconds, int width, int height) {
        if (chatJid.endsWith("@newsletter")) {
            return sendNewsletterMedia(chatJid, videoBytes, "video", mimetype, caption);
        }
        return encryptAndUpload(videoBytes, MediaCrypto.MediaType.VIDEO)
            .thenCompose(u -> {
                Wa.Message inner = MessageEncoder.videoMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    videoBytes.length, mimetype, caption, seconds, width, height);
                return sendBuiltMessage(chatJid, MessageEncoder.viewOnceWrap(inner));
            });
    }

    public CompletableFuture<String> sendAudioViewOnce(
            String chatJid, byte[] audioBytes, String mimetype, int seconds, boolean ptt) {
        return encryptAndUpload(audioBytes, MediaCrypto.MediaType.AUDIO)
            .thenCompose(u -> {
                Wa.Message inner = MessageEncoder.audioMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    audioBytes.length, mimetype, seconds, ptt);
                return sendBuiltMessage(chatJid, MessageEncoder.viewOnceExtensionWrap(inner));
            });
    }

    public CompletableFuture<String> sendVideo(
            String chatJid,
            byte[] videoBytes,
            String mimetype,
            String caption,
            int seconds,
            int width,
            int height) {
        return encryptAndUpload(videoBytes, MediaCrypto.MediaType.VIDEO)
            .thenCompose(u -> sendBuiltMessage(chatJid,
                MessageEncoder.videoMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    videoBytes.length, mimetype,
                    caption, seconds, width, height)));
    }

    public CompletableFuture<String> sendVideo(
            String chatJid, byte[] videoBytes, String mimetype, String caption,
            int seconds, int width, int height, boolean gifPlayback) {
        return encryptAndUpload(videoBytes, MediaCrypto.MediaType.VIDEO)
            .thenCompose(u -> sendBuiltMessage(chatJid,
                MessageEncoder.videoMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    videoBytes.length, mimetype,
                    caption, seconds, width, height, gifPlayback, false)));
    }

    public CompletableFuture<String> sendGif(
            String chatJid, byte[] videoBytes, String mimetype, String caption,
            int seconds, int width, int height) {
        return sendVideo(chatJid, videoBytes, mimetype, caption,
            seconds, width, height, true);
    }

    public CompletableFuture<String> sendGif(
            String chatJid, byte[] videoBytes, String caption) {
        return sendGif(chatJid, videoBytes, "video/mp4", caption, 0, 0, 0);
    }

    public CompletableFuture<String> sendPtv(
            String chatJid, byte[] videoBytes, String mimetype,
            int seconds, int width, int height) {
        if (chatJid.endsWith("@newsletter")) {
            return sendNewsletterMedia(chatJid, videoBytes, "ptv", mimetype, null);
        }
        return encryptAndUpload(videoBytes, MediaCrypto.MediaType.VIDEO)
            .thenCompose(u -> sendBuiltMessage(chatJid,
                MessageEncoder.videoMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    videoBytes.length, mimetype,
                    null, seconds, width, height, false, true)));
    }

    public CompletableFuture<String> sendPtv(
            String chatJid, byte[] videoBytes, int seconds) {
        return sendPtv(chatJid, videoBytes, "video/mp4", seconds, 0, 0);
    }

    public CompletableFuture<String> sendAudio(
            String chatJid,
            byte[] audioBytes,
            String mimetype,
            int seconds,
            boolean ptt) {
        return encryptAndUpload(audioBytes, MediaCrypto.MediaType.AUDIO)
            .thenCompose(u -> sendBuiltMessage(chatJid,
                MessageEncoder.audioMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    audioBytes.length, mimetype, seconds, ptt)));
    }

    public CompletableFuture<String> sendDocument(
            String chatJid,
            byte[] documentBytes,
            String mimetype,
            String fileName,
            String title) {
        if (chatJid.endsWith("@newsletter")) {
            return sendNewsletterMedia(chatJid, documentBytes, "document", mimetype, fileName);
        }
        return encryptAndUpload(documentBytes, MediaCrypto.MediaType.DOCUMENT)
            .thenCompose(u -> sendBuiltMessage(chatJid,
                MessageEncoder.documentMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    documentBytes.length, mimetype, fileName, title)));
    }

    public CompletableFuture<String> sendSticker(
            String chatJid,
            byte[] webpBytes,
            boolean isAnimated) {
        if (chatJid.endsWith("@newsletter")) {
            return sendNewsletterMedia(chatJid, webpBytes, "sticker", "image/webp", null);
        }
        return encryptAndUpload(webpBytes, MediaCrypto.MediaType.STICKER)
            .thenCompose(u -> sendBuiltMessage(chatJid,
                MessageEncoder.stickerMessage(
                    u.upload().url(), u.upload().directPath(),
                    u.mediaKey(),
                    u.enc().fileSha256(), u.enc().fileEncSha256(),
                    webpBytes.length, isAnimated)));
    }

    public CompletableFuture<String> sendSticker(
            String chatJid, byte[] webpBytes, boolean isAnimated,
            MediaMessages.StickerMetadata metadata) {
        final byte[] prepared;
        try {
            prepared = metadata == null ? webpBytes
                : MediaMessages.withStickerMetadata(webpBytes, metadata);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return sendSticker(chatJid, prepared, isAnimated);
    }

    public CompletableFuture<String> sendSticker(String chatJid, byte[] webpBytes) {
        return sendSticker(chatJid, webpBytes, false);
    }

    private String ownBareJid() {
        if (creds == null || creds.meJid == null) return null;
        Jid jid = Jid.parse(creds.meJid);
        return jid == null ? creds.meJid : jid.user() + "@" + jid.server();
    }

    private CompletableFuture<Wa.Message> uploadImageMessage(
            byte[] bytes, String mimetype, String caption) {
        return encryptAndUpload(bytes, MediaCrypto.MediaType.IMAGE)
            .thenApply(u -> MessageEncoder.imageMessage(
                u.upload().url(), u.upload().directPath(), u.mediaKey(),
                u.enc().fileSha256(), u.enc().fileEncSha256(),
                bytes.length, mimetype, caption));
    }

    private CompletableFuture<Wa.Message> uploadVideoMessage(
            byte[] bytes, String mimetype, String caption,
            int seconds, int width, int height) {
        return encryptAndUpload(bytes, MediaCrypto.MediaType.VIDEO)
            .thenApply(u -> MessageEncoder.videoMessage(
                u.upload().url(), u.upload().directPath(), u.mediaKey(),
                u.enc().fileSha256(), u.enc().fileEncSha256(),
                bytes.length, mimetype, caption, seconds, width, height));
    }

    /** Sends an album header followed by associated image/video children. */
    public CompletableFuture<List<String>> sendAlbum(
            String chatJid, List<MediaMessages.AlbumItem> items) {
        if (items == null || items.size() < 2) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("album requires at least two items"));
        }
        int images = (int) items.stream().filter(i -> !i.video()).count();
        int videos = items.size() - images;
        return sendBuiltMessage(chatJid, MediaMessages.album(images, videos))
            .thenCompose(parentId -> {
                CompletableFuture<List<String>> chain =
                    CompletableFuture.completedFuture(new ArrayList<>(List.of(parentId)));
                for (int i = 0; i < items.size(); i++) {
                    int index = i;
                    MediaMessages.AlbumItem item = items.get(i);
                    chain = chain.thenCompose(ids -> {
                        CompletableFuture<Wa.Message> uploaded = item.video()
                            ? uploadVideoMessage(item.bytes(), item.mimetype(),
                                item.caption(), item.seconds(), item.width(), item.height())
                            : uploadImageMessage(item.bytes(), item.mimetype(), item.caption());
                        return uploaded.thenCompose(child -> sendBuiltMessage(chatJid,
                            MediaMessages.associatedChild(child, chatJid, parentId,
                                ownBareJid(), true,
                                Wa.MessageAssociation.AssociationType.MEDIA_ALBUM, index)))
                            .thenApply(id -> { ids.add(id); return ids; });
                    });
                }
                return chain;
            });
    }

    /** Sends standard image first, then its HD dual-upload child. */
    public CompletableFuture<List<String>> sendImageHd(
            String chatJid, byte[] standardBytes, byte[] hdBytes,
            String mimetype, String caption) {
        return sendImage(chatJid, standardBytes, mimetype, caption)
            .thenCompose(parentId -> uploadImageMessage(hdBytes, mimetype, caption)
                .thenCompose(child -> sendBuiltMessage(chatJid,
                    MediaMessages.associatedChild(child, chatJid, parentId,
                        ownBareJid(), true,
                        Wa.MessageAssociation.AssociationType.HD_IMAGE_DUAL_UPLOAD, 0)))
                .thenApply(childId -> List.of(parentId, childId)));
    }

    /** Sends standard video first, then its HD dual-upload child. */
    public CompletableFuture<List<String>> sendVideoHd(
            String chatJid, byte[] standardBytes, byte[] hdBytes,
            String mimetype, String caption, int seconds, int width, int height) {
        return sendVideo(chatJid, standardBytes, mimetype, caption, seconds, width, height)
            .thenCompose(parentId -> uploadVideoMessage(
                    hdBytes, mimetype, caption, seconds, width, height)
                .thenCompose(child -> sendBuiltMessage(chatJid,
                    MediaMessages.associatedChild(child, chatJid, parentId,
                        ownBareJid(), true,
                        Wa.MessageAssociation.AssociationType.HD_VIDEO_DUAL_UPLOAD, 0)))
                .thenApply(childId -> List.of(parentId, childId)));
    }

    /** Sends a sticker with an embedded Ogg Opus or MP4/M4A sound clip. */
    public CompletableFuture<String> sendStickerWithSound(
            String chatJid, byte[] webpBytes, boolean animated,
            byte[] soundBytes, String soundMimetype, int soundSeconds) {
        if (chatJid.endsWith("@newsletter") || chatJid.endsWith("@bot")
                || StatusMessages.STATUS_BROADCAST_JID.equals(chatJid)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "sticker sound is not accepted in channels, status, or bots"));
        }
        boolean oggOpus = soundBytes != null && soundBytes.length > 35
            && soundBytes[0] == 'O' && soundBytes[1] == 'g'
            && soundBytes[2] == 'g' && soundBytes[3] == 'S'
            && new String(soundBytes, 28, 8, StandardCharsets.US_ASCII)
                .startsWith("OpusHead");
        boolean mp4 = soundBytes != null && soundBytes.length > 8
            && soundBytes[4] == 'f' && soundBytes[5] == 't'
            && soundBytes[6] == 'y' && soundBytes[7] == 'p';
        if (soundBytes == null || soundBytes.length == 0
                || soundBytes.length > 1_000_000 || soundSeconds > 30
                || (!oggOpus && !mp4)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "sticker sound must be at most 1 MB and 30 seconds"));
        }
        return encryptAndUpload(webpBytes, MediaCrypto.MediaType.STICKER)
            .thenCompose(stickerUpload -> encryptAndUpload(
                    soundBytes, MediaCrypto.MediaType.AUDIO)
                .thenCompose(soundUpload -> {
                    Wa.Message sticker = MessageEncoder.stickerMessage(
                        stickerUpload.upload().url(), stickerUpload.upload().directPath(),
                        stickerUpload.mediaKey(), stickerUpload.enc().fileSha256(),
                        stickerUpload.enc().fileEncSha256(), webpBytes.length, animated);
                    Wa.Message audio = MessageEncoder.audioMessage(
                        soundUpload.upload().url(), soundUpload.upload().directPath(),
                        soundUpload.mediaKey(), soundUpload.enc().fileSha256(),
                        soundUpload.enc().fileEncSha256(), soundBytes.length,
                        soundMimetype, soundSeconds, false);
                    return sendBuiltMessage(chatJid,
                        MediaMessages.stickerWithSound(sticker, audio));
                }));
    }

    /** Zips, encrypts, uploads, and sends a complete sticker pack. */
    public CompletableFuture<String> sendStickerPack(
            String chatJid, MediaMessages.StickerPack pack) {
        if (chatJid.endsWith("@newsletter")) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "channels do not accept sticker packs"));
        }
        byte[] archive;
        try {
            archive = MediaMessages.stickerPackArchive(pack);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
        String packId = pack.packId() != null && !pack.packId().isBlank()
            ? pack.packId() : java.util.UUID.randomUUID().toString();
        return encryptAndUpload(archive, MediaCrypto.MediaType.STICKER_PACK)
            .thenCompose(archiveUpload -> encryptAndUpload(
                    pack.coverPng(), MediaCrypto.MediaType.STICKER_PACK_THUMBNAIL,
                    archiveUpload.mediaKey())
                .thenCompose(thumbUpload -> sendBuiltMessage(chatJid,
                    MediaMessages.stickerPackMessage(pack, packId,
                        archiveUpload.upload().url(), archiveUpload.upload().directPath(),
                        archiveUpload.mediaKey(), archiveUpload.enc().fileSha256(),
                        archiveUpload.enc().fileEncSha256(),
                        archiveUpload.enc().uploadBytes().length, archive.length,
                        thumbUpload.upload().directPath(), thumbUpload.enc().fileSha256(),
                        thumbUpload.enc().fileEncSha256(), 96, 96))));
    }

    /**
     * Downloads media and, on CDN 404/410, automatically requests a
     * re-upload, waits for the encrypted notification, and retries once
     * with the fresh direct path.
     */
    public CompletableFuture<byte[]> downloadMediaWithRetry(
            MessageReceiver.Decoded target) {
        return downloadMediaWithRetry(target, java.time.Duration.ofSeconds(30));
    }

    public CompletableFuture<byte[]> downloadMediaWithRetry(
            MessageReceiver.Decoded target, java.time.Duration timeout) {
        MediaDownloader.MediaReference ref =
            MediaDownloader.referenceOf(target.message());
        if (ref == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("message has no downloadable media"));
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                return MediaDownloader.downloadStrict(ref, null);
            } catch (MediaDownloader.ExpiredMediaException expired) {
                return null;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }).thenCompose(bytes -> {
            if (bytes != null) return CompletableFuture.completedFuture(bytes);
            CompletableFuture<Wa.MediaRetryNotification> pending =
                new CompletableFuture<>();
            pendingMediaRetries.put(target.msgId(), pending);
            pendingMediaRetryKeys.put(target.msgId(), ref.mediaKey());
            return sendMediaRetryReceipt(target, ref.mediaKey())
                .thenCompose(v -> pending.orTimeout(
                    timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS))
                .thenCompose(notification -> {
                    if (notification.getResult()
                            != Wa.MediaRetryNotification.ResultType.SUCCESS
                            || notification.getDirectPath().isBlank()) {
                        return CompletableFuture.failedFuture(new IllegalStateException(
                            "media re-upload failed: " + notification.getResult()));
                    }
                    return CompletableFuture.supplyAsync(() -> {
                        try {
                            return MediaDownloader.downloadStrict(
                                ref, notification.getDirectPath());
                        } catch (Exception e) {
                            throw new CompletionException(e);
                        }
                    });
                })
                .whenComplete((result, error) -> {
                    pendingMediaRetries.remove(target.msgId());
                    pendingMediaRetryKeys.remove(target.msgId());
                });
        });
    }

    private void handleMediaRetryNotification(BinaryNode receipt) {
        String msgId = receipt.attr("id");
        BinaryNode error = receipt.child("error");
        if (msgId != null && error != null) {
            CompletableFuture<Wa.MediaRetryNotification> pending =
                pendingMediaRetries.remove(msgId);
            pendingMediaRetryKeys.remove(msgId);
            if (pending != null) {
                pending.completeExceptionally(new IllegalStateException(
                    "media re-upload unavailable, error " + error.attr("code")));
            }
            return;
        }
        BinaryNode encrypt = receipt.child("encrypt");
        if (msgId == null || encrypt == null) return;
        BinaryNode encP = encrypt.child("enc_p");
        BinaryNode encIv = encrypt.child("enc_iv");
        byte[] mediaKey = pendingMediaRetryKeys.get(msgId);
        if (encP == null || encIv == null || mediaKey == null) return;
        try {
            Wa.MediaRetryNotification notification =
                decryptMediaRetryNotification(
                    encP.bytesContent(), encIv.bytesContent(), msgId, mediaKey);
            if (!msgId.equals(notification.getStanzaId())) {
                throw new IllegalStateException("media retry stanza id mismatch");
            }
            CompletableFuture<Wa.MediaRetryNotification> pending =
                pendingMediaRetries.remove(msgId);
            pendingMediaRetryKeys.remove(msgId);
            if (pending != null) pending.complete(notification);
            try { listener.onMediaRetry(notification); }
            catch (Throwable t) { LOG.warn("Failed to dispatch onMediaRetry", t); }
        } catch (Throwable t) {
            LOG.warn("Failed to decrypt media retry notification {}", msgId, t);
        }
    }

    public CompletableFuture<Void> deleteMedia(
            String directPath, byte[] encFileHash, MediaCrypto.MediaType type) {
        return refreshMediaConn().thenAcceptAsync(conn -> {
            try {
                MediaUploader.delete(conn, directPath, encFileHash, type);
            } catch (Exception e) {
                LOG.warn("Failed deleting media: {}", e.toString());
            }
        });
    }

    public CompletableFuture<String> sendRevoke(
            String chatJid,
            String targetMsgId,
            String targetParticipant,
            boolean fromMe) {
        Wa.Message msg = MessageEncoder.revoke(
            chatJid, targetMsgId, targetParticipant, fromMe);
        CompletableFuture<String> sent = chatJid.endsWith("@g.us")
            ? sendGroupMessage(chatJid, msg)
            : sendDmMessage(chatJid, msg);
        return sent.thenApply(id -> {
            messageSecrets.deleteMessage(chatJid, targetMsgId);
            return id;
        });
    }

    public CompletableFuture<String> sendRevoke(
            MessageReceiver.Decoded target) {
        if (target.isPersonalStatus()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "deleting a personal status needs the original audience: use deleteStatus(msgId, audienceJids)"));
        }
        if (target.isGroupStatus() && target.groupJid() != null) {
            boolean own = isOwnSender(target.senderJid());
            return deleteGroupStatus(target.groupJid(), target.msgId(),
                target.senderJid(), own);
        }
        String chatJid = target.groupJid() != null ? target.groupJid() : target.senderJid();
        if (!chatJid.endsWith("@g.us")) {
            Jid j = Jid.parse(chatJid);
            if (j != null) chatJid = j.user() + "@" + j.server();
        }
        Jid myJid = Jid.parse(creds.meJid);
        Jid senderJid = Jid.parse(target.senderJid());
        boolean fromMe = myJid != null && senderJid != null && myJid.user().equals(senderJid.user());
        String targetParticipant = target.groupJid() != null ? target.senderJid() : null;
        return sendRevoke(chatJid, target.msgId(), targetParticipant, fromMe);
    }

    private volatile MediaConn mediaConnCache;
    private final Object mediaConnLock = new Object();

    public CompletableFuture<MediaConn> refreshMediaConn() {
        synchronized (mediaConnLock) {
            MediaConn cached = mediaConnCache;
            if (cached != null && !cached.isExpired(Instant.now())) {
                return CompletableFuture.completedFuture(cached);
            }
        }
        String iqId = newIqId();
        BinaryNode iq = MediaConn.buildQuery(iqId);
        LOG.debug("Sent mediaConn IQ id={}", iqId);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                LOG.warn("mediaConn IQ rejected: {}", resp);
                throw new IllegalStateException("mediaConn IQ rejected");
            }
            MediaConn fresh = MediaConn.parseResponse(resp);
            if (fresh == null) {
                throw new IllegalStateException("malformed mediaConn response: " + resp);
            }
            synchronized (mediaConnLock) {
                mediaConnCache = fresh;
            }
            LOG.debug("Got mediaConn: {} host(s), ttl={}s", fresh.hosts().size(), fresh.ttlSeconds());
            return fresh;
        });
    }

    public CompletableFuture<String> createGroup(
            String name, List<String> participantBareJids) {
        String iqId = newIqId();
        String createKey = newIqId().toUpperCase();
        BinaryNode iq = GroupAction.buildCreate(
            iqId, name, participantBareJids, createKey);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("createGroup rejected: " + resp);
            }
            BinaryNode group = resp.child("group");
            if (group == null) throw new IllegalStateException("createGroup response missing <group>: " + resp);
            String jid = group.attr("id");
            if (jid != null && !jid.contains("@")) jid = jid + "@" + Jid.SERVER_GROUP;
            return jid;
        });
    }

    /**
     * Creates a WhatsApp Community (parent group). The server creates the
     * linked announcement subgroup automatically; fetch it with
     * {@link #getAnnouncementGroup(String)}.
     *
     * @return CompletableFuture resolving to the community JID
     */
    public CompletableFuture<String> createCommunity(String subject, String description) {
        return createCommunity(subject, CommunityStanzas.CreateOptions.defaults(description));
    }

    public CompletableFuture<String> createCommunity(
            String subject, CommunityStanzas.CreateOptions options) {
        String createKey = newIqId().toUpperCase();
        BinaryNode iq = CommunityStanzas.createCommunityIq(
            newIqId(), subject, createKey, newIqId().toUpperCase(), options);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("createCommunity rejected: " + resp);
            }
            String jid = CommunityStanzas.parseCreatedGroupJid(resp);
            if (jid == null) {
                throw new IllegalStateException(
                    "createCommunity response missing <group>: " + resp);
            }
            return jid;
        });
    }

    /**
     * Creates a subgroup already linked to a community. A hidden subgroup is
     * not listed to community members who are not in it; visibility is fixed
     * at creation and can only change by unlinking and re-linking.
     *
     * @return CompletableFuture resolving to the subgroup JID
     */
    public CompletableFuture<String> createCommunityGroup(
            String subject, List<String> participantBareJids,
            String communityJid, boolean hidden) {
        BinaryNode iq = CommunityStanzas.createSubGroupIq(
            newIqId(), subject, participantBareJids, communityJid, hidden,
            newIqId().toUpperCase());
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("createCommunityGroup rejected: " + resp);
            }
            String jid = CommunityStanzas.parseCreatedGroupJid(resp);
            if (jid == null) {
                throw new IllegalStateException(
                    "createCommunityGroup response missing <group>: " + resp);
            }
            return jid;
        });
    }

    public CompletableFuture<String> createCommunityGroup(
            String subject, List<String> participantBareJids, String communityJid) {
        return createCommunityGroup(subject, participantBareJids, communityJid, false);
    }

    public CompletableFuture<Void> leaveGroup(String groupJid) {
        String iqId = newIqId();
        BinaryNode iq = GroupAction.buildLeave(iqId, groupJid);
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("leaveGroup rejected: " + resp);
            }
        });
    }

    public CompletableFuture<Void> updateGroupParticipants(
            String groupJid,
            GroupAction.ParticipantChange action,
            List<String> participantBareJids) {
        String iqId = newIqId();
        BinaryNode iq = GroupAction.buildParticipantChange(
            iqId, groupJid, action, participantBareJids);
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException(action + " rejected: " + resp);
            }
        });
    }

    public CompletableFuture<Void> setGroupSubject(String groupJid, String name) {
        String iqId = newIqId();
        BinaryNode iq = GroupAction.buildSetSubject(iqId, groupJid, name);
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("setGroupSubject rejected: " + resp);
            }
        });
    }

    public CompletableFuture<Void> setGroupDescription(
            String groupJid, String body, String previousId) {
        String iqId = newIqId();
        String newId = newIqId().toUpperCase();
        BinaryNode iq = GroupAction.buildSetDescription(
            iqId, groupJid, body, previousId, newId);
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("setGroupDescription rejected: " + resp);
            }
        });
    }

    public CompletableFuture<String> getGroupInviteLink(String groupJid, boolean reset) {
        String iqId = newIqId();
        BinaryNode iq = GroupAction.buildInviteLink(iqId, groupJid, reset);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("getGroupInviteLink rejected: " + resp);
            }
            BinaryNode invite = resp.child("invite");
            if (invite == null || invite.attr("code") == null) {
                throw new IllegalStateException("No invite code found in response: " + resp);
            }
            return "https://chat.whatsapp.com/" + invite.attr("code");
        });
    }

    public CompletableFuture<String> getGroupInviteLink(String groupJid) {
        return getGroupInviteLink(groupJid, false);
    }

    public CompletableFuture<String> revokeGroupInviteLink(String groupJid) {
        return getGroupInviteLink(groupJid, true);
    }

    public CompletableFuture<BinaryNode> getGroupInfoFromLink(String code) {
        String cleanCode = cleanInviteCode(code);
        String iqId = newIqId();
        BinaryNode iq = GroupAction.buildLinkInfo(iqId, cleanCode);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("getGroupInfoFromLink rejected: " + resp);
            }
            return resp.child("group");
        });
    }

    public CompletableFuture<String> joinGroupWithLink(String code) {
        String cleanCode = cleanInviteCode(code);
        String iqId = newIqId();
        BinaryNode iq = GroupAction.buildJoinWithLink(iqId, cleanCode);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("joinGroupWithLink rejected: " + resp);
            }
            BinaryNode req = resp.child("membership_approval_request");
            if (req != null && req.attr("jid") != null) {
                return req.attr("jid");
            }
            BinaryNode group = resp.child("group");
            if (group != null && group.attr("jid") != null) {
                return group.attr("jid");
            }
            throw new IllegalStateException("Neither group nor approval request returned in response: " + resp);
        });
    }

    public CompletableFuture<Void> setGroupLocked(String groupJid, boolean locked) {
        String iqId = newIqId();
        BinaryNode iq = GroupAction.buildSetLocked(iqId, groupJid, locked);
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("setGroupLocked rejected: " + resp);
            }
        });
    }

    public CompletableFuture<Void> setGroupAnnounce(String groupJid, boolean announce) {
        String iqId = newIqId();
        BinaryNode iq = GroupAction.buildSetAnnounce(iqId, groupJid, announce);
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("setGroupAnnounce rejected: " + resp);
            }
        });
    }

    private static String cleanInviteCode(String code) {
        if (code == null) return "";
        String s = code.trim();
        if (s.startsWith("https://chat.whatsapp.com/")) {
            return s.substring("https://chat.whatsapp.com/".length());
        }
        if (s.startsWith("http://chat.whatsapp.com/")) {
            return s.substring("http://chat.whatsapp.com/".length());
        }
        if (s.startsWith("chat.whatsapp.com/")) {
            return s.substring("chat.whatsapp.com/".length());
        }
        return s;
    }

    public CompletableFuture<List<GroupListQuery.GroupInfo>>
            queryJoinedGroups() {
        return queryJoinedGroups(false);
    }

    public CompletableFuture<List<GroupListQuery.GroupInfo>>
            queryJoinedGroups(boolean forceRefresh) {
        if (!forceRefresh && !groupCache.isEmpty()) {
            return CompletableFuture.completedFuture(
                new ArrayList<>(groupCache.values()));
        }
        String iqId = newIqId();
        BinaryNode iq = GroupListQuery.buildQuery(iqId);
        LOG.debug("Sent joined-groups query id={}", iqId);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                LOG.warn("Group list query rejected: {}", resp);
                return List.of();
            }
            var list = GroupListQuery.parseResponse(resp);
            for (var g : list) {
                groupCache.put(g.jid(), g);
                if (g.isEphemeral() && g.ephemeralExpiration() > 0) {
                    chatEphemeralTimers.put(g.jid(), g.ephemeralExpiration());
                } else {
                    chatEphemeralTimers.remove(g.jid());
                }
            }
            return list;
        });
    }

    public CompletableFuture<GroupListQuery.GroupInfo>
            queryGroupInfo(String groupJid) {
        String iqId = newIqId();
        BinaryNode iq = GroupListQuery.buildGroupInfoQuery(iqId, groupJid);
        LOG.debug("Sent group info query id={} to={}", iqId, groupJid);
        return sendIqAsync(iq).thenApply(resp -> {
            if ("error".equals(resp.attr("type"))) {
                LOG.warn("Group info query rejected for {}: {}", groupJid, resp);
                return null;
            }
            BinaryNode groupNode = resp.child("group");
            if (groupNode == null) return null;
            GroupListQuery.GroupInfo info =
                GroupListQuery.parseSingleGroup(groupNode);
            if (info != null) {
                groupCache.put(info.jid(), info);
                if (info.isEphemeral() && info.ephemeralExpiration() > 0) {
                    chatEphemeralTimers.put(info.jid(), info.ephemeralExpiration());
                }
            }
            return info;
        });
    }

    public CompletableFuture<List<SignalProtocolAddress>>
            bootstrapSessions(String targetUser) {
        return queryDevices(List.of(targetUser))
            .thenCompose(devicesMap -> {
                var devices = devicesMap.getOrDefault(targetUser, List.of());
                if (devices.isEmpty()) {
                    List<SignalProtocolAddress> empty = List.of();
                    return CompletableFuture.completedFuture(empty);
                }
                Jid base = Jid.parse(targetUser);
                String user = base.user();
                String server = base.server();
                List<String> deviceJids = new ArrayList<>(devices.size());
                for (var d : devices) deviceJids.add(d.asJid(user, server).asString());
                return fetchBundlesAndInstallSessions(deviceJids);
            });
    }

    public CompletableFuture<Map<String, List<DeviceInfo>>>
            queryDevices(Collection<String> targetJids) {
        Map<String, List<DeviceInfo>> result = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (String tj : targetJids) {
            var cached = deviceCache.get(tj);
            if (cached != null) {
                result.put(tj, cached);
            } else {
                missing.add(tj);
            }
        }
        if (missing.isEmpty()) {
            return CompletableFuture.completedFuture(result);
        }
        String iqId = newIqId();
        String sid = "jawa-" + Bytes.toHex(Bytes.random(4));
        BinaryNode q = UsyncQuery.buildDeviceListQuery(iqId, sid, missing);
        LOG.debug("Sent USync device-list query id={} sid={} for {}", iqId, sid, missing);
        return sendIqAsync(q).thenApply(resp -> {
            LOG.debug("USync response: {}", resp);
            UsyncQuery.parseLidMappings(resp).forEach((lid, pn) ->
                learnLidMapping(lid, pn, LidMapping.Source.USYNC));
            var parsed = UsyncQuery.parseDeviceListResult(resp);
            for (var entry : parsed.entrySet()) {
                deviceCache.put(entry.getKey(), entry.getValue());
                result.put(entry.getKey(), entry.getValue());
            }
            return result;
        });
    }

    private void sendActivePassive() {
        String iqId = newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of(
                "to",    Jid.SERVER_WHATSAPP,
                "xmlns", "passive",
                "type",  "set",
                "id",    iqId
            ),
            List.of(new BinaryNode("active", Map.of(), null)));
        sendIq(iq, resp -> {
            if ("error".equals(resp.attr("type"))) {
                LOG.warn("active/passive IQ rejected: {}", resp);
            } else {
                LOG.debug("Server acknowledged active mode (id={})", iqId);
            }
        });
    }

    private void sendPresenceAvailable() {
        String name = (creds != null && creds.pushName != null && !creds.pushName.isBlank())
            ? creds.pushName
            : "JaWa";
        try {
            send(new BinaryNode("presence", Map.of(
                "type", "available",
                "name", name
            ), null));
            LOG.debug("Sent presence available (name=\"{}\")", name);
        } catch (RuntimeException e) {
            LOG.warn("Failed to send presence available", e);
        }
    }

    private void uploadPreKeys() {
        var preKeys = PreKeyManager.generate(creds, signalStore, PRE_KEY_UPLOAD_COUNT);
        if (preKeys.isEmpty()) {
            LOG.debug("No new pre-keys to upload");
            return;
        }

        for (var entry : preKeys.entrySet()) {
            try {
                byte[] prefixedPub = Curve25519.prependType(entry.getValue().publicKey());
                ECKeyPair kp =
                    new ECKeyPair(
                        Curve.decodePoint(prefixedPub, 0),
                        Curve.decodePrivatePoint(entry.getValue().privateKey()));
                protocolStore.storePreKey(entry.getKey(),
                    new PreKeyRecord(entry.getKey(), kp));
            } catch (InvalidKeyException e) {
                LOG.warn("Failed to seed pre-key {} into protocolStore", entry.getKey(), e);
            }
        }
        String iqId = newIqId();
        BinaryNode iq = PreKeyManager.buildUploadStanza(iqId, creds, preKeys);
        sendIq(iq, response -> {
            if ("error".equals(response.attr("type"))) {
                LOG.warn("Pre-key upload rejected: {}", response);
                return;
            }
            PreKeyManager.markUploaded(creds, preKeys);
            try { store.save(creds); } catch (Exception e) { LOG.warn("Failed to save creds after pre-key upload", e); }
            LOG.info("Uploaded {} pre-keys (ids {}..{})",
                preKeys.size(),
                preKeys.keySet().iterator().next(),
                preKeys.keySet().stream().reduce((a, b) -> b).get());
        });
        LOG.debug("Sent pre-key upload IQ id={} ({} keys)", iqId, preKeys.size());
    }

    private void uploadKyberPreKeys() {
        if (kyberPreKeyStore == null || creds.signedIdentityKey == null) return;
        try {
            var created = kyberPreKeyStore.ensureKeys(
                creds.signedIdentityKey.privateKey(), 20);
            if (!kyberPreKeyStore.uploaded()) {
                String iqId = newIqId();
                BinaryNode iq = PreKeyManager.buildKyberSetStanza(iqId,
                    kyberPreKeyStore.oneTimeKeys(),
                    kyberPreKeyStore.latestLastResort());
                sendIq(iq, response -> {
                    if ("error".equals(response.attr("type"))) {
                        LOG.warn("Kyber pre-key upload rejected: {}", response);
                        return;
                    }
                    kyberPreKeyStore.markUploaded();
                    LOG.info("Uploaded Kyber pre-keys (PQXDH)");
                });
            } else {
                var fresh = created.stream().filter(k -> !k.lastResort()).toList();
                if (!fresh.isEmpty()) {
                    String iqId = newIqId();
                    sendIq(PreKeyManager.buildKyberAddStanza(iqId, fresh), response -> {
                        if ("error".equals(response.attr("type"))) {
                            LOG.warn("Kyber pre-key replenish rejected: {}", response);
                        } else {
                            LOG.info("Replenished {} Kyber pre-key(s)", fresh.size());
                        }
                    });
                }
            }
        } catch (Throwable t) {
            LOG.warn("Kyber pre-key upload failed: {}", t.toString());
        }
    }

    private boolean handleStanza(BinaryNode node, PairingHandler pair) throws Exception {
        if ("stream:error".equals(node.tag())) {
            String code = node.attr("code");
            if ("515".equals(code)) {

                LOG.info("Server requested restart (code=515): expected after pairing; reconnect to enter steady state");
            } else {
                handleStreamError(node);
            }
            return true;
        }
        if ("xmlstreamend".equals(node.tag())) {
            LOG.debug("Server sent stream end");
            return true;
        }
        if ("ib".equals(node.tag())) {
            BinaryNode offlinePreview = node.child("offline_preview");
            if (offlinePreview != null) {
                LOG.info("Server offline sync preview: count={} message={}",
                    offlinePreview.attr("count"), offlinePreview.attr("message"));
            }
            BinaryNode offline = node.child("offline");
            if (offline != null) {
                LOG.info("Server offline sync completed: count={}", offline.attr("count"));
            }
            return true;
        }
        if ("success".equals(node.tag())) {
            connectedAtEpochSec = System.currentTimeMillis() / 1000L;
            LOG.info("Login successful: meJid={} lid={} platform={}",
                node.attr("jid", creds.meJid),
                node.attr("lid", creds.meLid),
                node.attr("platform", creds.platform));
            reconnectAttempts.set(0);
            sendActivePassive();
            sendPresenceAvailable();
            listener.onConnected();
            fetchAbProps().exceptionally(err -> {
                LOG.warn("AB props sync failed: {}", err.toString());
                return null;
            });
            uploadPreKeys();
            uploadKyberPreKeys();
            return true;
        }
        if ("failure".equals(node.tag())) {
            handleFailure(node);
            return true;
        }

        if ("notification".equals(node.tag())
                && node.child("link_code_companion_reg") != null
                && pairCodeHandler != null) {
            try {
                BinaryNode finish = pairCodeHandler.buildCompanionFinish(newIqId(), node);
                if (finish != null) {
                    sendIq(finish, resp -> LOG.info(
                        "companion_finish IQ response type={}", resp.attr("type")));
                    LOG.info("Sent companion_finish IQ");
                }
            } catch (Throwable t) {
                LOG.warn("Failed to handle link_code notification", t);
            }
        }

        if ("ack".equals(node.tag())) {
            String ackId = node.attr("id");
            String dmRecipient = ackId == null ? null : pendingDmRecipients.remove(ackId);
            if (dmRecipient != null && "463".equals(node.attr("error"))) {
                LOG.warn("DM to {} rejected with 463; issuing privacy token for future sends",
                    dmRecipient);
                issuePrivacyTokens(List.of(dmRecipient));
            }
            if ("call".equals(node.attr("class"))) {
                String callId = ackId == null ? null : pendingCallAckMap.remove(ackId);
                CallMedia.Relay relay = CallMedia.parseRelay(node);
                if (relay != null) {
                    if (callId == null) callId = relay.callId();
                    if (callId != null) {
                        callRelayMap.put(callId, relay);
                        try {
                            listener.onCallRelay(callId, relay);
                        } catch (Throwable t) {
                            LOG.warn("Failed to dispatch onCallRelay", t);
                        }
                    }
                }
            }
            String from = node.attr("from");
            String phash = node.attr("phash");
            if (from != null && phash != null && !phash.isEmpty()) {
                String existing = groupPhashMap.get(from);
                if (existing != null && !existing.equals(phash)) {
                    LOG.warn("Participant list hash mismatch for {} (local={} server={}) - invalidating group cache",
                        from, existing, phash);
                    groupCache.remove(from);
                    groupPhashMap.remove(from);
                }
            }
            try {
                listener.onAck(node);
            } catch (Throwable t) {
                LOG.warn("Failed to dispatch onAck", t);
            }
            return true;
        }

        if ("notification".equals(node.tag()) || "receipt".equals(node.tag())) {
            try { sendAck(node); }
            catch (Throwable t) { LOG.warn("Failed to ack {}", node.tag(), t); }
            if ("notification".equals(node.tag())) {
                String type = node.attr("type");
                String from = node.attr("from");
                if ("privacy_token".equals(type)) {
                    learnIdentityPair(node.attr("sender_lid"), from,
                        LidMapping.Source.SERVER_NOTIFICATION);
                    for (var received : PrivacyTokenStanzas.parseNotification(node)) {
                        identityManager.storePrivacyToken(
                            received.jid(), received.token(), received.timestamp());
                    }
                }
                if ("mediaretry".equals(type)) {
                    handleMediaRetryNotification(node);
                }
                String businessNonce = CatalogWrite.nonceFromNotification(node);
                if (businessNonce != null) {
                    CompletableFuture<String> waiter = businessNonceWaiter;
                    if (waiter != null) waiter.complete(businessNonce);
                }
                TypedEvents.GroupParticipantEvent groupEvent =
                    TypedEvents.groupEvent(node);
                if (groupEvent != null) {
                    try { listener.onGroupParticipants(groupEvent); }
                    catch (Throwable t) {
                        LOG.warn("listener.onGroupParticipants threw", t);
                    }
                }
                BinaryNode mexUpdate = node.child("update");
                if (mexUpdate != null && mexUpdate.attr("op_name") != null) {
                    handleScheduledNotification(mexUpdate.attr("op_name"),
                        mexUpdate.textContent());
                }
                if ("passkey_prologue_request".equals(type)) {
                    handlePasskeyPrologueRequest(node);
                }
                if ("crsc_continuation".equals(type)) {
                    handlePasskeyContinuation(node);
                }
                if ("devices".equals(type) && from != null) {
                    deviceCache.remove(from);
                    Jid j = Jid.parse(from);
                    if (j != null) {
                        deviceCache.remove(j.user() + "@" + j.server());
                    }
                    LOG.debug("Invalidated deviceCache for {}", from);
                } else if ("w:g2".equals(node.attr("xmlns")) && from != null && from.endsWith("@g.us")) {
                    groupCache.remove(from);
                    groupPhashMap.remove(from);
                    BinaryNode ephChild = node.child("ephemeral");
                    if (ephChild != null) {
                        try {
                            int exp = Integer.parseInt(ephChild.attr("expiration"));
                            if (exp > 0) {
                                chatEphemeralTimers.put(from, exp);
                            } else {
                                chatEphemeralTimers.remove(from);
                            }
                        } catch (Exception ignored) {}
                    } else if (node.child("not_ephemeral") != null) {
                        chatEphemeralTimers.remove(from);
                    }
                    LOG.debug("Invalidated groupCache for {}", from);
                }
            } else if ("receipt".equals(node.tag())) {
                try {
                    Receipt parsed = Receipt.parse(node);
                    if (parsed != null) listener.onReceipt(parsed);
                } catch (Throwable t) {
                    LOG.warn("Failed to dispatch onReceipt", t);
                }
                if ("server-error".equals(node.attr("type"))) {
                    handleMediaRetryNotification(node);
                }
                if ("retry".equals(node.attr("type")) && autoRetryResend) {
                    BinaryNode receiptNode = node;
                    Thread.ofVirtual().name("jawa-retry-resend").start(() -> {
                        try {
                            handleRetryReceipt(receiptNode);
                        } catch (Throwable t) {
                            LOG.warn("Failed to handle retry receipt", t);
                        }
                    });
                }
            }
            return false;
        }

        if ("presence".equals(node.tag()) || "chatstate".equals(node.tag())) {
            TypedEvents.PresenceEvent event = TypedEvents.presenceEvent(node);
            if (event != null) {
                try { listener.onPresence(event); }
                catch (Throwable t) { LOG.warn("listener.onPresence threw", t); }
            }
            return false;
        }

        if ("call".equals(node.tag())) {
            handleCallStanza(node);
            return false;
        }

        if ("message".equals(node.tag())) {
            handleInboundMessage(node);
            return true;
        }

        if ("status".equals(node.tag())) {
            StatusMessages.StatusKind kind = StatusMessages.classify(node);
            if (kind == StatusMessages.StatusKind.PERSONAL
                    || kind == StatusMessages.StatusKind.GROUP) {
                handleInboundMessage(node);
            } else {
                // Channel Status uses a different plaintext shape. Ack it so
                // it is not redelivered forever, then surface the raw stanza.
                sendAck(node);
                listener.onStanza(node);
            }
            return true;
        }

        if (!"iq".equals(node.tag())) return false;

        String type = node.attr("type");
        if ("result".equals(type) || "error".equals(type)) {
            String id = node.attr("id");
            var cb = id == null ? null : pendingIqResults.remove(id);
            if (cb != null) { cb.accept(node); return true; }
        }

        BinaryNode pairDevice  = node.child("pair-device");
        BinaryNode pairSuccess = node.child("pair-success");

        if (pairDevice != null) {
            List<String> qrs = pair.qrRefsFrom(pairDevice);
            send(pair.ackPairDevice(node.attr("id")));
            LOG.info("Got {} QR refs", qrs.size());
            listener.onQr(qrs);
            return true;
        }
        if (pairSuccess != null) {
            BinaryNode reply = pair.handlePairSuccess(node);
            send(reply);
            if (creds.meLid != null && creds.meJid != null) {
                learnLidMapping(creds.meLid, creds.meJid, LidMapping.Source.SELF);
            }
            store.save(creds);
            listener.onPaired(creds.meJid, creds.pushName, creds.platform);

            reconnectAfterPair.set(true);
            return true;
        }

        if ("get".equals(node.attr("type"))
                && "urn:xmpp:ping".equals(node.attr("xmlns"))) {
            String pid = node.attr("id");
            if (pid != null) {
                send(new BinaryNode("iq",
                    Map.of("to", Jid.SERVER_WHATSAPP,
                                     "type", "result",
                                     "id", pid),
                    null));
            } else {
                LOG.warn("Ping IQ has no id; cannot ack: {}", node);
            }
            return true;
        }
        return false;
    }

    private void dispatchMessageUpdate(MessageReceiver.Decoded decoded) {
        TypedEvents.MessageUpdateEvent event = TypedEvents.messageUpdate(decoded);
        if (event == null) return;
        try { listener.onMessageUpdate(event); }
        catch (Throwable t) { LOG.warn("listener.onMessageUpdate threw", t); }
    }

    private void dispatchTypedEvents(List<Object> events) {
        for (Object event : events) {
            try {
                if (event instanceof TypedEvents.ChatUpsertEvent chat) {
                    listener.onChatUpsert(chat);
                } else if (event instanceof TypedEvents.ContactUpsertEvent contact) {
                    listener.onContactUpsert(contact);
                }
            } catch (Throwable t) {
                LOG.warn("typed event listener threw", t);
            }
        }
    }

    public void send(BinaryNode node) {
        if (transport == null || frame == null) {
            LOG.warn("Cannot send node while transport/frame is not connected");
            return;
        }
        byte[] plain = BinaryEncoder.encode(node);
        byte[] enc = transport.encrypt(plain);
        frame.send(enc);
    }

    private void handleInboundMessage(BinaryNode message) {
        BotMessages.MsmsgStanza msmsg = BotMessages.parseMsmsg(message);
        if (msmsg != null) {
            handleBotChunk(message, msmsg, false);
            return;
        }
        Optional<RetryManager.UnavailableKind> unavailable =
            RetryManager.classifyUnavailable(message);
        if (unavailable.isPresent()) {
            handleUnavailableMessage(message, unavailable.get());
            return;
        }
        try {
            MessageReceiver.Decoded decoded =
                MessageReceiver.decode(message, protocolStore, senderKeyStore,
                    new MessageReceiver.PqContext(creds, kyberPreKeyStore));
            processDecoded(message, decoded, true);
        } catch (MessageReceiver.DecryptException de) {
            LOG.warn("Decrypt failed for message id={} from={}: {}",
                message.attr("id"), message.attr("from"), de.getMessage());
            sendAck(message);
            if (de.senderKeyMissing()) {
                pendingSenderKeyMessages.put(message);
            }
            String chatJid = inboundChatJid(message);
            String senderJid = inboundSenderJid(message);
            long timestamp = parseTimestamp(message);
            try {
                listener.onUndecryptable(new RetryManager.UndecryptableMessage(
                    chatJid, senderJid, message.attr("id"), timestamp, false,
                    null, de.senderKeyMissing(), de.getMessage()));
            } catch (Throwable t) {
                LOG.warn("listener.onUndecryptable threw", t);
            }
            sendRetryReceipt(message, de.senderKeyMissing());
            schedulePlaceholderResend(chatJid, senderJid, message.attr("id"),
                timestamp, isOwnSender(senderJid));
        }
    }


    /** Decrypts a Meta AI {@code msmsg} streaming chunk and dispatches it. */
    private void handleBotChunk(BinaryNode stanza,
                                BotMessages.MsmsgStanza msmsg,
                                boolean replay) {
        sendAck(stanza);
        String chatJid = msmsg.chatJid();
        List<String> candidates = BotMessages.senderCandidates(
            msmsg.targetSenderJid(), ownJids());
        // Also try LID/PN alternates of the recorded prompt sender.
        List<String> expanded = new ArrayList<>(candidates);
        for (String candidate : candidates) {
            identityManager.pnForLid(candidate)
                .ifPresent(pn -> { if (!expanded.contains(pn)) expanded.add(pn); });
            identityManager.lidForPn(candidate)
                .ifPresent(lid -> { if (!expanded.contains(lid)) expanded.add(lid); });
        }
        byte[] secret = null;
        String secretSender = null;
        if (msmsg.targetMessageId() != null) {
            java.util.List<String> chatCandidates = new ArrayList<>();
            chatCandidates.add(chatJid);
            for (String own : ownJids()) {
                if (!chatCandidates.contains(own)) chatCandidates.add(own);
            }
            for (String candidate : expanded) {
                var record = java.util.Optional
                    .<id.jawa.domain.model.MessageSecretRecord>empty();
                for (String chatCandidate : chatCandidates) {
                    record = messageSecrets.find(chatCandidate, candidate,
                        msmsg.targetMessageId());
                    if (record.isPresent() && record.get().hasSecret()) break;
                }
                if (record.isPresent() && record.get().hasSecret()) {
                    secret = record.get().secret();
                    secretSender = record.get().senderJid();
                    break;
                }
            }
        }
        if (secret == null) {
            if (!replay && msmsg.targetMessageId() != null) {
                java.util.List<PendingBotChunk> pending = pendingBotChunks
                    .computeIfAbsent(msmsg.targetMessageId(),
                        key -> java.util.Collections.synchronizedList(
                            new ArrayList<>()));
                synchronized (pending) {
                    if (pending.size() < 64) {
                        pending.add(new PendingBotChunk(stanza, msmsg));
                    }
                }
                LOG.warn("Bot chunk {} for prompt {} buffered: message secret missing",
                    msmsg.stanzaId(), msmsg.targetMessageId());
                return;
            }
            LOG.warn("Bot chunk {} for prompt {} dropped: message secret missing",
                msmsg.stanzaId(), msmsg.targetMessageId());
            try {
                listener.onUndecryptable(new RetryManager.UndecryptableMessage(
                    chatJid, msmsg.botJid(), msmsg.stanzaId(),
                    parseTimestamp(stanza), false, null, false,
                    "missing bot message secret"));
            } catch (Throwable t) {
                LOG.warn("listener.onUndecryptable threw", t);
            }
            return;
        }
        List<String> keyIds = new ArrayList<>();
        keyIds.add(msmsg.keyMessageId());
        if (!keyIds.contains(msmsg.stanzaId())) keyIds.add(msmsg.stanzaId());
        if (msmsg.targetMessageId() != null
                && !keyIds.contains(msmsg.targetMessageId())) {
            keyIds.add(msmsg.targetMessageId());
        }
        List<String> senders = new ArrayList<>(expanded);
        if (secretSender != null && !senders.contains(secretSender)) {
            senders.add(0, secretSender);
        }
        Wa.Message decrypted = null;
        Exception failure = null;
        outer:
        for (String keyId : keyIds) {
            for (String sender : senders) {
                try {
                    decrypted = BotMessages.decryptMsmsg(secret, keyId, sender,
                        msmsg.botJid(), msmsg.envelope());
                    break outer;
                } catch (Exception e) {
                    failure = e;
                }
            }
        }
        if (decrypted == null) {
            LOG.warn("Bot chunk {} decrypt failed: {}",
                msmsg.stanzaId(), failure == null ? "unknown" : failure.getMessage());
            try {
                listener.onUndecryptable(new RetryManager.UndecryptableMessage(
                    chatJid, msmsg.botJid(), msmsg.stanzaId(),
                    parseTimestamp(stanza), false, null, false,
                    "msmsg decrypt failed"));
            } catch (Throwable t) {
                LOG.warn("listener.onUndecryptable threw", t);
            }
            return;
        }
        BotMessages.Chunk chunk = botChunkAssembler.assemble(msmsg, decrypted);
        boolean group = chatJid != null && chatJid.endsWith("@g.us");
        long timestamp = msmsg.senderTimestampMs() > 0
            ? msmsg.senderTimestampMs() / 1000L : parseTimestamp(stanza);
        MessageReceiver.Decoded decoded = new MessageReceiver.Decoded(
            msmsg.botJid(), group ? chatJid : null,
            msmsg.firstChunkMessageId(), "msmsg", chunk.message(),
            chunk.assembledText(), null, timestamp);
        try { listener.onBotChunk(chunk); }
        catch (Throwable t) { LOG.warn("listener.onBotChunk threw", t); }
        processDecoded(stanza, decoded, false);
    }

    private static String inboundChatJid(BinaryNode message) {
        String from = message.attr("from");
        if (StatusMessages.STATUS_BROADCAST_JID.equals(from)) return from;
        if (from != null && from.endsWith("@g.us")) return from;
        String recipient = message.attr("recipient");
        if (recipient != null && !recipient.isBlank()) return recipient;
        return IdentityManager.bare(from);
    }

    private static String inboundSenderJid(BinaryNode message) {
        String participant = message.attr("participant");
        return participant != null ? participant : message.attr("from");
    }

    private static long parseTimestamp(BinaryNode message) {
        String t = message.attr("t");
        if (t == null) return 0L;
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private void handleUnavailableMessage(BinaryNode message,
                                          RetryManager.UnavailableKind kind) {
        sendAck(message);
        String chatJid = inboundChatJid(message);
        String senderJid = inboundSenderJid(message);
        String msgId = message.attr("id");
        long timestamp = parseTimestamp(message);
        boolean resendRequested = kind.recoverable()
            && requestPlaceholderResend(chatJid, senderJid, msgId, timestamp,
                isOwnSender(senderJid));
        LOG.info("Unavailable message id={} chat={} kind={} resendRequested={}",
            msgId, chatJid, kind, resendRequested);
        try {
            listener.onUnavailable(new RetryManager.UnavailableMessage(
                chatJid, senderJid, msgId, timestamp, kind, resendRequested));
            listener.onUndecryptable(new RetryManager.UndecryptableMessage(
                chatJid, senderJid, msgId, timestamp, true, kind, false,
                "unavailable placeholder"));
        } catch (Throwable t) {
            LOG.warn("listener unavailable callback threw", t);
        }
    }

    private MessageReceiver.Decoded revealScheduled(
            MessageReceiver.Decoded decoded, byte[] revealKey,
            long scheduledTimestamp) {
        Wa.Message outer = decoded.message();
        byte[] outerSecret = outer.hasMessageContextInfo()
                && outer.getMessageContextInfo().hasMessageSecret()
            ? outer.getMessageContextInfo().getMessageSecret().toByteArray()
            : null;
        Wa.Message inner = ScheduledMessages.decrypt(
            outer.getConditionalRevealMessage(), revealKey, outerSecret);
        String text = RichMessage.plainText(inner);
        long timestamp = scheduledTimestamp > 0 ? scheduledTimestamp
            : decoded.timestamp();
        return decoded.withMessage(inner,
            text != null ? text : decoded.text(), timestamp);
    }

    private void handleScheduledNotification(String opName, String json) {
        Map<String, Object> root = NewsletterMex.parseObject(json);
        Map<String, Object> data = root == null ? null
            : NewsletterMex.map(root.get("data"));
        if (data == null) data = root;
        if (data == null) return;
        if ("NotificationScheduledMessageReveal".equals(opName)) {
            Map<String, Object> payload = NewsletterMex.map(
                data.get("xwa2_notify_scheduled_message_reveal"));
            if (payload == null) return;
            String revealKeyId = NewsletterMex.str(payload.get("rkid"));
            byte[] revealKey = ScheduledMessages.decodeRevealKey(
                NewsletterMex.str(payload.get("rk")));
            if (revealKeyId == null || revealKey == null) return;
            PendingScheduled pending = pendingScheduled.remove(revealKeyId);
            if (pending == null) {
                orphanRevealKeys.put(revealKeyId, revealKey);
                return;
            }
            if (pending.revealKey() != null) {
                pendingScheduled.put(revealKeyId, pending);
                return;
            }
            long timestamp = NewsletterMex.num(payload.get("st"));
            try {
                MessageReceiver.Decoded revealed = revealScheduled(
                    pending.decoded(), revealKey,
                    timestamp > 0 ? timestamp : pending.scheduledTimestamp());
                processDecoded(pending.stanza(), revealed, false);
            } catch (Throwable t) {
                LOG.warn("Failed to decrypt scheduled message {}", revealKeyId, t);
            }
        } else if ("NotificationScheduledMessagePost".equals(opName)) {
            Map<String, Object> payload = NewsletterMex.map(
                data.get("xwa2_notify_scheduled_message_post"));
            if (payload == null) return;
            String revealKeyId = NewsletterMex.str(payload.get("rkid"));
            String status = NewsletterMex.str(payload.get("status"));
            if (revealKeyId == null || status == null) return;
            PendingScheduled pending = pendingScheduled.remove(revealKeyId);
            if (pending == null) return;
            scheduledRevealKeyIds.values().remove(revealKeyId);
            if (!"SUCCESS".equals(status) || pending.revealKey() == null) {
                if (!"SUCCESS".equals(status)) {
                    LOG.warn("Scheduled message {} failed to post: {}",
                        revealKeyId, status);
                }
                return;
            }
            try {
                MessageReceiver.Decoded revealed = revealScheduled(
                    pending.decoded(), pending.revealKey(),
                    pending.scheduledTimestamp());
                processDecoded(pending.stanza(), revealed, false);
            } catch (Throwable t) {
                LOG.warn("Failed to decrypt scheduled message {}", revealKeyId, t);
            }
        }
    }

    private void processDecoded(BinaryNode message,
                                MessageReceiver.Decoded decoded,
                                boolean ackAndReceipt) {
        if (decoded.msgId() != null) {
            cancelPlaceholderResend(decoded.msgId());
            pendingSenderKeyMessages.remove(decoded.msgId());
        }
        if (decoded.message() != null
                && decoded.message().hasConditionalRevealMessage()) {
            var scheduled = decoded.message().getConditionalRevealMessage();
            String revealKeyId = scheduled.hasRevealKeyId()
                ? scheduled.getRevealKeyId() : null;
            ScheduledMessages.Meta meta = ScheduledMessages.parseMeta(message);
            if (revealKeyId != null && !revealKeyId.isBlank()) {
                byte[] orphanKey = orphanRevealKeys.remove(revealKeyId);
                if (orphanKey != null && !isOwnSender(decoded.senderJid())) {
                    try {
                        decoded = revealScheduled(decoded, orphanKey,
                            meta != null ? meta.scheduledTimestamp() : 0);
                    } catch (Throwable t) {
                        LOG.warn("Failed to decrypt scheduled message {}",
                            revealKeyId, t);
                        return;
                    }
                } else {
                    pendingScheduled.put(revealKeyId, new PendingScheduled(
                        message, decoded,
                        meta != null ? meta.scheduledTimestamp() : 0,
                        meta != null ? meta.revealKey() : null));
                    if (ackAndReceipt) {
                        sendAck(message);
                        sendDeliveryReceipt(message);
                    }
                    return;
                }
            }
        }
        if (decoded.encType() != null && decoded.message() != null) {
            learnIdentityPair(message.attr("from"), message.attr("sender_pn"),
                LidMapping.Source.AUTHENTICATED_MESSAGE);
            learnIdentityPair(message.attr("participant"),
                message.attr("participant_pn"),
                LidMapping.Source.AUTHENTICATED_MESSAGE);
        }
        if (decoded.message() != null) {
            if (decoded.message().hasProtocolMessage()) {
                var proto = decoded.message().getProtocolMessage();
                if (proto.getType() == Wa.Message.ProtocolMessage.Type.EPHEMERAL_SETTING) {
                    String chat = decoded.groupJid() != null ? decoded.groupJid() : decoded.senderJid();
                    int exp = proto.getEphemeralExpiration();
                    if (chat != null) {
                        setChatEphemeralTimer(chat, exp);
                    }
                }
            } else {
                int exp = extractExpiration(decoded.message());
                if (exp > 0) {
                    String chat = decoded.groupJid() != null ? decoded.groupJid() : decoded.senderJid();
                    if (chat != null) {
                        setChatEphemeralTimer(chat, exp);
                    }
                }
            }
        }
        if (decoded.message() != null && decoded.msgId() != null) {
            String chatJid = decoded.chatJid();
            long ts = decoded.timestamp() > 0 ? decoded.timestamp()
                : System.currentTimeMillis() / 1000L;
            if (isOwnSender(decoded.senderJid())) {
                messageSecrets.captureOwn(chatJid, ownJids(),
                    decoded.msgId(), decoded.message(), ts);
            } else {
                messageSecrets.capture(chatJid, decoded.senderJid(),
                    decoded.msgId(), decoded.message(), ts);
            }
            Wa.Message inner = MessageSecretManager.unwrap(decoded.message());
            if (inner != null && inner.hasProtocolMessage()
                    && inner.getProtocolMessage().getType()
                        == Wa.Message.ProtocolMessage.Type.REVOKE
                    && inner.getProtocolMessage().hasKey()) {
                messageSecrets.deleteMessage(chatJid,
                    inner.getProtocolMessage().getKey().getId());
                sentMessageCache.remove(chatJid,
                    inner.getProtocolMessage().getKey().getId());
            }
            Optional<DecryptedAddon> addon = messageSecrets.decryptAddon(
                chatJid, decoded.senderJid(), ownJids(), decoded.message());
            if (addon.isPresent()) {
                decoded = decoded.withAddon(addon.get());
                if (addon.get().message() != null) {
                    messageSecrets.capture(chatJid, decoded.senderJid(),
                        decoded.msgId(), addon.get().message(), ts);
                }
            }
        }
        if (isOwnSender(decoded.senderJid())) {
            captureAppStateKeysFrom(decoded);
            learnBotThreadFrom(decoded);
        }
        replayPendingBotChunks(decoded.msgId());
        if (ackAndReceipt) {
            sendAck(message);
            sendDeliveryReceipt(message);
        }

        if (handleHistorySyncNotification(decoded)) {
            return;
        }
        if (handlePlaceholderResponse(decoded)) {
            return;
        }

        if (autoIgnoreOfflineMessages && decoded.timestamp() > 0 && connectedAtEpochSec > 0
                && decoded.timestamp() < (connectedAtEpochSec - offlineMessageGracePeriodSec)) {
            LOG.info("Ignored offline message id={} (sent at {}, connected at {})",
                decoded.msgId(), decoded.timestamp(), connectedAtEpochSec);
            retryPendingSenderKeyMessages(decoded);
            return;
        }

        try { listener.onMessage(decoded); }
        catch (Throwable t) { LOG.warn("listener.onMessage threw", t); }
        dispatchMessageUpdate(decoded);
        retryPendingSenderKeyMessages(decoded);
    }

    /**
     * Dispatches messages recovered from the primary phone. Placeholder
     * responses are self-only protocol messages: a response from anyone
     * else is dropped, never surfaced as a forged message.
     *
     * @return true when the decoded message was a placeholder response
     */
    private boolean handlePlaceholderResponse(MessageReceiver.Decoded decoded) {
        if (decoded.message() == null || !decoded.message().hasProtocolMessage()) {
            return false;
        }
        var protocol = decoded.message().getProtocolMessage();
        if (protocol.getType()
                != Wa.Message.ProtocolMessage.Type.PEER_DATA_OPERATION_REQUEST_RESPONSE_MESSAGE) {
            return false;
        }
        if (!isOwnSender(decoded.senderJid())) {
            LOG.warn("Dropping placeholder resend response from non-own sender {}",
                decoded.senderJid());
            return true;
        }
        for (HistorySyncManager.RequestResponse response
                : HistorySyncManager.parseRequestResponses(decoded.message())) {
            try { listener.onHistorySyncRequestResponse(response); }
            catch (Throwable t) {
                LOG.warn("listener.onHistorySyncRequestResponse threw", t);
            }
        }
        List<MessageReceiver.Decoded> recovered =
            RetryManager.parsePlaceholderResponse(decoded.message(), decoded.msgId());
        for (MessageReceiver.Decoded entry : recovered) {
            cancelPlaceholderResend(entry.msgId());
            pendingSenderKeyMessages.remove(entry.msgId());
            long ts = entry.timestamp() > 0 ? entry.timestamp()
                : System.currentTimeMillis() / 1000L;
            if (isOwnSender(entry.senderJid())) {
                messageSecrets.captureOwn(entry.chatJid(), ownJids(),
                    entry.msgId(), entry.message(), ts);
            } else {
                messageSecrets.capture(entry.chatJid(), entry.senderJid(),
                    entry.msgId(), entry.message(), ts);
            }
            Optional<DecryptedAddon> addon = messageSecrets.decryptAddon(
                entry.chatJid(), entry.senderJid(), ownJids(), entry.message());
            MessageReceiver.Decoded dispatch = addon.isPresent()
                ? entry.withAddon(addon.get()) : entry;
            LOG.info("Recovered unavailable message id={} chat={} via placeholder resend",
                dispatch.msgId(), dispatch.chatJid());
            try { listener.onMessage(dispatch); }
            catch (Throwable t) { LOG.warn("listener.onMessage threw", t); }
            dispatchMessageUpdate(dispatch);
        }
        return true;
    }

    /**
     * After a sender-key distribution message lands, group stanzas that
     * failed only for a missing sender key are decrypted again locally.
     */
    private void retryPendingSenderKeyMessages(MessageReceiver.Decoded decoded) {
        if (decoded.message() == null
                || !decoded.message().hasSenderKeyDistributionMessage()) {
            return;
        }
        var skdm = decoded.message().getSenderKeyDistributionMessage();
        String groupJid = skdm.getGroupId();
        if (groupJid == null || groupJid.isBlank()) return;
        List<RetryManager.PendingSenderKeyMessages.Pending> pending =
            pendingSenderKeyMessages.drain(groupJid, decoded.senderJid());
        for (var entry : pending) {
            try {
                MessageReceiver.Decoded recovered = MessageReceiver.decode(
                    entry.stanza(), protocolStore, senderKeyStore,
                    new MessageReceiver.PqContext(creds, kyberPreKeyStore));
                LOG.info("Recovered pending sender-key message id={} group={}",
                    entry.msgId(), groupJid);
                sendDeliveryReceipt(entry.stanza());
                processDecoded(entry.stanza(), recovered, false);
            } catch (MessageReceiver.DecryptException de) {
                LOG.debug("Pending sender-key message id={} still undecryptable: {}",
                    entry.msgId(), de.getMessage());
            }
        }
    }

    private static int extractExpiration(Wa.Message msg) {
        if (msg == null) return 0;
        if (msg.hasExtendedTextMessage() && msg.getExtendedTextMessage().hasContextInfo()) {
            return msg.getExtendedTextMessage().getContextInfo().getExpiration();
        }
        if (msg.hasImageMessage() && msg.getImageMessage().hasContextInfo()) {
            return msg.getImageMessage().getContextInfo().getExpiration();
        }
        if (msg.hasVideoMessage() && msg.getVideoMessage().hasContextInfo()) {
            return msg.getVideoMessage().getContextInfo().getExpiration();
        }
        if (msg.hasDocumentMessage() && msg.getDocumentMessage().hasContextInfo()) {
            return msg.getDocumentMessage().getContextInfo().getExpiration();
        }
        if (msg.hasAudioMessage() && msg.getAudioMessage().hasContextInfo()) {
            return msg.getAudioMessage().getContextInfo().getExpiration();
        }
        if (msg.hasStickerMessage() && msg.getStickerMessage().hasContextInfo()) {
            return msg.getStickerMessage().getContextInfo().getExpiration();
        }
        return 0;
    }

    private void sendAck(BinaryNode original) {
        String id = original.attr("id");
        String from = original.attr("from");
        if (id == null || from == null) return;
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("class", original.tag());
        attrs.put("id", id);
        attrs.put("to", from);
        String participant = original.attr("participant");
        if (participant != null) attrs.put("participant", participant);
        String recipient = original.attr("recipient");
        if (recipient != null) attrs.put("recipient", recipient);

        if (!"message".equals(original.tag())) {
            String type = original.attr("type");
            if (type != null) attrs.put("type", type);
        }
        send(new BinaryNode("ack", attrs, null));
    }

    private void sendDeliveryReceipt(BinaryNode message) {
        sendReceipt(message, null);
    }

    private final ConcurrentMap<String, Integer> messageRetries
        = new ConcurrentHashMap<>();
    private static final int MAX_RETRY_COUNT = 5;

    private void sendRetryReceipt(BinaryNode message) {
        sendRetryReceipt(message, false);
    }

    /**
     * Asks the sender to resend an undecryptable message. From the second
     * attempt (or immediately when a group sender key is missing) the
     * receipt carries a fresh one-time pre-key bundle so the sender can
     * rebuild the Signal session instead of re-encrypting on a broken one.
     */
    private void sendRetryReceipt(BinaryNode message, boolean forceIncludeKeys) {
        String id = message.attr("id");
        String from = message.attr("from");
        if (id == null || from == null || creds == null) return;

        int retryCount = messageRetries.merge(id, 1, Integer::sum);
        BinaryNode enc = message.child("enc");
        int countInMessage = enc == null ? 0
            : RetryManager.parseInt(enc.attr("count"), 0);
        if (retryCount == 1 && countInMessage > 0) {
            retryCount = countInMessage + 1;
            messageRetries.put(id, retryCount);
        }
        if (retryCount > MAX_RETRY_COUNT) {
            LOG.warn("Giving up retry-receipt for id={} (count={} > {})", id, retryCount, MAX_RETRY_COUNT);
            return;
        }

        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", id);
        attrs.put("to", from);
        attrs.put("type", "retry");
        String participant = message.attr("participant");
        if (participant != null) attrs.put("participant", participant);
        String recipient = message.attr("recipient");
        if (recipient != null) attrs.put("recipient", recipient);

        BinaryNode retry = new BinaryNode("retry", Map.of(
            "count", Integer.toString(retryCount),
            "id",    id,
            "t",     message.attr("t", "0"),
            "v",     "1"
        ), null);
        BinaryNode registration = new BinaryNode("registration", Map.of(),
            encodeUintBE(creds.registrationId, 4));

        List<BinaryNode> content = new ArrayList<>(List.of(retry, registration));
        if (retryCount > 1 || forceIncludeKeys) {
            BinaryNode keys = buildRetryKeysNode();
            if (keys != null) content.add(keys);
        }
        send(new BinaryNode("receipt", attrs, content));
        LOG.debug("Sent retry receipt id={} count={} keys={}", id, retryCount,
            content.size() > 2);
    }

    private BinaryNode buildRetryKeysNode() {
        try {
            int preKeyId = creds.nextPreKeyId++;
            KeyPair25519 preKey = Curve25519.generateKeyPair();
            signalStore.putPreKey(preKeyId, preKey);
            if (protocolStore != null) {
                byte[] prefixedPub = Curve25519.prependType(preKey.publicKey());
                ECKeyPair kp = new ECKeyPair(
                    Curve.decodePoint(prefixedPub, 0),
                    Curve.decodePrivatePoint(preKey.privateKey()));
                protocolStore.storePreKey(preKeyId, new PreKeyRecord(preKeyId, kp));
            }
            if (creds.firstUnuploadedPreKeyId < creds.nextPreKeyId) {
                creds.firstUnuploadedPreKeyId = creds.nextPreKeyId;
            }
            try { store.save(creds); } catch (Exception e) {
                LOG.debug("save creds after retry pre-key failed", e);
            }
            List<BinaryNode> keys = new ArrayList<>(List.of(
                new BinaryNode("type", Map.of(),
                    new byte[] { Curve25519.KEY_BUNDLE_TYPE }),
                new BinaryNode("identity", Map.of(),
                    creds.signedIdentityKey.publicKey()),
                new BinaryNode("key", Map.of(), List.of(
                    new BinaryNode("id", Map.of(), encodeUintBE(preKeyId, 3)),
                    new BinaryNode("value", Map.of(), preKey.publicKey()))),
                new BinaryNode("skey", Map.of(), List.of(
                    new BinaryNode("id", Map.of(),
                        encodeUintBE(creds.signedPreKey.keyId(), 3)),
                    new BinaryNode("value", Map.of(),
                        creds.signedPreKey.keyPair().publicKey()),
                    new BinaryNode("signature", Map.of(),
                        creds.signedPreKey.signature())))
            ));
            if (kyberPreKeyStore != null) {
                var kyber = kyberPreKeyStore.latestLastResort();
                if (kyber != null) {
                    keys.add(new BinaryNode("pqkey", Map.of(), List.of(
                        new BinaryNode("id", Map.of(), encodeUintBE(kyber.keyId(), 3)),
                        new BinaryNode("value", Map.of(), kyber.publicKey()),
                        new BinaryNode("signature", Map.of(), kyber.signature()))));
                }
            }
            if (creds.account != null) {
                keys.add(new BinaryNode("device-identity", Map.of(), creds.account));
            }
            return new BinaryNode("keys", Map.of(), keys);
        } catch (Exception e) {
            LOG.warn("Failed to build retry keys bundle", e);
            return null;
        }
    }

    private ScheduledExecutorService retryScheduler() {
        ScheduledExecutorService scheduler = retryScheduler;
        if (scheduler == null) {
            synchronized (this) {
                scheduler = retryScheduler;
                if (scheduler == null) {
                    scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                        Thread t = Thread.ofVirtual().name("jawa-retry").unstarted(r);
                        t.setDaemon(true);
                        return t;
                    });
                    retryScheduler = scheduler;
                }
            }
        }
        return scheduler;
    }

    private void cancelPlaceholderResend(String msgId) {
        if (msgId == null) return;
        var scheduled = placeholderScheduled.remove(msgId);
        if (scheduled != null) scheduled.cancel(false);
        placeholderRequestsInFlight.removeIf(key -> key.endsWith("\n" + msgId));
    }

    private void schedulePlaceholderResend(String chatJid, String senderJid,
                                           String msgId, long timestamp,
                                           boolean fromMe) {
        if (!autoPlaceholderResend || msgId == null
                || placeholderScheduled.containsKey(msgId)) {
            return;
        }
        long delay = placeholderResendDelaySeconds;
        if (delay <= 0) {
            requestPlaceholderResend(chatJid, senderJid, msgId, timestamp, fromMe);
            return;
        }
        var future = retryScheduler().schedule(() -> {
            placeholderScheduled.remove(msgId);
            requestPlaceholderResend(chatJid, senderJid, msgId, timestamp, fromMe);
        }, delay, TimeUnit.SECONDS);
        placeholderScheduled.put(msgId, future);
    }

    /**
     * Asks the primary phone to resend a message this device could not
     * read. Returns false when placeholder resend is disabled, the message
     * is older than the configured age window, or a request for it is
     * already in flight.
     */
    public boolean requestPlaceholderResend(String chatJid, String senderJid,
                                            String msgId, long timestampSeconds,
                                            boolean fromMe) {
        if (!autoPlaceholderResend || chatJid == null || msgId == null
                || creds == null || creds.meJid == null) {
            return false;
        }
        if (timestampSeconds > 0 && placeholderResendMaxAgeDays > 0) {
            long ageSeconds = System.currentTimeMillis() / 1000L - timestampSeconds;
            if (ageSeconds > placeholderResendMaxAgeDays * 86_400L) {
                LOG.debug("Skipping placeholder resend for old message id={} age={}s",
                    msgId, ageSeconds);
                return false;
            }
        }
        String key = chatJid + "\n" + msgId;
        if (!placeholderRequestsInFlight.add(key)) return false;
        Wa.Message request = RetryManager.buildPlaceholderResendRequest(
            chatJid, senderJid, msgId, fromMe);
        sendPeerMessage(request).whenComplete((requestId, err) -> {
            if (err != null) {
                placeholderRequestsInFlight.remove(key);
                LOG.warn("Placeholder resend request failed id={}: {}",
                    msgId, err.toString());
            } else {
                LOG.debug("Requested placeholder resend id={} chat={} requestId={}",
                    msgId, chatJid, requestId);
                retryScheduler().schedule(
                    () -> placeholderRequestsInFlight.remove(key),
                    10, TimeUnit.MINUTES);
            }
        });
        return true;
    }

    /**
     * Sends a peer protocol message to the account's primary device.
     *
     * @return future resolving to the peer message id
     */
    public CompletableFuture<String> sendPeerMessage(Wa.Message msg) {
        if (creds == null || creds.meJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("not paired: own JID unknown"));
        }
        String ownBare = IdentityManager.bare(creds.meJid);
        String encryptionJid = creds.meLid != null && !creds.meLid.isBlank()
            ? IdentityManager.bare(creds.meLid) : ownBare;
        return fetchBundlesAndInstallSessions(List.of(encryptionJid))
            .thenApply(addresses -> {
                String msgId = generateMessageId();
                messageSendLock.lock();
                try {
                    MessageSender.Result result = MessageSender.buildPeerStanza(
                        protocolStore, creds, msgId, ownBare, encryptionJid, msg);
                    send(result.stanza());
                    return msgId;
                } finally {
                    messageSendLock.unlock();
                }
            });
    }


    /**
     * Downloads (or inflates inline), decodes, and extracts one history
     * chunk. LID mappings, tctokens, and message secrets are persisted
     * before the returned future completes.
     */
    public CompletableFuture<HistorySyncManager.Chunk> downloadHistorySync(
            Wa.Message.HistorySyncNotification notification) {
        if (notification == null) {
            return CompletableFuture.failedFuture(
                new IllegalArgumentException("notification is null"));
        }
        CompletableFuture<byte[]> payload;
        if (HistorySyncManager.hasInlinePayload(notification)) {
            payload = CompletableFuture.completedFuture(
                notification.getInitialHistBootstrapInlinePayload()
                    .toByteArray());
        } else if (!notification.getDirectPath().isBlank()
                && notification.getMediaKey().size() == 32) {
            payload = downloadMedia(null, notification.getDirectPath(),
                notification.getMediaKey().toByteArray(),
                notification.getFileEncSha256().toByteArray(),
                MediaCrypto.MediaType.HISTORY);
        } else {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "history notification has no inline payload or media blob"));
        }
        return payload.thenApplyAsync(deflated -> {
            try {
                if (deflated == null) {
                    throw new IOException("history blob download failed");
                }
                HistorySyncManager.verifyPayloadHash(notification, deflated);
                Wa.HistorySync sync =
                    HistorySyncManager.decodePayload(deflated);
                HistorySyncManager.Chunk chunk = HistorySyncManager.process(
                    notification, sync, identityManager, messageSecrets,
                    ownJids());
                syncLegacyLidMap();
                return chunk;
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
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

    /** Asks the primary phone to regenerate one failed history chunk. */
    public CompletableFuture<String> requestHistoryChunkRetry(
            Wa.Message.HistorySyncNotification notification,
            String chunkNotificationId) {
        return sendPeerMessage(HistorySyncManager.buildChunkRetryRequest(
            notification, chunkNotificationId));
    }

    /**
     * History notifications are self-only protocol messages. Automatic
     * download runs off the reader thread; duplicates of a chunk already
     * processed are dropped.
     *
     * @return true when the decoded message was a history notification
     */
    private boolean handleHistorySyncNotification(
            MessageReceiver.Decoded decoded) {
        var notification = HistorySyncManager.notificationOf(decoded.message());
        if (notification.isEmpty()) return false;
        if (!isOwnSender(decoded.senderJid())) {
            LOG.warn("Dropping history sync notification from non-own sender {}",
                decoded.senderJid());
            return true;
        }
        if (!autoHistorySyncDownload) return false;
        Wa.Message.HistorySyncNotification notif = notification.get();
        String key = notif.getSyncType() + "\n" + notif.getChunkOrder()
            + "\n" + notif.getOriginalMessageId();
        if (historyChunksDone.contains(key)
                || !historyChunksInFlight.add(key)) {
            LOG.debug("Skipping duplicate history chunk {}", key);
            return true;
        }
        downloadHistorySync(notif).whenComplete((chunk, err) -> {
            historyChunksInFlight.remove(key);
            if (err != null) {
                LOG.warn("History sync chunk {} failed: {}", key,
                    err.toString());
                return;
            }
            if (historyChunksDone.size() > 512) historyChunksDone.clear();
            historyChunksDone.add(key);
            LOG.info("History sync {} chunk {}: {} conversations, "
                    + "{} messages, extracted {} mappings, {} tctokens, "
                    + "{} secrets",
                notif.getSyncType(), notif.getChunkOrder(),
                chunk.conversations().size(), chunk.messages().size(),
                chunk.extraction().lidMappings(),
                chunk.extraction().privacyTokens(),
                chunk.extraction().messageSecrets());
            try { listener.onHistorySync(chunk); }
            catch (Throwable t) {
                LOG.warn("listener.onHistorySync threw", t);
            }
            dispatchTypedEvents(TypedEvents.historyEvents(chunk));
            if (!notif.getDirectPath().isBlank()) {
                deleteMedia(notif.getDirectPath(),
                    notif.getFileEncSha256().toByteArray(),
                    MediaCrypto.MediaType.HISTORY);
            }
        });
        return true;
    }

    /**
     * Answers retry receipts by re-encrypting the original message for the
     * single requesting device. Group resends embed a fresh sender-key
     * distribution message; own-device resends are wrapped as
     * device-sent messages. A fresh pre-key bundle in the receipt (or a
     * stale session at retry count two and above) rebuilds the session
     * before encrypting.
     */
    private void handleRetryReceipt(BinaryNode receipt) {
        for (RetryManager.RetryRequest request
                : RetryManager.parseRetryReceipt(receipt, ownJids())) {
            handleRetryRequest(receipt, request);
        }
    }

    private void handleRetryRequest(BinaryNode receipt,
                                    RetryManager.RetryRequest request) {
        String counterKey = request.requesterJid() + "\n" + request.msgId();
        int internalCount = incomingRetryCounters.merge(counterKey, 1, Integer::sum);
        if (internalCount > maxIncomingRetryRequests) {
            LOG.warn("Dropping retry request from {} for {}: internal counter {}",
                request.requesterJid(), request.msgId(), internalCount);
            return;
        }
        Wa.Message original = sentMessageCache.get(request.chatJid(), request.msgId())
            .map(SentMessageCache.Entry::message)
            .orElse(null);
        if (original == null && messageRetryLookup != null) {
            try {
                original = messageRetryLookup.lookup(request.requesterJid(),
                    request.chatJid(), request.msgId());
            } catch (Throwable t) {
                LOG.warn("messageRetryLookup threw for {}", request.msgId(), t);
            }
        }
        if (original == null) {
            LOG.warn("Cannot answer retry receipt for {} in {}: message not in cache",
                request.msgId(), request.chatJid());
            return;
        }

        Wa.Message plaintext = original;
        if (request.group()) {
            boolean lidAddressing = request.requesterJid() != null
                && request.requesterJid().endsWith("@lid");
            plaintext = GroupSender.withFreshSenderKeyDistribution(
                senderKeyStore, creds, request.chatJid(), lidAddressing, original);
        } else if (request.fromMe()) {
            plaintext = MessageEncoder.deviceSent(request.chatJid(), original);
        }

        String encryptionJid = retryEncryptionJid(request);
        ensureRetrySession(receipt, request, encryptionJid);

        String toJid = request.group() ? request.chatJid() : request.requesterJid();
        String participant = request.group() ? request.requesterJid() : null;
        String recipient = request.recipientJid();
        if (recipient == null && request.fromMe() && !request.group()) {
            recipient = request.chatJid();
        }
        long timestamp = request.timestamp() > 0 ? request.timestamp()
            : sentMessageCache.get(request.chatJid(), request.msgId())
                .map(SentMessageCache.Entry::timestampSeconds).orElse(0L);
        messageSendLock.lock();
        try {
            MessageSender.Result result = MessageSender.buildRetryStanza(
                protocolStore, creds, request.msgId(), toJid,
                request.requesterJid(), encryptionJid, participant, recipient,
                request.count(), timestamp, plaintext);
            send(result.stanza());
            LOG.info("Resent message id={} chat={} to device {} (retry count {})",
                request.msgId(), request.chatJid(), request.requesterJid(),
                request.count());
        } finally {
            messageSendLock.unlock();
        }
    }

    private String retryEncryptionJid(RetryManager.RetryRequest request) {
        String wire = request.requesterJid();
        if (wire == null || protocolStore == null) return wire;
        Jid wireJid = Jid.parse(wire);
        if (wireJid == null) return wire;
        if (protocolStore.containsSession(SessionBootstrap.addressFor(wireJid))) {
            return wire;
        }
        String alternateBare = IdentityManager.isLid(wire)
            ? identityManager.pnForLid(IdentityManager.bare(wire)).orElse(null)
            : identityManager.lidForPn(IdentityManager.bare(wire)).orElse(null);
        if (alternateBare == null) return wire;
        Jid alternate = Jid.parse(alternateBare);
        if (alternate == null) return wire;
        String alternateDevice = alternate.user()
            + (wireJid.device() != 0 ? ":" + wireJid.device() : "")
            + "@" + alternate.server();
        Jid alternateDeviceJid = Jid.parse(alternateDevice);
        return alternateDeviceJid != null
            && protocolStore.containsSession(
                SessionBootstrap.addressFor(alternateDeviceJid))
            ? alternateDevice : wire;
    }

    private void ensureRetrySession(BinaryNode receipt,
                                    RetryManager.RetryRequest request,
                                    String encryptionJid) {
        if (protocolStore == null || encryptionJid == null) return;
        Jid encJid = Jid.parse(encryptionJid);
        if (encJid == null) return;
        SignalProtocolAddress addr = SessionBootstrap.addressFor(encJid);

        if (request.hasKeys()) {
            try {
                var bundle = PreKeyBundleFetcher.parseRetryBundle(
                    receipt, encryptionJid);
                if (bundle != null) {
                    protocolStore.deleteSession(addr);
                    SessionBootstrap.installAll(protocolStore, creds, List.of(bundle));
                    sessionRecreateHistory.put(encryptionJid,
                        System.currentTimeMillis());
                    LOG.debug("Rebuilt session for {} from retry receipt keys",
                        encryptionJid);
                    return;
                }
            } catch (Throwable t) {
                LOG.warn("Failed to install retry bundle for {}: {}",
                    encryptionJid, t.toString());
            }
        }

        boolean missing = !protocolStore.containsSession(addr);
        long lastRecreate = sessionRecreateHistory.getOrDefault(encryptionJid, 0L);
        boolean stale = request.count() >= 2
            && System.currentTimeMillis() - lastRecreate > 3_600_000L;
        if (!missing && !stale) return;
        sessionRecreateHistory.put(encryptionJid, System.currentTimeMillis());
        try {
            if (stale) protocolStore.deleteSession(addr);
            fetchBundlesAndInstallSessions(List.of(encryptionJid))
                .get(30, TimeUnit.SECONDS);
            LOG.debug("Recreated session for {} before retry resend ({})",
                encryptionJid, missing ? "missing" : "stale");
        } catch (Exception e) {
            LOG.warn("Failed to recreate session for {}: {}",
                encryptionJid, e.toString());
        }
    }

    private static byte[] encodeUintBE(int value, int width) {
        byte[] out = new byte[width];
        for (int i = 0; i < width; i++) out[width - 1 - i] = (byte) ((value >>> (8 * i)) & 0xFF);
        return out;
    }

    public void sendReadReceipt(String chatJid, String msgId, String senderJid) {
        sendStateReceipt(chatJid, msgId, senderJid, "read");
    }

    public void sendReadReceipt(MessageReceiver.Decoded target) {
        String chatJid = target.chatJid();
        String senderJid = target.groupJid() != null || target.isPersonalStatus()
            ? target.senderJid() : null;
        if (target.isStatus()) {
            sendStatusReceipt(chatJid, target.msgId(), senderJid, "read");
        } else {
            sendReadReceipt(chatJid, target.msgId(), senderJid);
        }
    }

    /** Read/played receipt for a personal or group Status post. */
    public void sendStatusReceipt(String chatJid, String msgId,
                                  String authorJid, String type) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", msgId);
        attrs.put("type", type == null ? "read" : type);
        attrs.put("to", chatJid);
        attrs.put("class", "status");
        attrs.put("t", Long.toString(System.currentTimeMillis() / 1000));
        if (authorJid != null && !authorJid.isBlank()) {
            attrs.put("participant", authorJid);
        }
        send(new BinaryNode("receipt", attrs, null));
    }

    public void sendPlayedReceipt(String chatJid, String msgId, String senderJid) {
        sendStateReceipt(chatJid, msgId, senderJid, "played");
    }

    public void sendPlayedReceipt(MessageReceiver.Decoded target) {
        String chatJid = target.groupJid() != null ? target.groupJid() : target.senderJid();
        String senderJid = target.groupJid() != null ? target.senderJid() : null;
        sendPlayedReceipt(chatJid, target.msgId(), senderJid);
    }

    public void sendReadReceiptBatch(String chatJid, List<String> msgIds, String senderJid) {
        sendStateReceiptBatch(chatJid, msgIds, senderJid, "read");
    }

    public void sendReadSelfReceipt(String chatJid, String msgId) {
        sendStateReceipt(chatJid, msgId, null, "read-self");
    }

    public void sendPlayedSelfReceipt(String chatJid, String msgId) {
        sendStateReceipt(chatJid, msgId, null, "played-self");
    }

    public CompletableFuture<Void> sendMediaRetryReceipt(
            String messageId, String chatJid, String senderJid,
            boolean isFromMe, boolean isGroup, byte[] mediaKey) {
        return CompletableFuture.runAsync(() -> {
            try {
                if (creds == null || creds.meJid == null) {
                    throw new IllegalStateException("Not logged in");
                }
                String ownJid = Jid.bare(creds.meJid);
                byte[] retryKey = Hkdf.derive(
                    mediaKey, null, "WhatsApp Media Retry Notification".getBytes(StandardCharsets.UTF_8), 32);
                Wa.ServerErrorReceipt receipt = Wa.ServerErrorReceipt.newBuilder()
                    .setStanzaId(messageId)
                    .build();
                byte[] plaintext = receipt.toByteArray();
                byte[] iv = Bytes.random(12);
                byte[] ciphertext = AesGcm.encrypt(
                    retryKey, iv, plaintext, messageId.getBytes(StandardCharsets.UTF_8));

                Map<String, String> rmrAttrs = new LinkedHashMap<>();
                rmrAttrs.put("jid", chatJid);
                rmrAttrs.put("from_me", String.valueOf(isFromMe));
                if (isGroup && senderJid != null && !senderJid.isBlank()) {
                    rmrAttrs.put("participant", senderJid);
                }

                List<BinaryNode> encryptChildren = List.of(
                    new BinaryNode("enc_p", Map.of(), ciphertext),
                    new BinaryNode("enc_iv", Map.of(), iv)
                );

                BinaryNode encryptNode = new BinaryNode("encrypt", Map.of(), encryptChildren);
                BinaryNode rmrNode = new BinaryNode("rmr", rmrAttrs, null);

                Map<String, String> receiptAttrs = new LinkedHashMap<>();
                receiptAttrs.put("id", messageId);
                receiptAttrs.put("to", ownJid);
                receiptAttrs.put("type", "server-error");

                BinaryNode receiptStanza = new BinaryNode("receipt", receiptAttrs, List.of(encryptNode, rmrNode));
                send(receiptStanza);
            } catch (Exception e) {
                LOG.error("Failed to send media retry receipt: {}", e.getMessage(), e);
                throw new RuntimeException(e);
            }
        });
    }

    public CompletableFuture<Void> sendMediaRetryReceipt(
            MessageReceiver.Decoded target, byte[] mediaKey) {
        boolean isGroup = target.groupJid() != null && !target.groupJid().isBlank();
        String chatJid = isGroup ? target.groupJid() : target.senderJid();
        String ownJid = creds != null && creds.meJid != null ? Jid.bare(creds.meJid) : "";
        boolean isFromMe = !ownJid.isBlank() && ownJid.equals(Jid.bare(target.senderJid()));
        return sendMediaRetryReceipt(target.msgId(), chatJid, target.senderJid(), isFromMe, isGroup, mediaKey);
    }

    public static Wa.MediaRetryNotification decryptMediaRetryNotification(
            byte[] ciphertext, byte[] iv, String messageId, byte[] mediaKey) {
        byte[] retryKey = Hkdf.derive(
            mediaKey, null, "WhatsApp Media Retry Notification".getBytes(StandardCharsets.UTF_8), 32);
        byte[] plaintext = AesGcm.decrypt(
            retryKey, iv, ciphertext, messageId.getBytes(StandardCharsets.UTF_8));
        try {
            return Wa.MediaRetryNotification.parseFrom(plaintext);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse MediaRetryNotification", e);
        }
    }

    private void sendStateReceipt(String chatJid, String msgId, String senderJid, String type) {
        sendStateReceiptBatch(chatJid, List.of(msgId), senderJid, type);
    }

    private void sendStateReceiptBatch(String chatJid, List<String> msgIds,
                                       String senderJid, String type) {
        if (msgIds.isEmpty()) return;
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", msgIds.get(0));
        attrs.put("type", type);
        attrs.put("to", chatJid);
        attrs.put("t", Long.toString(System.currentTimeMillis() / 1000));
        if (senderJid != null && !senderJid.isBlank()
                && (chatJid.endsWith("@g.us")
                    || StatusMessages.STATUS_BROADCAST_JID.equals(chatJid))) {
            attrs.put("participant", senderJid);
        }
        if (StatusMessages.STATUS_BROADCAST_JID.equals(chatJid)) {
            attrs.put("class", "status");
        }
        BinaryNode receipt;
        if (msgIds.size() == 1) {
            receipt = new BinaryNode("receipt", attrs, null);
        } else {
            List<BinaryNode> items = new ArrayList<>();
            for (int i = 1; i < msgIds.size(); i++) {
                items.add(BinaryNode.of("item", Map.of("id", msgIds.get(i))));
            }
            BinaryNode list = new BinaryNode("list", Map.of(), items);
            receipt = new BinaryNode("receipt", attrs, List.of(list));
        }
        send(receipt);
    }

    private void sendReceipt(BinaryNode message, String type) {
        String id = message.attr("id");
        String from = message.attr("from");
        if (id == null || from == null) return;
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("id", id);
        attrs.put("to", from);
        if ("status".equals(message.tag())
                || StatusMessages.hasGroupStatusMeta(message)) {
            attrs.put("class", "status");
        }
        if (type != null) attrs.put("type", type);
        String participant = message.attr("participant");
        if (participant != null) attrs.put("participant", participant);
        String recipient = message.attr("recipient");
        if (recipient != null) attrs.put("recipient", recipient);
        send(new BinaryNode("receipt", attrs, null));
    }

    @Override
    public void close() {
        if (!closing.compareAndSet(false, true)) return;
        connectedAtEpochSec = 0;
        if (keepalive != null) { keepalive.shutdownNow(); keepalive = null; }
        if (retryScheduler != null) { retryScheduler.shutdownNow(); retryScheduler = null; }
        if (frame != null) frame.close();
        closeLatch.countDown();
    }

    public CompletableFuture<Map<String, ContactStatus>> isOnWhatsApp(
            Collection<String> phones) {
        String iqId = newIqId();
        String sid = newIqId();
        BinaryNode q = UsyncQuery.buildContactQuery(iqId, sid, phones);
        LOG.debug("Sent contact check USync IQ id={} for {} phones", iqId, phones.size());
        return sendIqAsync(q).thenApply(UsyncQuery::parseContactResult);
    }

    public void sendChatPresence(String chatJid, ChatPresence state) {
        BinaryNode child;
        if (state == ChatPresence.COMPOSING) {
            child = new BinaryNode("composing", Map.of("media", "text"), null);
        } else if (state == ChatPresence.RECORDING) {
            child = new BinaryNode("composing", Map.of("media", "audio"), null);
        } else {
            child = new BinaryNode("paused", Map.of(), null);
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("to", chatJid);
        if (creds != null) {
            String from = chatJid != null && chatJid.endsWith("@lid") && creds.meLid != null
                ? IdentityManager.bare(creds.meLid) : IdentityManager.bare(creds.meJid);
            if (from != null) attrs.put("from", from);
        }
        BinaryNode stanza = new BinaryNode("chatstate", attrs, List.of(child));
        send(stanza);
        LOG.debug("Sent chat presence state={} to={}", state, chatJid);
    }

    public void sendPresence(boolean available) {
        BinaryNode stanza = new BinaryNode("presence", Map.of(
            "type", available ? "available" : "unavailable"
        ), null);
        send(stanza);
        LOG.debug("Sent presence type={}", available ? "available" : "unavailable");
    }

    public void subscribePresence(String jid) {
        if (jid == null) return;
        List<BinaryNode> children = privacyTokenEligible(jid)
            ? identityManager.validPrivacyToken(jid)
                .map(t -> List.of(PrivacyTokenStanzas.timestampedToken(t)))
                .orElse(null)
            : null;
        BinaryNode stanza = new BinaryNode("presence", Map.of(
            "type", "subscribe",
            "to", jid
        ), children);
        send(stanza);
        LOG.debug("Sent presence subscribe to={}", jid);
    }

    public CompletableFuture<ProfilePictureInfo> getProfilePictureInfo(String targetJid, boolean preview) {
        String iqId = newIqId();
        String type = preview ? "preview" : "image";
        List<BinaryNode> pictureChildren = privacyTokenEligible(targetJid)
            && abPropBool(AbProps.PROFILE_PIC_PRIVACY_TOKEN, true)
            ? identityManager.validPrivacyToken(targetJid)
                .map(t -> List.of(PrivacyTokenStanzas.timestampedToken(t)))
                .orElse(null)
            : null;
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", targetJid, "type", "get", "xmlns", "w:profile:picture", "id", iqId),
            List.of(new BinaryNode("picture", Map.of("type", type, "query", "url"), pictureChildren)));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode pic = resp.child("picture");
            if (pic == null) return null;
            String id = pic.attr("id");
            String url = pic.attr("url");
            String picType = pic.attr("type");
            String directPath = pic.attr("direct_path");
            return new ProfilePictureInfo(id, url, picType, directPath);
        });
    }

    public CompletableFuture<ProfilePictureInfo> getProfilePictureInfo(String targetJid) {
        return getProfilePictureInfo(targetJid, false);
    }

    public CompletableFuture<List<BotListInfo>> getBotList() {
        String iqId = newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "bot", "id", iqId),
            List.of(new BinaryNode("bot", Map.of("v", "2"), null)));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode bot = resp.child("bot");
            if (bot == null) return List.of();
            List<BotListInfo> list = new ArrayList<>();
            for (BinaryNode section : bot.childrenList()) {
                if (!"section".equals(section.tag())) continue;
                for (BinaryNode b : section.childrenList()) {
                    if ("bot".equals(b.tag())) {
                        String personaId = b.attr("persona_id");
                        String jid = b.attr("jid");
                        if (personaId != null || jid != null) {
                            list.add(new BotListInfo(personaId, jid));
                        }
                    }
                }
            }
            return list;
        });
    }

    public CompletableFuture<PrivacySettings> getPrivacySettings() {
        String iqId = newIqId();
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "to", Jid.SERVER_WHATSAPP,
            "type", "get",
            "xmlns", "privacy"
        ), List.of(new BinaryNode("privacy", Map.of(), null)));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode privacy = resp.child("privacy");
            Map<String, String> map = new LinkedHashMap<>();
            if (privacy != null) {
                for (BinaryNode child : privacy.childrenList()) {
                    if ("category".equals(child.tag())) {
                        String name = child.attr("name");
                        String val = child.attr("value");
                        if (name != null && val != null) map.put(name, val);
                    }
                }
            }
            return new PrivacySettings(
                map.getOrDefault("groupadd", ""),
                map.getOrDefault("last", ""),
                map.getOrDefault("status", ""),
                map.getOrDefault("profile", ""),
                map.getOrDefault("readreceipts", ""),
                map.getOrDefault("online", ""),
                map.getOrDefault("calladd", ""),
                map
            );
        });
    }

    public CompletableFuture<Void> setPrivacySetting(String category, String value) {
        String iqId = newIqId();
        BinaryNode catNode = new BinaryNode("category", Map.of(
            "name", category,
            "value", value
        ), null);
        BinaryNode privacyNode = new BinaryNode("privacy", Map.of(), List.of(catNode));
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "to", Jid.SERVER_WHATSAPP,
            "type", "set",
            "xmlns", "privacy"
        ), List.of(privacyNode));
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("Failed to set privacy setting: " + resp);
            }
        });
    }

    public CompletableFuture<Void> setDefaultDisappearingTimer(int seconds) {
        String iqId = newIqId();
        BinaryNode node = new BinaryNode("disappearing_mode", Map.of(
            "duration", String.valueOf(seconds)
        ), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "to", Jid.SERVER_WHATSAPP,
            "type", "set",
            "xmlns", "disappearing_mode"
        ), List.of(node));
        return sendIqAsync(iq).thenAccept(resp -> {
            if ("error".equals(resp.attr("type"))) {
                throw new IllegalStateException("Failed to set default disappearing timer: " + resp);
            }
        });
    }

    public CompletableFuture<String> getContactQrLink(boolean revoke) {
        String iqId = newIqId();
        BinaryNode qrNode = new BinaryNode("qr", Map.of(
            "type", "contact",
            "action", revoke ? "revoke" : "get"
        ), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "type", "set",
            "xmlns", "w:qr"
        ), List.of(qrNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode qr = resp.child("qr");
            if (qr == null) throw new IllegalStateException("no qr node in response: " + resp);
            String code = qr.attr("code");
            if (code == null) throw new IllegalStateException("no code in qr response");
            return "https://wa.me/qr/" + code;
        });
    }

    public CompletableFuture<ContactQrTarget> resolveContactQrLink(String codeOrUrl) {
        String code = codeOrUrl;
        if (code.contains("/")) code = code.substring(code.lastIndexOf('/') + 1);
        if (code.contains("?")) code = code.substring(0, code.indexOf('?'));
        String iqId = newIqId();
        BinaryNode qrNode = new BinaryNode("qr", Map.of(
            "code", code
        ), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "id", iqId,
            "type", "get",
            "xmlns", "w:qr"
        ), List.of(qrNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode qr = resp.child("qr");
            if (qr == null) throw new IllegalStateException("contact qr link not found: " + resp);
            return new ContactQrTarget(
                qr.attr("jid"),
                qr.attr("notify"),
                qr.attr("type")
            );
        });
    }

    public CompletableFuture<Map<String, UserInfo>>
            getUserInfo(Collection<String> targetJids) {
        String iqId = newIqId();
        String sid = newIqId();
        BinaryNode q = UsyncQuery.buildUserInfoQuery(iqId, sid, targetJids,
            jid -> privacyTokenEligible(jid)
                ? identityManager.validPrivacyToken(jid) : Optional.empty());
        LOG.debug("Sent user-info query id={} for {} jids", iqId, targetJids.size());
        return sendIqAsync(q).thenApply(resp -> {
            var map = UsyncQuery.parseUserInfoResult(resp);
            for (var entry : map.entrySet()) {
                learnIdentityPair(entry.getKey(), entry.getValue().lid(),
                    LidMapping.Source.USYNC);
            }
            return map;
        });
    }

    public CompletableFuture<UserInfo>
            getUserInfo(String targetJid) {
        return getUserInfo(List.of(targetJid))
            .thenApply(map -> map.get(targetJid));
    }

    public CompletableFuture<BusinessProfile> getBusinessProfile(String jid) {
        String iqId = newIqId();
        String targetJid = jid.contains("@") ? jid : jid + "@s.whatsapp.net";
        BinaryNode profileNode = new BinaryNode("profile", Map.of("jid", targetJid), null);
        BinaryNode bizNode = new BinaryNode("business_profile", Map.of("v", "244"), List.of(profileNode));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "w:biz", "id", iqId),
            List.of(bizNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode bp = resp.child("business_profile");
            if (bp == null) {
                return null;
            }
            BinaryNode prof = bp.child("profile");
            if (prof == null) {
                return null;
            }
            String address = prof.child("address") != null ? prof.child("address").textContent() : null;
            String email = prof.child("email") != null ? prof.child("email").textContent() : null;
            String description = prof.child("description") != null ? prof.child("description").textContent() : null;
            List<String> websites = new ArrayList<>();
            for (BinaryNode w : prof.children("website")) {
                if (w.textContent() != null && !w.textContent().isEmpty()) {
                    websites.add(w.textContent());
                }
            }
            List<BusinessProfile.Category> categories = new ArrayList<>();
            BinaryNode catNode = prof.child("categories");
            if (catNode != null) {
                for (BinaryNode c : catNode.children("category")) {
                    categories.add(new BusinessProfile.Category(c.attr("id"), c.textContent()));
                }
            }
            BinaryNode bhNode = prof.child("business_hours");
            String timezone = bhNode != null ? bhNode.attr("timezone") : null;
            List<BusinessProfile.BusinessHourConfig> hours = new ArrayList<>();
            if (bhNode != null) {
                for (BinaryNode h : bhNode.children("business_hours_config")) {
                    hours.add(new BusinessProfile.BusinessHourConfig(
                        h.attr("day_of_week"),
                        h.attr("mode"),
                        h.attr("open_time"),
                        h.attr("close_time")
                    ));
                }
            }
            Map<String, String> options = new HashMap<>();
            BinaryNode poNode = prof.child("profile_options");
            if (poNode != null) {
                for (BinaryNode opt : poNode.childrenList()) {
                    if (opt.textContent() != null) {
                        options.put(opt.tag(), opt.textContent());
                    }
                }
            }
            return new BusinessProfile(
                prof.attr("jid"),
                address,
                email,
                description,
                websites,
                categories,
                timezone,
                hours,
                options,
                BusinessStanzas.coverPhotoId(prof)
            );
        });
    }


    /** Catalog owner addressed by LID when a mapping is known, else as given. */
    private String catalogOwnerJid(String jid) {
        String target = jid == null || jid.isBlank()
            ? (creds != null ? creds.meJid : null)
            : (jid.contains("@") ? jid : jid + "@s.whatsapp.net");
        if (target == null) return null;
        return lidForPn(target).orElse(target);
    }

    /** Browses one page of a business catalog via MEX (own catalog when jid null). */
    public CompletableFuture<Catalog> getCatalog(String jid, int limit, String cursor) {
        String owner = catalogOwnerJid(jid);
        if (owner == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return sendMexQuery(CatalogMex.QUERY_CATALOG,
            CatalogMex.catalogVars(owner, limit <= 0 ? 10 : limit, cursor))
            .thenApply(CatalogMex::parseCatalog);
    }

    public CompletableFuture<Catalog> getCatalog(String jid) {
        return getCatalog(jid, 10, null);
    }

    /** Lists a business catalog's collections via MEX (own catalog when jid null). */
    public CompletableFuture<List<CatalogCollection>> getCollections(String jid, int limit) {
        String owner = catalogOwnerJid(jid);
        if (owner == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return sendMexQuery(CatalogMex.QUERY_COLLECTIONS,
            CatalogMex.collectionsVars(owner, limit <= 0 ? 51 : limit, null))
            .thenApply(CatalogMex::parseCollections);
    }

    /** Fetches one catalog product via MEX. */
    public CompletableFuture<CatalogProduct> getCatalogProduct(String jid, String productId) {
        String owner = catalogOwnerJid(jid);
        if (owner == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return sendMexQuery(CatalogMex.QUERY_PRODUCT,
            CatalogMex.productVars(owner, productId))
            .thenApply(CatalogMex::parseProduct);
    }

    /** Fetches one catalog collection (with its products) via MEX. */
    public CompletableFuture<CatalogCollection> getCatalogCollection(
            String jid, String collectionId, int limit, String cursor) {
        String owner = catalogOwnerJid(jid);
        if (owner == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        return sendMexQuery(CatalogMex.QUERY_SINGLE_COLLECTION,
            CatalogMex.singleCollectionVars(owner, collectionId,
                limit <= 0 ? 51 : limit, cursor))
            .thenApply(CatalogMex::parseSingleCollection);
    }


    private String ownCatalogJid() {
        if (creds != null && creds.meLid != null && !creds.meLid.isBlank()) {
            return creds.meLid;
        }
        return creds != null ? creds.meJid : null;
    }

    private CompletableFuture<CatalogWrite.AccessToken> businessAccessToken() {
        CatalogWrite.AccessToken cached = businessAccessToken;
        if (cached != null) return CompletableFuture.completedFuture(cached);
        CompletableFuture<CatalogWrite.AccessToken> pending =
            businessAccessTokenPending;
        if (pending != null) return pending;
        CompletableFuture<CatalogWrite.AccessToken> created =
            acquireBusinessAccessToken(0).whenComplete((token, error) -> {
                if (token != null) businessAccessToken = token;
                businessAccessTokenPending = null;
            });
        businessAccessTokenPending = created;
        return created;
    }

    private CompletableFuture<CatalogWrite.AccessToken> acquireBusinessAccessToken(
            int attempt) {
        CompletableFuture<String> nonceFuture = new CompletableFuture<>();
        businessNonceWaiter = nonceFuture;
        CompletableFuture<String> timedNonce = nonceFuture.orTimeout(
            30, TimeUnit.SECONDS);
        return sendIqAsync(CatalogWrite.silentNonceRequest(newIqId()))
            .thenCompose(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "business nonce request rejected: " + resp);
                }
                BinaryNode result = resp.child("result");
                String status = result != null ? result.attr("status") : null;
                if ("RecoveryRequired".equals(status)) {
                    throw new IllegalStateException(
                        "business access token recovery is required on the primary device");
                }
                if (status != null && !"Success".equals(status)) {
                    throw new IllegalStateException(
                        "unexpected business nonce response status: " + status);
                }
                return timedNonce;
            })
            .thenCompose(nonce -> sendIqAsync(
                CatalogWrite.accessTokenRequest(newIqId(), nonce)))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "business access token request rejected: " + resp);
                }
                CatalogWrite.AccessToken token =
                    CatalogWrite.parseAccessTokenResponse(resp);
                if (token == null) {
                    throw new IllegalStateException(
                        "business access token response missing access_token or business_person");
                }
                return token;
            })
            .whenComplete((token, error) -> {
                if (businessNonceWaiter == nonceFuture) {
                    businessNonceWaiter = null;
                }
            })
            .exceptionallyCompose(error -> {
                Throwable cause = error instanceof CompletionException
                    && error.getCause() != null ? error.getCause() : error;
                if (attempt == 0 && cause.getMessage() != null
                        && cause.getMessage().contains("432")) {
                    return acquireBusinessAccessToken(1);
                }
                return CompletableFuture.failedFuture(cause);
            });
    }

    private CompletableFuture<String> executeCatalogMutation(
            String docId, String inputJson) {
        return executeCatalogMutation(docId, inputJson, 0);
    }

    private CompletableFuture<String> executeCatalogMutation(
            String docId, String inputJson, int attempt) {
        return businessAccessToken().thenCompose(token -> {
            String input = inputJson.substring(0, inputJson.length() - 1)
                + ",\"actor_id\":" + NewsletterMex.jsonString(token.actorId())
                + "}";
            String body = "{\"access_token\":"
                + NewsletterMex.jsonString(token.token())
                + ",\"doc_id\":" + NewsletterMex.jsonString(docId)
                + ",\"variables\":{\"input\":" + input + "}"
                + ",\"locale\":\"en_US\"}";
            HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15)).build();
            HttpRequest.Builder request = HttpRequest.newBuilder(
                    URI.create(CatalogWrite.FACEBOOK_GRAPHQL_ENDPOINT))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("Origin", "https://web.whatsapp.com")
                .header("Referer", "https://web.whatsapp.com/")
                .timeout(Duration.ofSeconds(60))
                .POST(HttpRequest.BodyPublishers.ofString(body));
            Jid me = creds != null ? Jid.parse(creds.meJid) : null;
            if (me != null && me.device() > 0) {
                request.header("X-WA-Device-ID", String.valueOf(me.device()));
            }
            return http.sendAsync(request.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenCompose(resp -> {
                    Map<String, Object> envelope =
                        NewsletterMex.parseObject(resp.body());
                    Object data = envelope != null ? envelope.get("data") : null;
                    List<Object> errors = envelope != null
                        ? NewsletterMex.list(envelope.get("errors")) : List.of();
                    if (resp.statusCode() < 200 || resp.statusCode() >= 300
                            || !errors.isEmpty() || data == null) {
                        boolean authError = resp.statusCode() == 401
                            || resp.statusCode() == 403
                            || errors.stream().anyMatch(entry -> {
                                Map<String, Object> err =
                                    NewsletterMex.map(entry);
                                long code = err != null
                                    ? NewsletterMex.num(err.get("code")) : 0L;
                                return code == 190 || code == 400;
                            });
                        if (authError && attempt == 0) {
                            if (businessAccessToken == token) {
                                businessAccessToken = null;
                            }
                            return executeCatalogMutation(docId, inputJson, 1);
                        }
                        throw new IllegalStateException(
                            "catalog GraphQL mutation failed: HTTP "
                                + resp.statusCode() + " " + resp.body());
                    }
                    return CompletableFuture.completedFuture(
                        catalogDataJson(data));
                });
        });
    }

    private static String catalogDataJson(Object data) {
        if (data instanceof Map<?, ?> map) {
            StringBuilder out = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) out.append(',');
                first = false;
                out.append(NewsletterMex.jsonString(String.valueOf(entry.getKey())))
                    .append(':').append(catalogDataJson(entry.getValue()));
            }
            return out.append('}').toString();
        }
        if (data instanceof List<?> list) {
            StringBuilder out = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) out.append(',');
                out.append(catalogDataJson(list.get(i)));
            }
            return out.append(']').toString();
        }
        if (data instanceof String text) return NewsletterMex.jsonString(text);
        if (data instanceof Number || data instanceof Boolean) {
            return String.valueOf(data);
        }
        return "null";
    }

    private CompletableFuture<CatalogWrite.ProductInput> uploadProductImages(
            CatalogWrite.ProductInput input) {
        List<byte[]> images = input.imageBytes();
        if (images == null || images.isEmpty()) {
            return CompletableFuture.completedFuture(input);
        }
        return refreshMediaConn().thenCompose(conn -> {
            List<CompletableFuture<String>> uploads = new ArrayList<>();
            for (byte[] image : images) {
                uploads.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return MediaUploader.uploadProductCatalogImage(
                            conn, image).url();
                    } catch (Exception e) {
                        throw new CompletionException(e);
                    }
                }));
            }
            return CompletableFuture.allOf(
                    uploads.toArray(new CompletableFuture[0]))
                .thenApply(ignored -> {
                    List<String> urls = new ArrayList<>();
                    if (input.imageUrls() != null) urls.addAll(input.imageUrls());
                    for (CompletableFuture<String> upload : uploads) {
                        urls.add(upload.join());
                    }
                    return input.withImageUrls(urls);
                });
        });
    }

    public CompletableFuture<CatalogProduct> createProduct(
            CatalogWrite.ProductInput input) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateProduct(input);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        CatalogWrite.ProductInput withHidden = input.hidden() != null ? input
            : new CatalogWrite.ProductInput(input.name(), input.description(),
                input.price1000(), input.currency(), input.retailerId(),
                input.url(), false, input.imageUrls(), input.imageBytes(),
                input.originCountryCode());
        return uploadProductImages(withHidden).thenCompose(prepared ->
            executeCatalogMutation(CatalogWrite.DOC_ADD_PRODUCT,
                CatalogWrite.addProductInput(bizJid, prepared))
                .thenApply(json -> {
                    CatalogProduct product = CatalogWrite.parseProductMutation(
                        json, "xfb_whatsapp_catalog_add_product");
                    if (product == null) {
                        throw new IllegalStateException(
                            "catalog add product response missing product: " + json);
                    }
                    return product;
                }));
    }

    public CompletableFuture<CatalogProduct> updateProduct(
            String productId, CatalogWrite.ProductInput input) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateIds(List.of(productId));
            CatalogWrite.validateProduct(input);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return uploadProductImages(input).thenCompose(prepared ->
            executeCatalogMutation(CatalogWrite.DOC_EDIT_PRODUCT,
                CatalogWrite.editProductInput(bizJid, productId, prepared))
                .thenApply(json -> {
                    CatalogProduct product = CatalogWrite.parseProductMutation(
                        json, "xfb_whatsapp_catalog_edit_product");
                    if (product == null) {
                        throw new IllegalStateException(
                            "catalog edit product response missing product: " + json);
                    }
                    return product;
                }));
    }

    public CompletableFuture<Integer> deleteProducts(List<String> productIds) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateIds(productIds);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return executeCatalogMutation(CatalogWrite.DOC_DELETE_PRODUCT,
            CatalogWrite.deleteProductInput(bizJid, productIds))
            .thenApply(json -> {
                int deleted = CatalogWrite.parseDeletedCount(json);
                if (deleted < 0) {
                    throw new IllegalStateException(
                        "catalog delete product response missing deleted_count: "
                            + json);
                }
                return deleted;
            });
    }

    public CompletableFuture<CatalogWrite.CollectionResult> createCollection(
            String name, List<String> productIds) {
        return createCollection(name, productIds, null);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> createCollection(
            String name, List<String> productIds, String catalogSessionId) {
        String bizJid = ownCatalogJid();
        if (bizJid == null || name == null || name.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                bizJid == null ? "Not logged in" : "collection name is required"));
        }
        try {
            CatalogWrite.validateIds(productIds);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return executeCatalogMutation(CatalogWrite.DOC_CREATE_COLLECTION,
            CatalogWrite.createCollectionInput(
                bizJid, name, productIds, catalogSessionId))
            .thenApply(json -> requireCollectionResult(json,
                "xfb_whatsapp_catalog_create_collection"));
    }

    public CompletableFuture<CatalogWrite.CollectionResult> updateCollection(
            String collectionId, String name, List<String> add,
            List<String> remove) {
        return updateCollection(collectionId, name, add, remove, null);
    }

    public CompletableFuture<CatalogWrite.CollectionResult> updateCollection(
            String collectionId, String name, List<String> add,
            List<String> remove, String catalogSessionId) {
        String bizJid = ownCatalogJid();
        boolean empty = (name == null || name.isBlank())
            && (add == null || add.isEmpty())
            && (remove == null || remove.isEmpty());
        if (bizJid == null || collectionId == null || collectionId.isBlank()
                || empty) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                bizJid == null ? "Not logged in" : "invalid collection update"));
        }
        return executeCatalogMutation(CatalogWrite.DOC_UPDATE_COLLECTION,
            CatalogWrite.updateCollectionInput(bizJid, collectionId, name,
                add, remove, catalogSessionId))
            .thenApply(json -> requireCollectionResult(json,
                "xfb_whatsapp_catalog_update_collection"));
    }

    private CatalogWrite.CollectionResult requireCollectionResult(
            String json, String root) {
        CatalogWrite.CollectionResult result =
            CatalogWrite.parseCollectionResult(json, root);
        if (result == null || result.id() == null) {
            throw new IllegalStateException(
                "catalog collection response missing collection: " + json);
        }
        return result;
    }

    public CompletableFuture<Void> deleteCollections(List<String> collectionIds) {
        return deleteCollections(collectionIds, null);
    }

    public CompletableFuture<Void> deleteCollections(
            List<String> collectionIds, String catalogSessionId) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateIds(collectionIds);
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return executeCatalogMutation(CatalogWrite.DOC_DELETE_COLLECTIONS,
            CatalogWrite.deleteCollectionsInput(
                bizJid, collectionIds, catalogSessionId))
            .thenApply(json -> {
                if (!CatalogWrite.parseSuccess(json,
                        "xfb_whatsapp_catalog_delete_collections")) {
                    throw new IllegalStateException(
                        "catalog delete collections failed: " + json);
                }
                return null;
            });
    }

    public CompletableFuture<Void> reorderCollections(
            List<CatalogWrite.CollectionMove> moves) {
        String bizJid = ownCatalogJid();
        if (bizJid == null || moves == null || moves.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                bizJid == null ? "Not logged in" : "collection moves are required"));
        }
        return executeCatalogMutation(CatalogWrite.DOC_REORDER_COLLECTIONS,
            CatalogWrite.reorderCollectionsInput(bizJid, moves))
            .thenApply(json -> {
                if (!CatalogWrite.parseSuccess(json,
                        "xfb_whatsapp_catalog_update_collection_list")) {
                    throw new IllegalStateException(
                        "catalog reorder collections failed: " + json);
                }
                return null;
            });
    }

    public CompletableFuture<Void> setProductVisibility(
            String productId, boolean visible) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        try {
            CatalogWrite.validateIds(List.of(productId));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
        return executeCatalogMutation(CatalogWrite.DOC_PRODUCT_VISIBILITY,
            CatalogWrite.productVisibilityInput(bizJid, productId, visible))
            .thenApply(json -> {
                if (!CatalogWrite.parseSuccess(json,
                        "xfb_whatsapp_catalog_product_visibility_update")) {
                    throw new IllegalStateException(
                        "catalog product visibility update failed: " + json);
                }
                return null;
            });
    }

    public CompletableFuture<Boolean> setCartEnabled(boolean enabled) {
        String bizJid = ownCatalogJid();
        if (bizJid == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("Not logged in"));
        }
        return executeCatalogMutation(CatalogWrite.DOC_CART_ENABLED,
            CatalogWrite.cartEnabledInput(bizJid, enabled))
            .thenApply(json -> {
                Boolean value = CatalogWrite.parseCartEnabled(json);
                if (value == null) {
                    throw new IllegalStateException(
                        "catalog cart setting response missing cart_enabled: "
                            + json);
                }
                return value;
            });
    }

    public CompletableFuture<String> sendProductMessage(
            String chatJid, CatalogProduct product, String businessOwnerJid,
            String body, String footer) {
        try {
            return sendMessage(chatJid, CatalogWrite.productMessage(
                product, businessOwnerJid, body, footer));
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CompletableFuture<String> sendProductMessage(
            String chatJid, String productId, String title, String description,
            String currency, long price1000, String businessOwnerJid,
            String body, String footer) {
        return sendMessage(chatJid, CatalogWrite.productMessage(productId, title,
            description, currency, price1000, businessOwnerJid, body, footer));
    }


    public BusinessAgents businessAgents() {
        return businessAgents;
    }

    public CompletableFuture<BusinessAgents> syncBusinessAgents() {
        return requestAppStateSync(PatchName.REGULAR, 0L)
            .thenApply(ignored -> businessAgents);
    }

    public java.util.List<BusinessAgents.Agent> getBusinessAgents() {
        return businessAgents.agents();
    }

    public java.util.List<BusinessAgents.Assignment> getChatAssignments() {
        return businessAgents.assignments();
    }

    public BusinessAgents.Agent getAssignedAgent(String chatJid) {
        return businessAgents.assignedAgent(chatJid);
    }

    public java.util.List<String> getAssignedChats(String agentId) {
        return businessAgents.assignedChats(agentId);
    }

    public CompletableFuture<String> updateBusinessCoverPhoto(byte[] imageBytes) {
        return refreshMediaConn().thenCompose(conn ->
            CompletableFuture.supplyAsync(() -> {
                try {
                    return MediaUploader.uploadBizCoverPhoto(conn, imageBytes);
                } catch (Exception e) {
                    throw new java.util.concurrent.CompletionException(e);
                }
            })).thenCompose(upload -> setBusinessCoverPhoto(upload)
                .thenApply(ignored -> upload.id()));
    }

    public CompletableFuture<BinaryNode> setBusinessCoverPhoto(
            BusinessStanzas.CoverPhotoUpload upload) {
        return sendIqAsync(BusinessStanzas.coverPhotoIq(newIqId(), upload))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "business cover photo update rejected: " + resp);
                }
                return resp;
            });
    }

    public CompletableFuture<BinaryNode> removeBusinessCoverPhoto(String coverPhotoId) {
        return sendIqAsync(BusinessStanzas.removeCoverPhotoIq(newIqId(), coverPhotoId))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "business cover photo removal rejected: " + resp);
                }
                return resp;
            });
    }

    /** Edits the own business profile with a delta {@code w:biz} IQ. */
    public CompletableFuture<BinaryNode> updateBusinessProfile(
            BusinessStanzas.EditProfile edit) {
        return sendIqAsync(BusinessStanzas.editBusinessProfileIq(newIqId(), edit));
    }

    public CompletableFuture<BusinessMessageLinkTarget> resolveBusinessMessageLink(String codeOrUrl) {
        String code = codeOrUrl;
        if (code.contains("/")) code = code.substring(code.lastIndexOf('/') + 1);
        if (code.contains("?")) code = code.substring(0, code.indexOf('?'));
        String iqId = newIqId();
        BinaryNode qrNode = new BinaryNode("qr", Map.of("code", code), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("type", "get", "xmlns", "w:qr", "id", iqId),
            List.of(qrNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode child = resp.child("qr");
            if (child == null) {
                return null;
            }
            String jid = child.attr("jid");
            String pushName = child.attr("notify");
            String message = child.child("message") != null ? child.child("message").textContent() : null;
            BinaryNode biz = child.child("business");
            boolean isSigned = false;
            String verifiedName = null;
            String verifiedLevel = null;
            if (biz != null) {
                isSigned = "true".equalsIgnoreCase(biz.attr("is_signed"));
                verifiedName = biz.attr("verified_name");
                verifiedLevel = biz.attr("verified_level");
            }
            return new BusinessMessageLinkTarget(
                jid,
                pushName,
                message,
                isSigned,
                verifiedName,
                verifiedLevel
            );
        });
    }

    public CompletableFuture<String> getStatus(String targetJid) {
        String iqId = newIqId();
        Map<String, String> attrs = new HashMap<>();
        if (targetJid != null && !targetJid.isBlank()) {
            attrs.put("jid", targetJid.contains("@") ? targetJid : targetJid + "@s.whatsapp.net");
        }
        BinaryNode statusNode = new BinaryNode("status", attrs, null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "status", "id", iqId),
            List.of(statusNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode s = resp.child("status");
            return s != null ? s.textContent() : null;
        });
    }

    public CompletableFuture<Void> setGroupJoinApprovalMode(String groupJid, boolean approvalRequired) {
        String iqId = newIqId();
        BinaryNode groupJoin = new BinaryNode("group_join", Map.of("state", approvalRequired ? "on" : "off"), null);
        BinaryNode approvalNode = new BinaryNode("membership_approval_mode", Map.of(), List.of(groupJoin));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:g2", "id", iqId),
            List.of(approvalNode));
        return sendIqAsync(iq).thenApply(resp -> null);
    }

    public CompletableFuture<Void> setGroupMemberAddMode(String groupJid, boolean adminOnly) {
        String iqId = newIqId();
        String modeStr = adminOnly ? "admin_add" : "all_member_add";
        BinaryNode modeNode = new BinaryNode("member_add_mode", Map.of(), modeStr.getBytes(StandardCharsets.UTF_8));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:g2", "id", iqId),
            List.of(modeNode));
        return sendIqAsync(iq).thenApply(resp -> null);
    }

    public CompletableFuture<List<GroupJoinRequest>> getGroupRequestParticipants(String groupJid) {
        String iqId = newIqId();
        BinaryNode reqNode = new BinaryNode("membership_approval_requests", Map.of(), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "get", "xmlns", "w:g2", "id", iqId),
            List.of(reqNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode reqs = resp.child("membership_approval_requests");
            List<GroupJoinRequest> list = new ArrayList<>();
            if (reqs != null) {
                for (BinaryNode item : reqs.children("membership_approval_request")) {
                    String jid = item.attr("jid");
                    long time = 0L;
                    try {
                        String tStr = item.attr("request_time");
                        if (tStr != null && !tStr.isEmpty()) {
                            time = Long.parseLong(tStr);
                        }
                    } catch (Exception ignored) {}
                    if (jid != null) {
                        list.add(new GroupJoinRequest(jid, time));
                    }
                }
            }
            return list;
        });
    }

    public CompletableFuture<Void> updateGroupRequestParticipants(
            String groupJid, List<String> userJids, boolean approve) {
        String iqId = newIqId();
        String action = approve ? "approve" : "reject";
        List<BinaryNode> participants = new ArrayList<>();
        for (String jid : userJids) {
            participants.add(new BinaryNode("participant", Map.of("jid", jid), null));
        }
        BinaryNode actionNode = new BinaryNode(action, Map.of(), participants);
        BinaryNode reqAction = new BinaryNode("membership_requests_action", Map.of(), List.of(actionNode));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:g2", "id", iqId),
            List.of(reqAction));
        return sendIqAsync(iq).thenApply(resp -> null);
    }

    public CompletableFuture<List<CommunitySubGroup>> getSubGroups(String communityJid) {
        return sendIqAsync(CommunityStanzas.subGroupsIq(newIqId(), communityJid))
            .thenApply(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("getSubGroups rejected: " + resp);
                }
                return CommunityStanzas.parseSubGroups(resp);
            });
    }

    /** Fetches the community announcement group (its default subgroup), or null. */
    public CompletableFuture<CommunitySubGroup> getAnnouncementGroup(String communityJid) {
        return getSubGroups(communityJid)
            .thenApply(CommunityStanzas::announcementGroup);
    }

    public CompletableFuture<List<String>> getLinkedGroupsParticipants(String communityJid) {
        String iqId = newIqId();
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", communityJid, "type", "get", "xmlns", "w:g2", "id", iqId),
            List.of(new BinaryNode("linked_groups_participants", Map.of(), null)));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode node = resp.child("linked_groups_participants");
            if (node == null) return List.of();
            List<String> list = new ArrayList<>();
            for (BinaryNode child : node.childrenList()) {
                if ("participant".equals(child.tag()) && child.attr("jid") != null) {
                    list.add(child.attr("jid"));
                }
            }
            return list;
        });
    }

    public CompletableFuture<Void> linkGroup(String communityJid, String childGroupJid) {
        return linkGroup(communityJid, childGroupJid, false);
    }

    /**
     * Links an existing group under a community. Hidden groups are not listed
     * to community members who are not in them; visibility is fixed at link
     * time and can only change by unlinking and re-linking.
     */
    public CompletableFuture<Void> linkGroup(
            String communityJid, String childGroupJid, boolean hidden) {
        return sendIqAsync(CommunityStanzas.linkGroupIq(
                newIqId(), communityJid, childGroupJid, hidden))
            .thenAccept(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("linkGroup rejected: " + resp);
                }
            });
    }

    public CompletableFuture<Void> unlinkGroup(String communityJid, String childGroupJid) {
        return sendIqAsync(CommunityStanzas.unlinkGroupIq(
                newIqId(), communityJid, childGroupJid))
            .thenAccept(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException("unlinkGroup rejected: " + resp);
                }
            });
    }

    /** Membership setting: whether non-admin members may create subgroups. */
    public CompletableFuture<Void> setCommunityAllowNonAdminSubGroupCreation(
            String communityJid, boolean allow) {
        return sendIqAsync(CommunityStanzas.allowNonAdminSubGroupCreationIq(
                newIqId(), communityJid, allow))
            .thenAccept(resp -> {
                if ("error".equals(resp.attr("type"))) {
                    throw new IllegalStateException(
                        "setCommunityAllowNonAdminSubGroupCreation rejected: " + resp);
                }
            });
    }

    /** Membership setting: admin approval required to join the community. */
    public CompletableFuture<Void> setCommunityJoinApprovalMode(
            String communityJid, boolean approvalRequired) {
        return setGroupJoinApprovalMode(communityJid, approvalRequired);
    }

    /** Membership setting: only admins may add members to the community. */
    public CompletableFuture<Void> setCommunityMemberAddMode(
            String communityJid, boolean adminOnly) {
        return setGroupMemberAddMode(communityJid, adminOnly);
    }

    /** Pending community join requests awaiting admin approval. */
    public CompletableFuture<List<GroupJoinRequest>> getCommunityRequestParticipants(
            String communityJid) {
        return getGroupRequestParticipants(communityJid);
    }

    /** Approves or rejects pending community join requests. */
    public CompletableFuture<Void> updateCommunityRequestParticipants(
            String communityJid, List<String> userJids, boolean approve) {
        return updateGroupRequestParticipants(communityJid, userJids, approve);
    }

    public CompletableFuture<BinaryNode> getGroupInfoFromInvite(String groupJid, String inviterJid, String code, long expiration) {
        String iqId = newIqId();
        BinaryNode addReq = new BinaryNode("add_request", Map.of("code", code, "expiration", String.valueOf(expiration), "admin", inviterJid), null);
        BinaryNode query = new BinaryNode("query", Map.of(), List.of(addReq));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "get", "xmlns", "w:g2", "id", iqId),
            List.of(query));
        return sendIqAsync(iq);
    }

    public CompletableFuture<Void> joinGroupWithInvite(String groupJid, String inviterJid, String code, long expiration) {
        String iqId = newIqId();
        BinaryNode acceptNode = new BinaryNode("accept", Map.of("code", code, "expiration", String.valueOf(expiration), "admin", inviterJid), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", groupJid, "type", "set", "xmlns", "w:g2", "id", iqId),
            List.of(acceptNode));
        return sendIqAsync(iq).thenApply(resp -> null);
    }

    public List<CallSignaling.Info> activeCalls() {
        return List.copyOf(activeCallMap.values());
    }

    private String ownCallCreator() {
        if (creds != null && creds.meLid != null && !creds.meLid.isBlank()) {
            Jid lid = Jid.parse(creds.meLid);
            if (lid != null) return lid.user() + ":" + lid.device() + "@lid";
        }
        Jid me = creds == null ? null : Jid.parse(creds.meJid);
        if (me == null) throw new IllegalStateException("Not logged in");
        return me.user() + ":" + me.device() + "@" + Jid.SERVER_WHATSAPP;
    }

    private String resolveCallPeer(String peerJid) {
        String bare = Jid.bare(peerJid);
        if (bare == null) throw new IllegalArgumentException("invalid peer JID");
        if (bare.endsWith("@lid")) return bare;
        return identityManager.lidForPn(bare).orElse(bare);
    }

    public CompletableFuture<CallSignaling.Info> startCall(String peerJid, boolean video) {
        if (creds == null || creds.meJid == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        String peer = resolveCallPeer(peerJid);
        String creator = ownCallCreator();
        String callId = CallSignaling.newCallId();
        byte[] callKey = CallSignaling.newCallKey();
        return queryDevices(List.of(peer)).thenCompose(devicesMap -> {
            var devices = devicesMap.getOrDefault(peer, List.of());
            if (devices.isEmpty()) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("no devices found for " + peer));
            }
            Jid base = Jid.parse(peer);
            List<String> deviceJids = new ArrayList<>();
            for (var d : devices) {
                deviceJids.add(d.asJid(base.user(), base.server()).asString());
            }
            return fetchBundlesAndInstallSessions(deviceJids).thenApply(addresses -> {
                messageSendLock.lock();
                try {
                    var keyNode = MessageSender.buildCallKeyNode(
                        protocolStore, deviceJids,
                        CallSignaling.callKeyMessage(callKey));
                    byte[] privacy = null;
                    if (privacyTokenEligible(peer)) {
                        privacy = identityManager.validPrivacyToken(peer)
                            .filter(PrivacyToken::hasToken)
                            .map(PrivacyToken::token).orElse(null);
                    }
                    byte[] deviceIdentity = keyNode.includeDeviceIdentity()
                        && creds.account != null
                        ? MessageSender.encodeDeviceIdentityForSend(creds.account)
                        : null;
                    String offerStanzaId = generateMessageId();
                    pendingCallAckMap.put(offerStanzaId, callId);
                    callDestinationMap.put(callId, List.copyOf(deviceJids));
                    send(CallSignaling.offer(offerStanzaId, peer, callId,
                        creator, video, privacy, keyNode.node(), deviceIdentity));
                    CallSignaling.Info info = new CallSignaling.Info(callId, peer,
                        creator, true, video, CallSignaling.State.OUTGOING, callKey);
                    activeCallMap.put(callId, info);
                    LOG.info("Sent call offer id={} to={} video={} devices={}",
                        callId, peer, video, deviceJids.size());
                    return info;
                } finally {
                    messageSendLock.unlock();
                }
            });
        });
    }

    private CallSignaling.Info requireCall(String callId) {
        CallSignaling.Info info = activeCallMap.get(callId);
        if (info == null) throw new IllegalStateException("unknown call " + callId);
        return info;
    }

    public CompletableFuture<Void> preacceptCall(String callId) {
        CallSignaling.Info info = requireCall(callId);
        send(CallSignaling.preaccept(generateMessageId(), info.peerJid(),
            callId, info.creator(), info.video()));
        activeCallMap.put(callId, info.withState(CallSignaling.State.RINGING));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> acceptCall(String callId) {
        CallSignaling.Info info = requireCall(callId);
        send(CallSignaling.accept(generateMessageId(), info.peerJid(),
            callId, info.creator(), info.video()));
        activeCallMap.put(callId, info.withState(CallSignaling.State.ACCEPTED));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> rejectCall(String callId) {
        CallSignaling.Info info = requireCall(callId);
        send(CallSignaling.reject(generateMessageId(), info.peerJid(),
            callId, info.creator()));
        activeCallMap.remove(callId);
        closeCallMedia(callId);
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> rejectCall(String callFrom, String callId) {
        if (creds == null || creds.meJid == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        String cleanFrom = Jid.bare(callFrom);
        CallSignaling.Info info = activeCallMap.remove(callId);
        String creator = info != null ? info.creator() : cleanFrom;
        send(CallSignaling.reject(generateMessageId(), cleanFrom, callId, creator));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> terminateCall(String callId, String reason) {
        CallSignaling.Info info = requireCall(callId);
        send(CallSignaling.terminate(generateMessageId(), info.peerJid(),
            callId, info.creator(), reason));
        activeCallMap.remove(callId);
        closeCallMedia(callId);
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<Void> muteCall(String callId, boolean muted) {
        CallSignaling.Info info = requireCall(callId);
        send(CallSignaling.mute(generateMessageId(), info.peerJid(),
            callId, info.creator(), muted));
        return CompletableFuture.completedFuture(null);
    }

    public CallMedia.Relay callRelay(String callId) {
        return callRelayMap.get(callId);
    }

    public CompletableFuture<CallMedia.Session> startCallMedia(
            String callId, CallMedia.Listener listener) {
        CallSignaling.Info info = requireCall(callId);
        CallMedia.Relay relay = callRelayMap.get(callId);
        if (relay == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("relay allocation not received for " + callId));
        }
        if (info.callKey() == null) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("call key not available for " + callId));
        }
        CallMedia.Session existing = callMediaMap.get(callId);
        if (existing != null) return CompletableFuture.completedFuture(existing);
        try {
            String self = info.outgoing() ? info.creator() : ownCallCreator();
            String peer = info.outgoing() ? info.peerJid() : info.creator();
            CallMedia.Listener wrapped = new CallMedia.Listener() {
                @Override public void onReady(CallMedia.Endpoint endpoint) {
                    sendCallRelayLatency(callId);
                    if (listener != null) listener.onReady(endpoint);
                }
                @Override public void onFrame(byte[] frame, int sequence,
                                              long timestamp, int ssrc) {
                    if (listener != null) listener.onFrame(frame, sequence, timestamp, ssrc);
                }
                @Override public void onRtcp(byte[] packet) {
                    if (listener != null) listener.onRtcp(packet);
                }
                @Override public void onAllocateError(int code, String reason) {
                    if (listener != null) listener.onAllocateError(code, reason);
                }
                @Override public void onError(Throwable error) {
                    if (listener != null) listener.onError(error);
                }
            };
            CallMedia.Session session = CallMedia.Session.udp(callId, self, peer,
                info.callKey(), relay, wrapped);
            callMediaMap.put(callId, session);
            session.start();
            return CompletableFuture.completedFuture(session);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    public CallMedia.Session callMedia(String callId) {
        return callMediaMap.get(callId);
    }

    public void sendCallRelayLatency(String callId) {
        CallSignaling.Info info = activeCallMap.get(callId);
        CallMedia.Session session = callMediaMap.get(callId);
        if (info == null || session == null || !session.ready()) return;
        List<String> destinations = callRelayLatencySent.add(callId)
            ? callDestinationMap.get(callId) : null;
        send(CallSignaling.relayLatency(generateMessageId(), info.peerJid(),
            callId, info.creator(), session.endpoint(), session.rttMs(),
            destinations));
    }

    private void closeCallMedia(String callId) {
        CallMedia.Session session = callMediaMap.remove(callId);
        if (session != null) session.close();
        callRelayMap.remove(callId);
        callDestinationMap.remove(callId);
        callRelayLatencySent.remove(callId);
    }

    private void handleCallStanza(BinaryNode node) {
        CallSignaling.Event event = CallSignaling.parse(node);
        if (event == null) return;
        try { sendAck(node); } catch (Throwable t) {
            LOG.warn("Failed to ack call stanza", t);
        }
        CallMedia.Relay stanzaRelay = CallMedia.parseRelay(node);
        if (stanzaRelay != null && event.callId() != null) {
            callRelayMap.put(event.callId(), stanzaRelay);
            try {
                listener.onCallRelay(event.callId(), stanzaRelay);
            } catch (Throwable t) {
                LOG.warn("Failed to dispatch onCallRelay", t);
            }
        }
        if (event.kind() == CallSignaling.Kind.OFFER) {
            try { send(CallSignaling.offerReceipt(event)); } catch (Throwable t) {
                LOG.warn("Failed to send call offer receipt", t);
            }
            byte[] callKey = decryptCallKey(event);
            activeCallMap.put(event.callId(), new CallSignaling.Info(
                event.callId(), Jid.bare(event.from()), event.creator(),
                false, event.video(), CallSignaling.State.INCOMING, callKey));
        } else if (event.callId() != null) {
            CallSignaling.Info info = activeCallMap.get(event.callId());
            if (info != null) {
                switch (event.kind()) {
                    case PREACCEPT -> {
                        activeCallMap.put(event.callId(),
                            info.withState(CallSignaling.State.RINGING));
                        sendCallRelayLatency(event.callId());
                    }
                    case RELAY_LATENCY -> sendCallRelayLatency(event.callId());
                    case ACCEPT -> {
                        activeCallMap.put(event.callId(),
                            info.withState(CallSignaling.State.ACCEPTED));
                        CallMedia.Session session = callMediaMap.get(event.callId());
                        if (session != null && event.from() != null) {
                            session.updatePeer(event.from());
                        }
                        try {
                            send(CallSignaling.mute(generateMessageId(),
                                info.peerJid(), event.callId(), info.creator(), false));
                        } catch (Throwable t) {
                            LOG.warn("Failed to send call mute state", t);
                        }
                    }
                    case REJECT, TERMINATE -> {
                        activeCallMap.remove(event.callId());
                        closeCallMedia(event.callId());
                    }
                    default -> {}
                }
            }
        }
        LOG.info("Call {} id={} from={} video={}", event.kind(),
            event.callId(), event.from(), event.video());
        try {
            listener.onCall(event);
        } catch (Throwable t) {
            LOG.warn("Failed to dispatch onCall", t);
        }
    }

    private byte[] decryptCallKey(CallSignaling.Event event) {
        try {
            BinaryNode action = event.raw().childrenList().stream()
                .filter(c -> "offer".equals(c.tag())).findFirst().orElse(null);
            if (action == null) return null;
            BinaryNode enc = action.child("enc");
            if (enc == null) {
                BinaryNode destination = action.child("destination");
                if (destination != null) {
                    for (BinaryNode to : destination.children("to")) {
                        enc = to.child("enc");
                        if (enc != null) break;
                    }
                }
            }
            if (enc == null || enc.bytesContent() == null) return null;
            Jid sender = Jid.parse(event.creator());
            if (sender == null) sender = Jid.parse(event.from());
            if (sender == null) return null;
            var addr = SessionBootstrap.addressFor(sender);
            String encType = enc.attr("type", "");
            byte[] ciphertext = enc.bytesContent();
            boolean pqMessage = creds != null && kyberPreKeyStore != null
                && sessionStorage != null
                && ("pkmsg".equals(encType) || "msg".equals(encType))
                && ("pq".equals(enc.attr("session_type"))
                    || (ciphertext.length > 0 && (ciphertext[0] & 0xff) == 0x44));
            byte[] padded = pqMessage
                ? PqxdhSession.decrypt(sessionStorage, creds, kyberPreKeyStore,
                    preKeyId -> {
                        try {
                            var record = protocolStore.loadPreKey(preKeyId);
                            var pair = record.getKeyPair();
                            return new id.jawa.protocol.crypto.KeyPair25519(
                                pair.getPrivateKey().serialize(),
                                id.jawa.protocol.crypto.Curve25519.stripType(
                                    pair.getPublicKey().serialize()));
                        } catch (Exception e) {
                            return null;
                        }
                    }, sender, encType, ciphertext)
                : switch (encType) {
                case "pkmsg" -> new org.whispersystems.libsignal.SessionCipher(
                    protocolStore, addr).decrypt(
                    new org.whispersystems.libsignal.protocol.PreKeySignalMessage(
                        enc.bytesContent()));
                case "msg" -> new org.whispersystems.libsignal.SessionCipher(
                    protocolStore, addr).decrypt(
                    new org.whispersystems.libsignal.protocol.SignalMessage(
                        enc.bytesContent()));
                default -> null;
                };
            if (padded == null) return null;
            Wa.Message message = Wa.Message.parseFrom(MessageEncoder.unpad(padded));
            return CallSignaling.extractCallKey(message);
        } catch (Throwable t) {
            LOG.warn("Failed to decrypt call key for {}: {}", event.callId(), t.toString());
            return null;
        }
    }

    public CompletableFuture<Long> subscribeNewsletterLiveUpdates(String newsletterJid) {
        String iqId = newIqId();
        BinaryNode liveNode = new BinaryNode("live_updates", Map.of(), null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", newsletterJid, "type", "set", "xmlns", "newsletter", "id", iqId),
            List.of(liveNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode child = resp.child("live_updates");
            if (child != null) {
                String dStr = child.attr("duration");
                if (dStr != null) {
                    try {
                        return Long.parseLong(dStr);
                    } catch (Exception ignored) {}
                }
            }
            return 0L;
        });
    }

    public CompletableFuture<Void> markNewsletterViewed(String newsletterJid, List<Long> serverIds) {
        List<BinaryNode> items = new ArrayList<>();
        for (Long id : serverIds) {
            items.add(new BinaryNode("item", Map.of("server_id", String.valueOf(id)), null));
        }
        BinaryNode listNode = new BinaryNode("list", Map.of(), items);
        BinaryNode receiptNode = new BinaryNode("receipt",
            Map.of("to", newsletterJid, "type", "view", "id", generateMessageId()),
            List.of(listNode));
        send(receiptNode);
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<List<NewsletterMessage>>
            getNewsletterMessages(String newsletterJid, int count, Long beforeServerId) {
        String iqId = newIqId();
        Map<String, String> attrs = new HashMap<>();
        attrs.put("type", "jid");
        attrs.put("jid", newsletterJid);
        if (count > 0) {
            attrs.put("count", String.valueOf(count));
        }
        if (beforeServerId != null && beforeServerId > 0) {
            attrs.put("before", String.valueOf(beforeServerId));
        }
        BinaryNode q = new BinaryNode("messages", attrs, null);
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "newsletter", "id", iqId),
            List.of(q));
        return sendIqAsync(iq).thenApply(resp -> {
            List<NewsletterMessage> list = new ArrayList<>();
            BinaryNode msgsNode = resp.child("messages");
            if (msgsNode == null) return list;
            for (BinaryNode msgNode : msgsNode.children("message")) {
                long serverId = 0L;
                try {
                    String s = msgNode.attr("server_id");
                    if (s != null) serverId = Long.parseLong(s);
                } catch (Exception ignored) {}
                String msgId = msgNode.attr("id");
                String type = msgNode.attr("type");
                long timestamp = 0L;
                try {
                    String t = msgNode.attr("t");
                    if (t != null) timestamp = Long.parseLong(t);
                } catch (Exception ignored) {}
                int viewsCount = 0;
                BinaryNode viewsNode = msgNode.child("views_count");
                if (viewsNode != null) {
                    try {
                        String c = viewsNode.attr("count");
                        if (c != null) viewsCount = Integer.parseInt(c);
                    } catch (Exception ignored) {}
                }
                Map<String, Integer> reactions = new HashMap<>();
                BinaryNode reactsNode = msgNode.child("reactions");
                if (reactsNode != null) {
                    for (BinaryNode r : reactsNode.children("reaction")) {
                        String code = r.attr("code");
                        int rCount = 0;
                        try {
                            String c = r.attr("count");
                            if (c != null) rCount = Integer.parseInt(c);
                        } catch (Exception ignored) {}
                        if (code != null) reactions.put(code, rCount);
                    }
                }
                Wa.Message protoMsg = null;
                BinaryNode pt = msgNode.child("plaintext");
                if (pt != null && pt.bytesContent() != null) {
                    try {
                        protoMsg = Wa.Message.parseFrom(pt.bytesContent());
                    } catch (Exception ignored) {}
                }
                java.util.function.Function<String, Integer> countOf = tag -> {
                    BinaryNode n = msgNode.child(tag);
                    if (n == null || n.attr("count") == null) return null;
                    try { return Integer.parseInt(n.attr("count")); }
                    catch (Exception e) { return null; }
                };
                Map<String, Integer> votes = new HashMap<>();
                BinaryNode votesNode = msgNode.child("votes");
                if (votesNode != null) {
                    for (BinaryNode vote : votesNode.children("vote")) {
                        try {
                            votes.put(java.util.HexFormat.of().formatHex(vote.bytesContent()),
                                Integer.parseInt(vote.attr("count")));
                        } catch (Exception ignored) {}
                    }
                }
                Map<String, String> meta = new HashMap<>();
                String adminId = null, adminName = null, adminPicture = null;
                BinaryNode metaNode = msgNode.child("meta");
                if (metaNode != null) {
                    meta.putAll(metaNode.attrs());
                    BinaryNode admin = metaNode.child("admin_profile");
                    if (admin != null) {
                        adminId = admin.attr("id");
                        BinaryNode name = admin.child("name");
                        if (name != null) adminName = name.textContent();
                        BinaryNode picture = admin.child("picture");
                        if (picture != null) adminPicture = picture.attr("direct_path");
                    }
                }
                list.add(new NewsletterMessage(
                    serverId, msgId, type, timestamp, viewsCount, reactions, protoMsg,
                    msgNode.attr("edit"),
                    "true".equals(msgNode.attr("is_sender")),
                    countOf.apply("forwards_count"),
                    countOf.apply("responses_count"),
                    votes, meta, adminId, adminName, adminPicture
                ));
            }
            return list;
        });
    }

    public void disconnect() {
        close();
    }

    public CompletableFuture<Void> logout() {
        if (creds == null || creds.meJid == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        String iqId = newIqId();
        BinaryNode rmDevice = new BinaryNode("remove-companion-device", Map.of(
            "jid", creds.meJid,
            "reason", "user_initiated"
        ), null);
        BinaryNode iq = new BinaryNode("iq", Map.of(
            "to", Jid.SERVER_WHATSAPP,
            "type", "set",
            "xmlns", "md",
            "id", iqId
        ), List.of(rmDevice));
        return sendIqAsync(iq).handle((resp, err) -> {
            try {
                store.clear();
            } catch (Exception ignored) {}
            close();
            return null;
        });
    }

    public CompletableFuture<Void> updatePushName(String newPushName) {
        if (creds == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Not logged in"));
        }
        creds.pushName = newPushName;
        try {
            store.save(creds);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
        send(new BinaryNode("presence", Map.of(
            "type", "available",
            "name", newPushName
        ), null));
        return CompletableFuture.completedFuture(null);
    }

    public CompletableFuture<String> sendMexQuery(String queryId, String jsonVariables) {
        String iqId = newIqId();
        String payload = "{\"variables\":" + (jsonVariables != null && !jsonVariables.isBlank() ? jsonVariables : "{}") + "}";
        BinaryNode queryNode = new BinaryNode("query",
            Map.of("query_id", queryId),
            payload.getBytes(StandardCharsets.UTF_8));
        BinaryNode iq = new BinaryNode("iq",
            Map.of("to", Jid.SERVER_WHATSAPP, "type", "get", "xmlns", "w:mex", "id", iqId),
            List.of(queryNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode res = resp.child("result");
            return res != null ? res.textContent() : null;
        });
    }

    public CompletableFuture<Void> followNewsletter(String newsletterJid) {
        return sendMexQuery(NewsletterMex.JOIN, NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(resp -> null);
    }

    public CompletableFuture<Void> unfollowNewsletter(String newsletterJid) {
        return sendMexQuery(NewsletterMex.LEAVE, NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(resp -> null);
    }

    public CompletableFuture<Void> toggleMuteNewsletter(String newsletterJid, boolean mute) {
        return toggleMuteNewsletter(newsletterJid, false, mute);
    }

    /** Mutes follower or admin activity notifications for a channel. */
    public CompletableFuture<Void> toggleMuteNewsletter(
            String newsletterJid, boolean adminActivity, boolean mute) {
        return sendMexQuery(NewsletterMex.UPDATE_USER_SETTING,
            NewsletterMex.muteVars(newsletterJid, adminActivity, mute)).thenApply(resp -> null);
    }

    public CompletableFuture<NewsletterMetadata> getNewsletterInfo(String newsletterJid) {
        return sendMexQuery(NewsletterMex.FETCH, NewsletterMex.fetchVars(newsletterJid, false))
            .thenApply(json -> NewsletterMex.parseMetadata(json, newsletterJid));
    }

    public CompletableFuture<NewsletterMetadata> getNewsletterInfoWithInvite(String inviteCodeOrUrl) {
        String code = inviteCodeOrUrl;
        if (code.contains("/")) code = code.substring(code.lastIndexOf('/') + 1);
        if (code.contains("?")) code = code.substring(0, code.indexOf('?'));
        return sendMexQuery(NewsletterMex.FETCH, NewsletterMex.fetchVars(code, true))
            .thenApply(json -> NewsletterMex.parseMetadata(json, null));
    }

    /**
     * Creates a newsletter channel owned by the current account. The
     * newsletter-creation TOS notice is accepted first on a best-effort basis.
     */
    public CompletableFuture<NewsletterMetadata> createNewsletter(
            String name, String description, byte[] pictureJpeg) {
        return acceptTOSNotice("20601218", "5")
            .handle((ok, err) -> null)
            .thenCompose(ignored -> sendMexQuery(NewsletterMex.CREATE,
                NewsletterMex.createVars(name, description, pictureJpeg)))
            .thenApply(json -> {
                NewsletterMetadata meta = NewsletterMex.parseMetadata(json, null);
                if (meta == null) {
                    throw new IllegalStateException("newsletter create returned no envelope");
                }
                return meta;
            });
    }

    public CompletableFuture<NewsletterMetadata> createNewsletter(String name, String description) {
        return createNewsletter(name, description, null);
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

    public CompletableFuture<Void> deleteNewsletter(String newsletterJid) {
        return sendMexQuery(NewsletterMex.DELETE, NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(resp -> null);
    }

    public CompletableFuture<NewsletterAdminInfo> getNewsletterAdminInfo(String newsletterJid) {
        return sendMexQuery(NewsletterMex.FETCH_ADMIN_INFO,
            NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(NewsletterMex::parseAdminInfo);
    }

    public CompletableFuture<Set<String>> getNewsletterAdminCapabilities(String newsletterJid) {
        return sendMexQuery(NewsletterMex.FETCH_ADMIN_CAPABILITIES,
            NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(NewsletterMex::parseAdminCapabilities);
    }

    public CompletableFuture<List<NewsletterFollower>> getNewsletterFollowers(
            String newsletterJid, int count) {
        return sendMexQuery(NewsletterMex.FETCH_FOLLOWERS,
            NewsletterMex.followersVars(newsletterJid, count))
            .thenApply(NewsletterMex::parseFollowers);
    }

    public CompletableFuture<List<String>> getNewsletterPendingAdminInvites(String newsletterJid) {
        return sendMexQuery(NewsletterMex.FETCH_PENDING_INVITES,
            NewsletterMex.newsletterIdVars(newsletterJid))
            .thenApply(NewsletterMex::parsePendingInvites);
    }

    public CompletableFuture<NewsletterAdminInvite> inviteNewsletterAdmin(
            String newsletterJid, String userJid) {
        return sendMexQuery(NewsletterMex.CREATE_ADMIN_INVITE,
            NewsletterMex.newsletterUserVars(newsletterJid, userJid))
            .thenApply(NewsletterMex::parseAdminInvite);
    }

    public CompletableFuture<Void> acceptNewsletterAdminInvite(String newsletterJid) {
        return sendMexQuery(NewsletterMex.ACCEPT_ADMIN_INVITE,
            NewsletterMex.newsletterIdVars(newsletterJid)).thenApply(resp -> null);
    }

    public CompletableFuture<Void> revokeNewsletterAdminInvite(
            String newsletterJid, String userJid) {
        return sendMexQuery(NewsletterMex.REVOKE_ADMIN_INVITE,
            NewsletterMex.newsletterUserVars(newsletterJid, userJid)).thenApply(resp -> null);
    }

    public CompletableFuture<Void> demoteNewsletterAdmin(String newsletterJid, String userJid) {
        return sendMexQuery(NewsletterMex.DEMOTE_ADMIN,
            NewsletterMex.newsletterUserVars(newsletterJid, userJid)).thenApply(resp -> null);
    }

    public CompletableFuture<Void> changeNewsletterOwner(String newsletterJid, String userJid) {
        return sendMexQuery(NewsletterMex.CHANGE_OWNER,
            NewsletterMex.newsletterUserVars(newsletterJid, userJid)).thenApply(resp -> null);
    }

    /** Voters for one poll option, keyed by the base64 vote hash sent. */
    public CompletableFuture<Map<String, List<NewsletterPollVoter>>> getNewsletterPollVoters(
            String newsletterJid, long serverId, String optionName, int limit) {
        String voteHash = java.util.Base64.getEncoder().encodeToString(
            NewsletterStanzas.voteHash(optionName));
        return sendMexQuery(NewsletterMex.FETCH_POLL_VOTERS,
            NewsletterMex.pollVotersVars(newsletterJid, serverId, voteHash, limit))
            .thenApply(NewsletterMex::parsePollVoters);
    }

    /** Reaction code to sender identity JIDs for one channel post. */
    public CompletableFuture<Map<String, List<String>>> getNewsletterReactionSenders(
            String newsletterJid, long serverId) {
        return sendMexQuery(NewsletterMex.FETCH_REACTION_SENDERS,
            NewsletterMex.reactionSendersVars(newsletterJid, serverId))
            .thenApply(NewsletterMex::parseReactionSenders);
    }

    private static String extractJsonField(String json, String fieldName) {
        if (json == null) return null;
        String needle = "\"" + fieldName + "\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return null;
        int colon = json.indexOf(':', idx + needle.length());
        if (colon < 0) return null;
        int start = colon + 1;
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) start++;
        if (start >= json.length()) return null;
        if (json.charAt(start) == '"') {
            int end = json.indexOf('"', start + 1);
            return end > start ? json.substring(start + 1, end) : null;
        }
        int end = start;
        while (end < json.length() && json.charAt(end) != ',' && json.charAt(end) != '}' && json.charAt(end) != ']') end++;
        return json.substring(start, end).trim();
    }

    private static String extractNestedJsonField(String json, String parentField, String childField) {
        if (json == null) return null;
        String needle = "\"" + parentField + "\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return null;
        int brace = json.indexOf('{', idx + needle.length());
        if (brace < 0 || brace > idx + needle.length() + 10) return null;
        int closeBrace = json.indexOf('}', brace);
        if (closeBrace < 0) return null;
        String block = json.substring(brace, closeBrace + 1);
        return extractJsonField(block, childField);
    }

    public CompletableFuture<OrderDetails> getOrderDetails(String orderId, String tokenBase64) {
        String iqId = newIqId();
        BinaryNode widthNode = new BinaryNode("width", Map.of(), "100".getBytes(StandardCharsets.UTF_8));
        BinaryNode heightNode = new BinaryNode("height", Map.of(), "100".getBytes(StandardCharsets.UTF_8));
        BinaryNode dimsNode = new BinaryNode("image_dimensions", Map.of(), List.of(widthNode, heightNode));
        BinaryNode tokenNode = new BinaryNode("token", Map.of(), tokenBase64.getBytes(StandardCharsets.UTF_8));
        BinaryNode orderNode = new BinaryNode("order",
            Map.of("op", "get", "id", orderId),
            List.of(dimsNode, tokenNode));
        BinaryNode iq = new BinaryNode("iq",
            Map.of(
                "to", Jid.SERVER_WHATSAPP,
                "type", "get",
                "xmlns", "fb:thrift_iq",
                "smax_id", "5",
                "id", iqId
            ),
            List.of(orderNode));
        return sendIqAsync(iq).thenApply(resp -> {
            BinaryNode ord = resp.child("order");
            if (ord == null) return null;
            String id = ord.attr("id");
            long createdAt = 0L;
            try {
                String ts = ord.attr("creation_ts");
                if (ts != null) createdAt = Long.parseLong(ts);
            } catch (Exception ignored) {}

            String catalogId = null;
            BinaryNode catNode = ord.child("catalog");
            if (catNode != null) {
                BinaryNode catIdNode = catNode.child("id");
                if (catIdNode != null) catalogId = catIdNode.textContent();
            }

            OrderDetails.OrderPrice price = null;
            BinaryNode priceNode = ord.child("price");
            if (priceNode != null) {
                long subtotal = 0L;
                long total = 0L;
                try {
                    BinaryNode sub = priceNode.child("subtotal");
                    if (sub != null && sub.textContent() != null) subtotal = Long.parseLong(sub.textContent());
                } catch (Exception ignored) {}
                try {
                    BinaryNode tot = priceNode.child("total");
                    if (tot != null && tot.textContent() != null) total = Long.parseLong(tot.textContent());
                } catch (Exception ignored) {}
                String currency = priceNode.child("currency") != null ? priceNode.child("currency").textContent() : null;
                String status = priceNode.child("price_status") != null ? priceNode.child("price_status").textContent() : null;
                price = new OrderDetails.OrderPrice(subtotal, total, currency, status);
            }

            List<OrderDetails.OrderProduct> products = new ArrayList<>();
            for (BinaryNode pNode : ord.children("product")) {
                String pId = pNode.child("id") != null ? pNode.child("id").textContent() : null;
                String pName = pNode.child("name") != null ? pNode.child("name").textContent() : null;
                long pPrice = 0L;
                try {
                    BinaryNode pr = pNode.child("price");
                    if (pr != null && pr.textContent() != null) pPrice = Long.parseLong(pr.textContent());
                } catch (Exception ignored) {}
                String pCurrency = pNode.child("currency") != null ? pNode.child("currency").textContent() : null;
                int pQuantity = 1;
                try {
                    BinaryNode qty = pNode.child("quantity");
                    if (qty != null && qty.textContent() != null) pQuantity = Integer.parseInt(qty.textContent());
                } catch (Exception ignored) {}
                String imgId = null;
                String imgUrl = null;
                BinaryNode imgNode = pNode.child("image");
                if (imgNode != null) {
                    if (imgNode.child("id") != null) imgId = imgNode.child("id").textContent();
                    if (imgNode.child("url") != null) imgUrl = imgNode.child("url").textContent();
                }
                products.add(new OrderDetails.OrderProduct(
                    pId, pName, pPrice, pCurrency, pQuantity, imgId, imgUrl
                ));
            }

            return new OrderDetails(id, createdAt, catalogId, price, products);
        });
    }

    public AuthCreds creds() { return creds; }
}
