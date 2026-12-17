package org.example.poc.service.ia;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** Les repères de dates donnés au modèle, pour qu'il n'ait pas à calculer « samedi » ou « ce week-end ». */
class InstructionsTest {

    @Test
    void listsTheNextSevenDaysWithTheirNames() {
        String instructions = AssistantService.instructions(LocalDate.of(2026, 12, 16)); // mercredi

        assertThat(instructions)
                .contains("mercredi 2026-12-16 (aujourd'hui)")
                .contains("jeudi 2026-12-17 (demain)")
                .contains("samedi 2026-12-19")
                .contains("mardi 2026-12-22")
                .doesNotContain("2026-12-23")
                .contains("Ce week-end = du 2026-12-19 au 2026-12-20");
    }

    @Test
    void onSundayTheWeekendIsTheCurrentOne() {
        assertThat(AssistantService.instructions(LocalDate.of(2026, 12, 20)))
                .contains("Ce week-end = du 2026-12-19 au 2026-12-20");
    }

    @Test
    void hasNoTemplateBraces() {
        assertThat(AssistantService.instructions(LocalDate.of(2026, 12, 16))).doesNotContain("{", "}");
    }
}
