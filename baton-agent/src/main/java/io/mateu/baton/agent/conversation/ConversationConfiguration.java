package io.mateu.baton.agent.conversation;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Where conversations are kept: PostgreSQL when {@code baton.conversations.database.url}
 * ({@code BATON_AGENT_DB_URL}) is set, memory otherwise.
 */
@Configuration
public class ConversationConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ConversationConfiguration.class);

    @Bean(destroyMethod = "")
    ConversationRepository conversationRepository(
            @Value("${baton.conversations.database.url:}") String url,
            @Value("${baton.conversations.database.username:}") String username,
            @Value("${baton.conversations.database.password:}") String password,
            @Value("${baton.conversations.database.schema:}") String schema,
            @Value("${baton.conversations.database.pool-size:10}") int poolSize) {
        if (url.isBlank()) {
            log.warn("No conversation database (BATON_AGENT_DB_URL): conversations are kept in memory, "
                    + "lost on a restart and not shared between replicas");
            return new InMemoryConversationRepository();
        }
        var config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(poolSize);
        config.setPoolName("conversations");
        var flyway = Flyway.configure().locations("classpath:db/agent");
        if (!schema.isBlank()) {
            flyway.schemas(schema).defaultSchema(schema).createSchemas(true);
        }
        flyway.dataSource(url, username, password).load().migrate();
        if (!schema.isBlank()) {
            config.setSchema(schema);
        }
        var dataSource = new HikariDataSource(config);
        log.info("Conversations are kept in {}", url.replaceAll("\\?.*", ""));
        return new JdbcConversationRepository(dataSource);
    }

    @Bean
    Conversations conversations(ConversationRepository repository, MeterRegistry meters,
                                @Value("${baton.conversations.history-messages:20}") int historyMessages,
                                @Value("${baton.conversations.retention-days:180}") int retentionDays) {
        var conversations = new Conversations(repository, historyMessages, Duration.ofDays(retentionDays),
                Clock.systemUTC(), meters);
        var timer = Executors.newSingleThreadScheduledExecutor(r -> {
            var t = new Thread(r, "conversation-retention");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(() -> {
            try {
                conversations.purge();
            } catch (RuntimeException e) {
                log.warn("Old conversations not deleted: {}", e.getMessage());
            }
        }, 1, 24 * 60, TimeUnit.MINUTES);
        return conversations;
    }
}
