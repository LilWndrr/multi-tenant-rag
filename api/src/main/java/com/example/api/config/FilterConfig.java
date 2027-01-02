package com.example.api.config;

import com.example.api.admin.AdminSessions;
import com.example.api.admin.AdminTokenFilter;
import com.example.api.apiKey.ApiKeyAuthFilter;
import com.example.api.apiKey.ApiKeyRepository;
import com.example.api.limit.RateLimitFilter;
import com.example.api.limit.RateLimiter;
import com.example.api.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import java.time.Clock;

// Only with a web server: started without one (the migrations, the evaluation runners) there are no requests to
// filter, and the admin token, which the admin filter requires, needn't be set (docs/decisions.md, Task 32).
@Configuration
@ConditionalOnWebApplication
public class FilterConfig {

    @Bean
    AdminSessions adminSessions(@Value("${rag.admin.token}") String token) {
        return new AdminSessions(token, Clock.systemUTC());
    }

    @Bean
    FilterRegistrationBean<AdminTokenFilter> adminTokenFilter(AdminSessions sessions) {
        var reg = new FilterRegistrationBean<>(new AdminTokenFilter(sessions));
        reg.addUrlPatterns("/admin/*");
        return reg;
    }

    @Bean
    FilterRegistrationBean<ApiKeyAuthFilter> apiKeyAuthFilter(ApiKeyRepository repo, TenantContext ctx) {
        var bean = new FilterRegistrationBean<>(new ApiKeyAuthFilter(repo, ctx));
        bean.addUrlPatterns("/v1/*");
        bean.setOrder(Ordered.LOWEST_PRECEDENCE - 1);
        return bean;
    }

    // after the key check, which says whose limits apply
    @Bean
    FilterRegistrationBean<RateLimitFilter> rateLimitFilter(
            RateLimiter limiter, TenantContext ctx,
            @Value("${rag.limits.visitor-chat-per-minute}") int visitorChat,
            @Value("${rag.limits.key-chat-per-minute}") int keyChat,
            @Value("${rag.limits.key-other-per-minute}") int keyOther) {
        var limits = new RateLimitFilter.Limits(visitorChat, keyChat, keyOther);
        var bean = new FilterRegistrationBean<>(new RateLimitFilter(limiter, ctx, limits));
        bean.addUrlPatterns("/v1/*");
        bean.setOrder(Ordered.LOWEST_PRECEDENCE);
        return bean;
    }
}
