package com.regulon.security.infrastructure;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** PBKDF2-HMAC-SHA256, 600000 iterations, 128-bit random salt and 256-bit derived key. */
public final class PasswordHasher {
    private static final int ITERATIONS = 600_000;
    private final SecureRandom random = new SecureRandom();

    public String hash(char[] password) {
        validateNewPassword(password);
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        byte[] key = derive(password, salt, ITERATIONS);
        try {
            return "pbkdf2-sha256$" + ITERATIONS + "$" + Base64.getEncoder().encodeToString(salt)
                    + "$" + Base64.getEncoder().encodeToString(key);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    public boolean verify(char[] password, String encoded) {
        if (password == null || password.length > 128 || !wellFormedUtf16(password)
                || encoded == null || encoded.length() > 200) return false;
        String[] parts = encoded.split("\\$", -1);
        if (parts.length != 4 || !parts[0].equals("pbkdf2-sha256")) return false;
        try {
            int iterations = Integer.parseInt(parts[1]);
            if (iterations < ITERATIONS || iterations > 1_200_000) return false;
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            if (salt.length != 16 || expected.length != 32) return false;
            byte[] actual = derive(password, salt, iterations);
            try {
                return MessageDigest.isEqual(actual, expected);
            } finally {
                Arrays.fill(actual, (byte) 0);
                Arrays.fill(expected, (byte) 0);
            }
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    public static void validateNewPassword(char[] password) {
        if (password == null || password.length < 12 || password.length > 128) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "Password must contain between 12 and 128 characters");
        }
        if (!wellFormedUtf16(password)) {
            throw new RegulonException(ErrorCode.INVALID_INPUT, "Password must contain well-formed Unicode characters");
        }
    }

    // The PBKDF2 provider replaces malformed UTF-16 during UTF-8 encoding. Reject it before
    // derivation so distinct char arrays cannot become the same replacement-byte password.
    private static boolean wellFormedUtf16(char[] password) {
        for (int i=0;i<password.length;i++) {
            char character=password[i];
            if (Character.isHighSurrogate(character)) {
                if (++i>=password.length || !Character.isLowSurrogate(password[i])) return false;
            } else if (Character.isLowSurrogate(character)) return false;
        }
        return true;
    }

    private static byte[] derive(char[] password, byte[] salt, int iterations) {
        PBEKeySpec specification = new PBEKeySpec(password, salt, iterations, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(specification).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Required password hashing algorithm unavailable", e);
        } finally {
            specification.clearPassword();
        }
    }
}
