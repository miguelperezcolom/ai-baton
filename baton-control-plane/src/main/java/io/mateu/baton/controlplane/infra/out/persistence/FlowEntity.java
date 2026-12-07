package io.mateu.baton.controlplane.infra.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** The row behind a {@code Flow}. */
@Entity
@Table(name = "flow")
@Getter
@Setter
@NoArgsConstructor
public class FlowEntity {

    @Id
    String id;
    String name;
    @Column(columnDefinition = "text")
    String description;
    @Column(columnDefinition = "text")
    String definition;
    boolean enabled;
    LocalDateTime created;
    LocalDateTime updated;
    String publishedRevision;
    LocalDateTime publishedAt;
    @Column(columnDefinition = "text")
    String publishError;
}
