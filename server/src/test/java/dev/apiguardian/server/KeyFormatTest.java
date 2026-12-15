package dev.apiguardian.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

class KeyFormatTest extends IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired EntityManagerFactory factory;

    @Test
    void malformedKeysAreRefusedWithoutADatabaseQueryButWellFormedUnknownOnesAreLookedUp() throws Exception {
        Statistics stats = factory.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();
        for (String key : new String[] {"short", "ag_tooshort", "x".repeat(500), "ag_" + "!".repeat(43)}) {
            assertThat(mvc.perform(get("/api/v1/projects/1").header("X-API-Key", key)).andReturn().getResponse()
                    .getStatus()).isEqualTo(401);
        }
        assertThat(stats.getPrepareStatementCount()).isZero();

        String wellFormed = "ag_" + "A".repeat(43);
        assertThat(mvc.perform(get("/api/v1/projects/1").header("X-API-Key", wellFormed)).andReturn().getResponse()
                .getStatus()).isEqualTo(401);
        assertThat(stats.getPrepareStatementCount()).isPositive();
    }
}
