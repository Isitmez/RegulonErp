package com.regulon.maintenance.infrastructure;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.security.infrastructure.PasswordHasher;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Password-protected backup files: AES-256-GCM with a key from PBKDF2-HMAC-SHA256 (600000 iterations, 128-bit salt).
 * Layout: magic(8) | version(1) | iterations(4) | salt(16) | nonce(12) | ciphertext+tag. The header is authenticated
 * data, so a wrong password, a changed header or a changed byte all fail the same way.
 */
public final class BackupEncryption {
    private static final byte[] MAGIC = {'R', 'G', 'L', 'N', 'B', 'A', 'K', 0};
    private static final byte VERSION = 1;
    private static final int ITERATIONS = 600_000, SALT = 16, NONCE = 12, TAG_BITS = 128;
    private static final int HEADER = MAGIC.length + 1 + 4 + SALT + NONCE;
    /** Whole-file AEAD keeps the file format simple; the bound keeps decryption memory predictable. */
    static final long MAX_PLAINTEXT_BYTES = 1L << 30;
    private static final SecureRandom RANDOM = new SecureRandom();

    private BackupEncryption() { }

    /** Same rule as account passwords: 12–128 well-formed characters. */
    public static void validatePassword(char[] password) {
        try {
            PasswordHasher.validateNewPassword(password);
        } catch (RegulonException invalid) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "Backup password must contain between 12 and 128 characters");
        }
    }

    /** True when the file starts with the encrypted-backup magic; plain SQLite backups return false. */
    public static boolean isEncrypted(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
        try (InputStream in = Files.newInputStream(file)) {
            return Arrays.equals(in.readNBytes(MAGIC.length), MAGIC);
        }
    }

    /** Encrypts {@code plaintext} into the NEW file {@code destination} (never overwrites). */
    public static void encrypt(Path plaintext, Path destination, char[] password) throws IOException {
        validatePassword(password);
        if (Files.size(plaintext) > MAX_PLAINTEXT_BYTES) throw new IOException("Database is too large for an encrypted backup");
        byte[] data = Files.readAllBytes(plaintext);
        byte[] salt = random(SALT), nonce = random(NONCE);
        byte[] header = ByteBuffer.allocate(HEADER).put(MAGIC).put(VERSION).putInt(ITERATIONS).put(salt).put(nonce).array();
        byte[] sealed;
        try {
            sealed = cipher(Cipher.ENCRYPT_MODE, password, salt, ITERATIONS, nonce, header).doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Required backup encryption algorithm unavailable", e);
        } finally {
            Arrays.fill(data, (byte) 0);
        }
        try (var out = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            out.write(header);
            out.write(sealed);
        }
    }

    /** Decrypts {@code encrypted} into the NEW file {@code plaintext}; a wrong password or altered file is refused. */
    public static void decrypt(Path encrypted, Path plaintext, char[] password) throws IOException {
        if (password == null || password.length == 0) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "Backup password is required");
        }
        long size = Files.size(encrypted);
        if (size < HEADER + TAG_BITS / 8 || size > MAX_PLAINTEXT_BYTES + HEADER + TAG_BITS / 8) throw refused();
        byte[] file = Files.readAllBytes(encrypted);
        var buffer = ByteBuffer.wrap(file);
        byte[] magic = new byte[MAGIC.length];
        buffer.get(magic);
        if (!Arrays.equals(magic, MAGIC) || buffer.get() != VERSION) throw refused();
        int iterations = buffer.getInt();
        if (iterations < ITERATIONS || iterations > 2 * ITERATIONS) throw refused();
        byte[] salt = new byte[SALT], nonce = new byte[NONCE];
        buffer.get(salt).get(nonce);
        byte[] data;
        try {
            data = cipher(Cipher.DECRYPT_MODE, password, salt, iterations, nonce, Arrays.copyOf(file, HEADER))
                    .doFinal(file, HEADER, file.length - HEADER);
        } catch (AEADBadTagException wrongPasswordOrAltered) {
            throw refused();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Required backup encryption algorithm unavailable", e);
        }
        try (var out = Files.newOutputStream(plaintext, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            out.write(data);
        } finally {
            Arrays.fill(data, (byte) 0);
        }
    }

    private static Cipher cipher(int mode, char[] password, byte[] salt, int iterations, byte[] nonce, byte[] header)
            throws GeneralSecurityException {
        var spec = new PBEKeySpec(password, salt, iterations, 256);
        byte[] key = null;
        try {
            key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(header);
            return cipher;
        } finally {
            spec.clearPassword();
            if (key != null) Arrays.fill(key, (byte) 0);
        }
    }

    private static RegulonException refused() {
        return new RegulonException(ErrorCode.INVALID_INPUT, "Backup password is incorrect or the backup file is damaged");
    }

    private static byte[] random(int length) {
        byte[] bytes = new byte[length];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
