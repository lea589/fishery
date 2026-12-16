package cn.fishery;

import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
@Profile({"dev","prod"})
class MysqlStartup {
    @Bean
    ApplicationRunner checkDatabase(JdbcTemplate db) {
        return args -> {
            String database = db.queryForObject("SELECT DATABASE()", String.class);
            db.queryForList("SELECT id,login FROM account LIMIT 0");
            db.queryForList("SELECT id,vessel_no FROM vessel LIMIT 0");
            try {
                db.queryForList("SELECT user_id,phone,email,last_login_at,version FROM account_profile LIMIT 0");
            } catch (org.springframework.dao.DataAccessException e) {
                throw new IllegalStateException("Check account_profile in " + database
                        + " and apply deploy/03_account_profile.sql before startup",e);
            }
            try {
                db.queryForList("SELECT t.code,i.code FROM dict_type t JOIN dict_item i ON i.type_code=t.code LIMIT 0");
            } catch (org.springframework.dao.DataAccessException e) {
                throw new IllegalStateException("Check dictionary tables in " + database
                        + " and apply deploy/06_dictionaries.sql before startup",e);
            }
            LoggerFactory.getLogger(MysqlStartup.class).info("MySQL ready: {}", database);
        };
    }
}

