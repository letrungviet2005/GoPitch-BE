package com.gopitch.GoPitch.controller.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import com.gopitch.GoPitch.domain.User;
import com.gopitch.GoPitch.domain.request.auth.RegisterRequestDTO;
import com.gopitch.GoPitch.domain.request.auth.ReqLoginDTO;
import com.gopitch.GoPitch.domain.response.auth.ResLoginDTO;
import com.gopitch.GoPitch.domain.response.user.UserResponseDTO;
import com.gopitch.GoPitch.service.UserService;
import com.gopitch.GoPitch.util.SecurityUtil;
import com.gopitch.GoPitch.util.annotation.ApiMessage;
import com.gopitch.GoPitch.util.error.BadRequestException;
import com.gopitch.GoPitch.util.error.DuplicateResourceException;
import com.gopitch.GoPitch.util.error.ResourceNotFoundException;
import org.springframework.security.oauth2.jwt.Jwt;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1")
public class AuthController {
    private final AuthenticationManagerBuilder authenticationManagerBuilder;
    private final AuthenticationManager authenticationManager;
    private final SecurityUtil securityUtil;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final com.gopitch.GoPitch.repository.UserRepository userRepository;
    private final com.gopitch.GoPitch.repository.PasswordResetTokenRepository resetTokenRepository;
    private final com.gopitch.GoPitch.service.NotificationService notificationService;

    @Value("${fourstars.jwt.refresh-token-validity-in-seconds}")
    private long refreshTokenExpiration;
    @Value("${fourstars.cookie-secure:true}")
    private boolean cookieSecure;

    public AuthController(AuthenticationManagerBuilder authenticationManagerBuilder,
            AuthenticationManager authenticationManager,
            SecurityUtil securityUtil,
            UserService userService,
            PasswordEncoder passwordEncoder,
            com.gopitch.GoPitch.repository.UserRepository userRepository,
            com.gopitch.GoPitch.repository.PasswordResetTokenRepository resetTokenRepository,
            com.gopitch.GoPitch.service.NotificationService notificationService) {
        this.authenticationManagerBuilder = authenticationManagerBuilder;
        this.authenticationManager = authenticationManager;
        this.securityUtil = securityUtil;
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
        this.userRepository = userRepository;
        this.resetTokenRepository = resetTokenRepository;
        this.notificationService = notificationService;
    }

    @PostMapping("/auth/login")
    @ApiMessage("Authenticate user and get tokens")

    public ResponseEntity<ResLoginDTO> login(
            @Valid @RequestBody ReqLoginDTO loginDTO,
            @org.springframework.web.bind.annotation.RequestHeader(name = "X-Client-Type", required = false) String clientType) {
        UsernamePasswordAuthenticationToken authenticationToken = new UsernamePasswordAuthenticationToken(
                loginDTO.getUsername(), loginDTO.getPassword());

        Authentication authentication;
        try {
            if (this.authenticationManager != null) {
                authentication = authenticationManager.authenticate(authenticationToken);
            } else {
                authentication = authenticationManagerBuilder.getObject().authenticate(authenticationToken);
            }
        } catch (AuthenticationException e) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Bad credentials");
        }

        SecurityContextHolder.getContext().setAuthentication(authentication);

        ResLoginDTO res = new ResLoginDTO();
        User currentUser = this.userService.handleGetUsername(loginDTO.getUsername());

        if (currentUser != null) {
            ResLoginDTO.UserLogin userLogin = new ResLoginDTO.UserLogin(
                    currentUser.getId(),
                    currentUser.getEmail(),
                    currentUser.getName(),
                    currentUser.getRole(),
                    currentUser.getStreakCount());
            res.setUser(userLogin);
        }

        String accessToken = this.securityUtil.createAccessToken(
                authentication.getName(), res, this.userService.buildJwtAuthorities(currentUser));
        res.setAccessToken(accessToken);

        String refreshToken = this.securityUtil.createRefreshToken(loginDTO.getUsername(), res);
        this.userService.updateUserToken(refreshToken, loginDTO.getUsername());
        if ("mobile".equalsIgnoreCase(clientType)) {
            res.setRefreshToken(refreshToken);
        }

