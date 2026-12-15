package dev.apiguardian.server.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import dev.apiguardian.server.service.AnalysisService;
import java.sql.SQLException;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.DataException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletRequest;

class ConflictLogTest {

    @Test
    void conflictLogNamesTheSqlStateAndConstraintButNoRowValues() {
        Logger logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            var handler = new GlobalExceptionHandler();
            var request = new MockHttpServletRequest("POST", "/api/v1/projects");
            handler.conflict(new DataIntegrityViolationException("x", new DataException("Key (name)=(secret-row)",
                    new SQLException("value too long: secret-row", "22001"))), request);
            handler.conflict(new DataIntegrityViolationException("x", new ConstraintViolationException(
                    "Key (name)=(secret-row)", new SQLException("dup", "23505"), "projects_name_key")), request);
            assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                    .anySatisfy(m -> assertThat(m).contains("sqlState 22001"))
                    .anySatisfy(m -> assertThat(m).contains("sqlState 23505").contains("projects_name_key"))
                    .noneSatisfy(m -> assertThat(m).contains("secret-row"));
        } finally {
            logger.detachAppender(logs);
        }
    }

    @Test
    void analysisConcurrencyBelowOneFailsAtStartup() {
        assertThatThrownBy(() -> new AnalysisService(null, null, null, null, null, 0, 10, 10_000, 1, 1))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("max-concurrent");
    }
}
