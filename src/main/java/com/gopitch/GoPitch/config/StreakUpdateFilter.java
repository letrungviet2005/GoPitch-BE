package com.gopitch.GoPitch.config;

import java.io.IOException;
import java.util.Optional;

import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.filter.OncePerRequestFilter;

import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.service.StreakService;
import com.gopitch.GoPitch.util.SecurityUtil;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class StreakUpdateFilter extends OncePerRequestFilter {

    private final UserRepository userRepository;
    private final StreakService streakService;

    public StreakUpdateFilter(UserRepository userRepository, @Lazy StreakService streakService) {
        this.userRepository = userRepository;
        this.streakService = streakService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {

        String path = request.getRequestURI();
        if (path.startsWith("/api/v1/auth")) {
            filterChain.doFilter(request, response);
            return;
        }

        var email = SecurityUtil.getCurrentUserLogin();
        if (email.isPresent()) {
            var current = userRepository.findWithRoleAndPermissionsByEmail(email.get());
            if (current.isEmpty() || !current.get().isActive()) {
                response.sendError(401, "Account unavailable");
                return;
            }
            // Resolve current role & permissions strictly from DB on every request
            // so role downgrades or permission revocations take effect immediately.
            var user = current.get();
            var role = user.getRole();
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            java.util.Set<org.springframework.security.core.GrantedAuthority> authorities =
                new java.util.LinkedHashSet<>();
            if (role != null && role.isActive()) {
                if (role.getName() != null && !role.getName().isBlank()) {
                    authorities.add(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                            "ROLE_" + role.getName().toUpperCase(java.util.Locale.ROOT)));
                }
                if (role.getPermissions() != null) {
                    for (var permission : role.getPermissions()) {
                        if (permission != null && permission.getName() != null && !permission.getName().isBlank()) {
                            authorities.add(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                                    permission.getName()));
                        }
                    }
                }
            }
            if (auth != null) {
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                    new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                            auth.getPrincipal(), null, authorities));
            }
            streakService.updateUserStreak(user);
        }

        filterChain.doFilter(request, response);
    }
}
