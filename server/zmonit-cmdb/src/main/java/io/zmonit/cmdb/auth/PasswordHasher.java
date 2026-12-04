package io.zmonit.cmdb.auth;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 口令哈希与校验（PBKDF2-HMAC-SHA256）。
 *
 * <p>选型说明：使用 JDK 自带算法，不引入基线外依赖（AGENTS.md §0.9 禁止基线外组件，
 * G-06 新增依赖须单列待批）。不使用明文或可逆加密存储口令。</p>
 *
 * <p>存储格式：{@code pbkdf2$<iterations>$<saltBase64>$<hashBase64>}，
 * 迭代次数随哈希一起存储，便于后续平滑升级强度而不影响存量口令校验。</p>
 */
public final class PasswordHasher {

    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final String PREFIX = "pbkdf2";
    private static final int DEFAULT_ITERATIONS = 120_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordHasher() {
    }

    /** 生成口令哈希，用于写入 sys_user.password_hash。 */
    public static String hash(String rawPassword) {
        byte[] salt = new byte[SALT_BYTES];
        RANDOM.nextBytes(salt);
        byte[] derived = derive(rawPassword, salt, DEFAULT_ITERATIONS);
        Base64.Encoder enc = Base64.getEncoder();
        return PREFIX + "$" + DEFAULT_ITERATIONS + "$" + enc.encodeToString(salt) + "$" + enc.encodeToString(derived);
    }

    /**
     * 校验口令。任何格式异常一律返回 false，不抛异常，避免泄露内部结构。
     * 比较使用常量时间算法，规避时序侧信道。
     */
    public static boolean verify(String rawPassword, String stored) {
        if (rawPassword == null || stored == null || stored.isBlank()) {
            return false;
        }
        String[] parts = stored.split("\\$");
        if (parts.length != 4 || !PREFIX.equals(parts[0])) {
            return false;
        }
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            byte[] actual = derive(rawPassword, salt, iterations);
            return MessageDigest.isEqual(expected, actual);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static byte[] derive(String rawPassword, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(rawPassword.toCharArray(), salt, iterations, KEY_BITS);
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("口令哈希计算失败", e);
        }
    }
}
