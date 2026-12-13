package com.gopitch.GoPitch;

import com.gopitch.GoPitch.domain.*;
import com.gopitch.GoPitch.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityHardeningTests {

    @Autowired MockMvc mvc;
    @Autowired UserRepository userRepo;
    @Autowired RoleRepository roleRepo;
    @Autowired PermissionRepository permissionRepo;
    @Autowired UserInformationRepository userInfoRepo;
    @Autowired ClubRepository clubRepo;

    Role adminRole;
    Role userRole;
    User adminUser;
    User normalUser;

    @BeforeEach
    void setup() {
        Permission userManage = permissionRepo.findAll().stream()
                .filter(p -> "USER_MANAGE".equals(p.getName()))
                .findFirst()
                .orElseGet(() -> {
                    Permission p = new Permission();
                    p.setName("USER_MANAGE");
                    p.setApiPath("/api/v1/admin/users");
                    p.setMethod("GET");
                    p.setModule("USER");
                    return permissionRepo.save(p);
                });

        adminRole = roleRepo.findByName("ADMIN").orElseGet(() -> {
            Role r = new Role();
            r.setName("ADMIN");
            r.setActive(true);
            return roleRepo.save(r);
        });
        adminRole.setActive(true);
        adminRole.setPermissions(new ArrayList<>(List.of(userManage)));
        adminRole = roleRepo.save(adminRole);

        userRole = roleRepo.findByName("USER").orElseGet(() -> {
            Role r = new Role();
            r.setName("USER");
            r.setActive(true);
            r.setPermissions(new ArrayList<>());
            return roleRepo.save(r);
        });

        adminUser = new User();
        adminUser.setName("Admin Test");
        adminUser.setEmail("admin-" + UUID.randomUUID() + "@example.test");
        adminUser.setPassword("hashed-password-123");
        adminUser.setActive(true);
        adminUser.setRole(adminRole);
        adminUser = userRepo.save(adminUser);

        normalUser = new User();
        normalUser.setName("Normal Test");
        normalUser.setEmail("user-" + UUID.randomUUID() + "@example.test");
        normalUser.setPassword("hashed-password-123");
        normalUser.setActive(true);
        normalUser.setRole(userRole);
        normalUser = userRepo.save(normalUser);
    }

    @Test
    void roleDowngradeImmediatelyRevokesOldJwtAdminPrivileges() throws Exception {
        // Admin hợp lệ truy cập bình thường
        mvc.perform(get("/api/v1/admin/users")
                        .with(jwt()
                                .jwt(j -> j.subject(adminUser.getEmail()))
                                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"), new SimpleGrantedAuthority("USER_MANAGE"))))
                .andExpect(status().isOk());

        // Hạ quyền Admin -> USER trong DB
        adminUser.setRole(userRole);
        userRepo.save(adminUser);

        // Request tiếp theo dùng lại JWT cũ (vẫn mang ROLE_ADMIN + USER_MANAGE) phải bị từ chối 403
        mvc.perform(get("/api/v1/admin/users")
                        .with(jwt()
                                .jwt(j -> j.subject(adminUser.getEmail()))
                                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"), new SimpleGrantedAuthority("USER_MANAGE"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void nearbyClubsBlocksIdorAndReturnsPublicDtoForCurrentUser() throws Exception {
        UserInformation otherInfo = new UserInformation();
        otherInfo.setUser(adminUser);
        otherInfo.setLatitude(10.7769);
        otherInfo.setLongitude(106.7009);
        userInfoRepo.save(otherInfo);

        UserInformation myInfo = new UserInformation();
        myInfo.setUser(normalUser);
        myInfo.setLatitude(10.7769);
        myInfo.setLongitude(106.7009);
        userInfoRepo.save(myInfo);

        Club activeClub = new Club();
        activeClub.setName("Nearby Active Club");
        activeClub.setAddress("Q1");
        activeClub.setPhoneNumber("0901111111");
        activeClub.setLatitude(10.7770);
        activeClub.setLongitude(106.7010);
        activeClub.setTimeStart(LocalTime.of(6, 0));
        activeClub.setTimeEnd(LocalTime.of(22, 0));
        activeClub.setActive(true);
        activeClub.setUser(adminUser);
        clubRepo.save(activeClub);

        // Cố tình truyền userId của người khác -> 403 Forbidden
        mvc.perform(get("/api/v1/user-info/nearby-clubs")
                        .param("userId", String.valueOf(adminUser.getId()))
                        .param("radius", "10")
                        .with(jwt().jwt(j -> j.subject(normalUser.getEmail()))))
                .andExpect(status().isForbidden());

        // Gọi cho chính mình -> 200 OK và trả DTO sạch
        mvc.perform(get("/api/v1/user-info/nearby-clubs")
                        .param("radius", "10")
                        .with(jwt().jwt(j -> j.subject(normalUser.getEmail()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Nearby Active Club"))
                .andExpect(jsonPath("$[0].user").doesNotExist());
    }

    @Test
    void mockPayosEndpointNotExposedOutsideDevProfile() throws Exception {
        mvc.perform(get("/api/v1/payment/mock/checkout")
                        .param("orderCode", "123")
                        .param("amount", "100000"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anonymousUserCanBrowsePublicClubsAndCalendarsButCannotWriteOrBook() throws Exception {
        Club activeClub = new Club();
        activeClub.setName("Public Club");
        activeClub.setAddress("Q1");
        activeClub.setPhoneNumber("0902222222");
        activeClub.setTimeStart(LocalTime.of(6, 0));
        activeClub.setTimeEnd(LocalTime.of(22, 0));
        activeClub.setActive(true);
        activeClub.setUser(adminUser);
        activeClub = clubRepo.save(activeClub);

        // Khách chưa đăng nhập xem danh sách & chi tiết sân công khai -> 200 OK
        mvc.perform(get("/api/v1/clubs")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/clubs/" + activeClub.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Public Club"));

        // Thao tác đặt sân / thanh toán / ghi dữ liệu vẫn bắt buộc đăng nhập -> 401 Unauthorized
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/payment/quote")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"clubId\":" + activeClub.getId() + ",\"calendarIds\":[1]}"))
                .andExpect(status().isUnauthorized());
    }
}
