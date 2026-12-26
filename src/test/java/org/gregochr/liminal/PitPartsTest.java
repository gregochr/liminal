package org.gregochr.liminal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PIT runs in parts, one CI job each (pom.xml's pit- profiles). A class in no part would never be mutated, and nothing
 * else would say so.
 */
class PitPartsTest {

    private static final Path SOURCES = Path.of("src/main/java");

    /** The packages PIT covers, subpackages included. */
    private static final List<String> COVERED = List.of("homecontrol", "session", "service", "controller", "config");

    /** What a part mutates: its profile's classes, or its shared profile's, less the ones it leaves out. */
    private record Part(List<Pattern> targets, List<Pattern> excluded) {

        boolean mutates(String name) {
            return matches(targets, name) && !matches(excluded, name);
        }

        private static boolean matches(List<Pattern> patterns, String name) {
            return patterns.stream().anyMatch(pattern -> pattern.matcher(name).matches());
        }
    }

    @Test
    void everyCoveredClassIsInExactlyOnePart() throws Exception {
        Map<String, Part> parts = parts();

        for (String name : classes()) {
            // Its nested classes are mutated by name too.
            for (String each : List.of(name, name + "$Nested")) {
                assertThat(parts.entrySet().stream().filter(part -> part.getValue().mutates(each))
                    .map(Map.Entry::getKey)).as("the parts that mutate %s", each).hasSize(1);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {".github/workflows/ci.yml", ".github/workflows/pitest.yml"})
    void everyPartIsRunByOneJob(String workflow) throws Exception {
        Matcher line = Pattern.compile("profile: '-P([^']*)'").matcher(Files.readString(Path.of(workflow)));
        List<String> run = new ArrayList<>();
        while (line.find()) {
            List<String> profiles = Arrays.asList(line.group(1).split(","));
            run.add(profiles.getLast());
        }

        assertThat(run).containsExactlyInAnyOrderElementsOf(parts().keySet());
    }

    private static List<String> classes() throws IOException {
        List<String> names = new ArrayList<>();
        for (String covered : COVERED) {
            try (Stream<Path> files = walk("org/gregochr/liminal/" + covered)) {
                List<String> found = files.map(Path::toString)
                    .filter(file -> file.endsWith(".java") && !file.endsWith("package-info.java"))
                    .map(file -> SOURCES.relativize(Path.of(file)).toString().replace(".java", "").replace('/', '.'))
                    .toList();
                assertThat(found).as(covered).isNotEmpty();
                names.addAll(found);
            }
        }
        assertThat(names).hasSizeGreaterThan(50);
        return names;
    }

    private static Stream<Path> walk(String directory) {
        try {
            return Files.walk(SOURCES.resolve(directory));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, Part> parts() throws Exception {
        Document pom = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Path.of("pom.xml").toFile());
        Map<String, Element> profiles = new LinkedHashMap<>();
        NodeList nodes = pom.getElementsByTagName("profile");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element profile = (Element) nodes.item(i);
            profiles.put(text(profile, "id", ""), profile);
        }
        Element session = profiles.remove("pit-session");
        Map<String, Part> parts = new LinkedHashMap<>();
        profiles.forEach((id, profile) -> {
            if (id.startsWith("pit-")) {
                Element shared = id.startsWith("pit-session-") ? session : profile;
                // Each part checks itself at home-control's bar.
                assertThat(text(shared, "pit.mutators", "")).as(id).isEqualTo("STRONGER");
                assertThat(text(shared, "pit.mutation.threshold", "")).as(id).isEqualTo("85");
                assertThat(text(profile, "pit.mutation.threshold", "85")).as(id).isEqualTo("85");
                parts.put(id, new Part(patterns(text(profile, "pit.targetClasses",
                    text(shared, "pit.targetClasses", ""))), patterns(text(profile, "pit.excludedClasses", ""))));
            }
        });
        return parts;
    }

    private static String text(Element element, String tag, String otherwise) {
        NodeList found = element.getElementsByTagName(tag);
        return found.getLength() == 0 ? otherwise : found.item(0).getTextContent().strip();
    }

    /** A pit.targetClasses list, in which * stands for anything. */
    private static List<Pattern> patterns(String list) {
        // Not stripped: Maven splits at the commas and keeps whatever is between them.
        return Arrays.stream(list.split(",")).filter(glob -> !glob.isEmpty())
            .map(glob -> Pattern.compile(Arrays.stream(glob.split("\\*", -1)).map(Pattern::quote)
                .collect(Collectors.joining(".*"))))
            .toList();
    }
}
