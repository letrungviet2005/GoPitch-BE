package com.gopitch.GoPitch;

import com.gopitch.GoPitch.domain.Role;
import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.repository.RoleRepository;
import com.gopitch.GoPitch.repository.UserRepository;
import com.gopitch.GoPitch.service.NotificationService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class FlywayAndAccountTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepo;
    @Autowired RoleRepository roleRepo;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired NotificationService notificationService;

    @Test
    void flywayMigrationAppliesCleanlyOnEmptyH2Database() {
        String url = "jdbc:h2:mem:flyway_verify_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        Flyway flyway = Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .load();
        var result = flyway.migrate();
        assertTrue(result.migrationsExecuted >= 1, "At least V1 migration should execute cleanly");
    }

    @Test
    void forgotResetAndChangePasswordFlowWorksWithNotificationStub() throws Exception {
        notificationService.clearSentLog();
        Role userRole = roleRepo.findByName("USER").orElseGet(() -> {
            Role r = new Role();
            r.setName("USER");
            r.setActive(true);
            return roleRepo.save(r);
        });
        String email = "reset-" + UUID.randomUUID() + "@example.test";
        User u = new User();
        u.setName("Reset User");
        u.setEmail(email);
        u.setPassword(passwordEncoder.encode("OldPass123!"));
        u.setActive(true);
        u.setRole(userRole);
        userRepo.save(u);

        // 1. Yêu cầu quên mật khẩu -> phát sinh stub notification kèm token
        mvc.perform(post("/api/v1/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isOk());

        var sent = notificationService.getSentLog().stream()
                .filter(n -> "PASSWORD_RESET".equals(n.type()) && email.equals(n.recipient()))
                .findFirst()
                .orElseThrow();
        String token = sent.payload();

        // 2. Đặt lại mật khẩu bằng token
        mvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"newPassword\":\"NewPass123!\"}"))
                .andExpect(status().isOk());

        // Dùng lại token cũ phải bị từ chối 400
        mvc.perform(post("/api/v1/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"newPassword\":\"AnotherPass123!\"}"))
                .andExpect(status().isBadRequest());

        assertTrue(passwordEncoder.matches("NewPass123!", userRepo.findByEmail(email).orElseThrow().getPassword()));

        // 3. Đổi mật khẩu khi đã đăng nhập
        mvc.perform(post("/api/v1/auth/change-password")
                        .with(jwt().jwt(j -> j.subject(email)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"NewPass123!\",\"newPassword\":\"FinalPass123!\"}"))
                .andExpect(status().isOk());

        assertTrue(passwordEncoder.matches("FinalPass123!", userRepo.findByEmail(email).orElseThrow().getPassword()));
    }
}
