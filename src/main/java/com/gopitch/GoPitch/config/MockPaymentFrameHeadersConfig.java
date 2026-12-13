package com.gopitch.GoPitch.config;

import java.io.IOException;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

/**
 * Cho phép trang thanh toán mock được nhúng trong WebView của app mobile.
 *
 * Spring Security mặc định gắn `X-Frame-Options: DENY` cho mọi response, khiến
 * WebView (react-native-webview) hiển thị trang trắng. Ở đây chỉ gỡ header đó
 * cho nhóm endpoint `/api/v1/payment/mock/**` — các API còn lại giữ nguyên cấu
 * hình bảo mật.
 *
 * Ghi đè phải xảy ra TRONG lúc chuỗi filter của Spring Security gắn header,
 * nên ta bọc response và bỏ qua lệnh set/add header đó.
 */
@Configuration
@Profile("dev")
@ConditionalOnProperty(name = "fourstars.payos.mock", havingValue = "true")
public class MockPaymentFrameHeadersConfig {

    private static final String MOCK_PATH = "/api/v1/payment/mock/";

    @Bean
    public FilterRegistrationBean<OncePerRequestFilter> mockPaymentFrameHeadersFilter() {
        var filter = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request,
                    HttpServletResponse response, FilterChain filterChain)
                    throws ServletException, IOException {
                HttpServletResponseWrapper wrapper = new HttpServletResponseWrapper(response) {
                    @Override
                    public void setHeader(String name, String value) {
                        if (isFrameGuard(name, value)) {
                            return;
                        }
                        super.setHeader(name, value);
                    }

                    @Override
                    public void addHeader(String name, String value) {
                        if (isFrameGuard(name, value)) {
                            return;
                        }
                        super.addHeader(name, value);
                    }
                };
                filterChain.doFilter(request, wrapper);
            }
        };

        FilterRegistrationBean<OncePerRequestFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns(MOCK_PATH + "*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    private static boolean isFrameGuard(String name, String value) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.equals("x-frame-options")) {
            return true;
        }
        if (lower.equals("content-security-policy") && value != null) {
            return value.toLowerCase(java.util.Locale.ROOT).contains("frame-ancestors");
        }
        return false;
    }
}
