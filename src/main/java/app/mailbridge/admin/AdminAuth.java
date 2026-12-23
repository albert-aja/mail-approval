package app.mailbridge.admin;

import app.mailbridge.config.BridgeProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Bearer token on /admin/**. An interceptor matches paths the same way the controllers do. */
@Configuration
class AdminAuth implements WebMvcConfigurer, HandlerInterceptor {

    private final String token;

    AdminAuth(BridgeProperties properties) {
        this.token = properties.admin().token();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/admin/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (token == null || token.isBlank()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return false;
        }
        String header = request.getHeader("Authorization");
        if (header == null || !MessageDigest.isEqual(("Bearer " + token).getBytes(StandardCharsets.UTF_8),
                header.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
        return true;
    }
}
