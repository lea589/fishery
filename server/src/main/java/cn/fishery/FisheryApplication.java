package cn.fishery;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class FisheryApplication {
    public static void main(String[] args) {
        var app = new SpringApplication(FisheryApplication.class);
        app.addInitializers(new ProfileCheck());
        app.run(args);
    }
}
