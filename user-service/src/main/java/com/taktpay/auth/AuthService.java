package com.taktpay.auth;

import com.taktpay.common.events.Event.UserRegistered;
import com.taktpay.common.events.Topics;
import com.taktpay.common.outbox.Outbox;
import com.taktpay.common.web.ApiException;
import com.taktpay.user.User;
import com.taktpay.user.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthService {

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final Outbox outbox;
    /** Checked when the handle doesn't exist, so that login takes equally long and doesn't reveal it. */
    private final String dummyHash;

    AuthService(UserRepository users, PasswordEncoder passwords, Outbox outbox) {
        this.users = users;
        this.passwords = passwords;
        this.outbox = outbox;
        this.dummyHash = passwords.encode("no such user");
    }

    /** Saves the user and the event together, so wallet-service always hears about a new user. */
    @Transactional
    public User register(String handle, String fullName, String password) {
        User user = new User(handle, fullName, passwords.encode(password));
        try {
            // Let the unique constraint decide. "Check first, then insert" fails when two people
            // ask for the same handle at the same moment.
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "HANDLE_TAKEN", "That handle is already taken");
        }
        outbox.publish(Topics.USER_EVENTS, user.getId(), new UserRegistered(user.getId(), handle, fullName));
        return user;
    }

    public User login(String handle, String password) {
        User user = users.findByHandle(handle).orElse(null);
        boolean matches = passwords.matches(password, user == null ? dummyHash : user.getPasswordHash());
        if (user == null || !matches) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "Wrong handle or password");
        }
        return user;
    }
}
