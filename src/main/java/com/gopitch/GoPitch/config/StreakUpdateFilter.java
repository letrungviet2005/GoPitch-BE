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
            var current = userRepository.findByEmail(email.get());
            if (current.isEmpty() || !current.get().isActive()) {
                response.sendError(401, "Account unavailable"); return;
            }
            // Resolve current role on every request: role changes revoke old JWT privileges.
            var user = current.get();
            var role = user.getRole();
            var authorities = role == null || !role.isActive() ? java.util.List.<org.springframework.security.core.GrantedAuthority>of()
                : java.util.List.<org.springframework.security.core.GrantedAuthority>of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role.getName().toUpperCase(java.util.Locale.ROOT)));
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(auth.getPrincipal(), null, authorities));
            streakService.updateUserStreak(user);
        }

        filterChain.doFilter(request, response);
    }
}
