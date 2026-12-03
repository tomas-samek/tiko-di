package io.tiko.archetype;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * #905: agents called a {@code @KafkaSink} method directly from their handler, which sends nothing. #906: an agent
 * returned early from an {@code ErrorHandler} on {@code UndecodablePayloadException} to skip the record, which only
 * silenced the log while {@code SEEK} stalled the partition. The agent-facing docs say both.
 */
class AgentFacingKafkaSinkAndErrorHandlerGuidanceTest {

    private static final String DIRECT_SINK_CALL = "a direct call sends nothing";
    private static final String HANDLER_ONLY_OBSERVES = "returning from it does not skip the record";

    static Stream<Arguments> agentFacingDocs() {
        return Stream.of(
                Arguments.of(
                        "canonical tiko-build reference/kafka.md",
                        ArchetypeDocSync.canonicalDir("tiko-build").resolve("reference/kafka.md")),
                Arguments.of(
                        "archetype CLAUDE.md",
                        Path.of("src", "main", "resources", "archetype-resources", "CLAUDE.md")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("agentFacingDocs")
    void saysADirectSinkCallSendsNothingAndTheErrorHandlerDoesNotSkip(String name, Path doc) throws Exception {
        assertThat(Files.readString(doc)).contains(List.of(DIRECT_SINK_CALL, HANDLER_ONLY_OBSERVES));
    }
}
