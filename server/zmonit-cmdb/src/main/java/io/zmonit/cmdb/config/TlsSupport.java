package io.zmonit.cmdb.config;

import java.io.File;

/**
 * 双向 TLS 配置校验（FR-CE-10，§8.3）。
 *
 * <p>只做一件事：启用 TLS 时三件套缺一不可、且文件必须可读。
 * 「以为开了加密、其实还在明文跑」比明文本身更危险，因此这里一律抛异常让启动失败，
 * 而不是打条 warn 继续用明文。</p>
 */
final class TlsSupport {

    private TlsSupport() {
    }

    static void require(String scope, String caFile, String certFile, String keyFile) {
        requirePresent(scope, "ca-file", caFile);
        requirePresent(scope, "cert-file", certFile);
        requirePresent(scope, "key-file", keyFile);

        requireReadable(scope, caFile);
        requireReadable(scope, certFile);
        requireReadable(scope, keyFile);
    }

    private static void requirePresent(String scope, String name, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(scope + " 启用双向 TLS 时 " + name
                    + " 必须配置，缺项拒绝启动（禁止静默降级为明文）");
        }
    }

    private static void requireReadable(String scope, String path) {
        File f = new File(path);
        if (!f.isFile() || !f.canRead()) {
            throw new IllegalStateException(scope + " 证书文件不存在或不可读: " + path);
        }
    }
}
