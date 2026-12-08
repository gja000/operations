package io.zmonit.cmdb.auth;

/**
 * 单次请求的登录用户上下文。
 *
 * <p>由 {@link AuthInterceptor} 在请求进入时写入、结束后清理，
 * 业务层通过 #current() 获取，无需在每个方法签名透传。</p>
 */
public final class AuthContext {

    private static final ThreadLocal<CurrentUser> HOLDER = new ThreadLocal<>();

    private AuthContext() {
    }

    public static void set(CurrentUser user) {
        HOLDER.set(user);
    }

    /** 未经过拦截器或未登录时返回 null，由调用方决定拒绝策略，禁止在此处兜底放行。 */
    public static CurrentUser current() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
