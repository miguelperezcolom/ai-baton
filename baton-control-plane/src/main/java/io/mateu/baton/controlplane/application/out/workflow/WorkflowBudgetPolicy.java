package io.mateu.baton.controlplane.application.out.workflow;

public interface WorkflowBudgetPolicy {
    void authorize(String agentId, String llmId, String technicalActor);
}
