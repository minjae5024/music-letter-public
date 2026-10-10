package kr.musicletter;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class MusicLetterApplication {

    public static void main(String[] args) {
        SpringApplication.run(MusicLetterApplication.class, args);
    }
}
