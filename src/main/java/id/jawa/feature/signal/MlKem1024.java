package id.jawa.feature.signal;

import org.bouncycastle.crypto.generators.MLKEMKeyPairGenerator;
import org.bouncycastle.crypto.kems.MLKEMExtractor;
import org.bouncycastle.crypto.kems.MLKEMGenerator;
import org.bouncycastle.crypto.params.MLKEMKeyGenerationParameters;
import org.bouncycastle.crypto.params.MLKEMParameters;
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters;
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters;

import java.security.SecureRandom;
import java.util.Objects;

public final class MlKem1024 {

    public static final int PUBLIC_KEY_BYTES = 1568;
    public static final int PRIVATE_KEY_BYTES = 3168;
    public static final int CIPHERTEXT_BYTES = 1568;
    public static final int SHARED_SECRET_BYTES = 32;

    private static final SecureRandom RANDOM = new SecureRandom();

    private MlKem1024() {}

    public record KeyPair(byte[] publicKey, byte[] privateKey) {}

    public record Encapsulation(byte[] ciphertext, byte[] sharedSecret) {}

    public static KeyPair generateKeyPair() {
        MLKEMKeyPairGenerator generator = new MLKEMKeyPairGenerator();
        generator.init(new MLKEMKeyGenerationParameters(RANDOM, MLKEMParameters.ml_kem_1024));
        var pair = generator.generateKeyPair();
        byte[] publicKey = ((MLKEMPublicKeyParameters) pair.getPublic()).getEncoded();
        byte[] privateKey = ((MLKEMPrivateKeyParameters) pair.getPrivate()).getEncoded();
        requireLength(publicKey, PUBLIC_KEY_BYTES, "public key");
        requireLength(privateKey, PRIVATE_KEY_BYTES, "private key");
        return new KeyPair(publicKey, privateKey);
    }

    public static Encapsulation encapsulate(byte[] publicKey) {
        Objects.requireNonNull(publicKey, "publicKey");
        requireLength(publicKey, PUBLIC_KEY_BYTES, "public key");
        var params = new MLKEMPublicKeyParameters(MLKEMParameters.ml_kem_1024, publicKey);
        var result = new MLKEMGenerator(RANDOM).generateEncapsulated(params);
        byte[] ciphertext = result.getEncapsulation();
        byte[] sharedSecret = result.getSecret();
        requireLength(ciphertext, CIPHERTEXT_BYTES, "ciphertext");
        requireLength(sharedSecret, SHARED_SECRET_BYTES, "shared secret");
        return new Encapsulation(ciphertext, sharedSecret);
    }

    public static byte[] decapsulate(byte[] privateKey, byte[] ciphertext) {
        Objects.requireNonNull(privateKey, "privateKey");
        Objects.requireNonNull(ciphertext, "ciphertext");
        requireLength(privateKey, PRIVATE_KEY_BYTES, "private key");
        requireLength(ciphertext, CIPHERTEXT_BYTES, "ciphertext");
        var params = new MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_1024, privateKey);
        byte[] sharedSecret = new MLKEMExtractor(params).extractSecret(ciphertext);
        requireLength(sharedSecret, SHARED_SECRET_BYTES, "shared secret");
        return sharedSecret;
    }

    private static void requireLength(byte[] value, int expected, String field) {
        if (value == null || value.length != expected) {
            throw new IllegalArgumentException(
                "ML-KEM-1024 " + field + " must be " + expected + " bytes");
        }
    }
}
