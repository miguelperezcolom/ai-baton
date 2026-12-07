package io.mateu.baton.controlplane.domain.aggregates.flow;

import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowId;
import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowPublication;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Time;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * An automation: a trigger, steps and branches, run durably by EventConductor.
 *
 * <p>Baton owns what the flow IS (its definition, kept as the canonical JSON of an EventConductor
 * workflow definition whose id is the flow's id) and publishes it; EventConductor owns RUNNING it.
 * An enabled flow is published, a disabled one is withdrawn (EventConductor archives it and lets
 * running processes finish).
 */
@NoArgsConstructor
@AllArgsConstructor
@Getter
public class Flow {

    FlowId id;
    Name name;
    String description;
    /** The EventConductor workflow definition, canonical JSON, normalised by FlowDefinitions. */
    String definition;
    Enabled enabled;
    Time created;
    Time updated;
    FlowPublication publication;

    public static Flow of(FlowId id, Name name, String description, String definition) {
        var flow = new Flow();
        flow.id = id;
        flow.name = name;
        flow.description = description;
        flow.definition = definition;
        flow.enabled = Enabled.yes();
        flow.created = new Time(LocalDateTime.now());
        flow.updated = flow.created;
        flow.publication = FlowPublication.none();
        return flow;
    }

    public void update(Name name, String description, String definition, Enabled enabled) {
        this.name = name;
        this.description = description;
        this.definition = definition;
        this.enabled = enabled;
        this.updated = new Time(LocalDateTime.now());
    }

    public void published(String revision, LocalDateTime at) {
        this.publication = new FlowPublication(revision, at, null);
    }

    public void withdrawn() {
        this.publication = FlowPublication.none();
    }

    public void publicationFailed(String error, LocalDateTime at) {
        this.publication = new FlowPublication(publication == null ? null : publication.revision(), at,
                error == null || error.isBlank() ? "Publication failed" : error);
    }

    public FlowPublication getPublication() {
        return publication == null ? FlowPublication.none() : publication;
    }

    public boolean isUsable() {
        return enabled.value();
    }
}
