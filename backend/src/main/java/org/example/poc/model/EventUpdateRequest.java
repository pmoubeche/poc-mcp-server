package org.example.poc.model;

import java.time.LocalDate;
import java.time.LocalTime;

/** Modification partielle : un champ null reste inchangé. */
public record EventUpdateRequest(
        String title,
        String description,
        LocalDate date,
        LocalTime startTime,
        String city,
        String place
) {
    public boolean isEmpty() {
        return title == null && description == null && date == null
                && startTime == null && city == null && place == null;
    }
}
