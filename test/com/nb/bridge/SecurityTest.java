package com.nb.bridge;

import java.util.Arrays;

/** 安全相关原语的桌面自检：配对码强度、密钥派生、握手数学、防重放、加解密。 */
public final class SecurityTest {

    private static int failed = 0;

    private static void check(String name, boolean ok) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
        if (!ok) {
            failed++;
        }
    }

    public static void main(String[] args) throws Exception {
        System.out.println("[配对码]");
        String code = Crypto.randomCode();
        check("随机码长度 = 12（实测 " + code.length() + "）", code.length() == 12);
        check("12 位通过校验", Crypto.codeOk(code));
        check("8 位通过校验", Crypto.codeOk("ABCD2345"));
        check("4 位被拒绝", !Crypto.codeOk("1234"));
        check("空串被拒绝", !Crypto.codeOk(""));

        System.out.println("[密钥派生]");
        long t0 = System.currentTimeMillis();
        byte[] k1 = Crypto.key(code);
        long cost = System.currentTimeMillis() - t0;
        byte[] k2 = Crypto.key(code);
        check("确定性（同码同密钥）", Arrays.equals(k1, k2));
        check("长度 16 字节", k1.length == 16);
        check("不同配对码 -> 不同密钥", !Arrays.equals(k1, Crypto.key("ABCD2345")));
        System.out.println("  info  PBKDF2 首次派生耗时 " + cost + " ms（之后走缓存）");

        System.out.println("[握手数学]");
        String clientNonce = Crypto.newNonce();
        String serverNonce = Crypto.newNonce();
        check("随机数长度 32 hex", clientNonce.length() == 32 && serverNonce.length() == 32);
        String clientMac = Crypto.hmacHex(Crypto.key(code), serverNonce + "|" + clientNonce);
        String serverExpect = Crypto.hmacHex(Crypto.key(code), serverNonce + "|" + clientNonce);
        check("两端算出的 MAC 一致", Crypto.safeEquals(clientMac, serverExpect));
        String wrongMac = Crypto.hmacHex(Crypto.key("ZZZZ9999"), serverNonce + "|" + clientNonce);
        check("配对码不同 -> MAC 不通过", !Crypto.safeEquals(wrongMac, serverExpect));
        check("空 MAC 不通过", !Crypto.safeEquals("", serverExpect));
        String reordered = Crypto.hmacHex(Crypto.key(code), clientNonce + "|" + serverNonce);
        check("换序 -> MAC 不通过（防拼接歧义）", !Crypto.safeEquals(reordered, serverExpect));

        System.out.println("[加解密]");
        String plain = "{\"t\":\"n\",\"title\":\"张三\",\"text\":\"验证码 123456\"}";
        String enc = Crypto.seal(k1, plain);
        String dec = Crypto.open(k1, enc);
        check("AES-GCM 往返一致", plain.equals(dec));
        byte[] wrongKey = Crypto.key("ABCD2345");
        check("错误密钥 -> 解不开（返回 null）", Crypto.open(wrongKey, enc) == null);

        System.out.println(failed == 0 ? "=== PASS ===" : "=== FAIL (" + failed + ") ===");
        System.exit(failed == 0 ? 0 : 1);
    }
}
