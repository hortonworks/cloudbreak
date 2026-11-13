package com.sequenceiq.cloudbreak.conf;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.SharedEntityManagerCreator;

@Configuration
public class SharedEntityManagerConfig {

    // Spring Data JPA 3.2.3 had JpaRepositoryConfigExtension register
    // EntityManagerBeanDefinitionRegistrarPostProcessor, which added a shared EntityManager bean for every
    // EntityManagerFactory definition, so an EntityManager could be injected directly. In 4.0.8 that class
    // still ships but nothing registers it any more - it is referenced by no other class in the jar, and it
    // now requires a BiPredicate that nobody supplies. So the bean is never created, which left
    // ComponentConfigProviderService and ClusterComponentConfigProvider with no candidate and failed startup
    // (CB-35263). This registers the same transaction-aware proxy those sites were getting before.
    // Note it is Spring Data 4 that dropped this, not Boot 4; Boot only pulls 4.0.8 in through its BOM.
    // Using @PersistenceContext at the two sites would avoid this bean - see CB-35982 for why that is not
    // a drop-in change.
    @Bean
    public EntityManager sharedEntityManager(EntityManagerFactory entityManagerFactory) {
        return SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory);
    }
}
