package com.codewalnut.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

class LoginControllerTest {
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder(4); // low cost keeps the test fast
    private final UserRepository users = mock(UserRepository.class);
    private final TokenService tokens = mock(TokenService.class);
    private final UserAccount viewer = new UserAccount("viewer", passwords.encode("right-password"), "VIEWER");
    private LoginController controller;

    @BeforeEach
    void setUp() {
        when(users.findById("viewer")).thenReturn(Optional.of(viewer));
        when(tokens.issue(viewer)).thenReturn("signed-token");
        controller = new LoginController(users, passwords, tokens);
    }

    @Test
    void correctPasswordReturnsTokenAndStoredRole() {
        var response = controller.login(new LoginController.LoginRequest("viewer", "right-password"));
        assertEquals("signed-token", response.accessToken());
        assertEquals("VIEWER", response.role());
    }

    @Test
    void wrongPasswordAndUnknownUserFailIdentically() {
        var wrong = assertThrows(ResponseStatusException.class,
            () -> controller.login(new LoginController.LoginRequest("viewer", "wrong")));
        var unknown = assertThrows(ResponseStatusException.class,
            () -> controller.login(new LoginController.LoginRequest("nobody", "no-such-account")));

        assertEquals(HttpStatus.UNAUTHORIZED, wrong.getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, unknown.getStatusCode());
        assertEquals(wrong.getReason(), unknown.getReason());
        verify(tokens, never()).issue(any());
    }
}
