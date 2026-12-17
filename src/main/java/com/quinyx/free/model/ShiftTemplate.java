package com.quinyx.free.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/** A named shift ("Opening 07:00–15:00") the manager can reuse. Created the first time a new title is saved. */
@Entity
@Table(name = "shift_templates")
@Getter
@Setter
@NoArgsConstructor
public class ShiftTemplate {

    /** The pastel colours from the schedule mock, used in turn for new templates. */
    public static final String[] TINTS = {"sage", "sand", "sky", "lilac", "blush"};

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @Column(nullable = false, length = 80)
    private String title;

    @Column(name = "start_time", nullable = false)
    private LocalTime start;

    @Column(name = "end_time", nullable = false)
    private LocalTime end;

    @Column(nullable = false, length = 10)
    private String tint;

    /** Where the breaks usually go; picking the template fills them in. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "shift_template_breaks", joinColumns = @JoinColumn(name = "template_id"))
    @OrderColumn(name = "position")
    private List<ShiftBreak> breaks = new ArrayList<>();

    /** Set each time a shift is saved with this template, so the dialog can offer the most recent ones first. */
    private LocalDateTime lastUsedAt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
