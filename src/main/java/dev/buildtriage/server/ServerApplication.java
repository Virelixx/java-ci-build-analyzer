package dev.buildtriage.server;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.buildtriage.BuildAnalyzer;
import dev.buildtriage.LocalSettings;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@SpringBootApplication
public class ServerApplication {
    @Bean
    BuildAnalyzer buildAnalyzer() {
        return new BuildAnalyzer(LocalSettings.ollamaUrl(), LocalSettings.ollamaTimeout());
    }

    @Bean(destroyMethod = "close")
    Database database(@Value("${TRIAGE_DB_URL:}") String jdbcUrl,
                      @Value("${TRIAGE_DB_USER:postgres}") String user,
                      @Value("${TRIAGE_DB_PASSWORD:}") String password,
                      @Value("${TRIAGE_DATA_DIR:.runtime/postgres}") String dataDirectory) throws IOException {
        var pool = new HikariConfig();
        pool.setMaximumPoolSize(8);
        pool.setMinimumIdle(1);
        EmbeddedPostgres embedded = null;
        if (jdbcUrl.isBlank()) {
            Path root = Path.of(dataDirectory).toAbsolutePath();
            Files.createDirectories(root.getParent());
            embedded = EmbeddedPostgres.builder().setDataDirectory(root).setCleanDataDirectory(false)
                    .setRegisterShutdownHook(false).setLocaleConfig("locale", "C")
                    .setServerConfig("listen_addresses", "127.0.0.1")
                    .setServerConfig("unix_socket_directories", "").start();
            pool.setJdbcUrl("jdbc:postgresql://127.0.0.1:" + embedded.getPort() + "/postgres");
            pool.setUsername("postgres");
        } else {
            pool.setJdbcUrl(jdbcUrl);
            pool.setUsername(user);
            pool.setPassword(password);
        }
        try {
            return new Database(new HikariDataSource(pool), embedded);
        } catch (RuntimeException exception) {
            if (embedded != null) {
                embedded.close();
            }
            throw exception;
        }
    }

    @Bean(destroyMethod = "")
    DataSource dataSource(Database database) {
        return database.pool();
    }

    record Database(HikariDataSource pool, EmbeddedPostgres embedded) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            try {
                pool.close();
            } finally {
                if (embedded != null) {
                    embedded.close();
                }
            }
        }
    }
}
