package org.example.poc.model;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public record EventModel(
        Long id,
        String title,
        String description,
        LocalDate date,
        LocalTime startTime,
        String city,
        String place,
        String source,
        List<String> tags
) {
}
