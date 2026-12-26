/*
 * Send the documented minimum draft through Jackson and real PostgreSQL.
 * The transaction rolls back after each test, including its synthetic owner.
 * A missing collection should round-trip as empty and each new CV starts private.
 * Exercise strict types, unsupported versions, malicious links and impossible dates.
 * A rejected write must not echo a person's input or create a row.
 * Later tests reuse this fixture for session, revision and asset checks.
 */
package org.madethis.platform.cv;

import java.util.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.madethis.platform.PostgresIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@Transactional
class CvTest extends PostgresIntegrationTest {
    @Autowired JdbcTemplate db; // Spring provides the same data source used by the app.

    private UUID user() {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO platform.users(id,email,status,email_verified_at) VALUES (?,?,'ACTIVE',now())",id,id+"@example.test");
        return id;
    }

    private static byte[] payload(long revision, String fields) {
        return ("{\"expectedRevision\":"+revision+",\"document\":{\"schemaVersion\":1"+fields+"}}")
                .getBytes(StandardCharsets.UTF_8);
    }

    @Test void incompleteDraftSurvivesJsonbAndRemainsPrivate() {
        var cv = CvCodec.parse(payload(0,",\"projects\":[{\"name\":\"Course planner\"}]")).document();
        var owner = user();
        db.update("INSERT INTO platform.cvs(user_id,schema_version,draft,draft_revision) VALUES (?,1,?::jsonb,1)",
                owner,CvCodec.encode(cv));
        String stored = db.queryForObject("SELECT draft::text FROM platform.cvs WHERE user_id=?",String.class,owner);
        assertThat(CvCodec.decode(stored)).isEqualTo(cv); // JSONB can rearrange keys without changing their meaning.
        assertThat(cv.education()).isEmpty();
        assertThat(cv.settings().publicFields()).isEmpty();
        assertThat(cv.settings().indexable()).isFalse();
        assertThat(cv.projects().getFirst().name()).isEqualTo("Course planner");
    }

    @Test void rejectsInvalidAndOversizedContent() {
        for (String fields : List.of(",\"schemaVersion\":2",",\"owner\":\"somebody\"",
                ",\"personal\":{\"fullName\":9}",",\"projects\":[{\"url\":\"javascript:alert(1)\"}]",
                ",\"skills\":[null]",",\"settings\":{\"theme\":\"purple\"}",",\"settings\":{\"indexable\":\"true\"}",
                ",\"experience\":[{\"start\":\"2026-03\",\"end\":\"2024-02\"}]",
                ",\"personal\":{\"summary\":\""+"x".repeat(1501)+"\"}",
                ",\"projects\":["+"{},".repeat(25)+"{}]",
                ",\"projects\":["+("{\"description\":\""+"界".repeat(1500)+"\"},").repeat(24)+"{}],\"additional\":["+
                    ("{\"details\":\""+"界".repeat(1500)+"\"},").repeat(24)+"{}],\"personal\":{\"summary\":\""+"a".repeat(50000)+"\"}")) {
            assertThatThrownBy(() -> CvCodec.parse(payload(0,fields))).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Invalid CV");
        }
    }
}
