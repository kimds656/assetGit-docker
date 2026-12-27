package com.assetcms.core.crypto;

import com.assetcms.common.ApiException;
import com.assetcms.config.SecretFiles;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 플랫폼 DB에 넣는 비밀값(Gitea 토큰, DB 비밀번호) 암호화. AES-256-GCM.
 * 키는 DB 밖 파일(secrets/master_key, base64 32바이트)에만 둔다. DB 덤프만으로는 풀 수 없다.
 * 저장 형식: "v1:" + base64(iv 12바이트 + 암호문·태그)
 */
@Component
public class SecretCipher {
    private static final String PREFIX = "v1:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final String keyFile;
    private volatile SecretKeySpec key;

    public SecretCipher(@Value("${asset-cms.crypto.master-key-file:}") String keyFile) {
        this.keyFile = keyFile;
    }

    /** 시험용: 키를 직접 준다. */
    public static SecretCipher ofKey(byte[] raw) {
        SecretCipher c = new SecretCipher("");
        c.key = new SecretKeySpec(raw, "AES");
        return c;
    }

    public boolean available() {
        try { key(); return true; } catch (ApiException e) { return false; }
    }

    public String encrypt(String plain) {
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + ct.length).put(iv).put(ct).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public String decrypt(String stored) {
        if (stored == null || !stored.startsWith(PREFIX)) throw new IllegalArgumentException("Not an encrypted value");
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "E_SECRET_DECRYPT",
                    "Can't decrypt the stored secret. Check whether the master key has changed.");
        }
    }

    private SecretKeySpec key() {
        SecretKeySpec k = key;
        if (k != null) return k;
        String b64 = SecretFiles.read(keyFile).orElseThrow(() -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                "E_NO_MASTER_KEY", "Master key file not found (asset-cms.crypto.master-key-file)."));
        byte[] raw = Base64.getDecoder().decode(b64);
        if (raw.length != 32) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "E_BAD_MASTER_KEY",
                "The master key must be 32 bytes, base64-encoded.");
        key = k = new SecretKeySpec(raw, "AES");
        return k;
    }
}
