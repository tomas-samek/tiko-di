package io.tiko.archetype;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * #865: the landing page, the README and {@code docs/getting-started.md} offer one prompt to paste into a coding
 * agent. Each copy sits between {@code <!-- sync:agent-prompt -->} markers, names the release the README installs,
 * and stays no longer than the archetype command it stands in for.
 */
class AgentPromptInSyncTest {

    /** Paths relative to the {@code tiko-archetype} module directory. */
    private static final Path README = Path.of("..", "README.md");

    private static final Path GETTING_STARTED = Path.of("..", "docs", "getting-started.md");
    private static final Path PAGE = Path.of("..", "site", "index.html");

    private static final Pattern README_BOM_VERSION =
            Pattern.compile("<artifactId>tiko-bom</artifactId>\\s*<version>([^<]+)</version>");
    private static final Pattern VERSION = Pattern.compile("\\b\\d+\\.\\d+\\.\\d+(?:-[\\w.]+)?\\b");
    private static final Pattern ARCHETYPE_COMMAND = Pattern.compile("```bash\\n(mvn archetype:generate[^`]*?)\\n\\n");

    static Stream<Arguments> prompts() throws IOException {
        return Stream.of(
                Arguments.of("README.md", prompt(README)),
                Arguments.of("docs/getting-started.md", prompt(GETTING_STARTED)),
                Arguments.of("site/index.html", prompt(PAGE)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("prompts")
    void promptIsTheReadmeCopy(String where, String prompt) throws IOException {
        assertThat(prompt)
                .as("The agent prompt in %s differs from the one in README.md; keep every copy the same", where)
                .isEqualTo(prompt(README));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("prompts")
    void promptNamesTheReleaseTheReadmeInstalls(String where, String prompt) throws IOException {
        var bomVersion = firstGroup(README_BOM_VERSION, Files.readString(README));

        assertThat(VERSION.matcher(prompt).results().map(m -> m.group()).toList())
                .as(
                        "The agent prompt in %s names a different version than README.md's tiko-bom snippet. Bump"
                                + " every copy on release (tiko-release skill, Step 6).",
                        where)
                .isNotEmpty()
                .containsOnly(bomVersion);
    }

    @Test
    void promptIsNoLongerThanTheArchetypeCommand() throws IOException {
        var command = firstGroup(ARCHETYPE_COMMAND, normalized(Files.readString(README)));

        assertThat(prompt(README).length())
                .as("The agent prompt is meant to be no longer than the archetype command it stands in for")
                .isLessThanOrEqualTo(command.length());
    }

    /** The one {@code sync:agent-prompt} block of {@code file}, without code fences or trailing blanks. */
    private static String prompt(Path file) throws IOException {
        var text = SitePage.section(normalized(Files.readString(file)), "agent-prompt");
        return SitePage.normalize(
                text.lines().filter(line -> !line.startsWith("```")).collect(Collectors.joining("\n")));
    }

    private static String normalized(String text) {
        return text.replace("\r\n", "\n");
    }

    private static String firstGroup(Pattern pattern, String text) {
        var matcher = pattern.matcher(text);
        if (!matcher.find()) {
            throw new IllegalStateException("Pattern not found: " + pattern.pattern());
        }
        return matcher.group(1);
    }
}
