package com.upcpocket.xiaoshizi;

import com.upcpocket.xiaoshizi.catalog.CatalogImportCommand;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class XiaoshiziApplication {
    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("catalog-import")) {
            System.exit(CatalogImportCommand.run(args, System.out, System.err));
        }
        SpringApplication.run(XiaoshiziApplication.class, args);
    }
}
