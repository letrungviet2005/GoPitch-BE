package com.gopitch.GoPitch.domain.response.auth;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.gopitch.GoPitch.domain.Role; // Using FourStars Role
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ResLoginDTO {
    private String accessToken;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String refreshToken;
    private UserLogin user;

    @Getter
    @Setter
    @NoArgsConstructor
    public static class UserLogin {
        private long id;
        private String email;
        private String name;
        private RoleInfoDTO role;
        private int streakCount;

        public UserLogin(long id, String email, String name, Role roleEntity, Integer streakCount) {
            this.id = id;
            this.email = email;
            this.name = name;
            if (roleEntity != null) {
                this.role = new RoleInfoDTO(roleEntity.getId(), roleEntity.getName());
            }
            this.streakCount = streakCount == null ? 0 : streakCount;
        }
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserInsideToken {
        private long id;
        private String email;
        private String name;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RoleInfoDTO {
        private long id;
        private String name;
    }
}
