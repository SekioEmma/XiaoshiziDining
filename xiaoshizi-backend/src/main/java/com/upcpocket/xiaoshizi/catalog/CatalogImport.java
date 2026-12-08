package com.upcpocket.xiaoshizi.catalog;

import com.upcpocket.xiaoshizi.catalog.CatalogCsv.Batch;
import com.upcpocket.xiaoshizi.catalog.CatalogCsv.Canteen;
import com.upcpocket.xiaoshizi.catalog.CatalogCsv.Floor;
import com.upcpocket.xiaoshizi.catalog.CatalogCsv.Row;
import com.upcpocket.xiaoshizi.catalog.CatalogCsv.Stall;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class CatalogImport {
    private final JdbcTemplate db;

    CatalogImport(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report preview(Batch batch) {
        return run(batch, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Report apply(Batch batch) {
        // Revalidate with an exclusive import lock; a previous dry-run is not a reservation.
        db.queryForObject("SELECT id FROM xsz_catalog_import_lock WHERE id = 1 FOR UPDATE", Integer.class);
        return run(batch, true);
    }

    private Report run(Batch batch, boolean write) {
        boolean migrated = write || hasTable("xsz_catalog_import_lock");
        State old = migrated ? load() : new State(Map.of(), Map.of(), Map.of());
        ReservedCatalog reserved = migrated || hasTable("xsz_canteens") ? loadReserved(migrated)
                : new ReservedCatalog(List.of(), List.of());
        State merged = new State(merge(old.canteens(), batch.canteens(), Canteen::id),
                merge(old.floors(), batch.floors(), Floor::id), merge(old.stalls(), batch.stalls(), Stall::id));

        var errors = new ArrayList<>(batch.errors());
        var invalid = new HashSet<String>();
        validate(batch, old, merged, reserved, errors, invalid);

        var changes = new ArrayList<Change>();
        int unchanged = describe(batch.canteens(), old.canteens(), Canteen::id, invalid, changes)
                + describe(batch.floors(), old.floors(), Floor::id, invalid, changes)
                + describe(batch.stalls(), old.stalls(), Stall::id, invalid, changes);
        if (write && errors.isEmpty()) {
            save(batch, old, merged);
        }
        return new Report(changes, errors, unchanged);
    }

    private boolean hasTable(String tableName) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM information_schema.tables
                               WHERE table_schema = CURRENT_SCHEMA AND LOWER(table_name) = ?)
                """, Boolean.class, tableName));
    }

    private ReservedCatalog loadReserved(boolean migrated) {
        // The dry-run leaves a V1 database at V1, so only reference V2 columns when present.
        String canteenFilter = migrated ? " WHERE is_demo OR real_short_code IS NULL" : "";
        String stallFilter = migrated ? " WHERE c.is_demo OR s.floor_id IS NULL" : "";
        var canteens = db.query("""
                SELECT id, short_code, is_demo FROM xsz_canteens
                """ + canteenFilter + " ORDER BY id",
                (r, i) -> new Reservation(r.getString(1), r.getString(2), r.getBoolean(3)));
        var stalls = db.query("""
                SELECT s.id, s.index_code, c.is_demo
                FROM xsz_stalls s JOIN xsz_canteens c ON c.id = s.canteen_id
                """ + stallFilter + " ORDER BY s.id",
                (r, i) -> new Reservation(r.getString(1), r.getString(2), r.getBoolean(3)));
        return new ReservedCatalog(canteens, stalls);
    }

    private State load() {
        var canteens = db.query("""
                SELECT id, campus, name, real_short_code, sort_order, aliases
                FROM xsz_canteens WHERE NOT is_demo AND real_short_code IS NOT NULL
                """, (r, i) -> new Canteen(r.getString(1), r.getString(2), r.getString(3), r.getString(4),
                r.getInt(5), r.getString(6)));
        var floors = db.query("""
                SELECT id, canteen_id, floor_number, name FROM xsz_canteen_floors
                """, (r, i) -> new Floor(r.getString(1), r.getString(2), r.getInt(3), r.getString(4)));
        var stalls = db.query("""
                SELECT id, canteen_id, floor_id, window_number, custom_name FROM xsz_stalls WHERE floor_id IS NOT NULL
                """, (r, i) -> new Stall(r.getString(1), r.getString(2), r.getString(3), r.getInt(4),
                Objects.toString(r.getString(5), "")));
        return new State(index(canteens, Canteen::id), index(floors, Floor::id), index(stalls, Stall::id));
    }

    private static void validate(Batch batch, State old, State merged, ReservedCatalog reserved,
                                 List<String> errors, Set<String> invalid) {
        // Keep current assignments reserved for this transaction. No two rows may claim a code or
        // address, including an address or code vacated by a different row in the same batch.
        var codes = new HashMap<String, String>();
        old.canteens().values().forEach(c -> codes.put(c.code(), c.id()));
        var addresses = new HashMap<Position, String>();
        old.stalls().values().forEach(s -> addresses.put(new Position(s.floor(), s.number()), s.id()));
        var reservedCanteens = index(reserved.canteens(), Reservation::id);
        var reservedStalls = index(reserved.stalls(), Reservation::id);
        var reservedCanteenCodes = officialCodes(reserved.canteens());
        var reservedStallCodes = officialCodes(reserved.stalls());
        var floorNumbers = new HashMap<Position, String>();
        old.floors().values().forEach(f -> floorNumbers.put(new Position(f.canteen(), f.number()), f.id()));
        var incomingCanteens = index(batch.canteens(), r -> r.value().id());

        for (var row : batch.canteens()) {
            var c = row.value();
            if (reservedCanteens.containsKey(c.id())) {
                issue(row, "食堂 ID 已由旧目录或演示目录保留：" + c.id(), errors, invalid);
            }
            Canteen previous = old.canteens().get(c.id());
            if (previous == null || !previous.code().equals(c.code())) {
                checkReservedCode(reservedCanteenCodes, c.code(), row, "食堂简称", errors, invalid);
            }
            if (previous != null && !previous.code().equals(c.code())) {
                for (Stall stall : merged.stalls().values().stream().filter(s -> s.canteen().equals(c.id()))
                        .sorted(Comparator.comparing(Stall::id)).toList()) {
                    Floor floor = merged.floors().get(stall.floor());
                    if (floor != null && floor.canteen().equals(c.id())) {
                        checkReservedCode(reservedStallCodes, windowCode(c, floor, stall), row,
                                "窗口 " + stall.id() + " 的索引码", errors, invalid);
                    }
                }
            }
            claim(codes, c.code(), row, c.id(), "食堂简称已占用", errors, invalid);
            if (merged.floorCount(c.id()) == 0) {
                issue(row, "食堂至少须有一个楼层", errors, invalid);
            }
        }
        for (var row : batch.floors()) {
            var f = row.value();
            Floor previous = old.floors().get(f.id());
            if (previous != null && (!previous.canteen().equals(f.canteen()) || previous.number() != f.number())) {
                issue(row, "已有楼层 ID 不可换食堂或层号；可改楼层名称", errors, invalid);
            }
            validateCanteenReference(row, f.canteen(), merged, reservedCanteens, errors, invalid);
            claim(floorNumbers, new Position(f.canteen(), f.number()), row, f.id(),
                    "该食堂层号已占用", errors, invalid);
        }
        for (String canteen : merged.canteens().keySet().stream().sorted().toList()) {
            int highest = merged.floorCount(canteen);
            for (int number = 1; number <= highest; number++) {
                if (!floorNumbers.containsKey(new Position(canteen, number))) {
                    // Legacy clients expose numeric floor tabs 1..floorCount.
                    Row<?> source = incomingCanteens.get(canteen);
                    if (source == null) {
                        source = batch.floors().stream().filter(r -> r.value().canteen().equals(canteen))
                                .findFirst().orElse(null);
                    }
                    String message = "食堂 " + canteen + " 的楼层须从 1 连续编号，缺少 " + number + " 层";
                    if (source != null) {
                        issue(source, message, errors, invalid);
                    } else {
                        errors.add(message);
                    }
                    break;
                }
            }
        }
        for (var row : batch.stalls()) {
            var s = row.value();
            if (reservedStalls.containsKey(s.id())) {
                issue(row, "窗口 ID 已由旧目录或演示目录保留：" + s.id(), errors, invalid);
            }
            validateCanteenReference(row, s.canteen(), merged, reservedCanteens, errors, invalid);
            Floor floor = merged.floors().get(s.floor());
            if (floor == null || !floor.canteen().equals(s.canteen())) {
                issue(row, "楼层不存在或不属于该食堂：" + s.floor(), errors, invalid);
            } else if (merged.canteens().containsKey(s.canteen())) {
                Stall previous = old.stalls().get(s.id());
                if (previous == null || !previous.floor().equals(s.floor()) || previous.number() != s.number()) {
                    String code = windowCode(merged.canteens().get(s.canteen()), floor, s);
                    checkReservedCode(reservedStallCodes, code, row, "窗口索引码", errors, invalid);
                }
            }
            claim(addresses, new Position(s.floor(), s.number()), row, s.id(),
                    "同一楼层的窗口编号已占用", errors, invalid);
        }
    }

    private static void validateCanteenReference(Row<?> row, String id, State state,
                                                 Map<String, Reservation> reserved, List<String> errors,
                                                 Set<String> invalid) {
        if (reserved.containsKey(id)) {
            issue(row, "上级食堂 ID 由旧目录或演示目录保留，不能通过 CSV 修改：" + id, errors, invalid);
        } else if (!state.canteens().containsKey(id)) {
            issue(row, "未知上级食堂：" + id, errors, invalid);
        }
    }

    private static Map<String, String> officialCodes(List<Reservation> reservations) {
        // V2 deliberately gives demo and official codes separate namespaces.
        var codes = new HashMap<String, String>();
        for (Reservation reservation : reservations) {
            if (!reservation.demo() && reservation.code() != null) {
                codes.putIfAbsent(reservation.code().toUpperCase(Locale.ROOT), reservation.id());
            }
        }
        return codes;
    }

    private static void checkReservedCode(Map<String, String> codes, String code, Row<?> row, String label,
                                          List<String> errors, Set<String> invalid) {
        String owner = codes.get(code);
        if (owner != null) {
            issue(row, label + " " + code + " 已由旧目录保留（" + owner + "）", errors, invalid);
        }
    }

    private static String windowCode(Canteen canteen, Floor floor, Stall stall) {
        return canteen.code() + "-" + floor.number() + "-" + (stall.number() < 10 ? "0" : "") + stall.number();
    }

    private void save(Batch batch, State old, State merged) {
        for (var row : batch.canteens()) {
            Canteen c = row.value();
            if (!old.canteens().containsKey(c.id())) {
                db.update("""
                        INSERT INTO xsz_canteens (id, campus, name, real_short_code, floor_count, sort_order, aliases)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """, c.id(), c.campus(), c.name(), c.code(), merged.floorCount(c.id()), c.sort(), c.aliases());
            } else if (!c.equals(old.canteens().get(c.id()))) {
                db.update("""
                        UPDATE xsz_canteens SET campus = ?, name = ?, real_short_code = ?, sort_order = ?, aliases = ?
                        WHERE id = ?
                        """, c.campus(), c.name(), c.code(), c.sort(), c.aliases(), c.id());
            }
        }
        for (var row : batch.floors()) {
            Floor f = row.value();
            if (!old.floors().containsKey(f.id())) {
                db.update("""
                        INSERT INTO xsz_canteen_floors (id, canteen_id, floor_number, name) VALUES (?, ?, ?, ?)
                        """, f.id(), f.canteen(), f.number(), f.name());
            } else if (!f.equals(old.floors().get(f.id()))) {
                db.update("UPDATE xsz_canteen_floors SET name = ? WHERE id = ?", f.name(), f.id());
            }
        }
        for (String id : old.canteens().keySet()) {
            if (old.floorCount(id) != merged.floorCount(id)) {
                db.update("UPDATE xsz_canteens SET floor_count = ? WHERE id = ?", merged.floorCount(id), id);
            }
        }
        for (var row : batch.stalls()) {
            Stall s = row.value();
            int floor = merged.floors().get(s.floor()).number();
            String name = s.name().isEmpty() ? null : s.name();
            if (!old.stalls().containsKey(s.id())) {
                db.update("""
                        INSERT INTO xsz_stalls (id, canteen_id, floor, floor_id, window_number, custom_name)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """, s.id(), s.canteen(), floor, s.floor(), s.number(), name);
            } else if (!s.equals(old.stalls().get(s.id()))) {
                db.update("""
                        UPDATE xsz_stalls SET canteen_id = ?, floor = ?, floor_id = ?, window_number = ?, custom_name = ?
                        WHERE id = ?
                        """, s.canteen(), floor, s.floor(), s.number(), name, s.id());
            }
        }
    }

    private static <T> Map<String, T> index(List<T> items, Function<T, String> id) {
        var result = new HashMap<String, T>();
        items.forEach(item -> result.put(id.apply(item), item));
        return result;
    }

    private static <T> Map<String, T> merge(Map<String, T> old, List<Row<T>> rows, Function<T, String> id) {
        var result = new HashMap<>(old);
        rows.forEach(row -> result.put(id.apply(row.value()), row.value()));
        return result;
    }

    private static <K> void claim(Map<K, String> claims, K key, Row<?> row, String id, String message,
                                  List<String> errors, Set<String> invalid) {
        String owner = claims.putIfAbsent(key, id);
        if (owner != null && !owner.equals(id)) {
            issue(row, message + "（" + owner + "）", errors, invalid);
        }
    }

    private static void issue(Row<?> row, String message, List<String> errors, Set<String> invalid) {
        invalid.add(row.source());
        errors.add(row.source() + "：" + message);
    }

    private static <T> int describe(List<Row<T>> rows, Map<String, T> old, Function<T, String> id,
                                    Set<String> invalid, List<Change> changes) {
        int unchanged = 0;
        for (var row : rows) {
            if (invalid.contains(row.source())) {
                continue;
            }
            String key = id.apply(row.value());
            T previous = old.get(key);
            if (row.value().equals(previous)) {
                unchanged++;
            } else {
                changes.add(new Change(previous == null, row.source(), key));
            }
        }
        return unchanged;
    }

    record Change(boolean added, String source, String id) {}

    record Report(List<Change> changes, List<String> errors, int unchanged) {
        void print(PrintStream out, boolean dryRun) {
            changes.forEach(c -> out.printf("%s %s [%s]%n", c.added() ? "ADD" : "UPDATE", c.source(), c.id()));
            errors.forEach(e -> out.println("ERROR " + e));
            String status = errors.isEmpty() ? (dryRun ? "DRY-RUN" : "APPLIED") : "REJECTED";
            long adds = changes.stream().filter(Change::added).count();
            out.printf("%s add=%d update=%d unchanged=%d errors=%d%n",
                    status, adds, changes.size() - adds, unchanged, errors.size());
        }
    }

    private record Position(String parent, int number) {}
    private record Reservation(String id, String code, boolean demo) {}
    private record ReservedCatalog(List<Reservation> canteens, List<Reservation> stalls) {}
    private record State(Map<String, Canteen> canteens, Map<String, Floor> floors, Map<String, Stall> stalls) {
        int floorCount(String canteen) {
            return floors.values().stream().filter(f -> f.canteen().equals(canteen))
                    .mapToInt(Floor::number).max().orElse(0);
        }
    }
}
