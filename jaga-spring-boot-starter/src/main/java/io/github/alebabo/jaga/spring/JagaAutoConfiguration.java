package io.github.alebabo.jaga.spring;

import io.github.alebabo.jaga.core.AccessLog;
import io.github.alebabo.jaga.core.ChangesetStore;
import io.github.alebabo.jaga.core.CriticalChangeLog;
import io.github.alebabo.jaga.core.InMemoryChangesetStore;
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
@ConditionalOnProperty(prefix = "jaga", name = "enabled", matchIfMissing = true)
public class JagaAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ChangesetStore jagaChangesetStore() {
        return new InMemoryChangesetStore();
    }

    @Bean
    ChangeCapture jagaChangeCapture(EntityManagerFactory entityManagerFactory) {
        ChangeCapture capture = new ChangeCapture(entityManagerFactory);
        capture.register(entityManagerFactory);
        return capture;
    }

    @Bean
    ExposedEntities jagaExposedEntities(ListableBeanFactory beanFactory, EntityManagerFactory entityManagerFactory) {
        return ExposedEntities.scan(beanFactory, entityManagerFactory);
    }

    @Bean
    EntityAccess jagaEntityAccess(EntityManagerFactory entityManagerFactory) {
        return new EntityAccess(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                entityManagerFactory);
    }

    @Bean
    CriticalFields jagaCriticalFields(EntityManagerFactory entityManagerFactory) {
        return new CriticalFields(entityManagerFactory);
    }

    @Bean
    @ConditionalOnMissingBean
    CriticalChangeLog jagaCriticalChangeLog(@Value("${jaga.critical-log.path:jaga-critical.log}") String path) {
        return new JsonLinesCriticalChangeLog(Path.of(path));
    }

    @Bean
    @ConditionalOnMissingBean
    AccessLog jagaAccessLog(@Value("${jaga.access-log.path:jaga-access.log}") String path,
                             @Value("${jaga.access-log.recent:1000}") int recent) {
        return new JsonLinesAccessLog(Path.of(path), recent);
    }

    @Bean
    AgentActions jagaAgentActions(ApplicationContext context) {
        return new AgentActions(context);
    }

    @Bean
    @ConditionalOnMissingBean
    Jaga jaga(EntityManagerFactory entityManagerFactory, EntityAccess access, ChangesetStore store,
                ChangeCapture capture, ExposedEntities entities, AgentActions actions, CriticalFields criticalFields,
                CriticalChangeLog criticalLog, PlatformTransactionManager transactionManager,
                @Value("${jaga.retry.window:10m}") Duration retryWindow,
                @Value("${jaga.retry.request-id-retention:24h}") Duration requestIdRetention) {
        return new Jaga(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory), access, store,
                capture, entities, actions, criticalFields, criticalLog, transactionManager, Clock.systemUTC(),
                retryWindow, requestIdRetention);
    }

    @Bean
    AgentTools jagaAgentTools(ExposedEntities entities, EntityAccess access,
                               EntityManagerFactory entityManagerFactory, Jaga jaga, AgentActions actions,
                               PlatformTransactionManager transactionManager, AccessLog accessLog,
                               @Value("${jaga.agent-name:agent}") String agentName) {
        return new AgentTools(entities, access, SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                jaga, actions, transactionManager, agentName,
                new AccessAudit(entityManagerFactory, entities, accessLog, Clock.systemUTC()));
    }

    @Bean
    @ConditionalOnWebApplication
    @ConditionalOnProperty(prefix = "jaga.api", name = "enabled", matchIfMissing = true)
    JagaController jagaController(Jaga jaga, AccessLog accessLog) {
        return new JagaController(jaga, accessLog);
    }
}
