package com.codewalnut.auth;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
@RestController
@RequestMapping("/api/auth")
public class LoginController {
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final TokenService tokens;
    private final String dummyHash;
    public LoginController(UserRepository users, PasswordEncoder passwords, TokenService tokens) {
        this.users=users; this.passwords=passwords; this.tokens=tokens;
        this.dummyHash=passwords.encode("no-such-account");
    }
    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
    public record LoginResponse(String accessToken, String role) {}
    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        UserAccount account = users.findById(request.username()).orElse(null);
        // Always run one BCrypt check so response time does not reveal whether a username exists.
        boolean matches = passwords.matches(request.password(), account == null ? dummyHash : account.passwordHash());
        if (account == null || !matches) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }
        return new LoginResponse(tokens.issue(account), account.role());
    }
}
