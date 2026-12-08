package com.upcpocket.xiaoshizi.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.upcpocket.xiaoshizi.XiaoshiziApplication;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes = XiaoshiziApplication.class, properties = {
        "xiaoshizi.cas.enabled=false",
        "xiaoshizi.demo-catalog=false"
})
@AutoConfigureMockMvc
class LegacyCatalogMigrationTest {
    private static final String FOOD = "/api/xiaoshizi/v1/food";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired CatalogImport importer;
    @TempDir Path batch;

    @DynamicPropertySource
    static void migratedDatabase(DynamicPropertyRegistry registry) {
        var fixture = createV1Fixture();
        registry.add("spring.datasource.url", fixture::getUrl);
    }

    @Test
    void keepsV1OfficialWindowsAndTheirReviewsDiscoverableAfterApplyingV2() throws Exception {
        assertThat(db.queryForObject("SELECT COUNT(*) FROM xsz_catalog_import_lock", Integer.class)).isEqualTo(1);
        mvc.perform(get(FOOD + "/catalog"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.demo").value(false))
                .andExpect(jsonPath("$.data.canteens[0].id").value("real_v1_canteen"))
                .andExpect(jsonPath("$.data.canteens[0].shortCode").value("LEG"))
                .andExpect(jsonPath("$.data.canteens.length()").value(1))
                .andExpect(jsonPath("$.data.stalls[0].id").value("real_v1_stall"))
                .andExpect(jsonPath("$.data.stalls[0].indexCode").value("LEG-1-01"))
                .andExpect(jsonPath("$.data.stalls[0].reviewCount").value(1))
                .andExpect(jsonPath("$.data.stalls[0].averageRating").value(5))
                .andExpect(jsonPath("$.data.stalls.length()").value(2));
        mvc.perform(get(FOOD + "/stalls").param("q", "leg-1-01")
                        .param("canteenId", "real_v1_canteen").param("floor", "1").param("windowNumber", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("real_v1_stall"))
                .andExpect(jsonPath("$.data.items.length()").value(1));
        mvc.perform(get(FOOD + "/stalls/real_v1_stall/reviews"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("synthetic_v1_review"))
                .andExpect(jsonPath("$.data.items[0].rating").value(5));
        mvc.perform(get(FOOD + "/stalls/demo_stall/reviews"))
                .andExpect(status().isNotFound());
    }

    @Test
    void reportsReservedIdsCodesAndParentsBeforeAnyCatalogWrites() throws Exception {
        Files.writeString(batch.resolve("canteens.csv"), """
                canteen_id,campus,name,short_code,sort_order,aliases
                real_v1_canteen,TANGDAOWAN,旧食堂碰撞,OTH,0,
                real_code_collision,TANGDAOWAN,旧简称碰撞,LEG,1,
                real_new_canteen,TANGDAOWAN,导入食堂,NEW,2,
                """);
        Files.writeString(batch.resolve("floors.csv"), """
                floor_id,canteen_id,floor_number,name
                real_old_floor,real_v1_canteen,1,旧一楼
                real_code_floor,real_code_collision,1,一楼
                real_new_floor,real_new_canteen,1,一楼
                """);
        Files.writeString(batch.resolve("stalls.csv"), """
                stall_id,canteen_id,floor_id,window_number,name
                real_v1_stall,real_new_canteen,real_new_floor,2,旧窗口碰撞
                real_new_stall,real_new_canteen,real_new_floor,3,索引码碰撞
                real_position_stall,real_v1_canteen,real_old_floor,1,位置碰撞
                """);
        var csv = CatalogCsv.read(batch);
        var v2Preview = importer.preview(csv);

        var v1 = createV1Fixture();
        var v1Db = new JdbcTemplate(v1);
        var v1Preview = new CatalogImport(v1Db).preview(csv);
        assertThat(v1Preview.errors()).containsExactlyElementsOf(v2Preview.errors());
        assertThat(v1Db.queryForObject("SELECT MAX(version) FROM flyway_schema_history", String.class)).isEqualTo("1");
        assertThat(v2Preview.errors())
                .contains("canteens.csv 第 2 条：食堂 ID 已由旧目录或演示目录保留：real_v1_canteen")
                .contains("canteens.csv 第 3 条：食堂简称 LEG 已由旧目录保留（real_v1_canteen）")
                .contains("floors.csv 第 2 条：上级食堂 ID 由旧目录或演示目录保留，不能通过 CSV 修改：real_v1_canteen")
                .contains("stalls.csv 第 2 条：窗口 ID 已由旧目录或演示目录保留：real_v1_stall")
                .contains("stalls.csv 第 3 条：窗口索引码 NEW-1-03 已由旧目录保留（real_v1_alt_stall）")
                .contains("stalls.csv 第 4 条：上级食堂 ID 由旧目录或演示目录保留，不能通过 CSV 修改：real_v1_canteen");
        assertThat(importer.apply(csv).errors()).containsExactlyElementsOf(v2Preview.errors());
        assertThat(db.queryForObject("SELECT COUNT(*) FROM xsz_canteen_floors", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM xsz_stalls", Integer.class)).isEqualTo(3);
        assertThat(db.queryForObject("SELECT stall_id FROM xsz_reviews WHERE id = 'synthetic_v1_review'", String.class))
                .isEqualTo("real_v1_stall");

        // The synthetic example reuses HCY from the demo while remaining a distinct catalog.
        assertThat(importer.preview(CatalogCsv.read(Path.of("catalog-import/synthetic-example"))).errors()).isEmpty();
    }

    private static DriverManagerDataSource createV1Fixture() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Flyway.configure().dataSource(dataSource).target("1").load().migrate();
        var fixture = new JdbcTemplate(dataSource);
        fixture.update("""
                INSERT INTO xsz_canteens (id, campus, name, short_code, floor_count, sort_order, aliases, is_demo)
                VALUES ('real_v1_canteen', 'TANGDAOWAN', '合成旧食堂', 'LEG', 1, 0, '', FALSE),
                       ('demo_canteen', 'TANGDAOWAN', '合成演示', 'HCY', 1, 1, '', TRUE)
                """);
        fixture.update("""
                INSERT INTO xsz_stalls (id, canteen_id, floor, window_number, index_code)
                VALUES ('real_v1_stall', 'real_v1_canteen', 1, 1, 'LEG-1-01'),
                       ('real_v1_alt_stall', 'real_v1_canteen', 1, 2, 'NEW-1-03'),
                       ('demo_stall', 'demo_canteen', 1, 1, 'HCY-1-01')
                """);
        fixture.update("""
                INSERT INTO xsz_users (id, username, nickname, password_hash, created_at_ms)
                VALUES ('synthetic_user', 'synthetic_user', '合成账号', 'synthetic_placeholder', 0)
                """);
        fixture.update("""
                INSERT INTO xsz_reviews (id, stall_id, author_id, rating, content, recommended_dish, tags_json, created_at_ms)
                VALUES ('synthetic_v1_review', 'real_v1_stall', 'synthetic_user', 5, '合成评价', '', '[]', 0)
                """);
        return dataSource;
    }
}
