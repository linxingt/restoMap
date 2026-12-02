package com.restomap.backend.user.entity;

import com.restomap.backend.restaurant.entity.Restaurant;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "users")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(unique = true, nullable = false)
    private String email;

    @Column(nullable = false)
    private String password;

    // 'USER' | 'ADMIN' | 'VISITOR'
    private String role;
    private String username;
    private Instant createdAt;
    private String verificationCode;
    private Instant lastVerifiedAt;
    private Instant lockoutUntil;
    private String resetToken;

    @Column(nullable = false)
    private int verificationFailedAttempts = 0;

    @ManyToMany
    @JoinTable(
            name = "user_favorites_restaurants",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "restaurant_id")
    )
    private Set<Restaurant> favorites = new HashSet<>();

    @ManyToMany
    @JoinTable(
            name = "user_visited_restaurants",
            joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "restaurant_id")
    )
    private Set<Restaurant> visitedRestaurants = new HashSet<>();

    public User() {}

    public User(String id, String username, String email, String password, String role, Instant createdAt, Set<Restaurant> favorites, Set<Restaurant> visitedRestaurants) {
        this.id = id;
        this.username = username;
        this.email = email;
        this.password = password;
        this.role = role;
        this.createdAt = createdAt;
        if (favorites != null) this.favorites = favorites;
        if (visitedRestaurants != null) this.visitedRestaurants = visitedRestaurants;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = Instant.now();
    }

    public String getId() {return id;}

    public void setId(String id) {this.id = id;}

    public String getUsername() {return username;}

    public void setUsername(String username) {this.username = username;}

    public String getEmail() {return email;}

    public void setEmail(String email) {this.email = email;}

    public String getPassword() {return password;}

    public void setPassword(String password) {this.password = password;}

    public String getRole() {return role;}

    public void setRole(String role) {this.role = role;}

    public Instant getCreatedAt() {return createdAt;}

    public void setCreatedAt(Instant createdAt) {this.createdAt = createdAt;}

    public Set<Restaurant> getFavorites() {return favorites;}

    public void setFavorites(Set<Restaurant> favorites) {this.favorites = favorites;}

    public Set<Restaurant> getVisitedRestaurants() {return visitedRestaurants;}

    public void setVisitedRestaurants(Set<Restaurant> visitedRestaurants) {this.visitedRestaurants = visitedRestaurants;}

    public String getVerificationCode() {return verificationCode;}

    public void setVerificationCode(String verificationCode) {this.verificationCode = verificationCode;}

    public Instant getLastVerifiedAt() {return lastVerifiedAt;}

    public void setLastVerifiedAt(Instant lastVerifiedAt) {this.lastVerifiedAt = lastVerifiedAt;}

    public int getVerificationFailedAttempts() {return verificationFailedAttempts;}

    public void setVerificationFailedAttempts(int verificationFailedAttempts) {this.verificationFailedAttempts = verificationFailedAttempts;}

    public Instant getLockoutUntil() {return lockoutUntil;}

    public void setLockoutUntil(Instant lockoutUntil) {this.lockoutUntil = lockoutUntil;}

    public String getResetToken() {return resetToken;}

    public void setResetToken(String resetToken) {this.resetToken = resetToken;}
}
