package io.github.alebabo.vetum.spring;

import io.github.alebabo.vetum.core.ChangesetStore;
import io.github.alebabo.vetum.core.InMemoryChangesetStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.time.Clock;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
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
    @ConditionalOnMissingBean
    Vetum vetum(EntityManagerFactory entityManagerFactory, EntityAccess access, ChangesetStore store,
                    ChangeCapture capture, ExposedEntities entities, PlatformTransactionManager transactionManager) {
        return new Vetum(SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory), access, store,
                capture, entities, transactionManager, Clock.systemUTC());
    }

    @Bean
    AgentTools vetumAgentTools(ExposedEntities entities, EntityAccess access,
                                 EntityManagerFactory entityManagerFactory, Vetum vetum,
                                 PlatformTransactionManager transactionManager,
                                 @Value("${vetum.agent-name:agent}") String agentName) {
        return new AgentTools(entities, access, SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory),
                vetum, transactionManager, agentName);
    }

    @Bean
    @ConditionalOnWebApplication
    @ConditionalOnProperty(prefix = "vetum.api", name = "enabled", matchIfMissing = true)
    VetumController vetumController(Vetum vetum) {
        return new VetumController(vetum);
    }
}
