package io.mateu.baton.controlplane.infra.in.ui.pages.flow;

import io.mateu.baton.controlplane.application.out.query.dto.FlowDto;
import io.mateu.baton.controlplane.application.usecases.flow.CreateFlowCommand;
import io.mateu.baton.controlplane.application.usecases.flow.CreateFlowUseCase;
import io.mateu.baton.controlplane.application.usecases.flow.FlowDefinitions;
import io.mateu.baton.controlplane.application.usecases.flow.UpdateFlowCommand;
import io.mateu.baton.controlplane.application.usecases.flow.UpdateFlowUseCase;
import io.mateu.baton.controlplane.infra.in.ui.commons.crud.CatalogueEditor;
import io.mateu.uidl.annotations.Colspan;
import io.mateu.uidl.annotations.Help;
import io.mateu.uidl.annotations.HiddenInCreate;
import io.mateu.uidl.annotations.HiddenInList;
import io.mateu.uidl.annotations.ReadOnly;
import io.mateu.uidl.annotations.Section;
import io.mateu.uidl.annotations.Multiline;
import io.mateu.uidl.interfaces.HttpRequest;
import jakarta.validation.constraints.NotEmpty;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

/**
 * The form of a flow: what it is called, its definition, and how its publication went.
 *
 * <p>The definition is shown and edited as YAML, the format EventConductor's own guides use, and
 * stored as JSON. Leaving it empty when creating starts the flow from a start and an end.
 */
@Service
@Scope("prototype")
@RequiredArgsConstructor
public class FlowViewModel implements CatalogueEditor<FlowDto> {

    @Section("Flow")
    @ReadOnly
    @HiddenInCreate
    @Help("Also the id of the workflow EventConductor runs. Cannot be changed once created.")
    String id;

    @NotEmpty
    @HiddenInList
    @Help("Only used when creating. Lowercase letters, digits and dashes, e.g. ticket-intake.")
    String newId;

    @NotEmpty
    String name;

    @Multiline
    @HiddenInList
    @Colspan(2)
    String description;

    @Section("Definition")
    @Multiline
    @HiddenInList
    @Colspan(2)
    @Help("An EventConductor workflow definition, in YAML or JSON: triggers, schedules and steps "
            + "(AGENT steps call Baton agents; HTTP_CALL steps through the 'baton' connection call "
            + "catalogued API operations). Its id and name are the flow's. Empty starts from a start "
            + "and an end.")
    String definition;

    @Section("Status")
    @Help("Enabled flows are published to EventConductor; disabled ones are withdrawn (running "
            + "processes finish).")
    boolean enabled = true;

    @ReadOnly
    @HiddenInCreate
    @HiddenInList
    String publication;

    final CreateFlowUseCase createFlowUseCase;
    final UpdateFlowUseCase updateFlowUseCase;
    final FlowDefinitions definitions;

    public String create(HttpRequest httpRequest) {
        return createFlowUseCase.handle(new CreateFlowCommand(newId, name, description, definition));
    }

    public void save(HttpRequest httpRequest) {
        updateFlowUseCase.handle(new UpdateFlowCommand(id, name, description, definition, enabled));
    }

    @Override
    public String id() {
        return id;
    }

    public FlowViewModel load(FlowDto dto) {
        id = dto.id();
        newId = dto.id();
        name = dto.name();
        description = dto.description();
        definition = definitions.toEditableYaml(dto.definition());
        enabled = dto.enabled();
        publication = publicationOf(dto);
        return this;
    }

    static String publicationOf(FlowDto dto) {
        if (!dto.enabled()) {
            return "Withdrawn: the flow is disabled.";
        }
        if (dto.publishError() != null && !dto.publishError().isBlank()) {
            return "Failed" + (dto.publishedAt() == null ? "" : " at " + dto.publishedAt()) + ": " + dto.publishError();
        }
        if (dto.publishedRevision() == null) {
            return "Not published yet.";
        }
        return "Published at " + dto.publishedAt() + ", revision " + dto.publishedRevision();
    }

    @Override
    public String toString() {
        return id != null ? name : "New flow";
    }
}
