package org.example.poc.config;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Réglages de l'assistant (préfixe {@code assistant} dans application.yml).
 *
 * @param historySize           nombre de messages d'historique renvoyés au modèle à chaque tour
 * @param maxConcurrentRequests appels simultanés au LLM : à aligner sur le nombre de slots de llama-server (-np)
 * @param queueTimeout          attente maximale d'un slot libre avant de répondre « assistant occupé »
 * @param sessionTtl            durée de vie d'une conversation (supprimée ensuite de la base)
 * @param actionTtl             délai laissé à l'utilisateur pour confirmer une action proposée par le LLM
 * @param actionRetention       durée de conservation de la trace des actions (table pending_action)
 */
@Validated
@ConfigurationProperties("assistant")
public record AssistantProperties(
        @Min(2) int historySize,
        @Min(1) int maxConcurrentRequests,
        @NotNull Duration queueTimeout,
        @NotNull Duration sessionTtl,
        @NotNull Duration actionTtl,
        @NotNull Duration actionRetention
) {
}
