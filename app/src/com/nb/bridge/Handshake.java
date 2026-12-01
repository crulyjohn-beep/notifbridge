package com.nb.bridge;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import javax.crypto.KeyAgreement;

/**
 * 一次性的 ECDH 握手。
 *
 * 每次连接都新生成一对临时密钥，协商出会话密钥后就把临时私钥丢掉。
 * 于是：即使将来配对码泄露，也**解不开当时录下的流量**——因为解开它需要的临时私钥已经不存在了。
 * 这就是前向保密。
 *
 * 配对码不再直接当加密钥匙，只用来给整段握手做一次 HMAC，防止有人中途换掉公钥。
 */
public final class Handshake {

    private static final String TAG_TRANSCRIPT = "nb-hs-v1|";
    private static final String TAG_SESSION = "nb-sess-v1";

    private final KeyPair pair;
    private final String pubB64;

    public Handshake() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        pair = g.generateKeyPair();
        pubB64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    public String pub() {
        return pubB64;
    }

    /** 用自己的临时私钥和对方临时公钥算出共享值 Z。 */
    public byte[] agree(String peerPubB64) throws Exception {
        byte[] der = Base64.getDecoder().decode(peerPubB64);
        PublicKey peer = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(pair.getPrivate());
        ka.doPhase(peer, true);
        return ka.generateSecret();
    }

    /** 会话密钥 = SHA-256(Z | 常量 | 双方随机数) 取前 16 字节。 */
    public static byte[] sessionKey(byte[] z, String nClient, String nServer) throws Exception {
        byte[] a = TAG_SESSION.getBytes(StandardCharsets.UTF_8);
        byte[] b = nClient.getBytes(StandardCharsets.UTF_8);
        byte[] c = nServer.getBytes(StandardCharsets.UTF_8);
        byte[] buf = new byte[z.length + a.length + b.length + c.length];
        int o = 0;
        System.arraycopy(z, 0, buf, o, z.length);
        o += z.length;
        System.arraycopy(a, 0, buf, o, a.length);
        o += a.length;
        System.arraycopy(b, 0, buf, o, b.length);
        o += b.length;
        System.arraycopy(c, 0, buf, o, c.length);
        byte[] h = MessageDigest.getInstance("SHA-256").digest(buf);
        byte[] k = new byte[16];
        System.arraycopy(h, 0, k, 0, 16);
        return k;
    }

    /** 握手标签：配对码派生的密钥对「双方公钥 + 双方随机数」签名。 */
    public static String tag(byte[] pairingKey, String pubClient, String nClient,
                             String pubServer, String nServer) {
        String t = TAG_TRANSCRIPT + pubClient + "|" + nClient + "|" + pubServer + "|" + nServer;
        return Crypto.hmacHex(pairingKey, t);
    }
}
