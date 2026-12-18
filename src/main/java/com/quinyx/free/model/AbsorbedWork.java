package com.quinyx.free.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Scheduled work that a part-day absence took over: the employee was meant to work then, so the time left the shift
 * and became part of the absence. Kept as a copy, so it survives the shift being edited or deleted later.
 */
@Embeddable
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class AbsorbedWork {

    /** The day the shift was planned on (an overnight shift's part after midnight still belongs to it). */
    @Column(name = "shift_date", nullable = false)
    private LocalDate shiftDate;

    @Column(name = "shift_title", nullable = false, length = 80)
    private String shiftTitle;

    @Column(name = "work_start", nullable = false)
    private LocalTime start;

    @Column(name = "work_end", nullable = false)
    private LocalTime end;

    /** Minutes of the shift's breaks that fell inside the absorbed time. */
    @Column(name = "break_minutes", nullable = false)
    private int breakMinutes;

    /**
     * Breaks that left the shift with this piece, as "HH:mm-HH:mm,…": the ones inside it and the ones it cut. Put back
     * if the absence is deleted.
     */
    @Column(name = "breaks", length = 255)
    private String breaks;
}
