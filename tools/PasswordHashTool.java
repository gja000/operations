import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 开发工具：生成 sys_user.password_hash 所需的 PBKDF2 哈希。
 *
 * <p>算法与 io.zmonit.cmdb.auth.PasswordHasher 完全一致（PBKDF2WithHmacSHA256 / 120000 次 / 256 位）。
 * 本工具不进主工程编译，仅用于初始化开发环境种子用户口令。</p>
 *
 * <p>用法（JDK 17 单文件源码模式）：</p>
 * <pre>
 *   java tools/PasswordHashTool.java "你的口令"
 * </pre>
 *
 * <p>注意：本工具输出的是哈希，可入库；对应的明文口令不得写入仓库文档或配置（G-17）。</p>
 */
public class PasswordHashTool {

    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final String PREFIX = "pbkdf2";
    private static final int ITERATIONS = 120_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || args[0].isBlank()) {
            System.err.println("用法: java tools/PasswordHashTool.java \"<口令>\"");
            System.exit(2);
        }
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        PBEKeySpec spec = new PBEKeySpec(args[0].toCharArray(), salt, ITERATIONS, KEY_BITS);
        byte[] derived = SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        Base64.Encoder enc = Base64.getEncoder();
        System.out.println(PREFIX + "$" + ITERATIONS + "$" + enc.encodeToString(salt) + "$" + enc.encodeToString(derived));
    }
}
