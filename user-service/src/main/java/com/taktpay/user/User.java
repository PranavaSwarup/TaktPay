package com.taktpay.user;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users") // "user" is a reserved word in SQL
public class User {

    @Id
    private UUID id;
    private String handle;
    private String fullName;
    private String passwordHash;
    private Instant createdAt;

    protected User() {
        // JPA needs an empty constructor
    }

    public User(String handle, String fullName, String passwordHash) {
        this.id = UUID.randomUUID();
        this.handle = handle;
        this.fullName = fullName;
        this.passwordHash = passwordHash;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getHandle() {
        return handle;
    }

    public String getFullName() {
        return fullName;
    }

    public String getPasswordHash() {
        return passwordHash;
    }
}
