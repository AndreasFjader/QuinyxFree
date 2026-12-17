package com.quinyx.free.web;

import com.quinyx.free.model.AbsenceType;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

@Data
public class AbsenceForm {

    /** Only used when a manager adds an absence for someone. */
    private Long employeeId;

    @NotNull(message = "Choose a type")
    private AbsenceType type;

    @NotNull(message = "Choose the first day")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate startDate;

    @NotNull(message = "Choose the last day")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate endDate;

    @Size(max = 500, message = "Keep the comment under 500 characters")
    private String comment;

    @AssertTrue(message = "The last day can't be before the first day")
    public boolean isDatesInOrder() {
        return startDate == null || endDate == null || !endDate.isBefore(startDate);
    }

    @AssertTrue(message = "Add a comment for Other absences")
    public boolean isCommentGiven() {
        return type == null || !type.isCommentRequired() || (comment != null && !comment.isBlank());
    }
}
