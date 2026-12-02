package com.nb.bridge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 配对码 → 密钥，以及链路层要用的原语：随机数、HMAC、AES-GCM、定长比较。
 *
 * 密钥用 PBKDF2-HMAC-SHA256 迭代 10 万次派生，让"逐个试配对码"变得不划算。
 * 只用 java.*，可以在桌面直接跑测试。
 */
public final class Crypto {

    private static final SecureRandom RND = new SecureRandom();
    private static final char[] ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();

    /** 配对码最少 8 位，默认生成 12 位（约 60 bit 熵）。 */
    public static final int MIN_CODE = 8;
    /** 当前版本的配对码长度；旧版本是 8 位，读到会升级。 */
    public static final int CODE_LEN = 12;
    private static final int PBKDF2_ITER = 100000;
    private static final String SALT_KEY = "nb-key-v2";

    private static final Object LOCK = new Object();
    private static String cachedCode;
    private static byte[] cachedKey;

    private Crypto() {
    }

    public static String randomCode() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < CODE_LEN; i++) {
            sb.append(ALPHABET[RND.nextInt(ALPHABET.length)]);
        }
        return sb.toString();
    }

    /** 统一格式：去空格转大写，只留字母数字。 */
    public static String normalize(String code) {
        if (code == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toUpperCase(c));
            }
        }
        return sb.toString();
    }

    public static boolean codeOk(String code) {
        return normalize(code).length() >= MIN_CODE;
    }


    /** 主题名由配对码哈希出来，不用把配对码本身放进主题。 */
    public static String topicId(String code) {
        byte[] h = sha256(normalize(code) + "|nb-topic|v1");
        return hex(h, 8);
    }

    public static String topic(String code, String suffix) {
        return "nb1/" + topicId(code) + "/" + suffix;
    }

    /** 密钥派生：PBKDF2 10 万次，结果缓存（同一配对码只算一次）。 */
    public static byte[] key(String code) {
        String c = normalize(code);
        if (c.length() == 0) {
            c = "00000000";
        }
        synchronized (LOCK) {
            if (c.equals(cachedCode) && cachedKey != null) {
                return cachedKey;
            }
        }
        byte[] k = pbkdf2(c);
        synchronized (LOCK) {
            cachedCode = c;
            cachedKey = k;
        }
        return k;
    }

    private static byte[] pbkdf2(String code) {
        try {
            PBEKeySpec spec = new PBEKeySpec(code.toCharArray(),
                    SALT_KEY.getBytes(StandardCharsets.UTF_8), PBKDF2_ITER, 128);
            SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return f.generateSecret(spec).getEncoded();
        } catch (Throwable e) {
            // 理论上到不了这里；兜底用 SHA-256，至少不会崩
            byte[] h = sha256(code + SALT_KEY);
            byte[] k = new byte[16];
            System.arraycopy(h, 0, k, 0, 16);
            return k;
        }
    }

    /** 16 字节随机数的十六进制串，用于握手挑战。 */
    public static String newNonce() {
        byte[] b = new byte[16];
        RND.nextBytes(b);
        return hex(b, b.length);
    }

    public static String hmacHex(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] out = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return hex(out, out.length);
        } catch (Throwable e) {
            return "";
        }
    }

    /** 定长比较，避免按字节短路泄露信息。 */
    public static boolean safeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        try {
            return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),
                    b.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) {
            return false;
        }
    }

    /** 加密一行数据，返回 Base64。 */
    public static String seal(byte[] key, String plain) {
        try {
            byte[] iv = new byte[12];
            RND.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, all, 0, iv.length);
            System.arraycopy(ct, 0, all, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(all);
        } catch (Throwable e) {
            return "";
        }
    }

    /** 解不开就返回 null（控制报文或垃圾数据都会走到这里）。 */
    public static String open(byte[] key, String b64) {
        try {
            byte[] raw = Base64.getDecoder().decode(b64);
            if (raw.length < 13) {
                return null;
            }
            byte[] iv = new byte[12];
            System.arraycopy(raw, 0, iv, 0, 12);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            return new String(c.doFinal(raw, 12, raw.length - 12), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return null;
        }
    }

    private static byte[] sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n && i < b.length; i++) {
            sb.append(Character.forDigit((b[i] >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b[i] & 0xF, 16));
        }
        return sb.toString();
    }
}
