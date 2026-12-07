package com.upcpocket.xiaoshizi.catalog;

import com.upcpocket.xiaoshizi.XiaoshiziApplication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@SpringBootTest(classes = XiaoshiziApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:xsz-import-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE",
        "xiaoshizi.cas.enabled=false",
        "xiaoshizi.demo-catalog=false"
})
class CatalogImportTest {
    private static final Path EXAMPLE = Path.of("catalog-import/synthetic-example");

    @Autowired CatalogImport importer;
    @Autowired JdbcTemplate db;
    @TempDir Path temp;

    @Test
    void previewsWithoutWritesThenUpsertsAndRejectsConflictingBatches() throws Exception {
        var sample = CatalogCsv.read(EXAMPLE);
        assertThat(importer.preview(sample).changes()).hasSize(8);
        assertThat(count("xsz_stalls")).isZero();
        assertThat(importer.apply(sample).errors()).isEmpty();
        assertThat(importer.apply(sample).unchanged()).isEqualTo(8);

        String target = "real_example_stall_a";
        assertThat(stallName(target)).isEqualTo("合成样例, 粥铺");
        assertThat(count("xsz_stalls")).isEqualTo(3);
        Files.writeString(temp.resolve("canteens.csv"), "canteen_id,campus,name,short_code,sort_order,aliases\n");
        Files.writeString(temp.resolve("floors.csv"), """
                floor_id,canteen_id,floor_number,name
                real_bad_floor,real_example_a,4,合成缺楼层
                """);
        Files.writeString(temp.resolve("stalls.csv"), """
                stall_id,canteen_id,floor_id,window_number,name
                real_example_stall_a,real_example_a,real_example_a_floor_a,2,不应写入
                real_bad_stall,real_example_b,real_example_a_floor_a,5,错误关联
                """);
        var report = importer.apply(CatalogCsv.read(temp));
        assertThat(report.errors()).anyMatch(s -> s.contains("缺少 3 层"))
                .anyMatch(s -> s.contains("楼层不存在或不属于该食堂"));
        assertThat(stallName(target)).isEqualTo("合成样例, 粥铺");
        assertThat(syntheticCanteen("floor_count", Integer.class)).isEqualTo(2);

        // Force a JDBC failure after a valid canteen rename and floor insert would have happened.
        // The whole transaction (including those earlier statements) must roll back.
        db.execute("ALTER TABLE xsz_stalls ADD CONSTRAINT test_fail_import CHECK (window_number <> 42)");
        try {
            Files.writeString(temp.resolve("canteens.csv"), """
                    canteen_id,campus,name,short_code,sort_order,aliases
                    real_example_a,TANGDAOWAN,不应改食堂名,HCY,10,合成甲|样例甲
                    """);
            Files.writeString(temp.resolve("floors.csv"), """
                    floor_id,canteen_id,floor_number,name
                    real_test_third_floor,real_example_a,3,不应新增楼层
                    """);
            Files.writeString(temp.resolve("stalls.csv"), """
                    stall_id,canteen_id,floor_id,window_number,name
                    real_example_stall_a,real_example_a,real_example_a_floor_a,42,不应写入
                    """);
            assertThatThrownBy(() -> importer.apply(CatalogCsv.read(temp)))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(syntheticCanteen("name", String.class)).isEqualTo("合成样例甲食堂");
            assertThat(syntheticCanteen("floor_count", Integer.class)).isEqualTo(2);
            assertThat(stallName(target)).isEqualTo("合成样例, 粥铺");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM xsz_canteen_floors", Integer.class)).isEqualTo(3);
        } finally {
            db.execute("ALTER TABLE xsz_stalls DROP CONSTRAINT test_fail_import");
        }
    }

    private int count(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private String stallName(String id) {
        return db.queryForObject("SELECT custom_name FROM xsz_stalls WHERE id = ?", String.class, id);
    }

    private <T> T syntheticCanteen(String column, Class<T> type) {
        return db.queryForObject("SELECT " + column + " FROM xsz_canteens WHERE id = 'real_example_a'", type);
    }

    @Test
    void migratesAnAlreadyAppliedV1WithoutRewritingDemoReviews() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(ds).target("1").load().migrate();
        var v1 = new JdbcTemplate(ds);
        v1.update("""
                INSERT INTO xsz_canteens (id, campus, name, short_code, floor_count, sort_order, aliases, is_demo)
                VALUES ('demo_canteen', 'TANGDAOWAN', '合成演示', 'HCY', 1, 10, '', TRUE)
                """);
        v1.update("""
                INSERT INTO xsz_stalls (id, canteen_id, floor, window_number, index_code)
                VALUES ('demo_stall', 'demo_canteen', 1, 1, 'HCY-1-01')
                """);
        v1.update("""
                INSERT INTO xsz_users (id, username, nickname, password_hash, created_at_ms)
                VALUES ('synthetic_user', 'synthetic_user', '合成账号', 'synthetic_placeholder', 0)
                """);
        v1.update("""
                INSERT INTO xsz_reviews (id, stall_id, author_id, rating, content, recommended_dish, tags_json, created_at_ms)
                VALUES ('synthetic_review', 'demo_stall', 'synthetic_user', 5, '合成评价', '', '[]', 0)
                """);
        assertThat(Flyway.configure().dataSource(ds).load().migrate().migrationsExecuted).isEqualTo(1);
        assertThat(v1.queryForObject("SELECT stall_id FROM xsz_reviews WHERE id = 'synthetic_review'", String.class))
                .isEqualTo("demo_stall");
        assertThat(v1.queryForObject("SELECT index_code FROM xsz_stalls WHERE id = 'demo_stall'", String.class))
                .isEqualTo("HCY-1-01");
    }
}
