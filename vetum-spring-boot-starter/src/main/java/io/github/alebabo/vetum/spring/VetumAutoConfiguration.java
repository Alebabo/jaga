package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.AccessLog;
import io.github.alebabo.vetum.core.ChangesetStore;
import io.github.alebabo.vetum.core.CriticalChangeLog;
import io.github.alebabo.vetum.core.InMemoryChangesetStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;

@AutoConfiguration(afterName = {
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
        "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration"})
@ConditionalOnBean(EntityManagerFactory.class)
@ConditionalOnProperty(prefix = "vetum", name = "enabled", matchIfMissing = true)
public class VetumAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ChangesetStore vetumChangesetStore() {
        return new InMemoryChangesetStore();
    }

    @Bean
    ChangeCapture vetumChangeCapture(EntityManagerFactory entityManagerFactory) {
        ChangeCapture capture = new ChangeCapture(entityManagerFactory);
        capture.register(entityManagerFactory);
        return capture;
    }

    @Bean
    ExposedEntities vetumExposedEntities(ListableBeanFactory beanFactory, EntityManagerFactory entityManagerFactory) {
        return ExposedEntities.scan(beanFactory, entityManagerFactory);
    }

    @Bean
    EntityAccess vetumEntityAccess(EntityManagerFactory entityManagerFactory) {
        return new EntityAccess(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                entityManagerFactory);
    }

    @Bean
    CriticalFields vetumCriticalFields(EntityManagerFactory entityManagerFactory) {
        return new CriticalFields(entityManagerFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    CriticalChangeLog vetumCriticalChangeLog(@Value("${vetum.critical-log.path:vetum-critical.log}") String path) {
        return new JsonLinesCriticalChangeLog(Path.of(path));
    }

    @Bean
    @ConditionalOnMissingBean
    AccessLog vetumAccessLog(@Value("${vetum.access-log.path:vetum-access.log}") String path,
                             @Value("${vetum.access-log.recent:1000}") int recent) {
        return new JsonLinesAccessLog(Path.of(path), recent);
    }

    @Bean
    AgentActions vetumAgentActions(ApplicationContext context) {
        return new AgentActions(context);
    }

    @Bean
    @ConditionalOnMissingBean
    Vetum vetum(EntityManagerFactory entityManagerFactory, EntityAccess access, ChangesetStore store,
                ChangeCapture capture, ExposedEntities entities, AgentActions actions, CriticalFields criticalFields,
                CriticalChangeLog criticalLog, PlatformTransactionManager transactionManager,
                @Value("${vetum.retry.window:10m}") Duration retryWindow,
                @Value("${vetum.retry.request-id-retention:24h}") Duration requestIdRetention) {
        return new Vetum(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory), access, store,
                capture, entities, actions, criticalFields, criticalLog, transactionManager, Clock.systemUTC(),
                retryWindow, requestIdRetention);
    }

    @Bean
    AgentTools vetumAgentTools(ExposedEntities entities, EntityAccess access,
                               EntityManagerFactory entityManagerFactory, Vetum vetum, AgentActions actions,
                               PlatformTransactionManager transactionManager, AccessLog accessLog,
                               @Value("${vetum.agent-name:agent}") String agentName) {
        return new AgentTools(entities, access, SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                vetum, actions, transactionManager, agentName,
                new AccessAudit(entityManagerFactory, entities, accessLog, Clock.systemUTC()));
    }

    @Bean
    @ConditionalOnWebApplication
    @ConditionalOnProperty(prefix = "vetum.api", name = "enabled", matchIfMissing = true)
    VetumController vetumController(Vetum vetum, AccessLog accessLog) {
        return new VetumController(vetum, accessLog);
    }
}
