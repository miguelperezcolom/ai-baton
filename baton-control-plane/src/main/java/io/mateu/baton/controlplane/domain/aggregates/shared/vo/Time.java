package io.mateu.baton.controlplane.domain.aggregates.shared.vo;

import java.time.LocalDateTime;

/** A moment. Wrapped so the aggregates never carry a bare LocalDateTime. */
public record Time(LocalDateTime value) {
    @Override public String toString() { return String.valueOf(value); }
}
