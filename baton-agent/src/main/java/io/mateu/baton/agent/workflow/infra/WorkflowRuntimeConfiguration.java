package io.mateu.baton.agent.workflow.infra;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.mateu.baton.agent.config.ChatClientRegistry;
import io.mateu.baton.agent.workflow.application.*;
import io.mateu.baton.agent.workflow.application.WorkflowPorts.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import java.time.Clock;
import java.util.concurrent.*;

@Configuration @Profile("workflow")
public class WorkflowRuntimeConfiguration {
    @Bean WorkflowIdentity workflowIdentity(@Value("${baton.workflow.jwt.issuer}")String issuer,@Value("${baton.workflow.jwt.jwks}")String jwks,
            @Value("${baton.workflow.jwt.audience}")String audience,@Value("${baton.workflow.identity.client-id}")String client,
            @Value("${baton.workflow.identity.client-secret}")String secret,@Value("${baton.workflow.identity.token-uri}")String token,ObjectMapper mapper){return new WorkflowIdentity(issuer,jwks,audience,client,secret,token,mapper);}
    @Bean HttpWorkflowCatalogue workflowCatalogue(@Value("${baton.control-plane.url}")String url,WorkflowIdentity identity,ObjectMapper mapper){return new HttpWorkflowCatalogue(url,identity,mapper);}
    @Bean Store workflowStore(@Value("${baton.workflow.database.url}")String url,@Value("${baton.workflow.database.username}")String user,@Value("${baton.workflow.database.password}")String password,ObjectMapper mapper){return new JdbcWorkflowStore(url,user,password,mapper);}
    @Bean Codec workflowCodec(ObjectMapper mapper){return new JacksonWorkflowCodec(mapper);}
    @Bean TaskAssertions workflowTaskAssertions(){return new TaskAssertions();}
    /**
     * Tools on behalf of the process's initiator (callerToken EXCHANGE): the task's engine assertion
     * exchanged at the IdP as the worker's client. Defaults to the worker's identity client.
     */
    @Bean InitiatorTokens workflowInitiatorTokens(TaskAssertions assertions,
            @Value("${baton.workflow.token-exchange.token-uri:${baton.workflow.identity.token-uri}}")String tokenUri,
            @Value("${baton.workflow.token-exchange.client-id:${baton.workflow.identity.client-id}}")String client,
            @Value("${baton.workflow.token-exchange.client-secret:${baton.workflow.identity.client-secret}}")String secret){
        return new AssertionTokenExchange(assertions,new io.mateu.baton.commons.security.TokenExchanger(),new io.mateu.baton.commons.security.TokenExchanger.Client(tokenUri,client,secret));}
    @Bean ToolFactory workflowTools(HttpWorkflowCatalogue catalogue,WorkflowIdentity identity,ObjectMapper mapper,InitiatorTokens initiatorTokens){return new StrictWorkflowTools(catalogue,identity,mapper,initiatorTokens);}
    @Bean Model workflowModel(ChatClientRegistry registry,HttpWorkflowCatalogue catalogue,ObjectMapper mapper,io.micrometer.observation.ObservationRegistry observations,io.mateu.baton.agent.observability.TraceHeaders traces){return new SpringAiWorkflowModel(registry,catalogue,mapper,observations,traces);}
    @Bean Delegation workflowDelegation(HttpWorkflowCatalogue catalogue,WorkflowIdentity identity,ObjectMapper mapper){return new HttpWorkflowA2a(catalogue,identity,mapper);}
    @Bean WorkflowAgentRunner workflowRunner(Store store,HttpWorkflowCatalogue catalogue,Model model,ToolFactory tools,Codec codec,Delegation delegation,
            @Value("${baton.workflow.max-rounds:20}")int rounds,@Value("${baton.workflow.max-tool-calls:50}")int calls){return new WorkflowAgentRunner(store,catalogue,model,tools,codec,Clock.systemUTC(),rounds,calls,delegation);}
    @Bean(destroyMethod="close") KafkaWorkflowTransport workflowKafka(@Value("${baton.workflow.kafka.brokers}")String brokers,@Value("${baton.workflow.kafka.topic:agent-calls}")String topic,
            @Value("${baton.workflow.kafka.group:baton-workflow-worker}")String group,@Value("${baton.workflow.kafka.replies:upstream}")String replies,WorkflowAgentRunner runner,Store store,ObjectMapper mapper,TaskAssertions assertions){return new KafkaWorkflowTransport(brokers,topic,group,replies,runner,store,mapper,assertions);}
    @Bean(destroyMethod="shutdownNow") ScheduledExecutorService workflowRecovery(WorkflowAgentRunner runner,Store store,KafkaWorkflowTransport publisher,HttpWorkflowCatalogue catalogue){
        var pool=Executors.newScheduledThreadPool(2,r->{var t=new Thread(r,"workflow-recovery");t.setDaemon(true);return t;});
        pool.scheduleWithFixedDelay(()->{try{for(var root:store.pendingRoots())runner.runRoot(root);}catch(Exception ex){org.slf4j.LoggerFactory.getLogger(getClass()).error("Workflow recovery failed",ex);}},1,1,TimeUnit.SECONDS);
        pool.scheduleWithFixedDelay(()->{try(var lock=store.lock("__workflow_outbox__")){if(lock==null)return;for(var event:store.pendingOutbox()){
            try{if("usage".equals(event.kind()))catalogue.usage(event.payload());else publisher.publish(event.kind(),event.payload());store.delivered(event.id());}
            catch(Exception ex){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Workflow outbox pending: {}",ex.toString());if(!"usage".equals(event.kind()))break;}
        }}catch(Exception ex){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Workflow outbox lock failed: {}",ex.toString());}},1,1,TimeUnit.SECONDS);
        return pool;
    }
}
