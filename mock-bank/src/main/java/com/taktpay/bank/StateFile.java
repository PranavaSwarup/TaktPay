package com.taktpay.bank;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lets the pretend bank remember its operations after a restart. A bank that forgets makes every payment since the
 * last settlement file look like a difference. A real bank has a database. One small file is enough here.
 */
@Component
@ConditionalOnProperty("bank.state-file")
class StateFile {

    record State(List<Operation> operations, SettlementService.State settlements) {}

    private final Path file;
    private final JsonMapper json;
    private final OperationService operations;
    private final SettlementService settlements;

    StateFile(@Value("${bank.state-file}") Path file, JsonMapper json, OperationService operations,
              SettlementService settlements) {
        this.file = file;
        this.json = json;
        this.operations = operations;
        this.settlements = settlements;
    }

    @PostConstruct
    void load() throws IOException {
        if (Files.exists(file)) {
            State state = json.readValue(Files.readAllBytes(file), State.class);
            operations.restore(state.operations());
            settlements.restore(state.settlements());
        }
    }

    /** Writes a new file first and then swaps it in, so a crash halfway can't leave a broken file. */
    @PreDestroy
    @Scheduled(fixedDelay = 10_000, initialDelay = 10_000)
    synchronized void save() throws IOException {
        State state = new State(operations.finished(), settlements.state());
        Path temporary = file.resolveSibling(file.getFileName() + ".new");
        Files.write(temporary, json.writeValueAsBytes(state));
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
