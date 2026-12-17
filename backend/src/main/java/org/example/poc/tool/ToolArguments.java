package org.example.poc.tool;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;

/**
 * Conversion des arguments envoyés par un modèle. Les messages d'erreur lui sont renvoyés tels quels :
 * ils disent quoi corriger.
 */
final class ToolArguments {

    private ToolArguments() {
    }

    static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Date invalide '" + value + "' : format attendu yyyy-MM-dd");
        }
    }

    static LocalTime parseTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(value.strip());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Heure invalide '" + value + "' : format attendu HH:mm");
        }
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Le paramètre " + name + " est obligatoire");
        }
    }
}
