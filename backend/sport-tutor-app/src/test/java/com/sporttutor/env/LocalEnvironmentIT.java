package com.sporttutor.env;

import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Explicit local check only. Do not run migrations or leave a probe table behind. */
class LocalEnvironmentIT {
    @Mapper
    interface ProbeMapper {
        @Select("SELECT CURRENT_USER()")
        String currentUser();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class Probe {
        @Bean
        FlywayMigrationStrategy inspectOnly() {
            return flyway -> flyway.info();
        }
    }

    @Test
    void checkLocalDatabase() throws SQLException {
        try (var context = new SpringApplicationBuilder(Probe.class)
                .profiles("local").web(WebApplicationType.NONE).run()) {
            var app = context.getBean(DataSource.class);
            var migration = context.getBean(Flyway.class).getConfiguration().getDataSource();
            var sql = new JdbcTemplate(migration);
            for (var source : new DataSource[]{app, migration}) {
                try (var check = source.getConnection()) {
                    assertTrue(check.getMetaData().getURL().startsWith("jdbc:mysql://127.0.0.1:3306/sporttutor?"));
                }
            }
            assertSame(app, context.getBean(SqlSessionFactory.class)
                    .getConfiguration().getEnvironment().getDataSource());
            assertEquals("st_app@%", context.getBean(ProbeMapper.class).currentUser());
            assertEquals("st_migrate@%", sql.queryForObject("SELECT CURRENT_USER()", String.class));
            assertEquals("sporttutor", sql.queryForObject("SELECT DATABASE()", String.class));
            String table = "env_probe_" + UUID.randomUUID().toString().replace("-", "");
            try (var connection = app.getConnection(); var statement = connection.createStatement()) {
                assertEquals("sporttutor", connection.getCatalog());
                sql.execute("CREATE TABLE " + table + " (id BIGINT PRIMARY KEY) ENGINE=InnoDB");
                try {
                    var denied = assertThrows(SQLException.class,
                            () -> statement.execute("ALTER TABLE " + table + " ADD extra INT"));
                    assertEquals(1142, denied.getErrorCode());
                    connection.setAutoCommit(false);
                    try {
                        assertEquals(1, statement.executeUpdate("INSERT INTO " + table + " VALUES (1)"));
                        try (var result = statement.executeQuery("SELECT id FROM " + table)) {
                            assertTrue(result.next());
                            assertEquals(1L, result.getLong(1));
                        }
                    } finally {
                        connection.rollback();
                    }
                    assertEquals(0, sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class));
                } finally {
                    sql.execute("DROP TABLE " + table);
                }
            }
        }
    }
}
