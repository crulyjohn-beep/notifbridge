package com.nb.bridge;

import java.util.Arrays;

/** 桌面验证 ECDH 握手：双端一致、错码失败、中间人换公钥失败。 */
public final class HsTest {
    private static int bad = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
        if (!ok) bad++;
    }

    public static void main(String[] a) throws Exception {
        String code = Crypto.randomCode();
        byte[] pk = Crypto.key(code);
        String nC = Crypto.newNonce();
        String nS = Crypto.newNonce();

        Handshake c = new Handshake();
        Handshake s = new Handshake();
        System.out.println("公钥长度 " + c.pub().length());

        byte[] zc = c.agree(s.pub());
        byte[] zs = s.agree(c.pub());
        check("两端 ECDH 结果一致", Arrays.equals(zc, zs));

        byte[] kc = Handshake.sessionKey(zc, nC, nS);
        byte[] ks = Handshake.sessionKey(zs, nC, nS);
        check("会话密钥一致且 16 字节", Arrays.equals(kc, ks) && kc.length == 16);

        String tc = Handshake.tag(pk, c.pub(), nC, s.pub(), nS);
        String ts = Handshake.tag(pk, c.pub(), nC, s.pub(), nS);
        check("握手标签一致", Crypto.safeEquals(tc, ts));

        byte[] wrong = Crypto.key("ZZZZ9999");
        check("配对码不同 -> 标签不匹配", !Crypto.safeEquals(
                Handshake.tag(wrong, c.pub(), nC, s.pub(), nS), tc));

        Handshake mitm = new Handshake();
        check("中间人换掉公钥 -> 标签不匹配", !Crypto.safeEquals(
                Handshake.tag(pk, mitm.pub(), nC, s.pub(), nS), tc));

        check("随机数换掉 -> 标签不匹配", !Crypto.safeEquals(
                Handshake.tag(pk, c.pub(), Crypto.newNonce(), s.pub(), nS), tc));

        // 用会话密钥加解密一轮
        String msg = "{\"t\":\"n\",\"text\":\"验证码 123456\"}";
        String ct = Crypto.seal(kc, msg);
        check("会话密钥加解密往返", msg.equals(Crypto.open(ks, ct)));
        check("配对码密钥解不开会话密文", Crypto.open(pk, ct) == null);

        System.out.println(bad == 0 ? "=== PASS ===" : "=== FAIL (" + bad + ") ===");
        System.exit(bad == 0 ? 0 : 1);
    }
}
