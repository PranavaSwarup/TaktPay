package com.taktpay.user;

import com.taktpay.common.security.CurrentUser;
import com.taktpay.common.web.ApiException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
class UserController {

    /** What you see about yourself. */
    record Profile(UUID id, String handle, String fullName) {}

    /** What others see about you: enough to check that they are paying the right person. */
    record PublicProfile(String handle, String fullName) {}

    private final UserRepository users;

    UserController(UserRepository users) {
        this.users = users;
    }

    @GetMapping("/me")
    Profile me(@AuthenticationPrincipal Jwt jwt) {
        User user = users.findById(CurrentUser.from(jwt).id()).orElseThrow(this::notFound);
        return new Profile(user.getId(), user.getHandle(), user.getFullName());
    }

    @GetMapping("/{handle}")
    PublicProfile byHandle(@PathVariable String handle) {
        User user = users.findByHandle(handle).orElseThrow(this::notFound);
        return new PublicProfile(user.getHandle(), user.getFullName());
    }

    private ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "No user with that handle");
    }
}
