package com.ebook.recommend;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 内部推荐 RPC 要求服务凭证，健康检查保持公开，便于启停脚本和运维面板探测。 */
@Component
public class InternalAuthFilter extends OncePerRequestFilter {
    private final byte[] expected;

    public InternalAuthFilter(@Value("${app.internal.key}") String key) {
        this.expected = key.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String key = request.getHeader("X-EBook-Service-Key");
        if (request.getRequestURI().startsWith("/internal/")
                && (key == null
                        || !MessageDigest.isEqual(
                                expected, key.getBytes(StandardCharsets.UTF_8)))) {
            response.sendError(403, "需要书城服务身份");
            return;
        }
        chain.doFilter(request, response);
    }
}
