package io.zmonit.cmdb.config;

import io.zmonit.cmdb.auth.AuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web 装配：登录鉴权拦截器。
 *
 * <p>注意：拦截器只做「是否登录」判定，功能权限码与数据范围仍由业务层校验，
 * 两者缺一不可（IR-10 / G-20）。</p>
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    public WebConfig(AuthInterceptor authInterceptor) {
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/v1/auth/login",   // 登录入口本身不能要求登录
                        "/api/v1/cmdb/health",  // 探活
                        "/actuator/**"
                );
    }
}