        ResponseCookie resCookies = ResponseCookie
                .from("refresh_token", refreshToken)
                .httpOnly(true)
                .secure(cookieSecure).sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(refreshTokenExpiration)
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, resCookies.toString())
                .body(res);
    }

    @GetMapping("/auth/account")
    @ApiMessage("Fetch current authenticated user's account")
    public ResponseEntity<ResLoginDTO.UserLogin> getAccount() {
        Optional<String> currentUserLoginOpt = SecurityUtil.getCurrentUserLogin();
        if (currentUserLoginOpt.isEmpty()) {
            throw new ResourceNotFoundException("User not authenticated.");
        }
        String email = currentUserLoginOpt.get();
        User currentUser = this.userService.handleGetUsername(email);

        if (currentUser == null) {
            throw new ResourceNotFoundException("User account not found for email: " + email);
        }

        ResLoginDTO.UserLogin userLogin = new ResLoginDTO.UserLogin(
                currentUser.getId(),
                currentUser.getEmail(),
                currentUser.getName(),
                currentUser.getRole(),
                currentUser.getStreakCount()

        );

        return ResponseEntity.ok().body(userLogin);
    }

    @PostMapping("/auth/refresh")
    @ApiMessage("Refresh access token using refresh token from cookie or mobile payload")
    public ResponseEntity<ResLoginDTO> getRefreshToken(
            @CookieValue(name = "refresh_token", required = false) String refreshTokenFromCookie,
            @org.springframework.web.bind.annotation.RequestHeader(name = "X-Refresh-Token", required = false) String refreshTokenFromHeader,
            @org.springframework.web.bind.annotation.RequestHeader(name = "X-Client-Type", required = false) String clientType,
            @RequestBody(required = false) java.util.Map<String, String> body)
            throws BadRequestException, ResourceNotFoundException {

        String tokenToUse = refreshTokenFromCookie;
        if ((tokenToUse == null || tokenToUse.isBlank() || "error".equals(tokenToUse))
                && body != null && body.get("refreshToken") != null && !body.get("refreshToken").isBlank()) {
            tokenToUse = body.get("refreshToken");
        }
        if ((tokenToUse == null || tokenToUse.isBlank() || "error".equals(tokenToUse))
                && refreshTokenFromHeader != null && !refreshTokenFromHeader.isBlank()) {
            tokenToUse = refreshTokenFromHeader;
        }
        if (tokenToUse == null || tokenToUse.isBlank() || "error".equals(tokenToUse)) {
            throw new BadRequestException("Refresh token is missing.");
        }
        Jwt decodedToken = this.securityUtil.checkValidRefreshToken(tokenToUse);
        String email = decodedToken.getSubject();

        User currentUserDB = this.userService.getUserByRefreshTokenAndEmail(tokenToUse, email);

        if (currentUserDB == null || !currentUserDB.isActive()) {
            throw new ResourceNotFoundException("Invalid refresh token or user mismatch.");
        }

        UserDetails userDetails = userService.loadUserByUsername(email);
        UsernamePasswordAuthenticationToken newAuthentication = new UsernamePasswordAuthenticationToken(
                userDetails, null, userDetails.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(newAuthentication);

        ResLoginDTO res = new ResLoginDTO();
        ResLoginDTO.UserLogin userLogin = new ResLoginDTO.UserLogin(
                currentUserDB.getId(),
                currentUserDB.getEmail(),
                currentUserDB.getName(),
                currentUserDB.getRole(),
                currentUserDB.getStreakCount());
        res.setUser(userLogin);

        String newAccessToken = this.securityUtil.createAccessToken(
                newAuthentication.getName(), res, this.userService.buildJwtAuthorities(currentUserDB));
        res.setAccessToken(newAccessToken);

        String newRefreshToken = this.securityUtil.createRefreshToken(email, res);
        this.userService.updateUserToken(newRefreshToken, email);
        if ("mobile".equalsIgnoreCase(clientType) || (body != null && body.containsKey("refreshToken"))) {
            res.setRefreshToken(newRefreshToken);
        }

        ResponseCookie newResCookies = ResponseCookie
                .from("refresh_token", newRefreshToken)
                .httpOnly(true)
                .secure(cookieSecure).sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(refreshTokenExpiration)
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, newResCookies.toString())
                .body(res);
    }

    @PostMapping("/auth/logout")
    @ApiMessage("Logout User")
    public ResponseEntity<Void> logout() {
        Optional<String> currentUserLoginOpt = SecurityUtil.getCurrentUserLogin();
        if (currentUserLoginOpt.isPresent()) {
            String email = currentUserLoginOpt.get();
            this.userService.updateUserToken(null, email);
        }
        SecurityContextHolder.clearContext();

        ResponseCookie deleteCookie = ResponseCookie
                .from("refresh_token", "")
                .httpOnly(true)
                .secure(cookieSecure).sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(0)
                .build();

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, deleteCookie.toString())
                .build();
    }

    @PostMapping("/auth/register")
    @ApiMessage("Register a new user")
    public ResponseEntity<UserResponseDTO> register(@Valid @RequestBody RegisterRequestDTO registerDTO)
            throws DuplicateResourceException, ResourceNotFoundException {
        UserResponseDTO newUserInfo = this.userService.registerNewUser(registerDTO);
        return ResponseEntity.status(HttpStatus.CREATED).body(newUserInfo);
    }

    public record ChangePasswordReq(String currentPassword, String newPassword) {}
    public record ForgotPasswordReq(String email) {}
    public record ResetPasswordReq(String token, String newPassword) {}

    @PostMapping("/auth/change-password")
    @ApiMessage("Change password for current user")
    public ResponseEntity<java.util.Map<String, String>> changePassword(@RequestBody ChangePasswordReq req) {
        String email = SecurityUtil.getCurrentUserLogin()
                .orElseThrow(() -> new BadRequestException("Chưa đăng nhập"));
        if (req == null || req.currentPassword() == null || req.newPassword() == null
                || req.newPassword().length() < 8) {
            throw new BadRequestException("Mật khẩu mới phải có ít nhất 8 ký tự");
        }
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy người dùng"));
        if (!passwordEncoder.matches(req.currentPassword(), user.getPassword())) {
            throw new BadRequestException("Mật khẩu hiện tại không đúng");
        }
        user.setPassword(passwordEncoder.encode(req.newPassword()));
        user.setRefreshToken(null);
        userRepository.save(user);
        return ResponseEntity.ok(java.util.Map.of("message", "Đổi mật khẩu thành công"));
    }

    @PostMapping("/auth/forgot-password")
    @ApiMessage("Request password reset token")
    public ResponseEntity<java.util.Map<String, String>> forgotPassword(@RequestBody ForgotPasswordReq req) {
        if (req == null || req.email() == null || req.email().isBlank()) {
            throw new BadRequestException("Email là bắt buộc");
        }
        userRepository.findByEmail(req.email().trim()).ifPresent(user -> {
            if (!user.isActive()) {
                return;
            }
            var tokenEntity = new com.gopitch.GoPitch.domain.PasswordResetToken();
            String rawToken = java.util.UUID.randomUUID().toString().replace("-", "");
            tokenEntity.setToken(rawToken);
            tokenEntity.setUser(user);
            tokenEntity.setExpiresAt(java.time.Instant.now().plusSeconds(900));
            tokenEntity.setUsed(false);
            resetTokenRepository.save(tokenEntity);
            notificationService.sendPasswordReset(user.getEmail(), rawToken);
        });
        // Trả thông điệp trung tính để chống dò email (account enumeration).
        return ResponseEntity.ok(java.util.Map.of(
                "message", "Nếu email tồn tại trong hệ thống, hướng dẫn đặt lại mật khẩu đã được gửi."));
    }

    @PostMapping("/auth/reset-password")
    @ApiMessage("Reset password using one-time token")
    public ResponseEntity<java.util.Map<String, String>> resetPassword(@RequestBody ResetPasswordReq req) {
        if (req == null || req.token() == null || req.token().isBlank()
                || req.newPassword() == null || req.newPassword().length() < 8) {
            throw new BadRequestException("Token hợp lệ và mật khẩu mới tối thiểu 8 ký tự là bắt buộc");
        }
        var resetToken = resetTokenRepository.findByToken(req.token().trim())
                .orElseThrow(() -> new BadRequestException("Token đặt lại mật khẩu không hợp lệ"));
        if (resetToken.isUsed() || resetToken.getExpiresAt().isBefore(java.time.Instant.now())) {
            throw new BadRequestException("Token đặt lại mật khẩu đã hết hạn hoặc đã sử dụng");
        }
        User user = resetToken.getUser();
        user.setPassword(passwordEncoder.encode(req.newPassword()));
        user.setRefreshToken(null);
        userRepository.save(user);
        resetToken.setUsed(true);
        resetTokenRepository.save(resetToken);
        return ResponseEntity.ok(java.util.Map.of("message", "Đặt lại mật khẩu thành công"));
    }
}