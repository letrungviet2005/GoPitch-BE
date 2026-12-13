package com.gopitch.GoPitch.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import jakarta.annotation.PostConstruct;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationFilter;

import com.gopitch.GoPitch.util.SecurityUtil;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.nimbusds.jose.util.Base64;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(securedEnabled = true, prePostEnabled = true)
public class SecurityConfiguration {

    @Value("${fourstars.jwt.base64-secret:}")
    private String jwtKey;

    @Value("${fourstars.payos.mock:false}")
    private boolean payosMockEnabled;

    private final Environment environment;

    public SecurityConfiguration(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    void validateJwtSecret() {
        if (jwtKey == null || jwtKey.isBlank()) {
            throw new IllegalStateException(
                    "Missing required configuration: fourstars.jwt.base64-secret (JWT_BASE64_SECRET)");
        }
        byte[] keyBytes = Base64.from(jwtKey).decode();
        if (keyBytes.length < 64) {
            throw new IllegalStateException(
                    "fourstars.jwt.base64-secret must decode to at least 64 bytes for HS512");
        }
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration)
            throws Exception {
        return authenticationConfiguration.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http,
            CustomAuthenticationEntryPoint customAuthenticationEntryPoint,
            StreakUpdateFilter streakUpdateFilter) throws Exception {

        List<String> whiteListEntries = new ArrayList<>(Arrays.asList(
                "/api/v1/auth/login",
                "/api/v1/auth/register",
                "/api/v1/auth/refresh",
                "/api/v1/auth/forgot-password",
                "/api/v1/auth/reset-password",
                "/api/v1/ai/chat",
                "/api/v1/payment/webhook",
                "/uploads/**",
                "/error",
                "/favicon.ico",
                "/v3/api-docs/**",
                "/swagger-ui/**",
                "/swagger-ui.html"
        ));
        if (payosMockEnabled && environment.acceptsProfiles(Profiles.of("dev", "demo"))) {
            whiteListEntries.add("/api/v1/payment/mock/**");
        }
        String[] whiteList = whiteListEntries.toArray(String[]::new);

        http
                .csrf(c -> c.disable())
                .cors(Customizer.withDefaults())
                .headers(h -> h.frameOptions(f -> f.sameOrigin()))
                .authorizeHttpRequests(
                        authz -> authz
                                .requestMatchers(whiteList).permitAll()
                                // Public browse: cho phép khách chưa đăng nhập xem danh sách/chi tiết sân, lịch trống, bình luận và dịch vụ công khai.
                                .requestMatchers(HttpMethod.GET,
                                        "/api/v1/clubs",
                                        "/api/v1/clubs/*",
                                        "/api/v1/clubs/*/models/public",
                                        "/api/v1/clubs/search",
                                        "/api/v1/models/*/file",
                                        "/api/v1/calendars",
                                        "/api/v1/comments/club/**",
                                        "/api/v1/extra-services/club/**").permitAll()
                                // Toàn bộ nhóm admin chỉ ADMIN được vào. Các
                                // nhóm con bên dưới siết thêm theo permission
                                // thật sự, vì role thô không đủ để mô tả
                                // quyền (ví dụ một ADMIN có thể bị gỡ
                                // quyền xem doanh thu).
                                .requestMatchers("/api/v1/admin/revenue/by-owner").hasAuthority("REVENUE_ANALYSIS_VIEW")
                                .requestMatchers("/api/v1/admin/revenue/**").hasAuthority("REVENUE_VIEW")
                                .requestMatchers("/api/v1/admin/users/**").hasAuthority("USER_MANAGE")
                                .requestMatchers("/api/v1/admin/roles/**").hasAuthority("ROLE_MANAGE")
                                .requestMatchers("/api/v1/admin/permissions/**").hasAuthority("PERMISSION_MANAGE")
                                .requestMatchers("/api/v1/admin/dashboard/**").hasAuthority("DASHBOARD_VIEW")
                                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                                .requestMatchers("/api/v1/owner/operations/report").hasAuthority("REPORT_VIEW")
                                .requestMatchers("/api/v1/owner/operations/**").hasAuthority("CALENDAR_TOGGLE")
                                .requestMatchers("/api/v1/owner/clubs/**").hasAuthority("CLUB_MANAGE")
                                .requestMatchers("/api/v1/owner/**", "/api/v1/ai/predict", "/api/v1/calendars/generate").hasAnyRole("ADMIN", "OWNER")
                                .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint(customAuthenticationEntryPoint))
                .formLogin(f -> f.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        http.addFilterAfter(streakUpdateFilter, BearerTokenAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter grantedAuthoritiesConverter = new JwtGrantedAuthoritiesConverter();
        grantedAuthoritiesConverter.setAuthorityPrefix(""); // Thường thì prefix là "ROLE_"
        grantedAuthoritiesConverter.setAuthoritiesClaimName("permission"); // Đảm bảo claim 'permission' chứa
                                                                           // roles/authorities
        // Nếu claim 'permission' chứa authorities không có prefix "ROLE_", thì
        // setAuthorityPrefix("")

        JwtAuthenticationConverter jwtAuthenticationConverter = new JwtAuthenticationConverter();
        jwtAuthenticationConverter.setJwtGrantedAuthoritiesConverter(grantedAuthoritiesConverter);
        return jwtAuthenticationConverter;
    }

    @Bean
    public JwtDecoder jwtDecoder() {
        NimbusJwtDecoder jwtDecoder = NimbusJwtDecoder.withSecretKey(
                getSecretKey()).macAlgorithm(SecurityUtil.JW_ALGORITHM).build();

        return token -> {
            try {
                return jwtDecoder.decode(token);
            } catch (Exception e) {
                System.out.println(">>> JWT error: " + e.getMessage());
                throw e;
            }
        };
    }

    @Bean
    public JwtEncoder jwtEncoder() {
        return new NimbusJwtEncoder(new ImmutableSecret<>(getSecretKey()));
    }

    private SecretKey getSecretKey() {
        byte[] keyBytes = Base64.from(jwtKey).decode();
        return new SecretKeySpec(keyBytes, 0, keyBytes.length, SecurityUtil.JW_ALGORITHM.getName());
    }

    @Bean
    public FilterRegistrationBean<StreakUpdateFilter> streakUpdateFilterRegistration(StreakUpdateFilter filter) {
        FilterRegistrationBean<StreakUpdateFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }
}
