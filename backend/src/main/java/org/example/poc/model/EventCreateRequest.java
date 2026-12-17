package org.example.poc.model;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

public record EventCreateRequest(
        String title,
        String description,
        LocalDate date,
        LocalTime startTime,
        String city,
        String place,
        List<String> tags
) {
}
