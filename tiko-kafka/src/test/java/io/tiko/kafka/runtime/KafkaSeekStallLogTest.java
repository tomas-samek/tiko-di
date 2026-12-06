package io.tiko.kafka.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.tiko.Container;
import io.tiko.kafka.IngestDecision;
import io.tiko.kafka.KafkaIngestErrorDecider;
import io.tiko.runtime.Tiko;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * #908: under {@code SEEK} a record that keeps failing stalls its partition. The runner reports each attempt only to
 * the {@code ErrorHandler}, so a handler that drops the {@code KafkaIngestError} used to leave the stall without a
 * single log line. The runner now logs the stall itself, whatever the handler does.
 */
class KafkaSeekStallLogTest {

    private static final TopicPartition TP = new TopicPartition("t", 0);

    /** Serves the record at offset 0 on every poll until it is committed, as a broker does after a seek. */
    private static final class RedeliveringClient extends ScriptedConsumerClient {
        RedeliveringClient() {
            super(List.of());
        }

        boolean committed() {
            return commits.contains(Map.entry(TP, 1L));
        }

        @Override
        public synchronized ConsumerRecords<String, byte[]> poll(Duration timeout) {
            super.poll(timeout); // honours wakeup()
            if (committed()) {
                return new ConsumerRecords<>(Map.of());
            }
            return new ConsumerRecords<>(Map.of(TP, List.of(RunnerTestSupport.consumerRecord("t", 0, 0, "x"))));
        }
    }

    @BeforeEach
    void clearLog() {
        CapturingLoggerFinder.clear();
    }

    static Stream<Arguments> stalls() {
        KafkaIngestErrorDecider alwaysSeek = (error, attempt) -> IngestDecision.SEEK;
        return Stream.of(
                Arguments.of("static SEEK policy", null, "tiko.kafka.poison-record-policy"),
                Arguments.of("a decider that keeps returning SEEK", alwaysSeek, "KafkaIngestErrorDecider"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stalls")
    void aStalledPartitionIsLoggedEvenWhenTheErrorHandlerDropsTheError(
            String name, KafkaIngestErrorDecider decider, String whatDecides) {
        var client = new RedeliveringClient();

        consume(client, Integer.MAX_VALUE, decider, () -> !stallLines().isEmpty());

        assertThat(stallLines())
                .first()
                .satisfies(line -> assertThat(line.level()).isEqualTo(System.Logger.Level.WARNING))
                .satisfies(line -> assertThat(line.message()).contains("t-0", "offset 0", whatDecides));
    }

    @ParameterizedTest(name = "fails {0} time(s), then succeeds")
    @ValueSource(ints = {1, 3})
    void aRecordThatRecoversLeavesNoStallLine(int failures) {
        var client = new RedeliveringClient();

        consume(client, failures, null, client::committed);

        assertThat(stallLines()).isEmpty();
    }

    /** Runs the runner over {@code client} until {@code done}; the bridge throws on its first {@code failures} calls. */
    private static void consume(
            RedeliveringClient client, int failures, KafkaIngestErrorDecider decider, BooleanSupplier done) {
        var calls = new AtomicInteger();
        var source = RunnerTestSupport.stringSource("t", payload -> {
            if (calls.incrementAndGet() <= failures) {
                throw new IllegalStateException("not yet");
            }
            return payload;
        });
        try (Container container = Tiko.create()) {
            var runner = new ThreadPerTopicRunner(
                    source,
                    client,
                    container,
                    container.getEventBus(),
                    error -> {}, // drops every error, as the handler in #906 did
                    RunnerTestSupport.UTF8,
                    RunnerTestSupport.config("SEEK"),
                    decider);
            runner.start();
            try {
                await().atMost(Duration.ofSeconds(10)).until(done::getAsBoolean);
            } finally {
                runner.stop();
            }
        }
    }

    private static List<CapturingLoggerFinder.LogEntry> stallLines() {
        return CapturingLoggerFinder.RECORDS.stream()
                .filter(entry -> entry.loggerName().equals("io.tiko.kafka"))
                .filter(entry -> entry.message() != null && entry.message().contains("stalled"))
                .toList();
    }
}
