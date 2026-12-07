package com.upcpocket.xiaoshizi.catalog;

import com.upcpocket.xiaoshizi.XiaoshiziApplication;
import java.io.PrintStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

public final class CatalogImportCommand {
    private CatalogImportCommand() {}

    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length != 3 || !(args[1].equals("--dry-run") || args[1].equals("--apply"))) {
            err.println("用法：java -jar <jar> catalog-import (--dry-run | --apply) <CSV目录>");
            return 2;
        }
        boolean dryRun = args[1].equals("--dry-run");
        CatalogCsv.Batch batch;
        try {
            batch = CatalogCsv.read(Path.of(args[2]));
        } catch (InvalidPathException e) {
            err.println("ERROR CSV 目录路径无效");
            return 2;
        }
        // A malformed input must not trigger a migration. Still report other detectable problems.
        boolean preview = dryRun || !batch.errors().isEmpty();
        try (var context = new SpringApplicationBuilder(XiaoshiziApplication.class)
                .web(WebApplicationType.NONE).registerShutdownHook(false)
                .run("--spring.main.web-application-type=none", "--xiaoshizi.demo-catalog=false", "--xiaoshizi.cas.enabled=false",
                        "--spring.flyway.enabled=" + !preview, "--spring.main.banner-mode=off")) {
            var service = context.getBean(CatalogImport.class);
            var report = preview ? service.preview(batch) : service.apply(batch);
            report.print(out, dryRun);
            return report.errors().isEmpty() ? 0 : 2;
        } catch (RuntimeException e) {
            batch.errors().forEach(message -> err.println("ERROR " + message));
            err.println("ERROR 导入未完成，请检查数据库配置、连通性及迁移状态（" + e.getClass().getSimpleName() + "）");
            return 1;
        }
    }
}
