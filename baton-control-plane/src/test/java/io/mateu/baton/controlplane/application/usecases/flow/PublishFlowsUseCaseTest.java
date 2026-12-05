package io.mateu.baton.controlplane.application.usecases.flow;

import io.mateu.baton.controlplane.InMemoryRepositories;
import io.mateu.baton.controlplane.application.out.flows.FlowPublisher;
import io.mateu.baton.controlplane.domain.aggregates.flow.Flow;
import io.mateu.baton.controlplane.domain.aggregates.flow.vo.FlowId;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Enabled;
import io.mateu.baton.controlplane.domain.aggregates.shared.vo.Name;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PublishFlowsUseCaseTest {

    private final InMemoryRepositories.Flows flows = new InMemoryRepositories.Flows();
    private final FlowDefinitions definitions = new FlowDefinitions();
    private final List<List<FlowPublisher.FlowFile>> published = new ArrayList<>();
    private FlowPublisher.Result next = new FlowPublisher.Result("abc123", true, null);
    private RuntimeException failure;

    private final FlowPublisher publisher = files -> {
        if (failure != null) throw failure;
        published.add(files);
        return next;
    };
    private final PublishFlowsUseCase publish = new PublishFlowsUseCase(flows, definitions, publisher);

    private Flow flow(String id, boolean enabled) {
        var flow = Flow.of(new FlowId(id), new Name(id), null, definitions.normalize(id, id, ""));
        if (!enabled) flow.update(flow.getName(), null, flow.getDefinition(), Enabled.no());
        flows.save(flow);
        return flow;
    }

    @Test
    void publishes_the_enabled_flows_and_records_the_revision_on_each() {
        flow("a", true);
        flow("b", false);

        publish.publishAll("test");

        assertThat(published).hasSize(1);
        assertThat(published.getFirst()).extracting(FlowPublisher.FlowFile::flowId).containsExactly("a");
        assertThat(published.getFirst().getFirst().yaml()).contains("id: a");
        assertThat(flows.findById(new FlowId("a")).orElseThrow().getPublication().revision()).isEqualTo("abc123");
        assertThat(flows.findById(new FlowId("b")).orElseThrow().getPublication().revision()).isNull();
    }

    @Test
    void a_disabled_flow_loses_its_publication() {
        var flow = flow("a", true);
        publish.publishAll("first");
        flow.update(flow.getName(), null, flow.getDefinition(), Enabled.no());
        flows.save(flow);
        next = new FlowPublisher.Result("def456", true, null);

        publish.publishAll("second");

        assertThat(published.getLast()).isEmpty();
        assertThat(flows.findById(new FlowId("a")).orElseThrow().getPublication().published()).isFalse();
    }

    @Test
    void a_failure_is_recorded_on_every_live_flow_and_does_not_throw() {
        flow("a", true);
        failure = new IllegalStateException("disk full");

        var result = publish.publishAll("test");

        assertThat(result.warning()).isEqualTo("disk full");
        var publication = flows.findById(new FlowId("a")).orElseThrow().getPublication();
        assertThat(publication.failed()).isTrue();
        assertThat(publication.error()).isEqualTo("disk full");
    }

    @Test
    void an_engine_that_was_not_told_is_reported_on_the_flow() {
        flow("a", true);
        next = new FlowPublisher.Result("abc123", true, "Committed, but EventConductor could not be reached");

        publish.publishAll("test");

        var publication = flows.findById(new FlowId("a")).orElseThrow().getPublication();
        assertThat(publication.revision()).isEqualTo("abc123");
        assertThat(publication.error()).contains("could not be reached");
    }
}
