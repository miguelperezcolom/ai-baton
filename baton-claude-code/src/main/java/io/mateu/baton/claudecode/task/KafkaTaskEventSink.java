package io.mateu.baton.claudecode.task;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

/**
 * Task events to Kafka, for EventConductor flows (or anything else) to react to: one JSON record
 * per event on {@code baton.task-events} (or {@code BATON_TASK_EVENTS_KAFKA_TOPIC}), keyed by the
 * task's id, so a task's events stay in order in one partition.
 *
 * <p>Off unless {@code BATON_TASK_EVENTS_KAFKA_BOOTSTRAP} names the brokers. Best effort: a record
 * that cannot be sent is logged; the task is never held up by it.
 */
@Component
@ConditionalOnExpression("!'${baton.task-events.kafka.bootstrap:}'.isBlank()")
@Slf4j
public class KafkaTaskEventSink implements TaskEventSink {

    private final Producer<String, String> producer;
    private final String topic;
    private final JsonMapper json = JsonMapper.builder().build();

    @Autowired
    public KafkaTaskEventSink(@Value("${baton.task-events.kafka.bootstrap}") String bootstrap,
                              @Value("${baton.task-events.kafka.topic:baton.task-events}") String topic) {
        this(new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                ProducerConfig.CLIENT_ID_CONFIG, "baton-claude-code-task-events",
                ProducerConfig.ACKS_CONFIG, "all",
                ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true,
                ProducerConfig.MAX_BLOCK_MS_CONFIG, 10_000),
                new StringSerializer(), new StringSerializer()), topic);
        log.info("Task events go to Kafka topic {} at {}", topic, bootstrap);
    }

    KafkaTaskEventSink(Producer<String, String> producer, String topic) {
        this.producer = producer;
        this.topic = topic;
    }

    @Override
    public void accept(TaskEvent event) {
        producer.send(new ProducerRecord<>(topic, event.taskId(), json.writeValueAsString(event)), (meta, e) -> {
            if (e != null) {
                log.warn("Task event {} {} could not be sent to Kafka: {}", event.type(), event.taskId(), e.toString());
            }
        });
    }

    @PreDestroy
    void close() {
        producer.close();
    }
}
