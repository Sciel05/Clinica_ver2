package com.clinica;

import com.clinica.database.DatabaseUpdate;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ClinicaApplication {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals(DatabaseUpdate.COMMAND)) {
            System.exit(DatabaseUpdate.run());
        }
        SpringApplication.run(ClinicaApplication.class, args);
    }
}
