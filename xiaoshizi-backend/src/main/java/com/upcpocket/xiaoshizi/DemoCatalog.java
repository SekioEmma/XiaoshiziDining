package com.upcpocket.xiaoshizi;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class DemoCatalog implements ApplicationRunner {
    private static final List<Canteen> CANTEENS = List.of(
            new Canteen("tdw_hcy", "TANGDAOWAN", "荟萃苑餐厅", "HCY", 3, "荟萃苑,荟萃,hcy"),
            new Canteen("tdw_yly", "TANGDAOWAN", "玉兰苑餐厅", "YLY", 3, "玉兰苑,玉兰,yly"),
            new Canteen("tdw_tdw", "TANGDAOWAN", "唐岛湾餐厅", "TDW", 2, "唐岛湾餐厅,唐岛湾,tdw"),
            new Canteen("gzk_lsw", "GUZHENKOU", "灵山湾餐厅", "LSW", 3, "灵山湾,灵山,lsw"),
            new Canteen("gzk_zsw", "GUZHENKOU", "珠山湾餐厅", "ZSW", 3, "珠山湾,珠山,zsw"));

    private final JdbcTemplate database;
    private final boolean enabled;

    DemoCatalog(JdbcTemplate database, @Value("${xiaoshizi.demo-catalog:true}") boolean enabled) {
        this.database = database;
        this.enabled = enabled;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled || Boolean.TRUE.equals(database.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM xsz_canteens WHERE is_demo = TRUE)", Boolean.class))) {
            return;
        }
        var canteens = new ArrayList<Object[]>();
        var stalls = new ArrayList<Object[]>();
        int sortOrder = 0;
        for (Canteen canteen : CANTEENS) {
            canteens.add(new Object[] {canteen.id(), canteen.campus(), canteen.name(), canteen.shortCode(),
                    canteen.floorCount(), ++sortOrder, canteen.aliases()});
            for (int floor = 1; floor <= canteen.floorCount(); floor++) {
                for (int window = 1; window <= 15; window++) {
                    String padded = "%02d".formatted(window);
                    stalls.add(new Object[] {canteen.id() + "_f" + floor + "_w" + padded,
                            canteen.id(), floor, window, canteen.shortCode() + "-" + floor + "-" + padded});
                }
            }
        }
        database.batchUpdate("""
                INSERT INTO xsz_canteens (id, campus, name, short_code, floor_count, sort_order, aliases, is_demo)
                VALUES (?, ?, ?, ?, ?, ?, ?, TRUE)
                """, canteens);
        database.batchUpdate("""
                INSERT INTO xsz_stalls (id, canteen_id, floor, window_number, index_code)
                VALUES (?, ?, ?, ?, ?)
                """, stalls);
    }

    private record Canteen(String id, String campus, String name, String shortCode, int floorCount, String aliases) {}
}
