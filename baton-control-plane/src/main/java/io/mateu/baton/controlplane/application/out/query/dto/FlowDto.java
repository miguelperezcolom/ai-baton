package io.mateu.baton.controlplane.application.out.query.dto;

import java.time.LocalDateTime;

/** One flow. {@code definition} is canonical JSON; the publication fields are null until published. */
public record FlowDto(String id, String name, String description, String definition, boolean enabled,
                      LocalDateTime created, LocalDateTime updated, String publishedRevision,
                      LocalDateTime publishedAt, String publishError) {
}
