package io.mateu.baton.controlplane.infra.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HandbookIngesterTest {

    @Test
    void frontmatterBecomesAHeading() {
        var page = "---\ntitle: \"Routes: who answers\"\ndescription: \"x: y\"\n---\n\nBody text.\n";
        assertThat(HandbookIngester.asPlainMarkdown(page)).isEqualTo("# Routes: who answers\n\nBody text.\n");
    }

    @Test
    void pageWithoutFrontmatterIsKept() {
        assertThat(HandbookIngester.asPlainMarkdown("# Title\n\nBody")).isEqualTo("# Title\n\nBody");
    }

    @Test
    void frontmatterWithoutTitleIsDropped() {
        assertThat(HandbookIngester.asPlainMarkdown("---\nsidebar: 1\n---\nBody")).isEqualTo("Body");
    }
}
