package com.upcpocket.xiaoshizi.catalog;
import java.io.IOException;
import java.io.PushbackReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

final class CatalogCsv {
    private static final long MAX_BYTES = 5 * 1024 * 1024;

    record Canteen(String id, String campus, String name, String code, int sort, String aliases) {}
    record Floor(String id, String canteen, int number, String name) {}
    record Stall(String id, String canteen, String floor, int number, String name) {}
    record Row<T>(String source, T value) {}
    record Batch(List<Row<Canteen>> canteens, List<Row<Floor>> floors, List<Row<Stall>> stalls,
                 List<String> errors) {}

    private CatalogCsv() {}

    static Batch read(Path directory) {
        var errors = new ArrayList<String>();
        var canteens = read(directory, "canteens.csv", "canteen_id,campus,name,short_code,sort_order,aliases",
                r -> new Canteen(id(r, 0, 24), campus(r), field(r, 2, 32, true), code(r), number(r, 4, 0,
                        Integer.MAX_VALUE), aliases(r)), Canteen::id, errors);
        var floors = read(directory, "floors.csv", "floor_id,canteen_id,floor_number,name",
                r -> new Floor(id(r, 0, 64), id(r, 1, 24), number(r, 2, 1, 100), field(r, 3, 40, true)),
                Floor::id, errors);
        var stalls = read(directory, "stalls.csv", "stall_id,canteen_id,floor_id,window_number,name",
                r -> new Stall(id(r, 0, 64), id(r, 1, 24), id(r, 2, 64), number(r, 3, 1, Integer.MAX_VALUE),
                        field(r, 4, 40, false)), Stall::id, errors);
        return new Batch(canteens, floors, stalls, List.copyOf(errors));
    }

    private static <T> List<Row<T>> read(Path dir, String filename, String columns, Function<CSVRecord, T> decode,
                                         Function<T, String> id, List<String> errors) {
        Path file = dir.resolve(filename);
        var records = new ArrayList<Row<T>>();
        Set<String> seen = new HashSet<>();
        long nextRecord = 1;
        try {
            if (Files.size(file) > MAX_BYTES) {
                errors.add(filename + "：每份 CSV 最多 5 MiB");
                return records;
            }
            try (var reader = new PushbackReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
                int first = reader.read();
                if (first != -1 && first != '\uFEFF') {
                    reader.unread(first);
                }
                try (var csv = CSVFormat.DEFAULT.parse(reader)) {
                    var iterator = csv.iterator();
                    List<String> header = List.of(columns.split(","));
                    if (!iterator.hasNext() || !iterator.next().toList().equals(header)) {
                        errors.add(filename + " 第 1 条（表头）：应为 " + columns);
                        return records;
                    }
                    nextRecord = 2;
                    while (iterator.hasNext()) {
                        var row = iterator.next();
                        nextRecord = row.getRecordNumber() + 1;
                        String source = filename + " 第 " + row.getRecordNumber() + " 条";
                        try {
                            if (row.size() != header.size()) {
                                throw new IllegalArgumentException("列数应为 " + header.size());
                            }
                            T value = decode.apply(row);
                            if (!seen.add(id.apply(value))) {
                                throw new IllegalArgumentException("稳定 ID 重复：" + id.apply(value));
                            }
                            records.add(new Row<>(source, value));
                        } catch (IllegalArgumentException e) {
                            errors.add(source + "：" + e.getMessage());
                        }
                    }
                }
            }
        } catch (IOException | UncheckedIOException e) {
            errors.add(filename + " 第 " + nextRecord + " 条附近：无法读取有效 UTF-8 CSV（"
                    + (e instanceof UncheckedIOException ? e.getCause().getClass().getSimpleName()
                    : e.getClass().getSimpleName()) + "）");
        }
        return List.copyOf(records);
    }

    private static String id(CSVRecord row, int column, int max) {
        String value = field(row, column, max, true);
        if (!value.matches("real_[a-z0-9]+(?:[-_][a-z0-9]+)*")) {
            throw invalid(column, "稳定 ID 须以 real_ 开头，仅用小写字母、数字、短横线或下划线");
        }
        return value;
    }

    private static String campus(CSVRecord row) {
        String value = row.get(1).strip();
        if (!Set.of("TANGDAOWAN", "GUZHENKOU").contains(value)) {
            throw invalid(1, "校区须为 TANGDAOWAN 或 GUZHENKOU");
        }
        return value;
    }

    private static String code(CSVRecord row) {
        String value = field(row, 3, 8, true);
        if (!value.matches("[A-Z][A-Z0-9]{0,7}")) {
            throw invalid(3, "食堂简称须由大写英文字母开头，限大写字母和数字");
        }
        return value;
    }

    private static int number(CSVRecord row, int column, int min, int max) {
        String value = row.get(column).strip();
        if (value.matches("[0-9]{1,10}")) {
            long number = Long.parseLong(value);
            if (number >= min && number <= max) {
                return (int) number;
            }
        }
        throw invalid(column, "须为 " + min + "–" + max + " 的整数");
    }

    private static String aliases(CSVRecord row) {
        return String.join(",", Arrays.stream(field(row, 5, 120, false).split("[|,]", -1))
                .map(String::strip).filter(s -> !s.isEmpty()).distinct().toList());
    }

    private static String field(CSVRecord row, int column, int max, boolean required) {
        String raw = row.get(column);
        String value = raw.strip();
        if (value.length() > max || (required && value.isEmpty())
                || raw.chars().anyMatch(Character::isISOControl)) {
            throw invalid(column, "长度限 " + (required ? 1 : 0) + "–" + max + "，不得含控制字符");
        }
        return value;
    }

    private static IllegalArgumentException invalid(int column, String message) {
        return new IllegalArgumentException("第 " + (column + 1) + " 列：" + message);
    }
}
