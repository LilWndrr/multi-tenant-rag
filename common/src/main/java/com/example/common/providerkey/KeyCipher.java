package com.example.common.providerkey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;

// AES-256-GCM with the master key from the environment (docs/decisions.md, Task 47). What is stored is a random
// 12-byte nonce followed by the encrypted text and its checksum. The tenant's id goes into the checksum, so a stored
// key copied to another tenant's row, or changed in any way, doesn't decrypt.
@Component
public class KeyCipher {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int NONCE_BYTES = 12;
    private static final int CHECKSUM_BITS = 128;

    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec masterKey;   // null: not configured

    public KeyCipher(@Value("${rag.client-keys.master-key:}") String masterKey) {
        if (masterKey.isBlank()) {
            this.masterKey = null;
            return;
        }
        // the message must not repeat the value
        if (!masterKey.strip().matches("[0-9a-fA-F]{64}")) {
            throw new IllegalStateException("CLIENT_KEYS_MASTER_KEY must be 64 hexadecimal characters (32 random bytes)");
        }
        this.masterKey = new SecretKeySpec(HexFormat.of().parseHex(masterKey.strip()), "AES");
    }

    public boolean configured() {
        return masterKey != null;
    }

    byte[] encrypt(UUID tenantId, String text) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, tenantId, nonce).doFinal(text.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("encryption failed", e);
        }
    }

    String decrypt(UUID tenantId, byte[] stored) {
        if (!configured()) {
            throw new ClientKeyException("a client key is stored, but CLIENT_KEYS_MASTER_KEY is not set", null);
        }
        try {
            ByteBuffer buffer = ByteBuffer.wrap(stored);
            byte[] nonce = new byte[NONCE_BYTES];
            buffer.get(nonce);
            byte[] encrypted = new byte[buffer.remaining()];
            buffer.get(encrypted);
            return new String(cipher(Cipher.DECRYPT_MODE, tenantId, nonce).doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new ClientKeyException("the stored client key can't be decrypted: another master key, or changed data", e);
        }
    }

    private Cipher cipher(int mode, UUID tenantId, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(ALGORITHM);
        cipher.init(mode, masterKey, new GCMParameterSpec(CHECKSUM_BITS, nonce));
        cipher.updateAAD(tenantId.toString().getBytes(StandardCharsets.US_ASCII));
        return cipher;
    }
}
