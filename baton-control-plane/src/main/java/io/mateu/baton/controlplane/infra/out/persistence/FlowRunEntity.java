package io.mateu.baton.controlplane.infra.out.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** One run of a flow started from Baton, and by whom. */
@Entity
@Table(name = "flow_run")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class FlowRunEntity {

    @Id
    String processId;
    String flowId;
    String businessKey;
    String startedBy;
    LocalDateTime startedAt;
}
