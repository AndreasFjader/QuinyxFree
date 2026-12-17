package com.quinyx.free.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "organizations")
@Getter
@Setter
@NoArgsConstructor
public class Organization {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    /** ISO country code from the sign-up catalogue, or OTHER when the market was typed in. */
    @Column(length = 10)
    private String marketCode;

    /** The market as typed by the user when it wasn't in the list. */
    @Column(length = 80)
    private String marketOther;

    @Column(length = 30)
    private String industry;

    /** Agreement code from the catalogue, NONE or UNLISTED. */
    @Column(length = 40)
    private String collectiveAgreement;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public Organization(String name) {
        this.name = name;
    }
}
