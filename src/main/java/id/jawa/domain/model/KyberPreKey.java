package id.jawa.domain.model;

public record KyberPreKey(int keyId, byte[] publicKey, byte[] privateKey,
                          byte[] signature, boolean lastResort) {
}
