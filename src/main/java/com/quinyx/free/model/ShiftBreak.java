package com.quinyx.free.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalTime;

/** An unpaid break inside a shift. Times are wall-clock; a break after midnight belongs to an overnight shift. */
@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ShiftBreak {

    @Column(name = "break_start", nullable = false)
    private LocalTime start;

    @Column(name = "break_end", nullable = false)
    private LocalTime end;
}
