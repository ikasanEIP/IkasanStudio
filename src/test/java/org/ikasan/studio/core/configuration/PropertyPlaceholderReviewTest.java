package org.ikasan.studio.core.configuration;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Reference;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Status;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Use;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PropertyPlaceholderReviewTest {
    @Test void groupsMissingValuesWithPhysicalLocationsAndChecksTheEffectivePreview() throws Exception {
        String generated = "server.port=8080\nmodule.name=Orders\nold=${obsolete}\npath=${base}\n";
        String pending = "# existing comment\r\n".repeat(1174)
                + "orders.producer.debug=${debug.flag}\r\n"
                + "another\\ key=\\\r\n  ${debug.flag}/${debug.flag}\r\n"
                + "url=${module.name}:${server.port}\r\n"
                + "module.name=Revised\r\nold=updated\r\nbase=/tmp\r\n";
        PropertyPlaceholderReview review = PropertyPlaceholderReview.inspect(pending, generated);
        assertThat(review.outstanding()).isOne();
        assertThat(review.references()).containsExactly(
                new Reference("debug.flag", Status.MISSING, List.of(
                        new Use("orders.producer.debug", "studio-local.properties", 1175),
                        new Use("another key", "studio-local.properties", 1176))),
                new Reference("base", Status.LOCAL, List.of(new Use("path", "application.properties", 4))),
                new Reference("module.name", Status.LOCAL, List.of(new Use("url", "studio-local.properties", 1178))),
                new Reference("server.port", Status.GENERATED, List.of(new Use("url", "studio-local.properties", 1178))));
        String updated = review.addValues(pending, Map.of("debug.flag", "false"));
        assertThat(updated).isEqualTo(pending + "debug.flag=false\r\n");
        assertThat(PropertyPlaceholderReview.inspect(updated, generated).outstanding()).isZero();
    }

    @Test void checksOnlyActiveFallbacksAndDoesNotConsultTheProcessEnvironment() throws Exception {
        String pending = """
                a=${provided:${inactive}}
                provided=
                b=${url:http://localhost:8080}
                c=${optional:${required}}
                d=${empty:}
                e=${PATH}
                f=${required:fallback}
                g=${nested:${sub:${provided}}}
                h=\\\\${literal}
                """;
        PropertyPlaceholderReview review = PropertyPlaceholderReview.inspect(pending, null);
        assertThat(review.references().stream().filter(Reference::needsReview).map(Reference::key))
                .containsExactly("PATH", "required");
        assertThat(review.references().stream().filter(ref -> ref.status() == Status.DEFAULT).map(Reference::key))
                .containsExactly("empty", "nested", "optional", "sub", "url");
        assertThat(review.references()).extracting(Reference::key).doesNotContain("inactive", "literal");
        assertThat(review.references().get(1).uses()).hasSize(2);
    }

    @Test void reportsCyclesAndComplexExpressionsWithoutGuessingAnInputKey() throws Exception {
        PropertyPlaceholderReview review = PropertyPlaceholderReview.inspect(
                "a=${b}\nself=${self:unused}\nconsumer=${a}\nvariable=${${prefix}.port}\nbroken=${unfinished\n",
                "b=${a}\n");
        assertThat(review.hasMissing()).isFalse();
        assertThat(review.outstanding()).isEqualTo(5);
        assertThat(review.references().stream().filter(ref -> ref.status() == Status.CYCLE).map(Reference::key))
                .containsExactly("a", "b", "self");
        assertThat(review.references().stream().filter(ref -> ref.status() == Status.CHECK).map(Reference::key))
                .containsExactly("broken", "variable");
        assertThatThrownBy(() -> review.addValues("", Map.of("a", "override"))).isInstanceOf(IOException.class);
    }

    @Test void copiesOnlyChosenMissingKeysAndRechecksReferencesInTheChosenValues() throws Exception {
        String pending = "# my settings\r\nendpoint=${host}:${port}\r\nother=${mode:test}\r\nlabel=${display name}";
        String generated = "port=8080\n";
        PropertyPlaceholderReview review = PropertyPlaceholderReview.inspect(pending, generated);
        String lookup = "host=${backend}\nport=9876\nmode=dev\nunrelated=private\ndisplay\\ name=lookup\n";
        assertThat(review.matchingValues(lookup)).isEqualTo(Map.of("host", "${backend}", "display name", "lookup"));
        String value = " 日本\\path\nanother=value";
        String updated = review.addValues(pending, Map.of("host", "${backend}", "display name", value));
        assertThat(updated).startsWith(pending + "\r\n").doesNotContain("private", "9876", "lookup", "mode=dev");
        Properties properties = EnvironmentProperties.parse(updated);
        assertThat(properties.getProperty("display name")).isEqualTo(value);
        assertThat(properties.getProperty("endpoint")).isEqualTo("${host}:${port}");
        assertThat(properties.containsKey("another")).isFalse();
        PropertyPlaceholderReview checked = PropertyPlaceholderReview.inspect(updated, generated);
        assertThat(checked.outstanding()).isOne();
        assertThat(checked.references().get(0).key()).isEqualTo("backend");
        assertThatThrownBy(() -> review.addValues(pending, Map.of("port", "8081"))).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> review.addValues(pending + "\r\nhost=changed", Map.of("host", "new")))
                .isInstanceOf(IOException.class).hasMessageContaining("Duplicate");
    }

    @Test void validatesSupplementalDeclarationsAndRetainsAnUnfinishedFinalContinuation() throws Exception {
        String text = "profile=${spring.profiles.active}\nvalue=${key}\nlast=end\\";
        PropertyPlaceholderReview review = PropertyPlaceholderReview.inspect(text, null);
        assertThatThrownBy(() -> review.matchingValues("key=a\nkey=b")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> review.addValues(text, Map.of("spring.profiles.active", "prod")))
                .isInstanceOf(IOException.class).hasMessageContaining("launch-control");
        String updated = review.addValues(text, Map.of("key", "value"));
        Properties properties = EnvironmentProperties.parse(updated);
        assertThat(properties.getProperty("last")).isEqualTo("end");
        assertThat(properties.getProperty("key")).isEqualTo("value");
    }
}
