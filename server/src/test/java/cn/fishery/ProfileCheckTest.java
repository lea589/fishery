package cn.fishery;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.MapPropertySource;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;

class ProfileCheckTest {
    private StandardEnvironment config(Map<String,Object> vars) {
        var env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        env.getPropertySources().addFirst(new MapPropertySource("fixture",vars));
        try (var context = new GenericApplicationContext()) {
            context.setEnvironment(env);
            new ConfigDataApplicationContextInitializer().initialize(context);
            return env;
        }
    }

    @Test void devIsDefaultAndRequiresPassword() {
        var env=config(Map.of());
        assertThat(env.matchesProfiles("dev")).isTrue();
        assertThat(env.getProperty("spring.datasource.url")).contains("localhost:3306/fishery_dev");
        assertThatThrownBy(()->ProfileCheck.validate(env)).hasMessageContaining("FISH_DB_PASSWORD");
    }

    @Test void legacyMysqlUsesDevelopmentSettings() {
        var env=config(Map.of("spring.profiles.active","mysql","FISH_DB_PASSWORD","fixture"));
        ProfileCheck.validate(env);
        assertThat(env.matchesProfiles("dev")).isTrue();
    }

    @Test void productionRequiresExplicitConnection() {
        var env=config(Map.of("spring.profiles.active","prod","FISH_DB_PASSWORD","fixture"));
        assertThatThrownBy(()->ProfileCheck.validate(env)).hasMessageContaining("FISH_DB_URL");
        var prod=config(Map.of("spring.profiles.active","prod","FISH_DB_PASSWORD","fixture",
                "FISH_DB_URL","jdbc:mysql://db.example.invalid/fishery","FISH_DB_USER","app"));
        ProfileCheck.validate(prod);
        assertThat(prod.getProperty("server.servlet.session.cookie.secure",Boolean.class)).isTrue();
        assertThat(prod.getProperty("spring.datasource.username")).isEqualTo("app");
    }

    @Test void rejectMixedEnvironmentsAndTypos() {
        for(String profiles:new String[]{"demo","dev,prod","dev,demo","demo,prod","prod,mysql","deev"}) {
            var env=config(Map.of("spring.profiles.active",profiles));
            assertThatThrownBy(()->ProfileCheck.validate(env)).hasMessageContaining("exactly one");
        }
    }
}
