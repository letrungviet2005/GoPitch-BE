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

    @Value("${fourstars.jwt.refresh-token-validity-in-seconds}")
    private long refreshTokenExpiration;
    @Value("${fourstars.cookie-secure:true}")
    private boolean cookieSecure;

    public AuthController(AuthenticationManagerBuilder authenticationManagerBuilder,
            AuthenticationManager authenticationManager,
            SecurityUtil securityUtil,
            UserService userService,
            PasswordEncoder passwordEncoder) {
        this.authenticationManagerBuilder = authenticationManagerBuilder;
        this.authenticationManager = authenticationManager;
        this.securityUtil = securityUtil;
        this.userService = userService;
        this.passwordEncoder = passwordEncoder;
    }

    @PostMapping("/auth/login")
    @ApiMessage("Authenticate user and get tokens")

    public ResponseEntity<ResLoginDTO> login(@Valid @RequestBody ReqLoginDTO loginDTO) {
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
    @ApiMessage("Refresh access token using refresh token from cookie")
    public ResponseEntity<ResLoginDTO> getRefreshToken(
            @CookieValue(name = "refresh_token", required = false) String refreshTokenFromCookie)

            throws BadRequestException, ResourceNotFoundException {

        if (refreshTokenFromCookie == null || refreshTokenFromCookie.isEmpty()
                || "error".equals(refreshTokenFromCookie)) {
            throw new BadRequestException("Refresh token is missing from cookie.");
        }
        Jwt decodedToken = this.securityUtil.checkValidRefreshToken(refreshTokenFromCookie);
        String email = decodedToken.getSubject();

        User currentUserDB = this.userService.getUserByRefreshTokenAndEmail(refreshTokenFromCookie, email);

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
}