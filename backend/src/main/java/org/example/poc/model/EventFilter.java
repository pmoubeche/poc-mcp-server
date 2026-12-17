package org.example.poc.model;

import java.time.LocalDate;
import java.util.List;

/**
 * Critères de recherche ; tous optionnels (null = pas de filtre). Bornes de dates incluses.
 *
 * @param text mots cherchés dans le titre et la description
 */
public record EventFilter(
        String city,
        LocalDate dateFrom,
        LocalDate dateTo,
        List<String> sources,
        List<String> tags,
        List<String> places,
        String text
) {
}
