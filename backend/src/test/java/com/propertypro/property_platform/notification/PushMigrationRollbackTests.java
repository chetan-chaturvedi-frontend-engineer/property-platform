package com.propertypro.property_platform.notification;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** Both push migrations roll back and apply again; the test transaction restores the schema afterwards. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class PushMigrationRollbackTests {

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void rollbackRemovesTheTableAndNewTypesThenMigrationsReapply() {
		Long user = jdbc.queryForObject(
				"INSERT INTO users (email, password_hash, full_name) VALUES ('push@example.com', 'hash', 'Push') RETURNING id",
				Long.class);
		insert(user, "new_message");
		insert(user, "lead_assigned");

		jdbc.execute(script("db/rollback/U202611301010__add_push_notification_types.sql"));
		jdbc.execute(script("db/rollback/U202611301000__create_device_tokens.sql"));

		assertThat(tableExists()).isFalse();
		assertThat(jdbc.queryForList("SELECT type FROM notifications WHERE user_id = ?", String.class, user))
			.containsExactly("new_message");
		assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM flyway_schema_history WHERE version IN ('202611301000', '202611301010')",
				Integer.class)).isZero();

		jdbc.execute(script("db/migration/V202611301000__create_device_tokens.sql"));
		jdbc.execute(script("db/migration/V202611301010__add_push_notification_types.sql"));

		assertThat(tableExists()).isTrue();
		insert(user, "subscription_updated");
	}

	private void insert(Long user, String type) {
		jdbc.update("INSERT INTO notifications (user_id, type, title, body) VALUES (?, ?, 'Title', 'Body')", user, type);
	}

	private boolean tableExists() {
		return jdbc.queryForObject("SELECT to_regclass('device_tokens') IS NOT NULL", Boolean.class);
	}

	private static String script(String path) {
		try {
			return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
