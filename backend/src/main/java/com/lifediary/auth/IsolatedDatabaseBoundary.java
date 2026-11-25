package com.lifediary.auth;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;

/** W1 is not approved for deployment or connection to an existing database. */
@Configuration
public class IsolatedDatabaseBoundary {
    public static void validate(String url) {
        if(url==null||!url.matches("jdbc:h2:mem:[A-Za-z0-9_-]+(;MODE=MySQL)?(;DB_CLOSE_DELAY=-1)?"))
            throw new IllegalStateException("W1 requires an isolated in-memory test database; startup refused.");
    }
    @Bean static BeanFactoryPostProcessor databaseBoundary(Environment environment) {
        return factory->{
            validate(environment.getProperty("spring.datasource.url"));
            String override=environment.getProperty("spring.datasource.hikari.jdbc-url");
            if(override!=null)validate(override);
            for(String key:new String[]{"spring.datasource.jndi-name","spring.datasource.hikari.data-source-class-name","spring.datasource.hikari.data-source-j-n-d-i"})
                if(environment.getProperty(key)!=null)throw new IllegalStateException("Alternate data sources are not permitted in W1 tests.");
        };
    }
}
