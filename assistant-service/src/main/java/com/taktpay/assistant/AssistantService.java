package com.taktpay.assistant;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Prefers Gemini and falls back to the rules, so that the assistant always answers something. */
@Service
class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    private final GeminiEngine gemini;
    private final RulesEngine rules;

    AssistantService(GeminiEngine gemini, RulesEngine rules) {
        this.gemini = gemini;
        this.rules = rules;
    }

    record Answer(String answer, String engine) {}

    Answer ask(UUID userId, String question) {
        if (gemini.isConfigured()) {
            try {
                return new Answer(gemini.answer(userId, question), gemini.name());
            } catch (RuntimeException e) {
                log.warn("Gemini failed, using the rules engine instead: {}", e.getMessage());
            }
        }
        return new Answer(rules.answer(userId, question), rules.name());
    }
}
