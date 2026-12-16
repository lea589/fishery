package cn.fishery;

import java.util.Arrays;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

/** Reject mixed environments before Spring creates a datasource or runs SQL. */
public final class ProfileCheck implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        validate(context.getEnvironment());
    }

    static void validate(Environment env) {
        String[] profiles = env.getActiveProfiles();
        if (profiles.length == 0) profiles = env.getDefaultProfiles();
        boolean unknown = Arrays.stream(profiles).anyMatch(p ->
                !p.equals("dev") && !p.equals("prod") && !p.equals("mysql"));
        if (unknown || env.matchesProfiles("dev") == env.matchesProfiles("prod")) {
            throw new IllegalStateException("Select exactly one profile: dev or prod");
        }
        if (env.matchesProfiles("prod")) {
            require(env,"FISH_DB_URL");
            require(env,"FISH_DB_USER");
        }
        require(env,"FISH_DB_PASSWORD");
        if (!env.getRequiredProperty("spring.datasource.url").startsWith("jdbc:mysql:")
                || !"never".equals(env.getProperty("spring.sql.init.mode"))) {
            throw new IllegalStateException("MySQL requires a MySQL URL and disabled SQL initialization");
        }
    }

    private static void require(Environment env, String key) {
        if (!StringUtils.hasText(env.getProperty(key))) {
            throw new IllegalStateException("Set environment variable " + key + " before launching FisheryApplication");
        }
    }
}
